package io.github.billblueinnit.boxpilot.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.toPath

enum class ConnectState { OFF, BUSY, ON, FAILED }

/** The outline between two shapes, turned by [rotation] degrees. */
private class MorphShape(private val morph: Morph, private val progress: Float, private val rotation: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path().apply { addPath(morph.toPath(progress).asComposePath()) }
        val matrix = Matrix()
        matrix.translate(size.width / 2, size.height / 2)
        matrix.rotateZ(rotation)
        matrix.scale(size.width, size.height)
        // Material's shapes are normalised to a unit square.
        matrix.translate(-0.5f, -0.5f)
        path.transform(matrix)
        return Outline.Generic(path)
    }
}

/**
 * The one control the home page is about. Off, it is a calm circle; while
 * connecting the edge starts to turn; connected, it keeps its flower shape in
 * the accent colour and the plane takes off. Shape, colour and words change
 * together, so the state never depends on colour alone.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ConnectButton(
    state: ConnectState,
    label: String,
    status: String,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 184.dp,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()

    val morph = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie12Sided) }
    val flower by animateFloatAsState(
        if (state == ConnectState.BUSY || state == ConnectState.ON) 1f else 0f,
        motion.slowSpatialSpec(),
        label = "shape",
    )
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, motion.fastSpatialSpec(), label = "press")
    val lift by animateFloatAsState(
        if (state == ConnectState.ON) 1f else 0f,
        motion.slowSpatialSpec(),
        label = "lift",
    )
    val container by animateColorAsState(
        when (state) {
            ConnectState.OFF -> colors.primaryContainer
            ConnectState.BUSY -> colors.primaryContainer
            ConnectState.ON -> colors.primary
            ConnectState.FAILED -> colors.errorContainer
        },
        motion.slowEffectsSpec(),
        label = "container",
    )
    val content by animateColorAsState(
        when (state) {
            ConnectState.OFF, ConnectState.BUSY -> colors.onPrimaryContainer
            ConnectState.ON -> colors.onPrimary
            ConnectState.FAILED -> colors.onErrorContainer
        },
        motion.slowEffectsSpec(),
        label = "content",
    )
    val rotation = if (state == ConnectState.BUSY) busyRotation() else 0f
    val shape = MorphShape(morph, flower.coerceIn(0f, 1f), rotation)

    Box(
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .drawBehind { drawRect(container) }
            .toggleable(
                value = state == ConnectState.ON,
                interactionSource = interaction,
                indication = ripple(color = content),
                role = Role.Switch,
                onValueChange = {
                    haptics.performHapticFeedback(
                        if (it) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
                    )
                    onToggle()
                },
            )
            .semantics {
                contentDescription = label
                stateDescription = status
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Plane(
                content,
                Modifier
                    .size(56.dp)
                    .graphicsLayer {
                        translationY = -6.dp.toPx() * lift
                        rotationZ = -10f * lift
                    },
            )
            Text(
                label,
                Modifier.widthIn(max = size * 0.62f),
                color = content,
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                // The shape does not grow with the text size, so the text adapts.
                autoSize = TextAutoSize.StepBased(10.sp, MaterialTheme.typography.titleMedium.fontSize),
            )
        }
    }
}

@Composable
private fun busyRotation(): Float {
    val turning = rememberInfiniteTransition(label = "busy")
    val angle by turning.animateFloat(
        0f,
        // One lobe of twelve: the end looks like the start, so it can stop anywhere.
        360f,
        infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Restart),
        label = "angle",
    )
    return angle
}

/**
 * BoxPilot's paper plane, the same outline as the app icon. Most of it lies up
 * and right of the middle of its bounds, so it is drawn that much further down
 * and left to look centred; it may leave its bounds by 8 % there.
 */
@Composable
fun Plane(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.drawBehind {
            // Corners in units of the plane's width, from its visual centre.
            val points = listOf(-0.58f to 0.053f, 0.42f to -0.413f, 0.053f to 0.553f, -0.147f to 0.17f)
            val path = Path()
            points.forEachIndexed { index, (x, y) ->
                val px = center.x + x * size.width
                val py = center.y + y * size.width
                if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
            drawPath(path, color)
        },
    )
}
