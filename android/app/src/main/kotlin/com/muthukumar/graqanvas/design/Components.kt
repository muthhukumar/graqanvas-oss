package com.muthukumar.graqanvas.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

// ---------------------------------------------------------------- press feedback

/** Cairn's `.btn:active { transform: scale(.97) }`, as a spring. */
fun Modifier.pressScale(interaction: MutableInteractionSource, pressed: Float = 0.97f): Modifier = composed {
    val isPressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (isPressed) pressed else 1f, Cairn.motion.settle(), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

// ---------------------------------------------------------------- buttons

enum class ButtonKind { Primary, Secondary, Ghost, Danger }

@Composable
fun CairnButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.Secondary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(CairnRadius.m)
    val bg = when (kind) { ButtonKind.Primary -> c.lichen; ButtonKind.Secondary -> c.surface2; else -> Color.Transparent }
    val fg = when (kind) { ButtonKind.Primary -> c.onLichen; ButtonKind.Ghost -> c.ink2; ButtonKind.Danger -> c.rose; else -> c.ink }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.5f, Cairn.motion.quick(), label = "btnAlpha")
    Row(
        modifier
            .pressScale(interaction)
            .graphicsLayer { this.alpha = alpha }
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(bg)
            .then(if (kind == ButtonKind.Secondary) Modifier.border(1.dp, c.line2, shape) else Modifier)
            .clickable(interaction, ripple(color = fg), enabled = enabled && !loading, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) { StoneSpinner(color = fg); Spacer(Modifier.width(10.dp)) }
        else if (icon != null) { Icon(icon, null, Modifier.size(18.dp), tint = fg); Spacer(Modifier.width(8.dp)) }
        Text(text, style = Cairn.type.bodyStrong, color = fg, maxLines = 1)
    }
}

/** Round icon button used for the floating chrome. */
@Composable
fun CairnIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Cairn.colors.ink2,
    size: Dp = 44.dp,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val alpha by animateFloatAsState(if (enabled) 1f else 0.35f, Cairn.motion.quick(), label = "iconAlpha")
    Box(
        modifier
            .pressScale(interaction, 0.9f)
            .graphicsLayer { this.alpha = alpha }
            .size(size)
            .clip(RoundedCornerShape(CairnRadius.m))
            .clickable(interaction, ripple(color = tint), enabled = enabled, role = Role.Button, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription, Modifier.size(19.dp), tint = tint) }
}

// ---------------------------------------------------------------- text field

@Composable
fun CairnTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    placeholder: String = "",
    error: String? = null,
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onIme: () -> Unit = {},
    leading: ImageVector? = null,
) {
    val c = Cairn.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val border by animateColorAsState(
        when { error != null -> c.rose; focused -> c.lichen.copy(alpha = 0.6f); else -> c.line2 }, Cairn.motion.quick(), label = "fieldBorder",
    )
    val ring by animateFloatAsState(if (focused) 1f else 0f, Cairn.motion.quick(), label = "ring")
    val shape = RoundedCornerShape(CairnRadius.m)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label != null) Text(label.uppercase(), style = Cairn.type.eyebrow, color = c.ink3)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = Cairn.type.body.copy(color = c.ink),
            cursorBrush = SolidColor(c.lichen),
            interactionSource = interaction,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(onAny = { onIme() }),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        // Cairn's focus ring: 3px lichen-dim halo outside the border.
                        .drawBehind {
                            if (ring > 0f) drawRoundRect(c.lichenDim.copy(alpha = c.lichenDim.alpha * ring), topLeft = Offset(-3.dp.toPx(), -3.dp.toPx()),
                                size = Size(size.width + 6.dp.toPx(), size.height + 6.dp.toPx()), cornerRadius = CornerRadius((CairnRadius.m + 3.dp).toPx()))
                        }
                        .clip(shape).background(c.surface).border(1.dp, border, shape).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (leading != null) { Icon(leading, null, Modifier.size(17.dp), tint = c.ink3); Spacer(Modifier.width(10.dp)) }
                    Box(Modifier.weight(1f).padding(vertical = 13.dp)) {
                        if (value.isEmpty()) Text(placeholder, style = Cairn.type.body, color = c.ink4)
                        inner()
                    }
                }
            },
        )
        AnimatedVisibility(error != null, enter = fadeIn(Cairn.motion.quick()) + expandVertically(Cairn.motion.snappy()), exit = fadeOut(Cairn.motion.exit()) + shrinkVertically(Cairn.motion.snappy())) {
            Text(error ?: "", style = Cairn.type.small, color = c.rose)
        }
    }
}

// ---------------------------------------------------------------- the cairn glyph

/**
 * Three stones stacked into a cairn, the top one lichen. When [animate] is on, the stones drop and
 * settle one after another (Cairn's `settle` keyframes).
 */
@Composable
fun CairnGlyph(modifier: Modifier = Modifier, size: Dp = 40.dp, animate: Boolean = true) {
    val c = Cairn.colors
    val reduced = Cairn.motion.reduced
    val drops = remember { List(3) { Animatable(if (animate && !reduced) 0f else 1f) } }
    LaunchedEffect(Unit) {
        drops.forEachIndexed { i, a ->
            kotlinx.coroutines.delay(70L * i)
            a.animateTo(1f, androidx.compose.animation.core.spring(0.55f, 380f))
        }
    }
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 48f
        drawOval(c.ink.copy(alpha = 0.13f), topLeft = Offset(7 * u, 49 * u), size = Size(34 * u, 3 * u))
        val stones = listOf(
            Triple(Offset(5f, 37f), Size(38f, 11f), c.stoneB),
            Triple(Offset(10f, 25f), Size(28f, 10.5f), c.stoneA),
            Triple(Offset(15.5f, 14f), Size(17f, 9.5f), c.lichen),
        )
        stones.forEachIndexed { i, (o, s, color) ->
            val p = drops[i].value
            val dy = (1 - p) * -7f * u
            val tilt = listOf(-2f, 3f, -4f)[i]
            rotate(tilt, pivot = Offset((o.x + s.width / 2) * u, (o.y + s.height / 2) * u)) {
                drawRoundRect(color.copy(alpha = p.coerceIn(0f, 1f)), Offset(o.x * u, o.y * u + dy), Size(s.width * u, s.height * u), CornerRadius(s.height * u / 2))
                drawRoundRect(Color.White.copy(alpha = 0.16f * p.coerceIn(0f, 1f)), Offset((o.x + s.width * 0.18f) * u, (o.y + 1.4f) * u + dy),
                    Size(s.width * 0.42f * u, 1.4f * u), CornerRadius(0.7f * u))
            }
        }
    }
}

/** Loading: three stones that rise and fall in turn. */
@Composable
fun StoneSpinner(modifier: Modifier = Modifier, color: Color = Cairn.colors.ink3) {
    val t = rememberInfiniteTransition(label = "stones")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(900), RepeatMode.Restart), label = "phase")
    Canvas(modifier.size(width = 22.dp, height = 12.dp)) {
        val w = size.width / 3.4f
        for (i in 0 until 3) {
            val lift = sin(((phase - i * 0.18f) * 2 * PI).toFloat()).coerceAtLeast(0f) * size.height * 0.35f
            drawRoundRect(color, Offset(i * w * 1.2f, size.height * 0.45f - lift), Size(w, size.height * 0.4f), CornerRadius(size.height))
        }
    }
}

// ---------------------------------------------------------------- topography

/**
 * Cairn's faint contour lines, made infinite: line i follows y = i·spacing + waves(x), a fixed
 * function of world x, so the pattern is continuous however far you pan. Zoomed out, lines are
 * thinned by powers of two so they never crowd. [toScreen] maps world → px.
 */
fun DrawScope.drawTopo(
    color: Color,
    visible: androidx.compose.ui.geometry.Rect,
    scale: Float,
    density: Float,
    toScreen: (Float, Float) -> Offset,
) {
    val spacing = 64f
    var stride = 1
    while (spacing * stride * scale < 36f && stride < 64) stride *= 2
    val step = (18f / scale).coerceAtLeast(8f)
    val first = (floor((visible.top - 80f) / (spacing * stride)).toInt()) * stride
    val last = floor((visible.bottom + 80f) / spacing).toInt()
    val x0 = floor(visible.left / step) * step - step
    val path = Path()
    var i = first
    while (i <= last) {
        path.reset()
        var x = x0
        var startPt = true
        while (x <= visible.right + step) {
            val p = toScreen(x, i * spacing + contour(x, i))
            if (startPt) { path.moveTo(p.x, p.y); startPt = false } else path.lineTo(p.x, p.y)
            x += step
        }
        val major = Math.floorMod(i, 4 * stride) == 0
        drawPath(path, color, style = Stroke(width = (if (major) 1.5f else 1f) * density))
        i += stride
    }
}

/** Vertical offset of contour line [i] at world x. */
fun contour(x: Float, i: Int): Float {
    val l = i.toFloat()
    val amp = 0.6f + 0.4f * sin(l * 0.7f)
    return (sin(x * 0.0068f + 1.3f + l * 0.35f) * 13f + sin(x * 0.0151f + 4.1f + l * 0.45f) * 5f + sin(x * 0.0024f + 2.2f + l * 0.2f) * 22f) * amp
}
