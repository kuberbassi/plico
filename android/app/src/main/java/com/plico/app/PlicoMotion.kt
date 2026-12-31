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
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

val LocalPlicoDark = compositionLocalOf { false }

@OptIn(ExperimentalTextApi::class)
val PlicoDisplayFont = FontFamily(
    Font(R.font.bricolage_grotesque, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.bricolage_grotesque, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.bricolage_grotesque, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

@OptIn(ExperimentalTextApi::class)
val PlicoBodyFont = FontFamily(
    Font(R.font.dm_sans, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.dm_sans, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.dm_sans, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.dm_sans, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

val PlicoTypography = Typography(
    displayLarge = TextStyle(fontFamily = PlicoDisplayFont, fontWeight = FontWeight.Bold, fontSize = 38.sp, letterSpacing = (-1.1).sp),
    headlineLarge = TextStyle(fontFamily = PlicoDisplayFont, fontWeight = FontWeight.Bold, fontSize = 32.sp, letterSpacing = (-0.9).sp),
    headlineMedium = TextStyle(fontFamily = PlicoDisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 24.sp, letterSpacing = (-0.5).sp),
    titleLarge = TextStyle(fontFamily = PlicoDisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontFamily = PlicoDisplayFont, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontFamily = PlicoBodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    bodyLarge = TextStyle(fontFamily = PlicoBodyFont, fontWeight = FontWeight.Normal, fontSize = 16.sp),
    bodyMedium = TextStyle(fontFamily = PlicoBodyFont, fontWeight = FontWeight.Normal, fontSize = 14.sp),
    bodySmall = TextStyle(fontFamily = PlicoBodyFont, fontWeight = FontWeight.Normal, fontSize = 12.5.sp),
    labelLarge = TextStyle(fontFamily = PlicoBodyFont, fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = PlicoBodyFont, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = PlicoBodyFont, fontWeight = FontWeight.Medium, fontSize = 11.sp),
)

private object SharedGrainTile {
    @Volatile private var shader: BitmapShader? = null

    fun getPaint(context: Context): android.graphics.Paint {
        val current = shader ?: synchronized(this) {
            shader ?: run {
                val bmp = BitmapFactory.decodeResource(context.applicationContext.resources, R.drawable.plico_grain)
                BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
                    setLocalMatrix(Matrix().apply { setScale(1.5f, 1.5f) })
                }.also { shader = it }
            }
        }
        return android.graphics.Paint().apply {
            this.shader = current
            alpha = 72 // Matches Desktop --grain-opacity: 0.28
            isFilterBitmap = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                blendMode = BlendMode.OVERLAY
            } else {
                @Suppress("DEPRECATION")
                xfermode = PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
            }
        }
    }
}

@Composable
fun PlicoGrainBackdrop(isDark: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val grainPaint = remember { SharedGrainTile.getPaint(context) }
    val baseColors = remember(isDark) {
        if (isDark) listOf(Color(0xFF162354), Color(0xFF1E3375), Color(0xFF2A4699))
        else listOf(Color(0xFF3259E6), Color(0xFF4872F2), Color(0xFF7397FB))
    }
    Spacer(
        modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width
                val h = size.height
                val baseBrush = Brush.verticalGradient(baseColors)
                val glowBottom = Brush.radialGradient(
                    colors = if (isDark) listOf(Color(0xCC2F4CA8), Color.Transparent)
                    else listOf(Color(0xCC94B6FF), Color.Transparent),
                    center = Offset(w * 0.50f, h * 1.04f),
                    radius = max(w, h) * 0.78f,
                )
                val glowTopLeft = Brush.radialGradient(
                    colors = if (isDark) listOf(Color(0xB31C3178), Color.Transparent)
                    else listOf(Color(0xC02447D1), Color.Transparent),
                    center = Offset(w * 0.06f, h * 0.10f),
                    radius = max(w, h) * 0.62f,
                )
                val glowTopRight = Brush.radialGradient(
                    colors = if (isDark) listOf(Color(0x99243D8F), Color.Transparent)
                    else listOf(Color(0xB0355EE8), Color.Transparent),
                    center = Offset(w * 0.94f, h * 0.12f),
                    radius = max(w, h) * 0.60f,
                )
                val glowMidLeft = Brush.radialGradient(
                    colors = if (isDark) listOf(Color(0x99213782), Color.Transparent)
                    else listOf(Color(0xA64D76F4), Color.Transparent),
                    center = Offset(w * 0.18f, h * 0.68f),
                    radius = max(w, h) * 0.58f,
                )
                val glowBotRight = if (!isDark) Brush.radialGradient(
                    colors = listOf(Color(0xB0769BFC), Color.Transparent),
                    center = Offset(w * 0.86f, h * 0.80f),
                    radius = max(w, h) * 0.62f,
                ) else null
                onDrawBehind {
                    drawRect(baseBrush)
                    drawRect(glowBottom)
                    drawRect(glowTopLeft)
                    drawRect(glowTopRight)
                    drawRect(glowMidLeft)
                    if (glowBotRight != null) drawRect(glowBotRight)
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, grainPaint)
                    }
                }
            }
    )
}

@Composable
fun Modifier.plicoCardSurface(shape: Shape = PlicoSquircle(PlicoMotion.CardRadius)): Modifier {
    val isDark = LocalPlicoDark.current
    val colors = MaterialTheme.colorScheme
    return shadow(
        elevation = if (isDark) 2.dp else 1.5.dp,
        shape = shape,
        ambientColor = if (isDark) Color(0x2E000000) else Color(0x181E3A8A),
        spotColor = if (isDark) Color(0x33000000) else Color(0x1C1E3A8A),
        clip = false,
    )
        .clip(shape)
        .background(colors.surfaceContainerLow)
        .border(.75.dp, colors.outline.copy(alpha = if (isDark) .68f else .75f), shape)
}

/**
 * Uniform continuous-curvature corner shape.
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
        animationSpec = spring(dampingRatio = if (pressed.value) .9f else .68f, stiffness = if (pressed.value) 1400f else 620f),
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
    // The radius follows the incoming/outgoing state; bounds use a soft, critically damped spring.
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
            boundsTransform = BoundsTransform { _, _ -> spring(dampingRatio = .92f, stiffness = 820f) },
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
        .clip(shape)
}

@Composable
fun Modifier.floatingSurface(shape: Shape = RoundedCornerShape(50)): Modifier {
    val isDark = LocalPlicoDark.current
    val colors = MaterialTheme.colorScheme
    return shadow(
        elevation = if (isDark) 3.dp else 2.5.dp,
        shape = shape,
        ambientColor = if (isDark) Color(0x30000000) else Color(0x1A1E3A8A),
        spotColor = if (isDark) Color(0x38000000) else Color(0x1E1E3A8A),
        clip = false,
    )
        .clip(shape)
        .background(colors.surfaceContainerLow.copy(alpha = .98f))
        .border(.75.dp, colors.outline.copy(alpha = if (isDark) .62f else .72f), shape)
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
    containerColor: Color? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val feedback = LocalHapticFeedback.current
    val shape = RoundedCornerShape(50)
    val bg = containerColor ?: if (primary) MaterialTheme.colorScheme.primary else Color.Transparent
    Row(
        modifier.defaultMinSize(minHeight = 48.dp)
            .tactilePress(interactions)
            .then(
                if (primary) Modifier.shadow(
                    elevation = 3.dp,
                    shape = shape,
                    ambientColor = if (containerColor != null) Color(0x280F172A) else MaterialTheme.colorScheme.primary.copy(alpha = .24f),
                    spotColor = if (containerColor != null) Color(0x300F172A) else MaterialTheme.colorScheme.primary.copy(alpha = .28f),
                    clip = false,
                ) else Modifier
            )
            .clip(shape)
            .background(bg)
            .clickable(interactions, indication = null, role = Role.Button) {
                feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
