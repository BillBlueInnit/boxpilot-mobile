package io.github.billblueinnit.boxpilot.design

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.billblueinnit.boxpilot.ffi.TrafficSample
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min

/** Below this the scale stops shrinking, so idle chatter stays a flat line. */
private const val FLOOR = 64f * 1024

/** Less than a pixel at that scale: not worth waking the display for. */
private const val VISIBLE = 512f

/**
 * Time between two positions while the curves glide. They move some 17 pixels a
 * second, so drawing at the display's full rate would show the same picture
 * several times over, at the cost of the battery.
 */
private const val GLIDE_MS = 40L

/**
 * Traffic of the last minute as two curves that glide to the left.
 *
 * The curves are built once per sample; between samples only a translation
 * changes, in the draw phase, without recomposition or layout. With nothing to
 * show, or with animations turned off in the system, it stands still.
 */
@Composable
fun TrafficChart(
    samples: List<TrafficSample>,
    modifier: Modifier = Modifier,
    points: Int = 60,
) {
    val down = MaterialTheme.signals.download
    val up = MaterialTheme.signals.upload
    val label = text(R.string.home_speed_chart)

    val peak = samples.maxOfOrNull { maxOf(it.up, it.down).toFloat() } ?: 0f
    val scale by animateFloatAsState(
        targetValue = maxOf(peak * 1.15f, FLOOR),
        animationSpec = spring(stiffness = 60f, visibilityThreshold = 512f),
        label = "scale",
    )
    // 0 when a sample arrives, 1 when the next one is due.
    val phase = remember { mutableFloatStateOf(1f) }
    val idle = peak < VISIBLE
    LaunchedEffect(samples, idle) {
        val still = currentCoroutineContext()[MotionDurationScale]?.scaleFactor == 0f
        if (idle || still) {
            phase.floatValue = 1f
            return@LaunchedEffect
        }
        val start = SystemClock.uptimeMillis()
        do {
            phase.floatValue = ((SystemClock.uptimeMillis() - start) / 1000f).coerceAtMost(1f)
            delay(GLIDE_MS)
        } while (phase.floatValue < 1f)
    }

    Spacer(
        modifier
            .semantics { contentDescription = label }
            // The edge fade erases pixels, which needs a layer of its own.
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val step = size.width / (points - 2)
                val floor = size.height - 1.dp.toPx()
                val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val downCurve = Path()
                val upCurve = Path()
                val area = Path()
                val recent = samples.takeLast(points)
                // The newest sample starts one step beyond the right edge.
                val start = size.width + step - (recent.size - 1) * step
                fun y(value: Float) = floor - value / scale * (size.height - 4.dp.toPx())
                curve(downCurve, start, step, recent.map { y(it.down.toFloat()) }, floor)
                curve(upCurve, start, step, recent.map { y(it.up.toFloat()) }, floor)
                area.addPath(downCurve)
                area.lineTo(size.width + step, size.height)
                area.lineTo(-step, size.height)
                area.close()
                val fill = Brush.verticalGradient(listOf(down.copy(alpha = 0.28f), down.copy(alpha = 0f)))
                val fade = min(0.12f, 24.dp.toPx() / size.width)
                val mask = Brush.horizontalGradient(
                    0f to Color.Transparent,
                    fade to Color.Black,
                    1f - fade to Color.Black,
                    1f to Color.Transparent,
                )
                onDrawWithContent {
                    translate(left = -step * phase.floatValue) {
                        drawPath(area, fill)
                        drawPath(upCurve, up.copy(alpha = 0.8f), style = stroke)
                        drawPath(downCurve, down, style = stroke)
                    }
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            },
    )
}

/**
 * A monotone cubic through the points: smooth, and never below zero or above a
 * peak that was measured, which a plain spline would be.
 */
private fun curve(path: Path, start: Float, step: Float, values: List<Float>, floor: Float) {
    // Time before the first sample reads as no traffic.
    path.moveTo(min(start, 0f) - step, if (start > 0f) floor else values.firstOrNull() ?: floor)
    if (values.isEmpty()) {
        path.lineTo(start + step * 2, floor)
        return
    }
    if (start > 0f) path.lineTo(start - step, floor)
    val y = if (start > 0f) listOf(floor) + values else values
    val x0 = if (start > 0f) start - step else start
    if (start <= 0f) path.lineTo(x0, y[0])
    val slopes = FloatArray(y.size - 1) { y[it + 1] - y[it] }
    val tangents = FloatArray(y.size) { i ->
        when {
            slopes.isEmpty() -> 0f
            i == 0 -> slopes[0]
            i == y.lastIndex -> slopes.last()
            slopes[i - 1] * slopes[i] <= 0f -> 0f
            else -> {
                // Harmonic mean keeps the curve inside its neighbours.
                val a = slopes[i - 1]
                val b = slopes[i]
                if (abs(a + b) < 1e-6f) 0f else 2 * a * b / (a + b)
            }
        }
    }
    for (i in 0 until y.lastIndex) {
        val x = x0 + i * step
        path.cubicTo(
            x + step / 3, y[i] + tangents[i] / 3,
            x + step * 2 / 3, y[i + 1] - tangents[i + 1] / 3,
            x + step, y[i + 1],
        )
    }
}
