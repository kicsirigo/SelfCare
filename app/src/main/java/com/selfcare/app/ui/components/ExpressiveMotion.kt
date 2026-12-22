package com.selfcare.app.ui.components

import android.provider.Settings
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.composed
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.selfcare.app.ui.theme.SelfCareThemeTokens
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Material 3 Expressive motion physics tokens & reusable tactile micro-interactions.
 */
object ExpressiveMotion {
    /** Expressive spatial spring: natural, lively movement & scaling. */
    fun <T> spatialSpring() = spring<T>(
        dampingRatio = 0.62f,
        stiffness = 420f
    )

    /** Playful bouncy spring for checkmarks, completions, and goal hits. */
    fun <T> bouncySpring() = spring<T>(
        dampingRatio = 0.48f,
        stiffness = 380f
    )

    /** Crisp, zero-overshoot spring for color & opacity shifts. */
    fun <T> effectsSpring() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 600f
    )
}

/**
 * Spring-driven container resize modifier (M3 Expressive spatial physics) for expanding cards & banners.
 */
fun Modifier.expressiveSpringSize(): Modifier = this.animateContentSize(
    animationSpec = spring(
        dampingRatio = 0.72f,
        stiffness = 460f
    )
)

/**
 * 2026 Material 3 Expressive Shape Morphing: animates corner radius between a pill (unselected)
 * and a crisp squircle (selected) with spring physics.
 */
@Composable
fun expressiveMorphShape(
    selected: Boolean,
    selectedCorner: Dp = 12.dp,
    unselectedCorner: Dp = 24.dp
): RoundedCornerShape {
    val radius by animateDpAsState(
        targetValue = if (selected) selectedCorner else unselectedCorner,
        animationSpec = ExpressiveMotion.spatialSpring(),
        label = "expressive_shape_morph"
    )
    return RoundedCornerShape(radius)
}

/**
 * Respects Android's system-wide "Remove animations" / Reduced Motion accessibility setting.
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * 120Hz zero-recomposition GPU-drawn 3-dot wave indicator for AI Coach & AI Web Search loading states.
 */
@Composable
fun ExpressiveThinkingDots(
    color: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier
) {
    val reducedMotion = rememberReducedMotion()
    val phaseValue = if (reducedMotion) {
        0f
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "expressive_thinking")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1050, easing = androidx.compose.animation.core.LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "thinking_phase"
        ).value
    }
    Canvas(
        modifier = modifier.size(width = 48.dp, height = 18.dp)
    ) {
        val t = phaseValue
        val baseRadius = size.height * 0.20f
        val spacing = size.width / 4f
        val centerY = size.height * 0.54f
        val amplitude = if (reducedMotion) 0f else size.height * 0.24f
        for (i in 0 until 3) {
            val wave = if (reducedMotion) 0f else sin((t - i * 0.85f).toDouble()).toFloat()
            val y = centerY - wave * amplitude
            val r = baseRadius * (0.85f + 0.28f * ((wave + 1f) * 0.5f))
            val alpha = (0.45f + 0.55f * ((wave + 1f) * 0.5f)).coerceIn(0.35f, 1f)
            drawCircle(
                color = color.copy(alpha = alpha),
                radius = r,
                center = Offset(spacing * (i + 1), y)
            )
        }
    }
}

/**
 * Tactile 0.96x spring press feedback for primary CTAs and interactive cards.
 * Respects system Reduced Motion.
 */
fun Modifier.pressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier = composed {
    val reducedMotion = rememberReducedMotion()
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (isPressed && !reducedMotion) pressedScale else 1f,
        animationSpec = ExpressiveMotion.spatialSpring(),
        label = "tactile_press_scale"
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Clickable modifier with tactile 0.96x spring press compression (respects Reduced Motion).
 */
fun Modifier.bounceClick(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    onClick: () -> Unit
): Modifier = composed {
    val interactionSource = remember { MutableInteractionSource() }
    this
        .pressScale(interactionSource = interactionSource, pressedScale = pressedScale)
        .clickable(
            interactionSource = interactionSource,
            indication = androidx.compose.foundation.LocalIndication.current,
            enabled = enabled,
            onClick = onClick
        )
}

/**
 * Smooth odometer-like rolling integer text for calories, water ml, and remaining budgets.
 */
@Composable
fun AnimatedRollingInt(
    targetValue: Int,
    modifier: Modifier = Modifier,
    prefix: String = "",
    suffix: String = "",
    style: TextStyle = MaterialTheme.typography.titleLarge,
    fontWeight: FontWeight? = FontWeight.Bold,
    color: Color = MaterialTheme.colorScheme.onSurface
) {
    val reducedMotion = rememberReducedMotion()
    val animated by animateIntAsState(
        targetValue = targetValue,
        animationSpec = if (reducedMotion) tween(0) else tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "rolling_int"
    )
    Text(
        text = "$prefix$animated$suffix",
        style = style.copy(fontFeatureSettings = "tnum"),
        fontWeight = fontWeight,
        color = color,
        modifier = modifier
    )
}

/**
 * Floating dopamine reward popup (e.g. "+250 ml") that rises, pops in with spring physics,
 * and smoothly fades out above a card or button whenever [triggerKey] increments.
 */
@Composable
fun FloatingDeltaPopup(
    triggerKey: Int,
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    if (triggerKey <= 0 || text.isBlank()) return

    val offsetY = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    val scale = remember { Animatable(0.6f) }

    val density = androidx.compose.ui.platform.LocalDensity.current
    val risePx = remember(density) { with(density) { -42.dp.toPx() } }

    LaunchedEffect(triggerKey) {
        offsetY.snapTo(8f)
        alpha.snapTo(1f)
        scale.snapTo(0.65f)
        launch {
            scale.animateTo(1.12f, ExpressiveMotion.bouncySpring())
            scale.animateTo(1.0f, ExpressiveMotion.spatialSpring())
        }
        launch {
            offsetY.animateTo(risePx, tween(durationMillis = 820, easing = FastOutSlowInEasing))
        }
        alpha.animateTo(0f, tween(durationMillis = 820, delayMillis = 220))
    }

    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.ExtraBold,
        color = color,
        modifier = modifier.graphicsLayer {
            translationY = offsetY.value
            scaleX = scale.value
            scaleY = scale.value
            this.alpha = alpha.value
        }
    )
}

/**
 * Soft breathing neon aura behind the floating AI Coach FAB.
 * Uses deferred state reads inside graphicsLayer (0 recompositions/sec at 120Hz).
 */
@Composable
fun BreathingNeonHalo(
    color: Color,
    size: Dp = 74.dp,
    content: @Composable () -> Unit
) {
    val reducedMotion = rememberReducedMotion()
    val pulseState = if (reducedMotion) {
        remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    } else {
        val infinite = rememberInfiniteTransition(label = "ai_fab_halo")
        infinite.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.14f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "halo_scale"
        )
    }
    val glowAlphaState = if (reducedMotion) {
        remember { androidx.compose.runtime.mutableFloatStateOf(0.28f) }
    } else {
        val infinite = rememberInfiniteTransition(label = "ai_fab_halo_alpha")
        infinite.animateFloat(
            initialValue = 0.22f,
            targetValue = 0.45f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "halo_alpha"
        )
    }
    val radialBrush = remember(color) {
        Brush.radialGradient(
            colors = listOf(color, color.copy(alpha = 0f))
        )
    }

    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    val p = pulseState.value
                    scaleX = p
                    scaleY = p
                    alpha = glowAlphaState.value
                }
        ) {
            drawCircle(brush = radialBrush)
        }
        content()
    }
}

/**
 * 120Hz zero-recomposition animated Streak Flame Pill with dual-layer flickering Bezier flame,
 * rising ember sparks, and a spring-popping rolling streak counter.
 */
@Composable
fun AnimatedStreakFlamePill(
    streakDays: Int,
    labelSuffix: String,
    modifier: Modifier = Modifier
) {
    if (streakDays <= 0) return

    val reducedMotion = rememberReducedMotion()
    val phaseState = if (reducedMotion) {
        remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    } else {
        val infinite = rememberInfiniteTransition(label = "streak_flame")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2f * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1350, easing = androidx.compose.animation.core.LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "flame_phase"
        )
    }
    val popScale = remember { Animatable(1f) }
    LaunchedEffect(streakDays, reducedMotion) {
        if (reducedMotion) {
            popScale.snapTo(1f)
        } else {
            popScale.snapTo(0.84f)
            popScale.animateTo(1.08f, ExpressiveMotion.bouncySpring())
            popScale.animateTo(1.0f, ExpressiveMotion.spatialSpring())
        }
    }

    val outerFlamePath = remember { Path() }
    val innerFlamePath = remember { Path() }
    val outerColor = Color(0xFFE09F3E)
    val midColor = Color(0xFFF59E0B)
    val coreColor = Color(0xFFFEF3C7)
    val warningAccent = SelfCareThemeTokens.colors.warning
    val pillFill = SelfCareThemeTokens.colors.surfaceQuiet
    val glowBrush = remember {
        Brush.radialGradient(colors = listOf(Color(0x55E09F3E), Color.Transparent))
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = pillFill,
        border = BorderStroke(1.dp, warningAccent.copy(alpha = 0.55f)),
        modifier = modifier.graphicsLayer {
            scaleX = popScale.value
            scaleY = popScale.value
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Canvas(modifier = Modifier.size(width = 18.dp, height = 22.dp)) {
                val t = phaseState.value
                val w = size.width
                val h = size.height
                val sway = sin(t) * (w * 0.09f)
                val flicker = sin(t * 2f) * (h * 0.05f)

                drawCircle(
                    brush = glowBrush,
                    radius = w * 0.85f,
                    center = Offset(w * 0.5f, h * 0.62f)
                )

                // Outer orange flame tongue
                outerFlamePath.reset()
                outerFlamePath.moveTo(w * 0.5f, h * 0.96f)
                outerFlamePath.cubicTo(
                    w * 0.05f, h * 0.82f,
                    w * 0.08f, h * 0.38f,
                    w * 0.5f + sway, h * 0.08f + flicker
                )
                outerFlamePath.cubicTo(
                    w * 0.92f, h * 0.38f,
                    w * 0.95f, h * 0.82f,
                    w * 0.5f, h * 0.96f
                )
                outerFlamePath.close()
                drawPath(path = outerFlamePath, color = outerColor)

                // Inner bright amber-yellow flame core
                innerFlamePath.reset()
                innerFlamePath.moveTo(w * 0.5f, h * 0.92f)
                innerFlamePath.cubicTo(
                    w * 0.24f, h * 0.80f,
                    w * 0.26f, h * 0.50f,
                    w * 0.5f - sway * 0.6f, h * 0.30f - flicker * 0.6f
                )
                innerFlamePath.cubicTo(
                    w * 0.74f, h * 0.50f,
                    w * 0.76f, h * 0.80f,
                    w * 0.5f, h * 0.92f
                )
                innerFlamePath.close()
                drawPath(path = innerFlamePath, color = midColor)

                // Bright white-gold heart
                drawCircle(
                    color = coreColor,
                    radius = w * 0.14f,
                    center = Offset(w * 0.5f, h * 0.74f)
                )

                // Rising ember sparks
                val spark1 = (t / (2f * PI).toFloat())
                val spark2 = ((t / (2f * PI).toFloat()) + 0.5f) % 1f
                drawCircle(
                    color = midColor.copy(alpha = (1f - spark1) * 0.85f),
                    radius = 1.6.dp.toPx(),
                    center = Offset(w * 0.35f + sway, h * (0.42f - spark1 * 0.40f))
                )
                drawCircle(
                    color = coreColor.copy(alpha = (1f - spark2) * 0.75f),
                    radius = 1.2.dp.toPx(),
                    center = Offset(w * 0.68f - sway, h * (0.48f - spark2 * 0.42f))
                )
            }

            AnimatedRollingInt(
                targetValue = streakDays,
                suffix = " $labelSuffix",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = warningAccent
            )
        }
    }
}
