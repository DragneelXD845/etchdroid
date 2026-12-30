package eu.depau.etchdroid.extra

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import eu.depau.etchdroid.AppSettings
import eu.depau.etchdroid.Intents
import eu.depau.etchdroid.R
import eu.depau.etchdroid.getStartJobIntent
import eu.depau.etchdroid.service.WorkerService
import eu.depau.etchdroid.ui.ActivityBase
import eu.depau.etchdroid.ui.JobState
import eu.depau.etchdroid.ui.ProgressActivityState
import eu.depau.etchdroid.ui.ProgressActivityViewModel
import eu.depau.etchdroid.utils.broadcastReceiver
import eu.depau.etchdroid.utils.isUf2Bootloader
import eu.depau.etchdroid.utils.ktexts.broadcastLocally
import eu.depau.etchdroid.utils.ktexts.isAccessible
import eu.depau.etchdroid.utils.ktexts.registerExportedReceiver
import eu.depau.etchdroid.utils.ktexts.requestUsbPermission
import eu.depau.etchdroid.utils.ktexts.startForegroundServiceCompat
import eu.depau.etchdroid.utils.ktexts.toast
import eu.depau.etchdroid.massstorage.EtchDroidUsbMassStorageDevice.Companion.massStorageDevices
import kotlin.random.Random

private const val TAG = "DrFlashActivity"

/** The whole app on one screen (fork addition). Writing is still done by WorkerService. */
class DrFlashActivity : ActivityBase() {
    private val mViewModel: DrFlashViewModel by viewModels()
    private val mJob: ProgressActivityViewModel by viewModels()
    private lateinit var mSettings: AppSettings

    private val usbManager by lazy { getSystemService(USB_SERVICE) as UsbManager }
    private val notificationManager by lazy {
        getSystemService(NOTIFICATION_SERVICE) as NotificationManager
    }

    private val filePicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { openUri(it) }

    // Fallback for devices without DocumentsUI (some TV boxes/OEM ROMs)
    private val contentPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { openUri(it) }

    private val logSaver =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri != null) writeLog(uri)
        }

    private var notificationsAsked = false
    private val notificationsRequester =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            mJob.setNotificationsPermission(it)
        }

    private val jobReceiver = broadcastReceiver { intent -> onJobIntent(intent) }

    private val usbReceiver = broadcastReceiver { intent ->
        if (intent.action == Intents.USB_PERMISSION) onPermissionResult() else refreshDevices()
    }

    private fun onJobIntent(intent: Intent) {
        mViewModel.jobStarted = true
        mViewModel.overlay = Overlay.NONE
        mViewModel.splash = false
        mJob.updateFromIntent(intent)
        val state = mJob.state.value
        state.sourceUri?.let { mViewModel.openImage(this, it) }
        mViewModel.logJob(state)
    }

    private fun handleIntent(intent: Intent) {
        when (intent.action) {
            Intent.ACTION_VIEW -> if (!mViewModel.jobStarted) openUri(intent.data)
            // Opened from a notification after the screen was gone; a live job is newer
            Intents.JOB_PROGRESS, Intents.ERROR, Intents.FINISHED ->
                if (!mViewModel.jobStarted && intent.hasExtra("status")) onJobIntent(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        mSettings = AppSettings(this)
        mJob.refreshSettings(mSettings)

        // Job updates aren't replayed, so listen for the whole life of the activity
        LocalBroadcastManager.getInstance(this)
            .registerReceiver(jobReceiver, IntentFilter().apply {
                addAction(Intents.JOB_PROGRESS)
                addAction(Intents.ERROR)
                addAction(Intents.FINISHED)
            })

        if (savedInstanceState == null) {
            // Only when opened from the launcher, not for a file or a notification
            mViewModel.splash = intent.action == Intent.ACTION_MAIN && !isJobRunning()
            handleIntent(intent)
        }

        setContent {
            DrFlashScreen(
                viewModel = mViewModel,
                jobViewModel = mJob,
                actions = DrFlashActions(
                    pickImage = ::pickImage,
                    requestPermission = ::requestPermission,
                    startWrite = ::startWrite,
                    skipVerification = ::skipVerification,
                    writeAnother = ::writeAnother,
                    saveLog = ::saveLog,
                    enableNotifications = ::enableNotifications,
                    dismissNotifications = {
                        mSettings.showNotificationsBanner = false
                        mJob.refreshSettings(mSettings)
                    },
                    openUrl = ::openUrl,
                ),
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        registerExportedReceiver(usbReceiver, IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(Intents.USB_PERMISSION)
        })
        refreshDevices()
    }

    override fun onStop() {
        unregisterReceiver(usbReceiver)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        mJob.setForeground(true)
        mJob.setNotificationsPermission(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.N || notificationManager.areNotificationsEnabled()
        )
    }

    override fun onPause() {
        super.onPause()
        mJob.setForeground(false)
    }

    override fun onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(jobReceiver)
        super.onDestroy()
    }

    private fun refreshDevices() {
        mViewModel.setUsbDevices(usbManager.deviceList.values.flatMap { it.massStorageDevices })
        val selected = mViewModel.selected ?: return
        if (!mViewModel.jobStarted && usbManager.hasPermission(selected.usbDevice)) {
            mViewModel.permission = true
            probeDriveSize()
        }
    }

    /**
     * The service is in the foreground exactly while it writes or verifies. This screen may have
     * been recreated during a job, before hearing from it: don't touch the drive then.
     */
    @Suppress("DEPRECATION") // still reports the app's own services
    private fun isJobRunning(): Boolean =
        (getSystemService(ACTIVITY_SERVICE) as ActivityManager)
            .getRunningServices(Int.MAX_VALUE)
            .any { it.service.className == WorkerService::class.java.name && it.foreground }

    private fun probeDriveSize() {
        if (!isJobRunning()) mViewModel.probeDriveSize(this)
    }

    private fun onPermissionResult() {
        // During a job this broadcast belongs to the reconnect logic
        if (mViewModel.jobStarted) return
        val selected = mViewModel.selected ?: return
        mViewModel.permission = usbManager.hasPermission(selected.usbDevice)
        if (mViewModel.permission) {
            probeDriveSize()
            if (mViewModel.overlay == Overlay.PERMISSION) {
                // Firmware for a board that asks for it needs no second confirmation
                mViewModel.overlay =
                    if (mViewModel.image?.uf2 == true && selected.isUf2Bootloader) Overlay.NONE
                    else Overlay.CONFIRM
            }
        } else {
            toast("USB permission denied")
        }
    }

    private fun requestPermission() {
        val selected = mViewModel.selected ?: return
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_IMMUTABLE else 0
        requestUsbPermission(
            selected.usbDevice,
            PendingIntent.getBroadcast(this, 0, Intent(Intents.USB_PERMISSION), flags)
        )
    }

    private fun pickImage() {
        try {
            filePicker.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            try {
                contentPicker.launch("*/*")
            } catch (_: ActivityNotFoundException) {
                toast(getString(R.string.no_file_picker))
            }
        }
    }

    private fun openUri(uri: Uri?) {
        if (uri == null) return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Log.w(TAG, "Failed to persist URI permission", e)
        }
        if (!uri.isAccessible(this)) {
            toast(getString(R.string.could_not_open_the_source_file))
            return
        }
        mViewModel.openImage(this, uri)
    }

    private fun startWrite() {
        val image = mViewModel.image ?: return
        // A retry reuses the drive and job ID of the job that just failed
        val previous = mJob.state.value.takeIf { mViewModel.jobStarted }
        val device = previous?.destDevice ?: mViewModel.selected ?: return
        val jobId = previous?.jobId ?: Random.nextInt(0, Int.MAX_VALUE)

        mViewModel.clearLog()
        mViewModel.verifySkipped = false
        mViewModel.jobStarted = true
        mViewModel.overlay = Overlay.NONE
        mJob.setState(
            mJob.state.value.copy(
                jobState = JobState.IN_PROGRESS,
                percent = -1,
                speed = 0f,
                processedBytes = 0,
                totalBytes = 0,
                jobId = jobId,
                isVerifying = false,
                sourceUri = image.uri,
                destDevice = device,
                exception = null,
                lastNotificationTime = System.currentTimeMillis(),
            )
        )
        startForegroundServiceCompat(
            getStartJobIntent(image.uri, device, jobId, 0, false, this, WorkerService::class.java)
        )
    }

    private fun skipVerification() {
        mViewModel.verifySkipped = true
        mViewModel.addLog("[WARN] verification skipped", Level.WARN)
        Intent(Intents.SKIP_VERIFY).broadcastLocally(this)
    }

    private fun writeAnother() {
        val old = mJob.state.value
        mJob.setState(
            ProgressActivityState.Empty.copy(
                notificationsPermission = old.notificationsPermission,
                showNotificationsBanner = old.showNotificationsBanner,
            )
        )
        mViewModel.jobStarted = false
        mViewModel.clearImage()
        mViewModel.clearLog()
        // Start over with the drive: it may have been replugged, or be a board that restarted
        mViewModel.select(null)
        refreshDevices()
    }

    private fun saveLog() {
        try {
            logSaver.launch("drflash-log.txt")
        } catch (_: ActivityNotFoundException) {
            toast("No app can save files on this device")
        }
    }

    private fun writeLog(uri: Uri) {
        val text = buildString {
            appendLine("drFlash log")
            mViewModel.image?.let { appendLine("image: ${it.name}") }
            mViewModel.sha256?.let { appendLine("sha256: $it") }
            mViewModel.log.forEach { appendLine("[%8.3f] %s".format(it.seconds, it.text)) }
        }
        try {
            contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
            toast("Log saved")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save log", e)
            toast("Could not save the log")
        }
    }

    private fun enableNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notificationsAsked) {
            notificationsAsked = true
            notificationsRequester.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        startActivity(Intent().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            } else {
                action = "android.settings.APP_NOTIFICATION_SETTINGS"
                putExtra("app_package", packageName)
                putExtra("app_uid", applicationInfo.uid)
            }
        })
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            toast(url)
        }
    }
}
