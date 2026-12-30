package eu.depau.etchdroid.extra

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import eu.depau.etchdroid.massstorage.UsbMassStorageDeviceDescriptor
import eu.depau.etchdroid.massstorage.setUpLibUSB
import eu.depau.etchdroid.ui.JobState
import eu.depau.etchdroid.ui.ProgressActivityState
import eu.depau.etchdroid.utils.exception.VerificationFailedException
import eu.depau.etchdroid.utils.isUf2
import eu.depau.etchdroid.utils.ktexts.getFileName
import eu.depau.etchdroid.utils.ktexts.getFileSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private const val TAG = "DrFlash"

data class ImageInfo(
    val uri: Uri,
    val name: String,
    val size: Long?,
    val description: String?,
    val uf2: Boolean,
)

/** What covers the main screen while no job exists. */
enum class Overlay { NONE, SELECT, PERMISSION, CONFIRM, MAN, FETCH }

enum class Level { INFO, OK, WARN, ERROR }

class LogLine(val seconds: Float, val text: String, val level: Level)

/** Selection state of the single screen. The job itself lives in ProgressActivityViewModel. */
class DrFlashViewModel : ViewModel() {
    var image by mutableStateOf<ImageInfo?>(null)
        internal set
    var sha256 by mutableStateOf<String?>(null)
        internal set
    var sha256Percent by mutableStateOf(0)
        internal set
    var devices by mutableStateOf(listOf<UsbMassStorageDeviceDescriptor>())
        internal set
    var selected by mutableStateOf<UsbMassStorageDeviceDescriptor?>(null)
        internal set
    var permission by mutableStateOf(false)
    var driveSize by mutableStateOf<Long?>(null)
        internal set
    var probing by mutableStateOf(false)
        internal set
    var overlay by mutableStateOf(Overlay.NONE)
    var splash by mutableStateOf(false)
    var windowsBypass by mutableStateOf(false)

    /** Whether a write job exists, running or ended. */
    var jobStarted by mutableStateOf(false)
    var verifySkipped by mutableStateOf(false)

    val log = mutableStateListOf<LogLine>()
    private var logStart = System.currentTimeMillis()
    private var imageJob: Job? = null
    private var imageUri: Uri? = null
    private var probeJob: Job? = null

    fun addLog(text: String, level: Level = Level.INFO) {
        log.add(LogLine((System.currentTimeMillis() - logStart) / 1000f, text, level))
        if (log.size > 500) log.removeAt(0)
    }

    fun clearLog() {
        log.clear()
        logStart = System.currentTimeMillis()
        loggedPhase = null
    }

    private var loggedPhase: String? = null

    /** The drive's name as the screen shows it: /dev/sda for the first one. */
    fun node(device: UsbMassStorageDeviceDescriptor?): String =
        "/dev/sd" + ('a' + devices.indexOf(device).coerceAtLeast(0))

    /** Logs the job's state changes. */
    fun logJob(state: ProgressActivityState) {
        val size = shortSize(state.totalBytes)
        val phase = when (state.jobState) {
            JobState.SUCCESS -> "done"
            JobState.RECOVERABLE_ERROR -> "lost"
            JobState.FATAL_ERROR -> "failed"
            JobState.IN_PROGRESS -> if (state.isVerifying) "verify" else "write"
        }
        // Wait for the first update that knows the size
        if (phase == loggedPhase || (phase == "write" && state.totalBytes <= 0)) return
        val previous = loggedPhase
        loggedPhase = phase
        when (phase) {
            "write" -> {
                if (previous == null) addLog("usb: ${node(state.destDevice)} opened")
                addLog("write: $size")
            }

            "verify" -> {
                addLog("write: done", Level.OK)
                addLog("verify: reading back")
            }

            "done" -> {
                if (!verifySkipped && image?.uf2 != true) addLog("verify: $size match", Level.OK)
                addLog(if (image?.uf2 == true) "board restarted" else "safe to unplug", Level.OK)
            }

            "lost" -> {
                addLog("ERR: USB transfer failed", Level.ERROR)
                addLog("waiting for drive...", Level.WARN)
            }

            "failed" -> {
                addLog(
                    if (state.exception is VerificationFailedException) "ERR: data differs"
                    else "ERR: ${state.exception?.message}",
                    Level.ERROR
                )
                addLog("exit status 1", Level.ERROR)
            }
        }
    }

    fun openImage(context: Context, uri: Uri) {
        // Also covers an image that is still loading: job updates ask for it repeatedly
        if (imageUri == uri) return
        imageUri = uri
        val app = context.applicationContext
        imageJob?.cancel()
        image = null
        sha256 = null
        sha256Percent = 0
        windowsBypass = false
        overlay = Overlay.NONE
        imageJob = viewModelScope.launch {
            val info = withContext(Dispatchers.IO) { readInfo(app, uri) }
            image = info
            sha256 = withContext(Dispatchers.IO) {
                try {
                    val digest = MessageDigest.getInstance("SHA-256")
                    app.contentResolver.openInputStream(uri)!!.use { stream ->
                        val buffer = ByteArray(1 shl 16)
                        var done = 0L
                        while (true) {
                            ensureActive()
                            val n = stream.read(buffer)
                            if (n < 0) break
                            digest.update(buffer, 0, n)
                            done += n
                            val total = info.size ?: 0L
                            val percent = if (total > 0) (done * 100 / total).toInt() else 0
                            if (percent != sha256Percent) sha256Percent = percent
                        }
                    }
                    digest.digest().joinToString("") { "%02x".format(it) }
                } catch (e: java.io.IOException) {
                    Log.w(TAG, "Failed to hash image", e)
                    "unavailable"
                } catch (e: SecurityException) {
                    Log.w(TAG, "Failed to hash image", e)
                    "unavailable"
                }
            }
        }
    }

    private suspend fun readInfo(context: Context, uri: Uri): ImageInfo {
        val name = runCatching { uri.getFileName(context) }.getOrNull() ?: "unknown"
        val size = runCatching { uri.getFileSize(context) }.getOrNull()
        val header = runCatching {
            context.contentResolver.openInputStream(uri)!!.use { stream ->
                val bytes = ByteArray(ISO_HEADER_SIZE)
                var read = 0
                while (read < bytes.size) {
                    val n = stream.read(bytes, read, bytes.size - read)
                    if (n < 0) break
                    read += n
                }
                bytes.copyOf(read)
            }
        }.getOrDefault(ByteArray(0))
        return ImageInfo(uri, name, size, describeImage(name, header), uri.isUf2(context))
    }

    fun clearImage() {
        imageJob?.cancel()
        imageUri = null
        image = null
        sha256 = null
        windowsBypass = false
        overlay = Overlay.NONE
    }

    fun setUsbDevices(found: List<UsbMassStorageDeviceDescriptor>) {
        devices = found
        if (jobStarted) return
        val current = selected
        if (current != null && found.none { it == current }) {
            select(null)
        }
        if (selected == null) found.singleOrNull()?.let { select(it) }
    }

    fun select(device: UsbMassStorageDeviceDescriptor?) {
        if (device != selected) {
            probeJob?.cancel()
            probing = false
            permission = false
            driveSize = null
        }
        selected = device
        overlay = Overlay.NONE
    }

    /**
     * Reads the drive's capacity, which needs USB permission. Writing is held back until this
     * ends, so that two connections never claim the drive at once.
     */
    fun probeDriveSize(context: Context) {
        val device = selected ?: return
        if (probing || driveSize != null || jobStarted) return
        val app = context.applicationContext
        probing = true
        probeJob = viewModelScope.launch {
            val size = withContext(Dispatchers.IO) {
                try {
                    setUpLibUSB()
                    val drive = device.buildDevice(app)
                    try {
                        drive.init()
                        val block = drive.blockDevices[0] ?: drive.blockDevices.values.singleOrNull()
                        block?.let { it.blocks * it.blockSize.toLong() }
                    } finally {
                        drive.close()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to read drive size", e)
                    null
                }
            }
            if (selected == device) {
                driveSize = size?.takeIf { it > 0 }
                probing = false
            }
        }
    }
}
