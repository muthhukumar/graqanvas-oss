package com.muthukumar.graqanvas.design

import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/*
 * Cairn design language, ported from ~/workspace/cairn/src/app.css:
 * slate ground, paper-white ink, lichen as the one primary accent, amber / rose / sky as quiet
 * secondary tints, hairlines instead of heavy borders, serif display type, faint topographic
 * contour lines. Dark ("slate") by default; "paper" is the light theme.
 */

@Immutable
data class CairnColors(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val line: Color,
    val line2: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val ink4: Color,
    val lichen: Color,
    val lichenInk: Color,
    val lichenDim: Color,
    /** Text on a lichen fill (dark green on slate, white on paper). */
    val onLichen: Color,
    val amber: Color,
    val amberDim: Color,
    val rose: Color,
    val roseDim: Color,
    val sky: Color,
    val skyDim: Color,
    val stoneA: Color,
    val stoneB: Color,
    val stoneC: Color,
    val topo: Color,
    val scrim: Color,
    val shadow: Color,
    val isDark: Boolean,
)

val Slate = CairnColors(
    bg = Color(0xFF111315), surface = Color(0xFF171A1C), surface2 = Color(0xFF1D2124), surface3 = Color(0xFF252A2D),
    line = Color(0x12EBE7DF), line2 = Color(0x1FEBE7DF),
    ink = Color(0xFFEBE7DF), ink2 = Color(0xFFB6B2A9), ink3 = Color(0xFF85827B), ink4 = Color(0xFF5A5853),
    lichen = Color(0xFFA7CD9A), lichenInk = Color(0xFFC5E2BA), lichenDim = Color(0x21A7CD9A), onLichen = Color(0xFF13200F),
    amber = Color(0xFFE2BA7B), amberDim = Color(0x21E2BA7B),
    rose = Color(0xFFE39191), roseDim = Color(0x21E39191),
    sky = Color(0xFF91BEDC), skyDim = Color(0x2191BEDC),
    stoneA = Color(0xFF8F8B83), stoneB = Color(0xFF6B6862), stoneC = Color(0xFF4A4844),
    topo = Color(0x16DCE4DA), scrim = Color(0x99060708), shadow = Color(0xFF000000), isDark = true,
)

val Paper = CairnColors(
    bg = Color(0xFFF3F1EC), surface = Color(0xFFFBFAF7), surface2 = Color(0xFFF6F4EF), surface3 = Color(0xFFECE9E2),
    line = Color(0x1423241F), line2 = Color(0x2423241F),
    ink = Color(0xFF23241F), ink2 = Color(0xFF4C4D46), ink3 = Color(0xFF7A7A72), ink4 = Color(0xFFA9A89F),
    lichen = Color(0xFF4F7D47), lichenInk = Color(0xFF3D6A36), lichenDim = Color(0x1C4F7D47), onLichen = Color(0xFFFFFFFF),
    amber = Color(0xFF9C6A1C), amberDim = Color(0x1A9C6A1C),
    rose = Color(0xFFB04848), roseDim = Color(0x17B04848),
    sky = Color(0xFF2D6C96), skyDim = Color(0x172D6C96),
    stoneA = Color(0xFFA9A59C), stoneB = Color(0xFF8E8A82), stoneC = Color(0xFFCFCBC2),
    topo = Color(0x123C4637), scrim = Color(0x99F3F1EC), shadow = Color(0xFF23241F), isDark = false,
)

@Immutable
data class CairnType(
    /** Serif display, like Cairn's page and section titles. */
    val display: TextStyle,
    val title: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val small: TextStyle,
    val eyebrow: TextStyle,
)

private val cairnType = CairnType(
    display = TextStyle(fontFamily = FontFamily.Serif, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.01).em),
    title = TextStyle(fontFamily = FontFamily.Serif, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.01).em),
    body = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.5.sp, lineHeight = 22.sp),
    bodyStrong = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.5.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
    small = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
    eyebrow = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 10.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.12.em),
)

object CairnRadius {
    val s = 7.dp
    val m = 11.dp
    val l = 16.dp
}

object CairnMotion {
    const val quickMs = 150
    const val baseMs = 220
    const val slowMs = 300
    const val flyMs = 420
    /** --ease: fast out, long settle. */
    val ease = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    /** Exits are quicker and accelerate away. */
    val exit = CubicBezierEasing(0.4f, 0f, 1f, 1f)
}

/** Motion specs; collapse to near-instant fades when the system turns animations off. */
@Immutable
class CairnMotionScheme(val reduced: Boolean) {
    /** --spring: a small overshoot, for things that "settle" like stones. */
    fun <T> settle(): FiniteAnimationSpec<T> = if (reduced) tween(0) else spring(dampingRatio = 0.62f, stiffness = 520f)
    fun <T> snappy(): FiniteAnimationSpec<T> = if (reduced) tween(0) else spring(dampingRatio = 0.9f, stiffness = 700f)
    fun <T> quick(): FiniteAnimationSpec<T> = tween(if (reduced) 0 else CairnMotion.quickMs, easing = CairnMotion.ease)
    fun <T> base(): FiniteAnimationSpec<T> = tween(if (reduced) 0 else CairnMotion.baseMs, easing = CairnMotion.ease)
    fun <T> exit(): FiniteAnimationSpec<T> = tween(if (reduced) 0 else CairnMotion.quickMs, easing = CairnMotion.exit)
    fun <T> color(): FiniteAnimationSpec<T> = tween(if (reduced) 0 else CairnMotion.slowMs, easing = CairnMotion.ease)
}

val LocalCairnColors = staticCompositionLocalOf { Slate }
val LocalCairnMotion = staticCompositionLocalOf { CairnMotionScheme(false) }

object Cairn {
    val colors: CairnColors @Composable @ReadOnlyComposable get() = LocalCairnColors.current
    val type: CairnType get() = cairnType
    val motion: CairnMotionScheme @Composable @ReadOnlyComposable get() = LocalCairnMotion.current
}

@Composable
private fun systemReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/** Slate when the system is dark, Paper when light; colours cross-fade when it flips. */
@Composable
fun CairnTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val reduced = systemReducedMotion()
    val motion = remember(reduced) { CairnMotionScheme(reduced) }
    val t = if (dark) Slate else Paper
    @Composable fun a(c: Color) = animateColorAsState(c, motion.color(), label = "theme").value
    val colors = t.copy(
        bg = a(t.bg), surface = a(t.surface), surface2 = a(t.surface2), surface3 = a(t.surface3), line = a(t.line), line2 = a(t.line2),
        ink = a(t.ink), ink2 = a(t.ink2), ink3 = a(t.ink3), ink4 = a(t.ink4), lichen = a(t.lichen), lichenInk = a(t.lichenInk),
        lichenDim = a(t.lichenDim), topo = a(t.topo),
    )
    val m3 = if (dark) darkColorScheme(primary = t.lichen, onPrimary = t.onLichen, background = t.bg, surface = t.bg, onSurface = t.ink, error = t.rose)
    else lightColorScheme(primary = t.lichen, onPrimary = t.onLichen, background = t.bg, surface = t.bg, onSurface = t.ink, error = t.rose)
    MaterialTheme(colorScheme = m3) {
        CompositionLocalProvider(
            LocalCairnColors provides colors,
            LocalCairnMotion provides motion,
            LocalTextSelectionColors provides TextSelectionColors(handleColor = t.lichen, backgroundColor = t.lichen.copy(alpha = 0.3f)),
            content = content,
        )
    }
}

/** Fill and border for each card colour index: plain stone, then lichen, amber, rose, sky, stone-dark. */
fun CairnColors.cardFill(index: Int): Pair<Color, Color> {
    fun tint(c: Color, a: Float) = Color(
        red = surface.red + (c.red - surface.red) * a,
        green = surface.green + (c.green - surface.green) * a,
        blue = surface.blue + (c.blue - surface.blue) * a,
    )
    val k = if (isDark) 0.13f else 0.19f
    val b = if (isDark) 0.38f else 0.55f
    return when (index) {
        1 -> tint(lichen, k) to lichen.copy(alpha = b)
        2 -> tint(amber, k) to amber.copy(alpha = b)
        3 -> tint(rose, k) to rose.copy(alpha = b)
        4 -> tint(sky, k) to sky.copy(alpha = b)
        5 -> surface3 to line2
        else -> surface to line2
    }
}

/** The swatch shown in the colour picker for each index. */
fun CairnColors.swatch(index: Int): Color = when (index) {
    1 -> lichen; 2 -> amber; 3 -> rose; 4 -> sky; 5 -> stoneB; else -> stoneA
}

/** Named haptic moments, each mapped to the closest platform constant. */
@Stable
class Haptics(private val view: View) {
    private fun perform(c: Int) { view.performHapticFeedback(c) }
    private fun api(min: Int, c: Int, fallback: Int) = if (Build.VERSION.SDK_INT >= min) c else fallback

    fun pickUp() = perform(HapticFeedbackConstants.LONG_PRESS)
    fun drop() = perform(api(30, HapticFeedbackConstants.GESTURE_END, HapticFeedbackConstants.CLOCK_TICK))
    fun connect() = perform(api(30, HapticFeedbackConstants.CONFIRM, HapticFeedbackConstants.VIRTUAL_KEY))
    fun reject() = perform(api(30, HapticFeedbackConstants.REJECT, HapticFeedbackConstants.LONG_PRESS))
    fun tick() = perform(api(34, HapticFeedbackConstants.SEGMENT_TICK, HapticFeedbackConstants.CLOCK_TICK))
    fun saved() = perform(HapticFeedbackConstants.CONTEXT_CLICK)
}

@Composable
fun rememberHaptics(): Haptics {
    val view = LocalView.current
    return remember(view) { Haptics(view) }
}
