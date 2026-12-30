package eu.depau.etchdroid

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import eu.depau.etchdroid.extra.DrFlashActivity
import eu.depau.etchdroid.extra.DrFlashViewModel
import eu.depau.etchdroid.extra.ImageInfo
import eu.depau.etchdroid.extra.Level
import eu.depau.etchdroid.extra.LogLine
import eu.depau.etchdroid.extra.Overlay
import eu.depau.etchdroid.massstorage.PreviewUsbDevice
import eu.depau.etchdroid.massstorage.UsbMassStorageDeviceDescriptor
import eu.depau.etchdroid.ui.JobState
import eu.depau.etchdroid.ui.ProgressActivityViewModel
import eu.depau.etchdroid.utils.exception.MissingPermissionException
import eu.depau.etchdroid.utils.exception.VerificationFailedException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tech.apter.junit.jupiter.robolectric.RobolectricExtension
import java.io.File
import java.time.Duration

/** Pictures of every screen state, to compare with the mockup. Saved in app/build/screenshots. */
@ExtendWith(RobolectricExtension::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = EtchDroidApplication::class, sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class DrFlashShotsTest {
    private val drive = UsbMassStorageDeviceDescriptor(
        previewUsbDevice = PreviewUsbDevice("SanDisk Ultra", "0781:5567")
    )
    private val ubuntu = ImageInfo(
        Uri.parse("content://test/ubuntu"), "ubuntu-26.04.iso", 846_000_000,
        "Ubuntu 26.04 LTS (amd64)", false
    )
    private val hash = "9f2c4a7e1b8d3056c4e9a12f7d6b8c3a5e0f94d2b17c6a8e3f5d20b9c4a1e7f8"

    private fun shot(name: String, setUp: (DrFlashViewModel, ProgressActivityViewModel) -> Unit): Bitmap {
        setUpMockTelemetry()
        val controller = Robolectric.buildActivity(DrFlashActivity::class.java).setup()
        val activity = controller.get()
        val vm = ViewModelProvider(activity)[DrFlashViewModel::class.java]
        val job = ViewModelProvider(activity)[ProgressActivityViewModel::class.java]
        setUp(vm, job)
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100)) }
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").apply { mkdirs() }
            .resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        controller.pause().stop().destroy()
        return bitmap
    }

    private fun DrFlashViewModel.picked(image: ImageInfo = ubuntu) {
        this.image = image
        sha256 = hash
        devices = listOf(drive)
        selected = drive
        permission = true
        driveSize = 32_000_000_000
    }

    private fun DrFlashViewModel.logs(vararg lines: Triple<Float, String, Level>) {
        jobStarted = true
        lines.forEach { log.add(LogLine(it.first, it.second, it.third)) }
    }

    private fun ProgressActivityViewModel.at(
        state: JobState = JobState.IN_PROGRESS,
        processed: Long = 296_000_000,
        verifying: Boolean = false,
        exception: eu.depau.etchdroid.utils.exception.base.EtchDroidException? = null,
        notified: Boolean = true,
    ) = setState(
        this.state.value.copy(
            jobState = state, percent = (processed * 100 / 846_000_000).toInt(), speed = 18_400_000f,
            processedBytes = processed, totalBytes = 846_000_000, jobId = 1,
            isVerifying = verifying, sourceUri = ubuntu.uri, destDevice = drive,
            exception = exception, notificationsPermission = notified, isForeground = false,
        )
    )

    private val start = arrayOf(
        Triple(0f, "usb: /dev/sda opened", Level.INFO), Triple(0.214f, "write: 846M", Level.INFO)
    )

    @Test
    fun screens() {
        shot("Satu") { vm, _ -> vm.devices = listOf(drive) }
        shot("SatuSiap") { vm, _ -> vm.picked() }
        shot("SatuTulis") { vm, job -> vm.picked(); vm.logs(*start); job.at() }
        shot("SatuSelesai") { vm, job ->
            vm.picked()
            vm.logs(
                *start,
                Triple(46.01f, "write: done", Level.OK),
                Triple(46.02f, "verify: reading back", Level.INFO),
                Triple(72.801f, "verify: 846M match", Level.OK),
                Triple(72.83f, "safe to unplug", Level.OK),
            )
            job.at(JobState.SUCCESS, 846_000_000, true)
        }
        shot("SatuCabut") { vm, job ->
            vm.picked()
            vm.logs(
                Triple(0.214f, "write: 846M", Level.INFO),
                Triple(16.44f, "ERR: USB transfer failed", Level.ERROR),
                Triple(16.46f, "waiting for drive...", Level.WARN),
            )
            job.at(JobState.RECOVERABLE_ERROR, exception = MissingPermissionException())
        }
        shot("SatuGagal") { vm, job ->
            vm.picked()
            vm.logs(
                Triple(46.01f, "write: done", Level.OK),
                Triple(46.02f, "verify: reading back", Level.INFO),
                Triple(57.951f, "ERR: data differs", Level.ERROR),
                Triple(57.96f, "exit status 1", Level.ERROR),
            )
            job.at(JobState.FATAL_ERROR, 329_000_000, true, VerificationFailedException())
        }
        shot("SatuIzin") { vm, _ -> vm.picked(); vm.permission = false; vm.driveSize = 32_000_000_000; vm.overlay = Overlay.PERMISSION }
        shot("SatuWindows") { vm, _ ->
            vm.picked(ubuntu.copy(name = "Win11_25H2.iso", size = 5_800_000_000, description = null))
        }
        shot("SatuUf2") { vm, _ ->
            val board = UsbMassStorageDeviceDescriptor(
                previewUsbDevice = PreviewUsbDevice("RP2 Boot", "2e8a:0003")
            )
            vm.picked(ubuntu.copy(name = "micropython.uf2", size = 640_000, uf2 = true))
            vm.devices = listOf(board)
            vm.selected = board
        }
        shot("SatuNotif") { vm, job ->
            vm.picked()
            vm.logs(Triple(0.214f, "write: 846M", Level.INFO))
            job.at(notified = false)
        }
        shot("SatuGz") { vm, _ ->
            vm.picked(
                ubuntu.copy(
                    name = "openwrt-24.10.0-x86-64.img.gz", size = 12_000_000,
                    description = "OpenWrt 24.10.0 (x86-64)"
                )
            )
        }
        shot("SatuTentang") { vm, _ -> vm.devices = listOf(drive); vm.overlay = Overlay.FETCH }

        // About 40% of the way: the clock only moves half a second in shot()
        shot("SatuSplash") { vm, _ -> vm.splash = true }

        // Last, because it changes the window size: too short for the whole page, the
        // button must still be at the bottom
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-xhdpi")
        val short = shot("SatuSiapPendek") { vm, _ -> vm.picked() }
        // Inside the left edge of [ write ]: 26dp from the left, 56dp from the bottom
        assertEquals(0xFF5CFF8F.toInt(), short.getPixel(52, short.height - 112))
    }
}
