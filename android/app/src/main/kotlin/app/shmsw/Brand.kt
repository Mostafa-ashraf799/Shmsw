package app.shmsw

import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

// =====================================================================================================
// Identity: three bars (blue / white / orange) on navy = a voice waveform = the assistant listening.
// The bars are the only decoration in the app: they are the logo, the "thinking" indicator and the empty-state mark.
// =====================================================================================================
object Brand {
    val Navy = Color(0xFF0D1C45)
    val Deep = Color(0xFF070F2B)
    val Blue = Color(0xFF2D92D8)
    val Orange = Color(0xFFF37A29)
    val Paper = Color(0xFFF4F1EC)
    val Canvas = Color(0xFFFBFAF7)
    val Chip = Color(0xFFECE8E0)
    val Line = Color(0xFFE2DED5)
    val Ok = Color(0xFF1F9D6B)
    val Warn = Color(0xFFD98A00)
    val Danger = Color(0xFFD93025)
}

private val LightScheme = lightColorScheme(
    primary = Brand.Orange, onPrimary = Brand.Navy, secondary = Brand.Blue, onSecondary = Color.White,
    background = Brand.Paper, onBackground = Brand.Navy, surface = Brand.Canvas, onSurface = Brand.Navy,
    surfaceVariant = Brand.Chip, onSurfaceVariant = Color(0xFF55607F), outline = Brand.Line, outlineVariant = Brand.Line,
    primaryContainer = Brand.Navy, onPrimaryContainer = Color.White, secondaryContainer = Brand.Chip, onSecondaryContainer = Brand.Navy,
    error = Color(0xFFB3322F), errorContainer = Color(0xFFFBE5E4), onErrorContainer = Color(0xFFB3322F),
    surfaceContainerHighest = Brand.Chip, surfaceContainer = Brand.Canvas, surfaceContainerLow = Brand.Canvas,
)
private val DarkScheme = darkColorScheme(
    primary = Brand.Orange, onPrimary = Brand.Navy, secondary = Brand.Blue, onSecondary = Brand.Deep,
    background = Brand.Deep, onBackground = Color(0xFFEAF0FF), surface = Color(0xFF0A1538), onSurface = Color(0xFFEAF0FF),
    surfaceVariant = Color(0xFF122150), onSurfaceVariant = Color(0xFF9FB0DA), outline = Color(0xFF1B2A5E), outlineVariant = Color(0xFF1B2A5E),
    primaryContainer = Color(0xFF1B3F85), onPrimaryContainer = Color.White, secondaryContainer = Color(0xFF122150), onSecondaryContainer = Color(0xFFEAF0FF),
    error = Color(0xFFFF9B96), errorContainer = Color(0xFF4A1A1F), onErrorContainer = Color(0xFFFF9B96),
    surfaceContainerHighest = Color(0xFF122150), surfaceContainer = Color(0xFF0A1538), surfaceContainerLow = Color(0xFF0A1538),
)

private val Plex = FontFamily(
    Font(R.font.ibm_plex_arabic_regular, FontWeight.Normal), Font(R.font.ibm_plex_arabic_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_arabic_semibold, FontWeight.SemiBold), Font(R.font.ibm_plex_arabic_bold, FontWeight.Bold),
)

private val AppTypography = Typography().let { t ->
    // No letter-spacing anywhere: it breaks Arabic letter joining.
    fun TextStyle.w(weight: FontWeight, size: Float? = null) = copy(fontFamily = Plex, fontWeight = weight, letterSpacing = 0.sp, fontSize = size?.sp ?: fontSize)
    t.copy(
        displayLarge = t.displayLarge.copy(fontFamily = Plex), displayMedium = t.displayMedium.copy(fontFamily = Plex), displaySmall = t.displaySmall.copy(fontFamily = Plex),
        headlineSmall = t.headlineSmall.copy(fontFamily = Plex), titleSmall = t.titleSmall.copy(fontFamily = Plex),
        bodySmall = t.bodySmall.copy(fontFamily = Plex), labelSmall = t.labelSmall.copy(fontFamily = Plex),
        headlineLarge = t.headlineLarge.w(FontWeight.Bold), headlineMedium = t.headlineMedium.w(FontWeight.Bold),
        titleLarge = t.titleLarge.w(FontWeight.Bold), titleMedium = t.titleMedium.w(FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.w(FontWeight.Normal, 16f).copy(lineHeight = 29.sp), bodyMedium = t.bodyMedium.w(FontWeight.Normal).copy(lineHeight = 23.sp),
        labelLarge = t.labelLarge.w(FontWeight.SemiBold), labelMedium = t.labelMedium.w(FontWeight.Medium),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ShmswTheme(content: @Composable () -> Unit) {
    val dark = when (Prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val accent = when (Prefs.accent) {
        "blue" -> Brand.Blue; "green" -> Color(0xFF1F9D6B); "violet" -> Color(0xFF8B6CFF); "rose" -> Color(0xFFE1306C); else -> Brand.Orange
    }
    val on = if (accent.luminance() > 0.38f) Brand.Navy else Color.White
    val base = if (dark) DarkScheme else LightScheme
    val d = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale * Prefs.fontScale)) {
        MaterialTheme(colorScheme = base.copy(primary = accent, onPrimary = on), typography = AppTypography, shapes = AppShapes, content = content)
    }
}

/** True when the user turned animations off in system settings: every animation here then becomes a plain state change. */
@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    return Prefs.motion == "off" || remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

// bar geometry in the logo's 0..1000 tile space (taken from the supplied artwork)
private class BarSpec(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val color: Color)
private val BARS = listOf(
    BarSpec(274f, 400.3f, 373.7f, 600.4f, Brand.Blue),
    BarSpec(452.7f, 244.8f, 552.5f, 756.5f, Color.White),
    BarSpec(630.8f, 336.1f, 731.2f, 665.8f, Brand.Orange),
)

/**
 * The logo tile. [intro] plays the bars rising one after another; [alive] keeps them gently breathing
 * (used on the empty state and the sign-in screen).
 */
@Composable
fun LogoMark(size: Dp, modifier: Modifier = Modifier, intro: Boolean = false, alive: Boolean = false) {
    val reduced = rememberReducedMotion()
    val rise = remember { List(3) { Animatable(if (intro && !reduced) 0f else 1f) } }
    if (intro && !reduced) LaunchedEffect(Unit) {
        rise.forEachIndexed { i, a -> launch { delay(i * 110L); a.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 180f)) } }
    }
    val breathe = if (alive && !reduced) rememberInfiniteTransition(label = "breathe") else null
    val phases = List(3) { i ->
        breathe?.animateFloat(0f, 1f, infiniteRepeatable(tween(1500 + i * 220, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b$i")
    }
    Canvas(modifier.size(size)) {
        val k = this.size.width / 1000f
        drawRoundRect(Brand.Navy, size = this.size, cornerRadius = CornerRadius(223f * k))
        BARS.forEachIndexed { i, b ->
            val w = (b.x1 - b.x0) * k
            val h = (b.y1 - b.y0) * k
            val wob = 1f + 0.07f * (phases[i]?.value ?: 0f)
            val cy = (b.y0 + b.y1) / 2f * k
            val hh = h * rise[i].value.coerceAtLeast(0.001f) * wob
            drawRoundRect(b.color, topLeft = Offset(b.x0 * k, cy - hh / 2f), size = Size(w, hh), cornerRadius = CornerRadius(w / 2f))
        }
    }
}

/** Three-bar equalizer: moving while the assistant works or listens, still bars when idle. */
@Composable
fun Bars(active: Boolean, modifier: Modifier = Modifier, height: Dp = 16.dp, colors: List<Color> = listOf(Brand.Blue, Brand.Orange, Brand.Blue)) {
    val reduced = rememberReducedMotion()
    val t = rememberInfiniteTransition(label = "bars")
    val fr = List(3) { i ->
        if (active && !reduced) t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(520 + i * 130, easing = FastOutSlowInEasing), RepeatMode.Reverse, StartOffset(i * 120)), label = "bar$i")
        else null
    }
    Row(modifier.height(height), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val f = fr[i]?.value ?: listOf(0.55f, 1f, 0.7f)[i]
            Box(Modifier.width(4.dp).height(height * f).background(colors[i % colors.size], RoundedCornerShape(2.dp)))
        }
    }
}


// ------------------------------------------------------------------ shared pieces of the design

/** The card used everywhere: light surface, 1dp hairline, 22dp radius (no shadow: the hairline carries the edge). */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier, shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(content = content)
    }
}

/** Small status label: ok / off / plain. */
@Composable
fun StatusPill(text: String, kind: Int = 0) {
    val (bg, fg) = when (kind) {
        1 -> Brand.Ok.copy(alpha = 0.16f) to Brand.Ok
        2 -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = RoundedCornerShape(50), color = bg, contentColor = fg) { Text(text, Modifier.padding(horizontal = 10.dp, vertical = 3.dp), fontSize = 12.sp) }
}

/** Letter tile for an app/service, in its own brand colour. */
@Composable
fun AppTile(name: String, slug: String, size: Dp = 38.dp) {
    val c = when (slug) {
        "whatsapp" -> Color(0xFF25D366); "telegram" -> Color(0xFF229ED9); "youtube" -> Color(0xFFFF0033); "spotify" -> Color(0xFF1DB954)
        "maps" -> Color(0xFF34A853); "gmail" -> Color(0xFFEA4335); "instagram" -> Color(0xFFE1306C); "github" -> Color(0xFF24292F)
        "google_calendar", "google_drive" -> Color(0xFF4285F4); "notion" -> Color(0xFF111111); else -> Brand.Navy
    }
    Box(Modifier.size(size).background(c, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

/** Line icons drawn with the same 1.8 stroke as the preview. */
@Composable
fun Glyph(kind: String, color: Color, size: Dp = 26.dp) {
    Canvas(Modifier.size(size)) {
        val k = this.size.width / 24f
        val w = 1.8f * k
        val st = Stroke(w, cap = StrokeCap.Round)
        fun line(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(color, Offset(x0 * k, y0 * k), Offset(x1 * k, y1 * k), w, StrokeCap.Round)
        when (kind) {
            "camera" -> {
                drawRoundRect(color, Offset(3 * k, 8 * k), Size(18 * k, 11 * k), CornerRadius(2 * k), style = st)
                line(8f, 8f, 10f, 5f); line(10f, 5f, 14f, 5f); line(14f, 5f, 16f, 8f)
                drawCircle(color, 3.5f * k, Offset(12 * k, 13.5f * k), style = st)
            }
            "screen" -> {
                drawRoundRect(color, Offset(3 * k, 4 * k), Size(18 * k, 13 * k), CornerRadius(2 * k), style = st)
                line(8f, 21f, 16f, 21f); line(12f, 17f, 12f, 21f)
            }
        }
    }
}

/** Four corner brackets (scanner / camera framing). */
@Composable
fun CornerFrame(modifier: Modifier, color: Color, strokeDp: Dp = 4.dp, armDp: Dp = 34.dp) {
    Canvas(modifier) {
        val sw = strokeDp.toPx(); val a = armDp.toPx(); val w = size.width; val h = size.height
        fun l(x0: Float, y0: Float, x1: Float, y1: Float) = drawLine(color, Offset(x0, y0), Offset(x1, y1), sw, StrokeCap.Round)
        l(0f, 0f, a, 0f); l(0f, 0f, 0f, a); l(w, 0f, w - a, 0f); l(w, 0f, w, a)
        l(0f, h, a, h); l(0f, h, 0f, h - a); l(w, h, w - a, h); l(w, h, w, h - a)
    }
}

/** The quiet sound-wave behind the sign-in logo. */
@Composable
fun WaveBackdrop(modifier: Modifier = Modifier) {
    val reduced = rememberReducedMotion()
    val t = rememberInfiniteTransition(label = "wave")
    val ph by t.animateFloat(0f, (2 * PI).toFloat(), infiniteRepeatable(tween(7000, easing = LinearEasing)), label = "phase")
    val line = MaterialTheme.colorScheme.outline
    Canvas(modifier) {
        val n = 34; val step = size.width / n; val bw = 4.dp.toPx(); val d = density
        for (i in 0 until n) {
            val base = (18f + abs(sin(i * 0.7f) * 70f + sin(i * 0.23f) * 40f)) * d
            val k = if (reduced) 0.8f else 0.68f + 0.32f * sin(ph + i * 0.5f)
            val h = base * k
            val c = when { i % 7 == 0 -> Brand.Orange.copy(alpha = 0.7f); i % 5 == 0 -> Brand.Blue.copy(alpha = 0.6f); else -> line }
            drawRoundRect(c, Offset(i * step + (step - bw) / 2f, (size.height - h) / 2f), Size(bw, h), CornerRadius(bw / 2f))
        }
    }
}
