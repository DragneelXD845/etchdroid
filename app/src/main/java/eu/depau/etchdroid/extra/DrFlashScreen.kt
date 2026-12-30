package eu.depau.etchdroid.extra

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.depau.etchdroid.BuildConfig
import eu.depau.etchdroid.R
import eu.depau.etchdroid.ui.AutoJobRestarter
import eu.depau.etchdroid.ui.JobState
import eu.depau.etchdroid.ui.ProgressActivityState
import eu.depau.etchdroid.ui.ProgressActivityViewModel
import eu.depau.etchdroid.ui.composables.KeepScreenOn
import eu.depau.etchdroid.ui.theme.TermAmber
import eu.depau.etchdroid.ui.theme.TermBackground
import eu.depau.etchdroid.ui.theme.TermGreen
import eu.depau.etchdroid.ui.theme.TermLine
import eu.depau.etchdroid.ui.theme.TermMuted
import eu.depau.etchdroid.ui.theme.TermRed
import eu.depau.etchdroid.ui.theme.TermText
import eu.depau.etchdroid.utils.exception.VerificationFailedException
import eu.depau.etchdroid.utils.isUf2Bootloader
import kotlinx.coroutines.delay
import java.util.Locale

// Layout and texts follow the approved mockup (screens A to L).

private const val SERVICE_SILENCE_TIMEOUT = 11 * 1000L
private const val VISIBLE_LOG_LINES = 12
private const val BLINK_MS = 500L

private val Corner = RoundedCornerShape(4.dp)
private val Ink = Color(0xFF07100A)
private val Mono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

class DrFlashActions(
    val pickImage: () -> Unit,
    val requestPermission: () -> Unit,
    val startWrite: () -> Unit,
    val skipVerification: () -> Unit,
    val writeAnother: () -> Unit,
    val saveLog: () -> Unit,
    val enableNotifications: () -> Unit,
    val dismissNotifications: () -> Unit,
    val openUrl: (String) -> Unit,
)

private enum class Mode { IDLE, READY, SELECT, CONFIRM, PERM, WARN, WRITE, VERIFY, DONE, LOST, FAILED, MAN, FETCH }

private class Out(val text: String, val color: Color = TermText)

private class Action(
    val label: String,
    val color: Color = TermMuted,
    val solid: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

private fun modeOf(vm: DrFlashViewModel, job: ProgressActivityState): Mode {
    if (vm.jobStarted) return when (job.jobState) {
        JobState.IN_PROGRESS -> if (job.isVerifying) Mode.VERIFY else Mode.WRITE
        JobState.SUCCESS -> Mode.DONE
        JobState.RECOVERABLE_ERROR -> Mode.LOST
        JobState.FATAL_ERROR -> Mode.FAILED
    }
    val image = vm.image
    return when {
        vm.overlay == Overlay.MAN -> Mode.MAN
        vm.overlay == Overlay.FETCH -> Mode.FETCH
        vm.overlay == Overlay.SELECT -> Mode.SELECT
        image != null && compressedExtension(image.name) != null -> Mode.WARN
        image != null && isWindowsName(image.name) && !vm.windowsBypass -> Mode.WARN
        image == null || vm.selected == null -> Mode.IDLE
        vm.overlay == Overlay.CONFIRM && vm.permission -> Mode.CONFIRM
        vm.overlay == Overlay.PERMISSION -> Mode.PERM
        else -> Mode.READY
    }
}

/** UF2 firmware aimed at a board that takes it. */
private fun isFlash(vm: DrFlashViewModel) =
    vm.image?.uf2 == true && vm.selected?.isUf2Bootloader == true

@Composable
private fun TerminalTheme(content: @Composable () -> Unit) {
    val mono = TextStyle(fontFamily = Mono, fontSize = 13.sp, lineHeight = 20.sp)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = TermGreen, background = TermBackground, surface = TermBackground,
            onBackground = TermText, onSurface = TermText,
        ),
        typography = Typography(bodyLarge = mono, bodyMedium = mono),
    ) {
        CompositionLocalProvider(LocalContentColor provides TermText, content = content)
    }
}

@Composable
fun DrFlashScreen(
    viewModel: DrFlashViewModel,
    jobViewModel: ProgressActivityViewModel,
    actions: DrFlashActions,
) {
    val job by jobViewModel.state.collectAsState()
    val mode = modeOf(viewModel, job)
    val running = mode == Mode.WRITE || mode == Mode.VERIFY || mode == Mode.LOST

    if (running) {
        KeepScreenOn()
        BackHandler { }
    }
    BackHandler(!viewModel.jobStarted && viewModel.overlay != Overlay.NONE) {
        viewModel.overlay = Overlay.NONE
    }
    // A failed verification offers retry and save log; back is the way out
    BackHandler(mode == Mode.DONE || mode == Mode.FAILED) { actions.writeAnother() }

    if ((mode == Mode.WRITE || mode == Mode.VERIFY) && job.isForeground) {
        LaunchedEffect(job.lastNotificationTime) {
            delay(SERVICE_SILENCE_TIMEOUT)
            if (System.currentTimeMillis() - job.lastNotificationTime >= SERVICE_SILENCE_TIMEOUT) {
                jobViewModel.setTimeoutError()
                viewModel.logJob(jobViewModel.state.value)
            }
        }
    }

    if (mode == Mode.LOST && job.exception != null) {
        AutoJobRestarter(
            job.sourceUri!!, job.jobId, job.isVerifying, job.destDevice!!, job.processedBytes
        )
    }

    TerminalTheme {
        if (viewModel.splash) {
            Splash { viewModel.splash = false }
            return@TerminalTheme
        }
        Column(
            Modifier
                .fillMaxSize()
                .background(TermBackground)
                .safeDrawingPadding()
        ) {
            Header(mode, running, enabled = !viewModel.jobStarted) { viewModel.overlay = it }
            BoxWithConstraints(Modifier.weight(1f)) {
                // Short screens and large fonts can't hold everything: the page scrolls
                // above the buttons, which stay at the bottom as in the mockup
                val short = maxHeight < 660.dp || LocalDensity.current.fontScale > 1.1f
                val page = mode == Mode.MAN || mode == Mode.FETCH
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        Modifier
                            .weight(1f)
                            .then(if (short) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Banner(mode)
                        if (!page) {
                            ImageBox(viewModel, mode, actions.pickImage)
                            TargetBox(viewModel, job, mode)
                            ProgressBlock(viewModel, job, mode)
                        }
                        val lines = output(viewModel, job, mode)
                        if (short) {
                            Output(lines, Modifier)
                        } else {
                            Output(lines, Modifier.weight(1f).verticalScroll(rememberScrollState()))
                        }
                    }
                    Buttons(buttons(viewModel, job, mode, actions))
                }
            }
            StatusBar(if (mode == Mode.READY && isFlash(viewModel)) "READY" else mode.name, viewModel.devices.size)
        }
    }
}

private const val SPLASH_STEPS = 20
private const val SPLASH_STEP_MS = 60L

@Composable
private fun Splash(done: () -> Unit) {
    var step by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (step < SPLASH_STEPS) {
            delay(SPLASH_STEP_MS)
            step++
        }
        done()
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(TermBackground)
            .safeDrawingPadding()
            .padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        SplashLogo()
        Box(Modifier.padding(top = 6.dp)) { DashedLine() }
        Text("$ ./drflash", fontSize = 12.sp, color = TermMuted)
        ProgressBar(step * 100 / SPLASH_STEPS, TermGreen)
    }
}

/** A prompt that follows the page; the buttons are gone while the drive is being written. */
@Composable
private fun Header(mode: Mode, running: Boolean, enabled: Boolean, open: (Overlay) -> Unit) {
    val command = when {
        running -> "dd"
        mode == Mode.MAN -> "man drflash"
        mode == Mode.FETCH -> "drfetch"
        else -> "_"
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 38.dp).padding(horizontal = 18.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = TermGreen, fontWeight = FontWeight.Bold)) {
                    append("user@drflash")
                }
                append(if (running) ":~/write$ " else ":~$ ")
                withStyle(SpanStyle(color = TermText)) { append(command) }
            },
            color = TermMuted,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        if (!running) {
            SmallButton("[man]", enabled, mode == Mode.MAN) { open(Overlay.MAN) }
            SmallButton("[fetch]", enabled, mode == Mode.FETCH) { open(Overlay.FETCH) }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(TermLine))
}

@Composable
private fun SmallButton(text: String, enabled: Boolean, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .widthIn(min = 44.dp)
            .heightIn(min = 32.dp)
            .border(1.dp, if (active) TermGreen else TermLine, Corner)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, fontSize = 11.sp, fontWeight = FontWeight.Bold,
            color = if (active) TermGreen else TermMuted,
        )
    }
}

/** The mark beside the name. The bolt and the two lines under the name follow the job. */
@Composable
private fun Banner(mode: Mode) {
    val writing = mode == Mode.WRITE || mode == Mode.VERIFY
    val bolt = when (mode) {
        Mode.DONE -> TermGreen
        Mode.FAILED -> TermRed
        else -> TermAmber
    }
    var lit by remember { mutableStateOf(true) }
    LaunchedEffect(writing) {
        lit = true
        while (writing) {
            delay(BLINK_MS)
            lit = !lit
        }
    }
    val glow = if ((writing && lit) || mode == Mode.DONE || mode == Mode.FAILED) 1f else 0f
    val (first, second) = when (mode) {
        Mode.WRITE -> "writing…" to "do not unplug"
        Mode.VERIFY -> "verifying…" to "do not unplug"
        Mode.DONE -> "done" to "safe to unplug"
        Mode.LOST -> "drive lost" to "replug to resume"
        Mode.FAILED -> "failed" to "try again or use another drive"
        else -> "write images to USB" to "no root · GPLv3"
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DrFlashMark(92.dp, bolt, glow)
        Column {
            Text(
                buildAnnotatedString {
                    append("dr")
                    withStyle(
                        SpanStyle(color = TermGreen, shadow = Shadow(TermGreen.copy(alpha = 0.6f), Offset.Zero, 24f))
                    ) { append("Flash") }
                },
                fontSize = 30.sp,
                lineHeight = 36.sp,
                fontWeight = FontWeight.Bold,
                softWrap = false,
                modifier = Modifier.clearAndSetSemantics { contentDescription = "drFlash" },
            )
            Text(first, fontSize = 11.sp, lineHeight = 16.sp, color = TermMuted)
            Text(second, fontSize = 11.sp, lineHeight = 16.sp, color = TermMuted)
        }
    }
}

@Composable
private fun SplashLogo() {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        DrFlashMark(190.dp, TermAmber, 1f)
        Text(
            "DRFLASH",
            style = TextStyle(
                fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 40.sp,
                letterSpacing = 8.sp, color = TermGreen,
                shadow = Shadow(TermGreen, Offset.Zero, 24f),
            ),
            softWrap = false,
            // the letter spacing after the last letter would push the word off centre
            modifier = Modifier.padding(start = 8.dp),
        )
        Text("write images to USB · no root · GPLv3", fontSize = 11.sp, color = TermMuted)
    }
}

/** A box with its title sitting on the top border. */
@Composable
private fun TitledBox(
    title: String,
    accent: Color,
    glow: Boolean,
    onClick: (() -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .padding(top = 8.dp)
                .fillMaxWidth()
                .then(if (glow) Modifier.glow(accent) else Modifier)
                .background(TermBackground, Corner)
                .border(1.dp, accent, Corner)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
            content = content,
        )
        // The title sits in [ ] drawn here, so that the box's top line runs into the brackets
        Row(Modifier.offset(x = 10.dp).background(TermBackground)) {
            Bracket(accent, opening = true)
            Text(
                title,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = accent,
                modifier = Modifier.padding(horizontal = 5.dp),
            )
            Bracket(accent, opening = false)
        }
    }
}

/** A soft light around a box with 4 dp corners. */
private fun Modifier.glow(color: Color) = drawBehind {
    for (i in 1..8) {
        val spread = i.dp.toPx()
        drawRoundRect(
            color.copy(alpha = 0.22f * (9 - i) / 8f),
            topLeft = Offset(-spread, -spread),
            size = Size(size.width + 2 * spread, size.height + 2 * spread),
            cornerRadius = CornerRadius(4.dp.toPx() + spread),
            style = Stroke(1.5.dp.toPx()),
        )
    }
}

/** Its middle is level with the box's top line: 2 + 13 / 2 = 8.5 dp. */
@Composable
private fun Bracket(color: Color, opening: Boolean) {
    Box(
        Modifier.padding(top = 2.dp).size(width = 4.dp, height = 13.dp).drawBehind {
            val line = 1.dp.toPx()
            drawRect(color, Offset(if (opening) 0f else size.width - line, 0f), Size(line, size.height))
            drawRect(color, Offset.Zero, Size(size.width, line))
            drawRect(color, Offset(0f, size.height - line), Size(size.width, line))
        }
    )
}

@Composable
private fun Field(key: String, value: String, info: String) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = TermMuted)) { append("$key= ") }
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(value) }
            }
        )
        Text(info, color = TermMuted)
    }
}

@Composable
private fun ImageBox(vm: DrFlashViewModel, mode: Mode, pick: () -> Unit) {
    val image = vm.image
    val next = mode == Mode.IDLE && image == null
    val accent = when {
        next -> TermGreen
        image == null -> TermMuted
        mode == Mode.WARN -> TermAmber
        else -> TermGreen
    }
    TitledBox("1 · image", accent, glow = next, onClick = if (vm.jobStarted) null else pick) {
        if (image == null) {
            Field("if", "[ select image ]", "no file")
            return@TitledBox
        }
        val kind = when {
            image.uf2 -> "UF2 firmware"
            isWindowsName(image.name) -> "Windows installer"
            else -> image.description
        }
        Field(
            "if", image.name,
            listOfNotNull(image.size?.let(::shortSize) ?: "unknown size", kind).joinToString(" · "),
        )
        DashedLine()
        Text(
            buildAnnotatedString {
                append("sha256 ")
                withStyle(SpanStyle(color = TermText)) {
                    append(
                        vm.sha256?.toList()?.joinToString("\u200B")
                            ?: "computing... ${vm.sha256Percent}%"
                    )
                }
            },
            fontSize = 11.sp,
            lineHeight = 17.sp,
            color = TermMuted,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun TargetBox(vm: DrFlashViewModel, job: ProgressActivityState, mode: Mode) {
    val device = if (vm.jobStarted) job.destDevice else vm.selected
    val next = mode == Mode.IDLE && vm.image != null && device == null
    val accent = when {
        next -> TermAmber
        device == null -> TermMuted
        mode == Mode.PERM || mode == Mode.LOST -> TermAmber
        else -> TermRed
    }
    val canChoose = !vm.jobStarted && vm.devices.isNotEmpty()
    TitledBox("2 · target", accent, glow = next, onClick = if (canChoose) ({ vm.overlay = Overlay.SELECT }) else null) {
        if (device == null) {
            val count = vm.devices.size
            Field(
                "of", "[ select drive ]",
                when (count) {
                    0 -> "plug in a USB drive"
                    1 -> "1 drive detected"
                    else -> "$count drives detected"
                }
            )
            return@TitledBox
        }
        val board = device.isUf2Bootloader
        Field(
            "of",
            if (board) "RPI-RP2" else vm.node(device),
            when {
                mode == Mode.LOST -> "disconnected"
                board -> (if (device.vidpid == "2e8a:000f") "RP2350" else "RP2040") + " · " + device.vidpid
                else -> listOfNotNull(
                    if (vm.probing) "reading size..." else vm.driveSize?.let(::shortSize),
                    device.name,
                ).joinToString(" ") + " · " + device.vidpid
            },
        )
    }
}

@Composable
private fun ProgressBlock(vm: DrFlashViewModel, job: ProgressActivityState, mode: Mode) {
    val blank = "  "
    val (write, verify, done) = when (mode) {
        Mode.WRITE -> Triple("..", blank, blank)
        Mode.VERIFY -> Triple("OK", "..", blank)
        Mode.DONE -> Triple("OK", if (vm.verifySkipped || vm.image?.uf2 == true) "--" else "OK", "OK")
        Mode.LOST -> if (job.isVerifying) Triple("OK", "!!", blank) else Triple("!!", blank, blank)
        Mode.FAILED -> if (job.isVerifying) Triple("OK", "XX", blank) else Triple("XX", blank, blank)
        else -> Triple(blank, blank, blank)
    }
    val color = when (mode) {
        Mode.LOST -> TermAmber
        Mode.FAILED -> TermRed
        else -> TermGreen
    }
    val percent = when {
        !vm.jobStarted -> 0
        mode == Mode.DONE -> 100
        job.totalBytes > 0 -> (job.processedBytes * 100 / job.totalBytes).toInt().coerceIn(0, 100)
        else -> 0
    }
    val total = vm.image?.size?.let(::shortSize) ?: "--"
    val position = "${shortSize(job.processedBytes).takeIf { job.processedBytes > 0 } ?: "0M"} / " +
        shortSize(job.totalBytes)
    val info = when (mode) {
        Mode.DONE -> shortSize(job.totalBytes) +
            if (vm.verifySkipped || vm.image?.uf2 == true) " written" else " written and verified"

        Mode.LOST -> "$position · paused"
        Mode.FAILED -> "$position · stopped"
        Mode.WRITE, Mode.VERIFY -> if (job.totalBytes <= 0) "getting ready..." else {
            val left = if (job.speed > 0f)
                ((job.totalBytes - job.processedBytes) / job.speed).toLong().coerceAtLeast(0)
            else null
            position + " · " + String.format(Locale.US, "%.1f MB/s", job.speed / 1e6f) +
                (left?.let { " · ~%02d:%02d".format(it / 60, it % 60) } ?: "")
        }

        Mode.PERM -> "${zero(total)} / $total · need permission"
        Mode.WARN -> "-- / -- · not ready"
        else -> if (vm.image != null && vm.selected != null) "${zero(total)} / $total · waiting to start"
        else "-- / -- · no job"
    }

    Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
        Text(
            buildAnnotatedString {
                fun stage(mark: String, name: String) {
                    append("[")
                    withStyle(
                        SpanStyle(
                            color = when (mark) {
                                "OK" -> TermGreen
                                "XX" -> TermRed
                                else -> TermAmber
                            }
                        )
                    ) { append(mark) }
                    append("] $name")
                }
                stage(write, "write  ")
                stage(verify, "verify  ")
                stage(done, "done")
            },
            fontSize = 12.sp,
            color = TermMuted,
            softWrap = false,
        )
        ProgressBar(percent, color)
        Text(info, fontSize = 11.sp, color = TermMuted)
    }
}

@Composable
private fun ProgressBar(percent: Int, color: Color) {
    val style = TextStyle(fontFamily = Mono, fontSize = 16.sp, lineHeight = 24.sp)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val charWidth = remember(density) { measurer.measure("#".repeat(20), style).size.width / 20f }
        // 7 characters go to the brackets and " 100%"
        val cells = ((constraints.maxWidth / charWidth).toInt() - 7).coerceIn(10, 29)
        val filled = Math.round(percent * cells / 100f)
        Text(
            buildAnnotatedString {
                append("[")
                withStyle(SpanStyle(color = color)) { append("#".repeat(filled)) }
                append(".".repeat(cells - filled))
                append("] ")
                withStyle(SpanStyle(color = color)) { append("$percent%") }
            },
            style = style,
            color = TermMuted,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun DashedLine() {
    Box(
        Modifier.fillMaxWidth().height(1.dp).drawBehind {
            drawLine(
                TermLine, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = size.height,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
            )
        }
    )
}

/** The text below the boxes: what is going on, or a page. */
@Composable
private fun output(vm: DrFlashViewModel, job: ProgressActivityState, mode: Mode): List<Out> {
    val context = LocalContext.current
    val name = vm.image?.name.orEmpty()
    val node = vm.node(vm.selected)
    val dd = Out("$ dd if=$name of=$node", TermMuted)
    val log = vm.log.takeLast(VISIBLE_LOG_LINES).map {
        Out(
            String.format(Locale.US, "[%7.3f] %s", it.seconds, it.text),
            when (it.level) {
                Level.INFO -> TermText
                Level.OK -> TermGreen
                Level.WARN -> TermAmber
                Level.ERROR -> TermRed
            },
        )
    }
    return when (mode) {
        Mode.IDLE -> listOf(
            Out("drFlash: write images to USB. no root.", TermMuted),
            Out(
                if (vm.image == null) "[ .... ] pick an image file" else "[ .... ] pick a target drive",
                TermAmber
            ),
        )

        Mode.READY -> if (isFlash(vm)) listOf(
            Out("$ cp $name /media/RPI-RP2", TermMuted),
            Out("[ OK ] board is in BOOTSEL mode", TermGreen),
            Out("[WARN] current firmware will be replaced", TermAmber),
        ) else listOfNotNull(
            dd,
            Out("[ OK ] ready to write", TermGreen),
            if (vm.image?.uf2 == true) Out("[WARN] this drive is not a known UF2 bootloader", TermAmber)
            else null,
            Out("[WARN] all data on $node will be erased", TermRed),
        )

        Mode.SELECT -> listOf(Out("$ lsblk", TermMuted), Out("tap a drive to use as target", TermMuted))
        Mode.CONFIRM -> listOf(
            dd,
            Out("[WARN] all data on $node will be permanently erased", TermRed),
            Out("Continue? [y/N] _", TermAmber),
        )

        Mode.PERM -> listOf(
            dd,
            Out("[ !! ] no access to $node yet", TermAmber),
            Out("Android will ask you to allow this drive."),
        )

        Mode.WARN -> {
            val extension = compressedExtension(name)
            if (extension != null) listOf(
                Out("[WARN] compressed image (.$extension)", TermAmber),
                Out("Unzip it first, then pick the .img file."),
                Out("Writing the .$extension as it is will not boot.", TermMuted),
            ) else listOf(
                Out("[WARN] this looks like a Windows ISO", TermAmber),
                Out("It will NOT boot if written this way."),
                Out("Use Rufus or Ventoy on a PC instead.", TermMuted),
            )
        }

        Mode.WRITE, Mode.VERIFY -> buildList {
            addAll(log)
            if (mode == Mode.WRITE) add(
                Out(
                    "[  ....  ] " + if (job.percent < 0) "getting ready" else "writing, ${job.percent}%",
                    TermMuted
                )
            )
            if (askForNotifications(job)) {
                add(Out(" "))
                add(Out("[ ?? ] notify you when it is done?", TermAmber))
            }
        }

        Mode.DONE -> log
        Mode.LOST -> log + Out(" ") + Out("Replug the same drive to resume.")
        Mode.FAILED -> log + Out(" ") + Out(
            if (job.exception is VerificationFailedException) "Drive may be faulty. Retry or use another."
            else job.exception?.getUiMessage(context).orEmpty()
        )

        Mode.MAN -> listOf(
            Out("# devices", TermMuted),
            Out("[ OK ] USB flash drives", TermGreen),
            Out("[ OK ] memory cards via USB adapter", TermGreen),
            Out("[ OK ] RP2040/RP2350 (BOOTSEL)", TermGreen),
            Out("[ ?? ] USB HDD / SSD, docks, hubs", TermAmber),
            Out("[ NO ] internal SD slot, optical", TermRed),
            Out("# images", TermMuted),
            Out("[ OK ] Linux/BSD ISOs, Pi images, UF2", TermGreen),
            Out("[ NO ] Windows ISOs, Apple DMG", TermRed),
        )

        Mode.FETCH -> listOf(
            Out("user@drflash", TermGreen),
            Out("------------", TermMuted),
            Out("App:     drFlash v${BuildConfig.VERSION_NAME}"),
            Out("Package: ${BuildConfig.APPLICATION_ID}"),
            Out("Host:    ${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"),
            Out("OS:      Android ${Build.VERSION.RELEASE}"),
            Out(" "),
            Out("# credits", TermMuted),
            Out("Fork of EtchDroid."),
            Out("(C) Davide Depau and contributors"),
            Out("Modified by DragneelXD845, 2026"),
            Out(" "),
            Out("# license", TermMuted),
            Out("GNU GPL v3. Free software: you may"),
            Out("share and change it under its terms."),
            Out("ABSOLUTELY NO WARRANTY.", TermAmber),
        )
    }
}

/** Zero in the same unit as [total]: 0K for a small firmware file. */
private fun zero(total: String) = if (total.endsWith("K")) "0K" else "0M"

private fun askForNotifications(job: ProgressActivityState) =
    job.showNotificationsBanner && !job.notificationsPermission

@Composable
private fun Output(lines: List<Out>, modifier: Modifier) {
    Column(Modifier.fillMaxWidth()) {
        DashedLine()
    }
    Column(modifier.fillMaxWidth()) {
        lines.forEach { Text(AnnotatedString(it.text), color = it.color, fontSize = 12.sp, lineHeight = 19.sp) }
    }
}

private fun buttons(
    vm: DrFlashViewModel,
    job: ProgressActivityState,
    mode: Mode,
    actions: DrFlashActions,
): List<Action> {
    val close = { vm.overlay = Overlay.NONE }
    val askPermissionOr: (() -> Unit) -> () -> Unit = { then ->
        { if (vm.permission) then() else vm.overlay = Overlay.PERMISSION }
    }
    val notify = if (askForNotifications(job)) listOf(
        Action("[ sure ]", TermGreen, solid = true, onClick = actions.enableNotifications),
        Action("no thanks", onClick = actions.dismissNotifications),
    ) else emptyList()
    return when (mode) {
        Mode.IDLE -> emptyList()
        Mode.READY -> listOf(
            if (isFlash(vm)) Action(
                "[ flash firmware ]", TermGreen, solid = true, enabled = !vm.probing,
                onClick = askPermissionOr(actions.startWrite),
            ) else Action(
                "[ write ]", TermGreen, solid = true,
                onClick = askPermissionOr { vm.overlay = Overlay.CONFIRM },
            )
        )

        Mode.SELECT -> vm.devices.map { device ->
            Action(vm.node(device).removePrefix("/dev/") + "  " + device.name, TermGreen) {
                vm.select(device)
            }
        } + Action("cancel", onClick = close)

        Mode.CONFIRM -> listOf(
            Action("y  write", TermRed, solid = true, enabled = !vm.probing, onClick = actions.startWrite),
            Action("N  cancel", onClick = close),
        )

        Mode.PERM -> listOf(
            Action("[ grant access ]", TermAmber, solid = true, onClick = actions.requestPermission)
        )

        Mode.WARN -> listOfNotNull(
            Action("[ pick another image ]", TermGreen, solid = true, onClick = actions.pickImage),
            if (vm.image?.let { compressedExtension(it.name) } == null)
                Action("write anyway", TermRed) { vm.windowsBypass = true }
            else null,
        )

        Mode.WRITE -> notify
        Mode.VERIFY -> notify +
            Action("skip verification", TermAmber, onClick = actions.skipVerification)

        Mode.DONE -> listOf(
            Action("[ write another ]", TermGreen, solid = true, onClick = actions.writeAnother),
            Action("save log", onClick = actions.saveLog),
        )

        Mode.LOST -> emptyList()
        Mode.FAILED -> listOf(
            if (job.exception is VerificationFailedException)
                Action("[ retry ]", TermGreen, solid = true, onClick = actions.startWrite)
            else Action("start over", TermGreen, solid = true, onClick = actions.writeAnother),
            Action("save log", onClick = actions.saveLog),
        )

        Mode.MAN -> listOf(Action("close", onClick = close))
        Mode.FETCH -> listOfNotNull(
            Action("view license") { actions.openUrl("https://www.gnu.org/licenses/gpl-3.0.html") },
            Action("source code") { actions.openUrl("https://github.com/DragneelXD845/drFlash") },
            Action("original project") { actions.openUrl("https://github.com/etchdroid/etchdroid") },
            if (BuildConfig.PLAY_STORE) null
            else Action("support original developer") { actions.openUrl("https://etchdroid.app/donate/") },
            Action("close", onClick = close),
        )
    }
}

/** Two buttons per row; one alone takes the whole row. */
@Composable
private fun Buttons(buttons: List<Action>) {
    if (buttons.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        buttons.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { TermButton(it, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun TermButton(action: Action, modifier: Modifier) {
    val color = if (action.enabled) action.color else TermLine
    Box(
        modifier
            .heightIn(min = 44.dp)
            .background(if (action.solid) color else TermBackground, Corner)
            .border(1.dp, color, Corner)
            .clickable(enabled = action.enabled, onClick = action.onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            action.label,
            color = if (action.solid) Ink else color,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StatusBar(mode: String, drives: Int) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(TermLine))
    // Kept away from the sides, which rounded screen corners would cut off
    Row(
        Modifier.fillMaxWidth().background(TermBackground).padding(horizontal = 28.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        listOf("[drflash] 0:flash*", mode, "usb:$drives").forEach {
            Text(it, fontSize = 11.sp, color = TermGreen, fontWeight = FontWeight.Bold)
        }
    }
}
