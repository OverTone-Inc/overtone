package inc.overtone.mobile

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlin.math.*
import android.app.ActivityManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.window.Dialog

val tones = listOf(0xFFB5A1FF, 0xFFFF937B, 0xFF67E6BB, 0xFF8FCAFF, 0xFFFFC765).map(::Color)
private val inks = listOf(0xFF6040B0, 0xFFAF361C, 0xFF087956, 0xFF1A5EAD, 0xFF925800).map(::Color)
@OptIn(ExperimentalTextApi::class)
private val inter = FontFamily(listOf(400, 500, 600, 700, 800).map { w ->
    Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
})

data class Ink(val bg: Color, val surface: Color, val lift: Color, val text: Color,
               val sub: Color, val accent: Color, val light: Boolean, val glass: Glass,
               val font: FontFamily) {
    val rule get() = text.copy(alpha = .103f)
    val onAccent get() = if (light) Color.White else Color(0xFF101013)
}
val LocalInk = staticCompositionLocalOf<Ink> { error("Overtone theme missing") }
val ink: Ink @Composable get() = LocalInk.current
val LocalPrefs = compositionLocalOf { Prefs() }
val pref: Prefs @Composable get() = LocalPrefs.current
@Composable fun t(ru: String, en: String) = pref.t(ru, en)
val LocalBackdrop = staticCompositionLocalOf<GraphicsLayer?> { null }

@Composable
fun OvertoneTheme(settings: Prefs, art: String?, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val style = if (settings.themes) settings.style else Style()
    val light = style.mode == Mode.Light
    val effect = remember(style.glass) {
        val low = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
        if ((low || Build.VERSION.SDK_INT < 31) && style.glass < Glass.Lite) Glass.Lite else style.glass
    }
    val hue by produceState<Float?>(null, art, style.dynamic) {
        value = if (style.dynamic) coverHue(art) else null
    }
    val highlight by animateColorAsState(hue?.let { Color.hsv(it, if (light) .75f else .38f, if (light) .48f else 1f) }
        ?: (if (light) inks else tones)[style.accent], tween(520), label = "art color")
    val colors = Ink(
        when (style.mode) {
            Mode.Dark -> Color(0xFF09090B)
            Mode.OLED -> Color.Black
            Mode.Light -> Color(0xFFF7F7FA)
        },
        if (light) Color.White else Color(0xFF151518),
        if (light) Color(0xFFEBEBF1) else Color(0xFF202024),
        if (light) Color(0xFF141418) else Color(0xFFFAFAFA),
        if (light) Color(0xFF67676E) else Color(0xFF9B9BA3),
        highlight, light, effect, if (style.systemFont) FontFamily.SansSerif else inter
    )
    val scheme = (if (light) lightColorScheme() else darkColorScheme()).copy(
        primary = highlight, onPrimary = colors.onAccent, surface = colors.surface,
        onSurface = colors.text, background = colors.bg, onBackground = colors.text)
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalInk provides colors, LocalPrefs provides settings,
            LocalContentColor provides colors.text, content = content)
    }
}

@Composable
fun Label(value: String, size: Int = 17, weight: Int = 400, color: Color = ink.text,
          modifier: Modifier = Modifier, lines: Int = 1, align: TextAlign = TextAlign.Start) {
    Text(value, modifier, color, fontSize = size.sp, fontWeight = FontWeight(weight), fontFamily = ink.font,
        lineHeight = (size * if (size >= 22) 1.18 else 1.31).sp,
        letterSpacing = (if (size >= 22) -size * .036 else -size * .014).sp,
        maxLines = lines, textAlign = align, overflow = TextOverflow.Ellipsis)
}

@Composable fun Gap(dp: Int) = Spacer(Modifier.size(dp.dp))

@RequiresApi(33)
private fun refract(width: Float, height: Float, blur: android.graphics.RenderEffect): android.graphics.RenderEffect {
    // The signed distance to the capsule limits displacement to its outer rim.
    val shader = android.graphics.RuntimeShader("""
        uniform shader content;
        uniform float2 bounds;
        half4 main(float2 p) {
            float2 q = p - bounds * .5;
            float r = bounds.y * .5;
            float side = max(0., bounds.x * .5 - r);
            float2 v = q - float2(clamp(q.x, -side, side), 0.);
            float edge = smoothstep(.60, 1., length(v) / r);
            return content.eval(p - v * edge * .19);
        }
    """)
    shader.setFloatUniform("bounds", width, height)
    return android.graphics.RenderEffect.createChainEffect(
        android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content"), blur)
}

@Composable
fun OTGlassSurface(modifier: Modifier = Modifier, shape: Shape = CircleShape, backdrop: Boolean = false,
                   content: @Composable BoxScope.() -> Unit) {
    val c = ink
    val src = if (backdrop && c.glass < Glass.Lite) LocalBackdrop.current else null
    val solid = c.glass == Glass.Solid
    val tint = (if (c.light) Color.White else Color(0xFF26262C))
        .copy(alpha = when { solid -> 1f; src == null -> .97f; c.glass == Glass.Ultra -> .59f; else -> .73f })
    val outline = Brush.linearGradient(listOf(c.text.copy(.26f), c.text.copy(.055f), c.text.copy(.19f)))
    Box(modifier.shadow(if (backdrop) 10.dp else 2.dp, shape, clip = false, spotColor = Color.Black.copy(.32f))
        .clip(shape).then(if (solid) Modifier else Modifier.border(.8.dp, outline, shape))) {
        if (src != null && Build.VERSION.SDK_INT >= 31) {
            var origin by remember { mutableStateOf(Offset.Zero) }
            var dims by remember { mutableStateOf(IntSize.Zero) }
            val fx = remember(c.glass, dims) {
                val r = (dims.height * .25f).coerceIn(8f, 62f)
                val blur = android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP)
                if (Build.VERSION.SDK_INT >= 33 && c.glass == Glass.Ultra && dims.height > 0) {
                    runCatching { refract(dims.width.toFloat(), dims.height.toFloat(), blur) }.getOrDefault(blur)
                } else blur
            }
            Box(Modifier.matchParentSize().onGloballyPositioned {
                origin = it.positionInRoot()
                dims = it.size
            }.graphicsLayer { renderEffect = fx.asComposeRenderEffect(); clip = true }
                .drawBehind {
                    if (drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                        translate(-origin.x, -origin.y) { drawLayer(src) }
                    } else drawRect(c.surface)
                })
        }
        Box(Modifier.matchParentSize().background(tint).drawBehind {
            if (!solid) drawRect(Brush.verticalGradient(listOf(Color.White.copy(if (c.light) .35f else .067f),
                Color.Transparent, Color.Black.copy(.042f))))
        })
        content()
    }
}

@Composable
fun Modifier.pressable(label: String? = null, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) .91f else 1f, spring(.63f, 700f), label = "press")
    val haptic = LocalHapticFeedback.current
    return graphicsLayer { scaleX = scale; scaleY = scale }
        .then(if (label == null) Modifier else Modifier.semantics { contentDescription = label })
        .clickable(source, indication = null, role = Role.Button) {
            haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
            onClick()
        }
}

@Composable
fun Action(icon: G, name: String, size: Int = 24, color: Color = ink.text,
           modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier.size(max(48, size + 8).dp).pressable(name, onClick), contentAlignment = Alignment.Center) {
        Glyph(icon, size, color)
    }
}

@Composable
fun OTGlassButton(icon: G, name: String, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).pressable(name, onClick), contentAlignment = Alignment.Center) {
        OTGlassSurface(Modifier.size(42.dp)) { Glyph(icon, 22, ink.text, Modifier.align(Alignment.Center)) }
    }
}

@Composable
fun OTGlassFloatingButton(text: String, icon: G, modifier: Modifier = Modifier, primary: Boolean = true,
                          onClick: () -> Unit) {
    val color = if (primary) ink.onAccent else ink.text
    Row(modifier.pressable(onClick = onClick).clip(CircleShape)
        .background(if (primary) ink.accent else ink.lift).heightIn(min = 52.dp)
        .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center) {
        Glyph(icon, 21, color)
        Gap(9)
        Label(text, 16, 600, color, lines = 2, align = TextAlign.Center)
    }
}

@Composable
fun OTGlassNavigationBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = if (onBack == null) 21.dp else 12.dp, end = 15.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            OTGlassButton(G.Back, t("Назад", "Back"), onBack)
            Gap(10)
        }
        val narrow = LocalWindowInfo.current.containerSize.width / LocalDensity.current.density < 320 * LocalDensity.current.fontScale
        Label(title, if (onBack != null) 22 else if (narrow) 27 else 34, 700, modifier = Modifier.weight(1f), lines = 2)
        actions()
    }
}

@Composable
fun OTGlassSwitch(value: Boolean, label: String, change: (Boolean) -> Unit) {
    val x by animateFloatAsState(if (value) 1f else 0f, spring(.66f, 520f), label = "switch")
    val bg by animateColorAsState(if (value) ink.accent else ink.sub.copy(.38f), label = "rail")
    Box(Modifier.size(54.dp, 48.dp).semantics {
        contentDescription = label; toggleableState = androidx.compose.ui.state.ToggleableState(value)
    }.pressable { change(!value) }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(52.dp, 31.dp).background(bg, CircleShape).padding(3.dp)) {
            Box(Modifier.offset { IntOffset((x * 21).dp.roundToPx(), 0) }.size(25.dp).shadow(3.dp, CircleShape).background(Color.White))
        }
    }
}

@Composable
fun OTGlassSlider(value: Float, name: String, modifier: Modifier = Modifier, color: Color = ink.text,
                  commit: (Float) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val fraction = (drag ?: value).coerceIn(0f, 1f)
    val height by animateDpAsState(if (drag == null) 6.dp else 12.dp, spring(.65f, 650f), label = "slider")
    val send by rememberUpdatedState(commit)
    Box(modifier.height(42.dp).semantics {
        contentDescription = name
        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        setProgress { send(it.coerceIn(0f, 1f)); true }
    }.pointerInput(Unit) {
        detectTapGestures { send((it.x / size.width).coerceIn(0f, 1f)) }
    }.pointerInput(Unit) {
        detectHorizontalDragGestures(
            onDragStart = { drag = (it.x / size.width).coerceIn(0f, 1f) },
            onDragEnd = { drag?.let(send); drag = null },
            onDragCancel = { drag = null }
        ) { change, _ -> drag = (change.position.x / size.width).coerceIn(0f, 1f) }
    }, contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(height).clip(CircleShape).background(color.copy(.23f))) {
            Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(color, CircleShape))
        }
    }
}

@Composable
fun OTGlassSearchBar(value: String, placeholder: String, set: (String) -> Unit) {
    Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
        .clip(CircleShape).background(ink.lift).padding(start = 16.dp, end = 5.dp).heightIn(min = 50.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(G.Search, 21, ink.sub)
        Gap(9)
        BasicTextField(value, set, Modifier.weight(1f).semantics { contentDescription = placeholder },
            singleLine = true, cursorBrush = SolidColor(ink.accent),
            textStyle = TextStyle(color = ink.text, fontSize = 17.sp, fontFamily = ink.font),
            decorationBox = { if (value.isEmpty()) Label(placeholder, 16, color = ink.sub); it() })
        if (value.isNotEmpty()) Action(G.X, t("Очистить", "Clear"), 18) { set("") }
    }
}

@Composable
fun OTGlassSegmentedControl(options: List<String>, index: Int, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().background(ink.lift, CircleShape).padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { i, option ->
            val fill by animateColorAsState(if (i == index) ink.text.copy(.14f) else Color.Transparent, label = "segment")
            Box(Modifier.weight(1f).clip(CircleShape).background(fill).pressable { select(i) }
                .heightIn(min = 42.dp).padding(horizontal = 3.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
                Label(option, 14, if (i == index) 600 else 400, lines = 2, align = TextAlign.Center)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OTGlassSheet(dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ink.surface, contentColor = ink.text, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        dragHandle = { Box(Modifier.padding(vertical = 13.dp).size(40.dp, 5.dp).background(ink.sub.copy(.48f), CircleShape)) },
        content = content)
}

@Composable fun OTGlassDialog(dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        OTGlassSurface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp)) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
        }
    }
}

@Composable fun OTGlassToast(message: String, modifier: Modifier) {
    AnimatedVisibility(message.isNotEmpty(), modifier, enter = fadeIn() + scaleIn(initialScale = .9f), exit = fadeOut()) {
        OTGlassSurface(shape = RoundedCornerShape(22.dp)) {
            Label(message, 15, 500, modifier = Modifier.padding(vertical = 14.dp, horizontal = 20.dp), lines = 4)
        }
    }
}
