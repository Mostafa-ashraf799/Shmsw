package app.shmsw

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

// =====================================================================================================
// Generative UI: the model may answer with a ```ui {json}``` block; the app draws it with its own native components.
// Only the fixed set below exists: no code, no HTML, no images or links fetched. Text from the model is only ever drawn as text.
// Buttons act only when the user taps: "say" puts the words in the composer (sent through the normal consent step),
// "url" opens an https link in the browser.
// =====================================================================================================

sealed class UiBlock
data class BText(val v: String) : UiBlock()
data class BKv(val rows: List<Pair<String, String>>) : UiBlock()
data class UiItem(val title: String, val sub: String, val tag: String)
data class BList(val items: List<UiItem>) : UiBlock()
data class BSteps(val items: List<String>) : UiBlock()
data class BBars(val unit: String, val rows: List<Pair<String, Double>>) : UiBlock()
data class BProgress(val label: String, val pct: Int) : UiBlock()
data class BNote(val tone: String, val v: String) : UiBlock()
data class UiAction(val label: String, val say: String?, val url: String?)
data class BActions(val items: List<UiAction>) : UiBlock()
data class UiCard(val title: String?, val blocks: List<UiBlock>)

sealed class Seg {
    data class Md(val text: String) : Seg()
    data class Ui(val card: UiCard) : Seg()
}

object GenUi {
    private val RE = Regex("```ui\\s*\\n?(.*?)```", RegexOption.DOT_MATCHES_ALL)
    private const val MAX_BLOCKS = 24
    private const val MAX_ROWS = 20

    /** Splits a reply into plain text and ui cards. A block that does not parse stays visible as text. */
    fun split(text: String): List<Seg> {
        val out = ArrayList<Seg>()
        var last = 0
        for (m in RE.findAll(text)) {
            text.substring(last, m.range.first).trim().takeIf { it.isNotEmpty() }?.let { out.add(Seg.Md(it)) }
            val card = parse(m.groupValues[1])
            if (card != null) out.add(Seg.Ui(card)) else out.add(Seg.Md(m.value))
            last = m.range.last + 1
        }
        text.substring(last).trim().takeIf { it.isNotEmpty() }?.let { out.add(Seg.Md(it)) }
        return out
    }

    private fun s(o: JSONObject, k: String, max: Int = 400) = if (o.isNull(k)) "" else o.optString(k).take(max)

    fun parse(json: String): UiCard? = runCatching {
        val root = JSONObject(json.trim())
        val arr = root.optJSONArray("blocks") ?: return null
        val blocks = ArrayList<UiBlock>()
        for (i in 0 until minOf(arr.length(), MAX_BLOCKS)) {
            val b = arr.optJSONObject(i) ?: continue
            when (b.optString("t")) {
                "text" -> blocks.add(BText(s(b, "v", 1200)))
                "kv" -> blocks.add(BKv(rows(b.optJSONArray("rows")).map { it.first to it.second }))
                "list" -> blocks.add(BList(objs(b.optJSONArray("items")).map { UiItem(s(it, "title", 160), s(it, "sub", 240), s(it, "tag", 30)) }))
                "steps" -> blocks.add(BSteps(strs(b.optJSONArray("items"))))
                "bars" -> blocks.add(BBars(s(b, "unit", 12), numRows(b.optJSONArray("rows"))))
                "progress" -> blocks.add(BProgress(s(b, "label", 80), b.optInt("pct", 0).coerceIn(0, 100)))
                "note" -> blocks.add(BNote(b.optString("tone").takeIf { it in setOf("info", "warn", "ok") } ?: "info", s(b, "v", 400)))
                "actions" -> blocks.add(BActions(objs(b.optJSONArray("items")).mapNotNull { a ->
                    val url = s(a, "url", 500).takeIf { it.startsWith("https://") }
                    val say = s(a, "say", 200).takeIf { it.isNotBlank() }
                    val label = s(a, "label", 40)
                    if (label.isBlank() || (url == null && say == null)) null else UiAction(label, say, url)
                }.take(6)))
            }
        }
        if (blocks.isEmpty()) null else UiCard(s(root, "title", 120).ifBlank { null }, blocks)
    }.getOrNull()

    private fun objs(a: JSONArray?) = (0 until minOf(a?.length() ?: 0, MAX_ROWS)).mapNotNull { a!!.optJSONObject(it) }
    private fun strs(a: JSONArray?) = (0 until minOf(a?.length() ?: 0, MAX_ROWS)).map { a!!.optString(it).take(300) }.filter { it.isNotBlank() }
    private fun rows(a: JSONArray?) = (0 until minOf(a?.length() ?: 0, MAX_ROWS)).mapNotNull { i -> a!!.optJSONArray(i)?.let { r -> r.optString(0).take(80) to r.optString(1).take(200) } }
    private fun numRows(a: JSONArray?) = (0 until minOf(a?.length() ?: 0, MAX_ROWS)).mapNotNull { i -> a!!.optJSONArray(i)?.let { r -> r.optString(0).take(60) to r.optDouble(1, 0.0).let { v -> if (v.isFinite() && v >= 0) v else 0.0 } } }

    val PROMPT = """
واجهة مولّدة: عندما يكون الجواب بيانات منظمة (مقارنة، قائمة، جدول، خطوات، أرقام، نتائج بحث، جدول زمني) أضف بعد جملة قصيرة كتلة بهذا الشكل بالضبط، والتطبيق يرسمها بمكوناته:
```ui
{"title":"عنوان اختياري","blocks":[
 {"t":"text","v":"فقرة"},
 {"t":"kv","rows":[["الاسم","القيمة"]]},
 {"t":"list","items":[{"title":"..","sub":"..","tag":"وسم قصير"}]},
 {"t":"steps","items":["خطوة","خطوة"]},
 {"t":"bars","unit":"وحدة","rows":[["اسم",12],["اسم",30]]},
 {"t":"progress","label":"..","pct":60},
 {"t":"note","tone":"info|warn|ok","v":".."},
 {"t":"actions","items":[{"label":"زر","say":"نص يُكتب في خانة الرسالة"},{"label":"فتح","url":"https://.."}]}
]}
```
حتى 24 كتلة، وكل نص قصير. لا تضع أوامر أدوات داخلها. استعملها عندما تفيد فقط، والكلام العادي يبقى كلاماً عادياً.
""".trimIndent()
}

// ------------------------------------------------------------------------------------------------ rendering

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GenUiCard(card: UiCard, onSay: (String) -> Unit) {
    val ctx = LocalContext.current
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            card.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            card.blocks.forEach { b ->
                when (b) {
                    is BText -> Text(b.v, style = MaterialTheme.typography.bodyMedium)
                    is BKv -> Column {
                        b.rows.forEachIndexed { i, (k, v) ->
                            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(k, Modifier.weight(0.45f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                                Text(v, Modifier.weight(0.55f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            }
                        }
                    }
                    is BList -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        b.items.forEach { it ->
                            Row(verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1f)) {
                                    Text(it.title, fontWeight = FontWeight.SemiBold)
                                    if (it.sub.isNotBlank()) Text(it.sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (it.tag.isNotBlank()) Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                                    Text(it.tag, Modifier.padding(horizontal = 10.dp, vertical = 3.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }
                        }
                    }
                    is BSteps -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {   // numbered: this content really is a sequence
                        b.items.forEachIndexed { i, t ->
                            Row(verticalAlignment = Alignment.Top) {
                                Box(Modifier.size(24.dp).clip(CircleShape).background(Brand.Navy), contentAlignment = Alignment.Center) { Text("${i + 1}", color = androidx.compose.ui.graphics.Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                                Spacer(Modifier.width(10.dp))
                                Text(t, Modifier.weight(1f).padding(top = 2.dp))
                            }
                        }
                    }
                    is BBars -> {
                        val max = (b.rows.maxOfOrNull { it.second } ?: 0.0).coerceAtLeast(0.0001)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            b.rows.forEach { (label, v) ->
                                val reduced = rememberReducedMotion()
                                var go by remember { mutableStateOf(reduced) }
                                LaunchedEffect(Unit) { go = true }
                                val frac by animateFloatAsState(if (go) (v / max).toFloat() else 0f, tween(700), label = "bar")
                                Column {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(label, fontSize = 13.sp)
                                        Text(trimNum(v) + if (b.unit.isNotBlank()) " ${b.unit}" else "", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))) {
                                        Box(Modifier.fillMaxWidth(frac.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(Brand.Blue))
                                    }
                                }
                            }
                        }
                    }
                    is BProgress -> {
                        val p by animateFloatAsState(b.pct / 100f, tween(600), label = "progress")
                        Column {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(b.label, fontSize = 13.sp); Text("${b.pct}%", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = Brand.Orange, trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
                        }
                    }
                    is BNote -> {
                        val (c, g) = when (b.tone) { "warn" -> Brand.Warn to "⚠"; "ok" -> Brand.Ok to "✓"; else -> Brand.Blue to "ℹ" }
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.14f)).padding(10.dp), verticalAlignment = Alignment.Top) {
                            Text(g, color = c, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(8.dp))
                            Text(b.v, fontSize = 14.sp)
                        }
                    }
                    is BActions -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        b.items.forEach { a ->
                            OutlinedButton({
                                if (a.say != null) onSay(a.say)
                                else if (a.url != null) try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: ActivityNotFoundException) {}
                            }, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) { Text(a.label, fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
    }
}

private fun trimNum(v: Double) = if (v == Math.floor(v) && v < 1e12) v.toLong().toString() else String.format(java.util.Locale.US, "%.2f", v)
