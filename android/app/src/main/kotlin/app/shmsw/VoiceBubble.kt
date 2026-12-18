package app.shmsw

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import kotlin.math.sin

/**
 * The big listening button: it grows out of the mic, sits bottom-centre and its three logo bars + ring follow the voice
 * ([Orb.level] is fed by the cloud recorder and by the phone recognizer). Tap it to stop.
 */
@Composable
fun VoiceBubble(listening: Boolean, hint: String, onStop: () -> Unit) {
    if (!listening) return
    val reduced = rememberReducedMotion()
    val grow = remember { Animatable(0.4f) }
    LaunchedEffect(Unit) { grow.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 220f)) }
    var lv by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) { while (true) { lv = Orb.level; delay(45) } }
    val smooth by animateFloatAsState(lv, tween(90), label = "lv")
    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(reduced) { if (!reduced) while (true) { t += 0.12f; delay(40) } }
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { 120.dp.roundToPx() }

    Popup(alignment = Alignment.BottomCenter, offset = IntOffset(0, -px), properties = PopupProperties(focusable = false)) {
        Column(Modifier.scale(grow.value), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(132.dp).clip(CircleShape).clickable { onStop() }
                    .semantics { contentDescription = "إيقاف الاستماع" },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val c = center; val r = size.minDimension / 2
                    drawCircle(Brand.Orange.copy(alpha = 0.18f + 0.25f * smooth), radius = r * (0.78f + 0.22f * smooth))
                    drawCircle(Brand.Blue.copy(alpha = 0.12f + 0.2f * smooth), radius = r * (0.66f + 0.2f * smooth + 0.03f * sin(t)))
                    drawCircle(Brand.Navy, radius = r * 0.56f)
                    // the three logo bars: heights follow the voice, each bar a little out of phase
                    val w = r * 0.13f; val gap = r * 0.2f; val base = r * 0.42f
                    val cols = listOf(Brand.Blue, Color.White, Brand.Orange)
                    val amp = listOf(0.7f, 1f, 0.8f)
                    cols.forEachIndexed { i, col ->
                        val wob = if (reduced) 0f else 0.12f * sin(t * (1.3f + i * 0.4f) + i)
                        val h = (base * (0.45f + amp[i] * (0.25f + 0.95f * smooth) + wob)).coerceIn(w, r * 1.0f)
                        val x = c.x + (i - 1) * gap - w / 2
                        drawRoundRect(col, Offset(x, c.y - h / 2), Size(w, h), CornerRadius(w / 2))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                hint.ifBlank { "أسمعك… تكلّم الآن (اضغط للإيقاف)" },
                Modifier.clip(CircleShape).background(Brand.Navy.copy(alpha = 0.92f)).padding(horizontal = 14.dp, vertical = 6.dp),
                color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2,
            )
        }
    }
}
