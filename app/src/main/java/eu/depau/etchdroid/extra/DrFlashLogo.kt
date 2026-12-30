package eu.depau.etchdroid.extra

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import eu.depau.etchdroid.ui.theme.TermBackground
import eu.depau.etchdroid.ui.theme.TermGreen

// Same shapes as the launcher icon (dragon wings, USB drive, lightning bolt)
private const val WING = "M40,48C34,34 24,25 9,22C16,32 18,39 17,47C22,44 28,46 31,51C27,53 25,58 25,63" +
    "C30,60 36,62 38,67C38,69 39,71 40,72"
private const val PLUG = "M48,23H60A2,2 0,0 1,62 25V40H46V25A2,2 0,0 1,48 23Z"
private const val HOLES = "M49,28h3.5v5h-3.5ZM55.5,28h3.5v5h-3.5Z"
private const val BODY = "M40,39H68V73L54,89L40,73Z"
private const val BOLT = "M58,46L47,63H54L51,78L62,59H55Z"

private val Fill = Color(0xFF0C1A12)
private val Metal = Color(0xFFD6E2D8)

private fun path(data: String): Path = PathParser().parsePathString(data).toPath()

/** An outline with a soft halo, drawn as wider faint strokes so it works on every Android. */
private fun DrawScope.outline(path: Path, width: Float) {
    for ((extra, alpha) in listOf(7f to 0.07f, 3f to 0.16f)) {
        drawPath(
            path, TermGreen.copy(alpha = alpha),
            style = Stroke(width + extra, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
    drawPath(path, Fill)
    drawPath(path, TermGreen, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/**
 * The drFlash mark in a 96 x 72 viewport. [bolt] shows the state of the job and [glow] (0 to 1)
 * lights the bolt up.
 */
@Composable
fun DrFlashMark(width: Dp, bolt: Color, glow: Float, modifier: Modifier = Modifier) {
    val wing = remember { path(WING) }
    val plug = remember { path(PLUG) }
    val holes = remember { path(HOLES) }
    val body = remember { path(BODY) }
    val lightning = remember { path(BOLT) }
    Canvas(modifier.width(width).height(width * 0.75f)) {
        val factor = size.width / 96f
        scale(factor, pivot = Offset.Zero) {
            translate(left = -6f, top = -19f) {
                outline(wing, 3f)
                scale(scaleX = -1f, scaleY = 1f, pivot = Offset(54f, 0f)) { outline(wing, 3f) }
                drawPath(plug, Metal)
                drawPath(holes, TermBackground)
                outline(body, 3.5f)
                if (glow > 0f) {
                    val center = Offset(54.5f, 62f)
                    drawRoundRect(
                        Brush.radialGradient(
                            listOf(bolt.copy(alpha = 0.7f * glow), Color.Transparent),
                            center = center, radius = 18f,
                        ),
                        topLeft = Offset(40f, 41f), size = Size(28f, 34f),
                        cornerRadius = CornerRadius(4f),
                    )
                }
                drawPath(lightning, bolt)
            }
        }
    }
}
