package com.plico.app

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Uniform continuous-curvature corner shape adapted from Iris UI Kit's
 * SmoothRoundedCornerShape (Markus-Q, Apache-2.0). See bundled license.
 * The straight edge transitions into the curved corner through cubic segments.
 */
@Immutable
data class PlicoSquircle(val radius: Dp, val smoothing: Float = .55f) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val width = size.width
        val height = size.height
        val budget = min(width, height) / 2f
        val r = with(density) { radius.toPx() }.coerceIn(0f, budget)
        if (r < .5f) return Outline.Rectangle(Rect(0f, 0f, width, height))

        val smooth = smoothing.coerceIn(0f, min(1f, max(0f, budget / r - 1f)))
        val extent = min((1f + smooth) * r, budget)
        val arcAngle = 90f * (1f - smooth)
        val arcLength = sin(Math.toRadians((arcAngle / 2f).toDouble())).toFloat() * r * sqrt(2f)
        val turn = Math.toRadians((45f * smooth).toDouble())
        val tangent = r * tan(turn / 2.0).toFloat()
        val c = tangent * cos(turn).toFloat()
        val d = c * tan(turn).toFloat()
        val b = (extent - arcLength - c - d) / 3f
        val a = 2f * b
        val arcHandle = (4.0 / 3.0 * tan(Math.toRadians(arcAngle.toDouble()) / 4.0)).toFloat() * r
        val cosTurn = cos(turn).toFloat()
        val sinTurn = sin(turn).toFloat()
        val path = Path()
        var first = true

        fun corner(x: Float, y: Float, ux: Float, uy: Float, vx: Float, vy: Float) {
            fun lx(localX: Float, localY: Float) = localX * ux + localY * vx
            fun ly(localX: Float, localY: Float) = localX * uy + localY * vy
            val startX = x - ux * extent
            val startY = y - uy * extent
            if (first) path.moveTo(startX, startY) else path.lineTo(startX, startY)
            first = false
            path.relativeCubicTo(lx(a,0f),ly(a,0f),lx(a+b,0f),ly(a+b,0f),lx(a+b+c,d),ly(a+b+c,d))
            path.relativeCubicTo(
                lx(arcHandle*cosTurn,arcHandle*sinTurn),ly(arcHandle*cosTurn,arcHandle*sinTurn),
                lx(arcLength-arcHandle*sinTurn,arcLength-arcHandle*cosTurn),ly(arcLength-arcHandle*sinTurn,arcLength-arcHandle*cosTurn),
                lx(arcLength,arcLength),ly(arcLength,arcLength),
            )
            path.relativeCubicTo(lx(d,c),ly(d,c),lx(d,b+c),ly(d,b+c),lx(d,a+b+c),ly(d,a+b+c))
        }
        corner(0f,0f,0f,-1f,1f,0f)
        corner(width,0f,1f,0f,0f,1f)
        corner(width,height,0f,1f,-1f,0f)
        corner(0f,height,-1f,0f,0f,-1f)
        path.close()
        return Outline.Generic(path)
    }
}

object PlicoMotion {
    const val PressScale = .96f
    const val PressDamping = .62f
    val CardRadius = 22.dp
    val GlassRadius = 20.dp
    val ControlRadius = 15.dp
}

@Composable
fun Modifier.tactilePress(source: InteractionSource, pressedScale: Float = PlicoMotion.PressScale): Modifier {
    val pressed = source.collectIsPressedAsState()
    val scale = animateFloatAsState(
        targetValue = if (pressed.value) pressedScale else 1f,
        animationSpec = spring(dampingRatio = if (pressed.value) .85f else PlicoMotion.PressDamping, stiffness = if (pressed.value) Spring.StiffnessHigh else Spring.StiffnessMediumLow),
        label = "Plico tactile press",
    )
    return graphicsLayer { scaleX = scale.value; scaleY = scale.value }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun SharedTransitionScope.noteMorph(
    id: String,
    visibility: AnimatedVisibilityScope,
    restingRadius: Dp,
    movingRadius: Dp,
    modifier: Modifier = Modifier,
): Modifier {
    // The radius follows the incoming/outgoing state, as in GoodNotesCompose's
    // shared bounds shape morph. Bounds use a soft, critically damped spring.
    val radius = visibility.transition.animateDp(
        transitionSpec = { spring(dampingRatio = .9f, stiffness = Spring.StiffnessMediumLow) },
        label = "note corner",
    ) { state ->
        if (state == EnterExitState.Visible) restingRadius else movingRadius
    }
    val shape = PlicoSquircle(radius.value)
    return modifier
        .sharedBounds(
            sharedContentState = rememberSharedContentState("note/$id"),
            animatedVisibilityScope = visibility,
            boundsTransform = BoundsTransform { _, _ -> spring(dampingRatio = .79f, stiffness = Spring.StiffnessMediumLow) },
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
        .clip(shape)
}

@Composable
fun Modifier.frostedSurface(haze: HazeState, shape: Shape = PlicoSquircle(PlicoMotion.GlassRadius)): Modifier {
    val colors = MaterialTheme.colorScheme
    return clip(shape)
        .hazeEffect(
            state = haze,
            style = HazeStyle(
                backgroundColor = colors.background,
                tint = HazeTint(colors.surface.copy(alpha = .72f)),
                blurRadius = 24.dp,
                noiseFactor = 0f,
            ),
        )
        .border(.75.dp, colors.onSurface.copy(alpha = .12f), shape)
}

@Composable
fun MotionIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    haptic: Boolean = false,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val feedback = LocalHapticFeedback.current
    Box(
        modifier.size(48.dp)
            .tactilePress(source)
            .clip(PlicoSquircle(PlicoMotion.ControlRadius))
            .clickable(source, indication = null, enabled = enabled, role = Role.Button) {
                if (haptic) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun MotionAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val feedback = LocalHapticFeedback.current
    val shape = PlicoSquircle(PlicoMotion.ControlRadius)
    Row(
        modifier.defaultMinSize(minHeight = 48.dp)
            .tactilePress(interactions)
            .clip(shape)
            .background(if (primary) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(interactions, indication = null, role = Role.Button) {
                feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
