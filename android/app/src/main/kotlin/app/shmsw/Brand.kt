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

// =====================================================================================================
// Identity: three bars (blue / white / orange) on navy = a voice waveform = the assistant listening.
// The bars are the only decoration in the app: they are the logo, the "thinking" indicator and the empty-state mark.
// =====================================================================================================
object Brand {
    val Navy = Color(0xFF0D1C45)
    val Deep = Color(0xFF070F2B)
    val Blue = Color(0xFF2D92D8)
    val Orange = Color(0xFFF37A29)
    val Paper = Color(0xFFF3F5FB)
    val Ok = Color(0xFF1F9D6B)
    val Warn = Color(0xFFD98A00)
    val Danger = Color(0xFFD93025)
}

private val LightScheme = lightColorScheme(
    primary = Brand.Orange, onPrimary = Brand.Navy, secondary = Brand.Blue, onSecondary = Color.White,
    background = Brand.Paper, onBackground = Brand.Navy, surface = Color.White, onSurface = Brand.Navy,
    surfaceVariant = Color(0xFFE7ECF8), onSurfaceVariant = Color(0xFF4A5678), outline = Color(0xFFC3CBE0),
    primaryContainer = Brand.Navy, onPrimaryContainer = Color.White, secondaryContainer = Color(0xFFDCEBFA), onSecondaryContainer = Brand.Navy,
    error = Color(0xFFC62828),
)
private val DarkScheme = darkColorScheme(
    primary = Brand.Orange, onPrimary = Brand.Navy, secondary = Brand.Blue, onSecondary = Brand.Deep,
    background = Brand.Deep, onBackground = Color(0xFFE9EEFF), surface = Color(0xFF0F1A42), onSurface = Color(0xFFE9EEFF),
    surfaceVariant = Color(0xFF18265A), onSurfaceVariant = Color(0xFFB4BFE0), outline = Color(0xFF34437A),
    primaryContainer = Color(0xFF1B3F85), onPrimaryContainer = Color.White, secondaryContainer = Color(0xFF173A63), onSecondaryContainer = Color(0xFFE9EEFF),
)

private val AppTypography = Typography().let { t ->
    // No letter-spacing anywhere: it breaks Arabic letter joining.
    fun TextStyle.w(weight: FontWeight, size: Float? = null) = copy(fontWeight = weight, letterSpacing = 0.sp, fontSize = size?.sp ?: fontSize)
    t.copy(
        headlineLarge = t.headlineLarge.w(FontWeight.Bold), headlineMedium = t.headlineMedium.w(FontWeight.Bold),
        titleLarge = t.titleLarge.w(FontWeight.Bold), titleMedium = t.titleMedium.w(FontWeight.SemiBold),
        bodyLarge = t.bodyLarge.w(FontWeight.Normal, 16f).copy(lineHeight = 25.sp), bodyMedium = t.bodyMedium.w(FontWeight.Normal).copy(lineHeight = 22.sp),
        labelLarge = t.labelLarge.w(FontWeight.SemiBold), labelMedium = t.labelMedium.w(FontWeight.Medium),
    )
}

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ShmswTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkScheme else LightScheme, typography = AppTypography, shapes = AppShapes, content = content)
}

/** True when the user turned animations off in system settings: every animation here then becomes a plain state change. */
@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    return remember { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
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
