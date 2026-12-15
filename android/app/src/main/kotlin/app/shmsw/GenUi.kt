package app.shmsw

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

// =====================================================================================================
// Generative UI. The model may answer with a ```ui {json}``` block; the app draws it with its own native components.
// Only the fixed set below exists: no code, no HTML, no remote images. Text from the model is only ever drawn as text.
// Interactive pieces (buttons, chips, switches, sliders, inputs, choices, checklists) never act by themselves: they put a
// sentence into the composer and send it through the normal consent step, or open an https link the user tapped.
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
data class BChips(val items: List<UiAction>) : UiBlock()
data class BTable(val head: List<String>, val rows: List<List<String>>) : UiBlock()
data class UiStat(val label: String, val value: String, val delta: String)
data class BStats(val items: List<UiStat>) : UiBlock()
data class BTimeline(val items: List<UiItem>) : UiBlock()
data class BQuote(val v: String, val by: String) : UiBlock()
data class BCode(val v: String) : UiBlock()
object BDivider : UiBlock()
data class BRating(val label: String, val value: Float, val max: Int) : UiBlock()
data class BChecklist(val label: String, val items: List<String>, val say: String) : UiBlock()
data class BToggle(val label: String, val on: Boolean, val sayOn: String, val sayOff: String) : UiBlock()
data class BSlider(val label: String, val min: Float, val max: Float, val step: Float, val value: Float, val unit: String, val say: String) : UiBlock()
data class BInput(val label: String, val hint: String, val say: String, val button: String) : UiBlock()
data class BChoice(val label: String, val options: List<String>, val say: String) : UiBlock()
data class BCountdown(val label: String, val seconds: Int) : UiBlock()
data class BTabs(val tabs: List<Pair<String, List<UiBlock>>>) : UiBlock()
data class BAccordion(val title: String, val open: Boolean, val blocks: List<UiBlock>) : UiBlock()
data class BRing(val label: String, val pct: Int) : UiBlock()
data class BSpark(val label: String, val values: List<Double>, val unit: String) : UiBlock()
data class UiCard(val title: String?, val blocks: List<UiBlock>)

sealed class Seg {
    data class Md(val text: String) : Seg()
    data class Ui(val card: UiCard) : Seg()
}

object GenUi {
    private val RE = Regex("```ui\\s*\\n?(.*?)```", RegexOption.DOT_MATCHES_ALL)
    private const val MAX_TOTAL = 60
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
        val budget = intArrayOf(MAX_TOTAL)
        val blocks = blocks(root.optJSONArray("blocks"), 0, budget)
        if (blocks.isEmpty()) null else UiCard(s(root, "title", 120).ifBlank { null }, blocks)
    }.getOrNull()

    private fun blocks(arr: JSONArray?, depth: Int, budget: IntArray): List<UiBlock> {
        val out = ArrayList<UiBlock>()
        for (i in 0 until (arr?.length() ?: 0)) {
            if (budget[0] <= 0) break
            val b = arr!!.optJSONObject(i) ?: continue
            budget[0]--
            val blk: UiBlock? = when (b.optString("t")) {
                "text" -> BText(s(b, "v", 1200))
                "kv" -> BKv(rows(b.optJSONArray("rows")))
                "list" -> BList(items(b.optJSONArray("items")))
                "steps" -> BSteps(strs(b.optJSONArray("items")))
                "bars" -> BBars(s(b, "unit", 12), numRows(b.optJSONArray("rows")))
                "progress" -> BProgress(s(b, "label", 80), b.optInt("pct", 0).coerceIn(0, 100))
                "note" -> BNote(b.optString("tone").takeIf { it in setOf("info", "warn", "ok") } ?: "info", s(b, "v", 400))
                "actions" -> BActions(actions(b.optJSONArray("items"), allowUrl = true))
                "chips" -> BChips(actions(b.optJSONArray("items"), allowUrl = false))
                "table" -> BTable(strs(b.optJSONArray("head")).take(6), (0 until minOf(b.optJSONArray("rows")?.length() ?: 0, MAX_ROWS)).mapNotNull { r -> b.optJSONArray("rows")!!.optJSONArray(r)?.let { c -> (0 until minOf(c.length(), 6)).map { c.optString(it).take(120) } } })
                "stats" -> BStats(objs(b.optJSONArray("items")).take(4).map { UiStat(s(it, "label", 40), s(it, "value", 30), s(it, "delta", 20)) })
                "timeline" -> BTimeline(items(b.optJSONArray("items")))
                "quote" -> BQuote(s(b, "v", 500), s(b, "by", 60))
                "code" -> BCode(s(b, "v", 1500))
                "divider" -> BDivider
                "rating" -> BRating(s(b, "label", 60), b.optDouble("value", 0.0).toFloat(), b.optInt("max", 5).coerceIn(3, 10))
                "checklist" -> BChecklist(s(b, "label", 80), strs(b.optJSONArray("items")), s(b, "say", 200))
                "toggle" -> BToggle(s(b, "label", 80), b.optBoolean("on", false), s(b, "say_on", 200), s(b, "say_off", 200))
                "slider" -> {
                    val mn = b.optDouble("min", 0.0).toFloat(); val mx = b.optDouble("max", 100.0).toFloat().coerceAtLeast(mn + 1f)
                    BSlider(s(b, "label", 80), mn, mx, b.optDouble("step", 1.0).toFloat().coerceAtLeast((mx - mn) / 100f), b.optDouble("value", mn.toDouble()).toFloat().coerceIn(mn, mx), s(b, "unit", 10), s(b, "say", 200))
                }
                "input" -> BInput(s(b, "label", 80), s(b, "hint", 80), s(b, "say", 200), s(b, "button", 20).ifBlank { "إرسال" })
                "choice" -> BChoice(s(b, "label", 80), strs(b.optJSONArray("options")).take(8), s(b, "say", 200))
                "countdown" -> BCountdown(s(b, "label", 60), b.optInt("seconds", 60).coerceIn(1, 86400))
                "ring" -> BRing(s(b, "label", 60), b.optInt("pct", 0).coerceIn(0, 100))
                "spark" -> BSpark(s(b, "label", 60), (0 until minOf(b.optJSONArray("values")?.length() ?: 0, 60)).map { b.optJSONArray("values")!!.optDouble(it, 0.0) }.filter { it.isFinite() }, s(b, "unit", 10))
                "tabs" -> if (depth >= 1) null else BTabs(objs(b.optJSONArray("tabs")).take(5).map { t -> s(t, "title", 30) to blocks(t.optJSONArray("blocks"), depth + 1, budget) }.filter { it.second.isNotEmpty() })
                "accordion" -> if (depth >= 1) null else BAccordion(s(b, "title", 80), b.optBoolean("open", false), blocks(b.optJSONArray("blocks"), depth + 1, budget))
                else -> null
            }
            if (blk != null) out.add(blk)
        }
        return out
    }

    private fun objs(a: JSONArray?) = (0 until minOf(a?.length() ?: 0, MAX_ROWS)).mapNotNull { a!!.optJSONObject(it) }
    private fun strs(a: JSONArray?) = (0 until minOf(a?.length() ?: 0, MAX_ROWS)).map { a!!.optString(it).take(300) }.filter { it.isNotBlank() }
    private fun items(a: JSONArray?) = objs(a).map { UiItem(s(it, "title", 160), s(it, "sub", 240), s(it, "tag", 30)) }
    private fun rows(a: JSONArray?) = (0 until minOf(a?.length() ?: 0, MAX_ROWS)).mapNotNull { i -> a!!.optJSONArray(i)?.let { r -> r.optString(0).take(80) to r.optString(1).take(200) } }
    private fun numRows(a: JSONArray?) = (0 until minOf(a?.length() ?: 0, MAX_ROWS)).mapNotNull { i -> a!!.optJSONArray(i)?.let { r -> r.optString(0).take(60) to r.optDouble(1, 0.0).let { v -> if (v.isFinite() && v >= 0) v else 0.0 } } }
    private fun actions(a: JSONArray?, allowUrl: Boolean) = objs(a).mapNotNull { o ->
        val url = if (allowUrl) s(o, "url", 500).takeIf { it.startsWith("https://") } else null
        val say = s(o, "say", 200).takeIf { it.isNotBlank() }
        val label = s(o, "label", 40)
        if (label.isBlank() || (url == null && say == null)) null else UiAction(label, say, url)
    }.take(8)

    val PROMPT = """
واجهة مولّدة: عندما يكون الجواب بيانات منظمة أو يحتاج تفاعلاً، أضف بعد جملة قصيرة كتلة بهذا الشكل بالضبط، والتطبيق يرسمها بمكوناته:
```ui
{"title":"عنوان اختياري","blocks":[ ... ]}
```
الكتل المتاحة (حقل t):
عرض: text{v} · kv{rows:[[مفتاح,قيمة]]} · list{items:[{title,sub,tag}]} · steps{items:[..]} · bars{unit,rows:[[اسم,رقم]]} · progress{label,pct} · ring{label,pct} · spark{label,values:[..],unit} · stats{items:[{label,value,delta}]} · table{head:[..],rows:[[..]]} · timeline{items:[{title,sub,tag}]} · quote{v,by} · code{v} · rating{label,value,max} · note{tone:info|warn|ok,v} · divider · countdown{label,seconds}
تنظيم: tabs{tabs:[{title,blocks:[..]}]} · accordion{title,open,blocks:[..]}
تفاعل (كلها تضع جملة في خانة الرسالة وتُرسل بعد موافقة المستخدم، واكتب {v} حيث تريد القيمة المختارة): actions{items:[{label,say}|{label,url:"https://.."}]} · chips{items:[{label,say}]} · choice{label,options:[..],say} · toggle{label,on,say_on,say_off} · slider{label,min,max,step,value,unit,say} · input{label,hint,say,button} · checklist{label,items:[..],say}
حتى 60 كتلة. نصوص قصيرة. لا تضع أوامر أدوات داخلها. استعملها حين تفيد (مقارنة، خيارات، إعدادات، قوائم، خطوات، أرقام، اختيار من متعدد)، والكلام العادي يبقى كلاماً عادياً.
""".trimIndent()
}

// ------------------------------------------------------------------------------------------------ rendering

@Composable
private fun rememberTick(): () -> Unit {
    val h = LocalHapticFeedback.current
    return { if (Prefs.haptics) h.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
}

/** One block eases in after the one before it (only the first time the card appears). */
@Composable
private fun Reveal(index: Int, content: @Composable () -> Unit) {
    val reduced = rememberReducedMotion()
    var shown by rememberSaveable { mutableStateOf(reduced) }
    LaunchedEffect(Unit) { if (!shown) { delay((index.coerceAtMost(8) * 70).toLong()); shown = true } }
    AnimatedVisibility(shown, enter = if (reduced) androidx.compose.animation.EnterTransition.None else fadeIn(tween(240)) + slideInVertically(tween(300)) { it / 8 }) { content() }
}

@Composable
fun GenUiCard(card: UiCard, onSay: (String) -> Unit) {
    // no box: the content owns the width; a 3dp rule on the start edge marks it as generated
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            card.title?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            card.blocks.forEachIndexed { i, b -> Reveal(i) { RenderBlock(b, onSay) } }
        }
    }
}

private fun fill(say: String, v: String) = if (say.contains("{v}")) say.replace("{v}", v) else "$say $v".trim()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenderBlock(b: UiBlock, onSay: (String) -> Unit) {
    val ctx = LocalContext.current
    val tick = rememberTick()
    val cs = MaterialTheme.colorScheme
    val say: (String) -> Unit = { tick(); onSay(it) }
    when (b) {
        is BText -> Text(b.v, style = MaterialTheme.typography.bodyMedium)
        is BKv -> Column {
            b.rows.forEachIndexed { i, (k, v) ->
                if (i > 0) HorizontalDivider(color = cs.outline.copy(alpha = 0.6f))
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(k, Modifier.weight(0.45f), color = cs.onSurfaceVariant, fontSize = 14.sp)
                    Text(v, Modifier.weight(0.55f), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
        }
        is BList -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            b.items.forEach {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(it.title, fontWeight = FontWeight.SemiBold)
                        if (it.sub.isNotBlank()) Text(it.sub, fontSize = 13.sp, color = cs.onSurfaceVariant)
                    }
                    if (it.tag.isNotBlank()) StatusPill(it.tag)
                }
            }
        }
        is BSteps -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            b.items.forEachIndexed { i, t ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(24.dp).clip(CircleShape).background(cs.primaryContainer), contentAlignment = Alignment.Center) { Text("${i + 1}", color = cs.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    Spacer(Modifier.width(10.dp))
                    Text(t, Modifier.weight(1f).padding(top = 2.dp))
                }
            }
        }
        is BBars -> {
            val max = (b.rows.maxOfOrNull { it.second } ?: 0.0).coerceAtLeast(0.0001)
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                b.rows.forEach { (label, v) ->
                    val reduced = rememberReducedMotion()
                    var go by remember { mutableStateOf(reduced) }
                    LaunchedEffect(Unit) { go = true }
                    val frac by animateFloatAsState(if (go) (v / max).toFloat() else 0f, tween(700), label = "bar")
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, fontSize = 13.sp)
                            Text(num(v) + if (b.unit.isNotBlank()) " ${b.unit}" else "", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.height(3.dp))
                        Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(cs.outline.copy(alpha = 0.5f))) {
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
                LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().height(8.dp).clip(CircleShape), color = cs.primary, trackColor = cs.outline.copy(alpha = 0.5f))
            }
        }
        is BNote -> {
            val (c, g) = when (b.tone) { "warn" -> Brand.Warn to "⚠"; "ok" -> Brand.Ok to "✓"; else -> Brand.Blue to "ℹ" }
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.14f)).padding(10.dp), verticalAlignment = Alignment.Top) {
                Text(g, color = c, fontWeight = FontWeight.Bold); Spacer(Modifier.width(8.dp)); Text(b.v, fontSize = 14.sp)
            }
        }
        is BActions -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            b.items.forEachIndexed { idx, a ->
                val go = {
                    if (a.say != null) say(a.say)
                    else if (a.url != null) try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(a.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: ActivityNotFoundException) {}
                }
                val pad = PaddingValues(horizontal = 16.dp, vertical = 7.dp)
                if (idx == 0) Button(go, contentPadding = pad, colors = ButtonDefaults.buttonColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer)) { Text(a.label, fontSize = 13.sp) }
                else OutlinedButton(go, contentPadding = pad) { Text(a.label, fontSize = 13.sp) }
            }
        }
        is BChips -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            b.items.forEach { a -> AssistChip({ a.say?.let(say) }, { Text(a.label, fontSize = 13.sp) }, shape = RoundedCornerShape(50)) }
        }
        is BTable -> {
            val cols = maxOf(b.head.size, b.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
            val wide = cols > 3
            Column(if (wide) Modifier.horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()) {
                @Composable fun cell(t: String, head: Boolean, rowMod: Modifier) = Text(t, rowMod, fontSize = 13.sp, fontWeight = if (head) FontWeight.Bold else FontWeight.Normal, color = if (head) cs.onSurfaceVariant else cs.onSurface)
                if (b.head.isNotEmpty()) {
                    Row(Modifier.padding(vertical = 6.dp)) { for (c in 0 until cols) cell(b.head.getOrElse(c) { "" }, true, if (wide) Modifier.width(110.dp) else Modifier.weight(1f)) }
                    HorizontalDivider(color = cs.outline)
                }
                b.rows.forEachIndexed { i, r ->
                    Row(Modifier.padding(vertical = 8.dp)) { for (c in 0 until cols) cell(r.getOrElse(c) { "" }, false, if (wide) Modifier.width(110.dp) else Modifier.weight(1f)) }
                    if (i < b.rows.lastIndex) HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                }
            }
        }
        is BStats -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            b.items.forEach { st ->
                Column(Modifier.weight(1f)) {
                    CountUp(st.value)
                    Text(st.label, fontSize = 12.sp, color = cs.onSurfaceVariant)
                    if (st.delta.isNotBlank()) Text(st.delta, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (st.delta.trim().startsWith("-") || st.delta.trim().startsWith("−")) cs.error else Brand.Ok)
                }
            }
        }
        is BTimeline -> Column {
            b.items.forEachIndexed { i, it ->
                Row(Modifier.height(IntrinsicSize.Min)) {
                    Column(Modifier.width(16.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(cs.primary))
                        if (i < b.items.lastIndex) Box(Modifier.width(2.dp).weight(1f).background(cs.outline))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f).padding(bottom = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(it.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); if (it.tag.isNotBlank()) StatusPill(it.tag) }
                        if (it.sub.isNotBlank()) Text(it.sub, fontSize = 13.sp, color = cs.onSurfaceVariant)
                    }
                }
            }
        }
        is BQuote -> Column {
            Text("“${b.v}”", fontSize = 17.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium)
            if (b.by.isNotBlank()) Text("— ${b.by}", fontSize = 13.sp, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        is BCode -> {
            val clip = LocalClipboardManager.current
            Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceVariant) {
                Column(Modifier.padding(12.dp)) {
                    Text(b.v, Modifier.horizontalScroll(rememberScrollState()), style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, textDirection = TextDirection.Ltr))
                    TextButton({ tick(); clip.setText(AnnotatedString(b.v)) }, contentPadding = PaddingValues(0.dp)) { Text("نسخ", fontSize = 13.sp) }
                }
            }
        }
        BDivider -> HorizontalDivider(color = cs.outline)
        is BRating -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text(b.label, Modifier.weight(1f), fontSize = 14.sp)
            for (i in 1..b.max) Text("★", color = if (i <= Math.round(b.value)) cs.primary else cs.outline, fontSize = 18.sp)
            Spacer(Modifier.width(6.dp)); Text(num(b.value.toDouble()), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        is BChecklist -> {
            val checked = remember { mutableStateListOf<Boolean>().apply { repeat(b.items.size) { add(false) } } }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (b.label.isNotBlank()) Text(b.label, fontWeight = FontWeight.SemiBold)
                b.items.forEachIndexed { i, t ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { tick(); checked[i] = !checked[i] }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked[i], { tick(); checked[i] = it }, colors = CheckboxDefaults.colors(checkedColor = cs.primary, checkmarkColor = cs.onPrimary))
                        Text(t, Modifier.weight(1f), textDecoration = if (checked[i]) TextDecoration.LineThrough else null, color = if (checked[i]) cs.onSurfaceVariant else cs.onSurface)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${checked.count { it }} من ${b.items.size}", fontSize = 12.sp, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
                    if (b.say.isNotBlank()) TextButton({ say(fill(b.say, b.items.filterIndexed { i, _ -> checked[i] }.joinToString("، ").ifBlank { "لا شيء" })) }) { Text("تم") }
                }
            }
        }
        is BToggle -> {
            var on by remember { mutableStateOf(b.on) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(b.label, Modifier.weight(1f))
                Switch(on, { on = it; val s = if (it) b.sayOn else b.sayOff; if (s.isNotBlank()) say(s) else tick() },
                    colors = SwitchDefaults.colors(checkedTrackColor = cs.primary, checkedThumbColor = Color.White, uncheckedTrackColor = cs.outline, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent, checkedBorderColor = Color.Transparent))
            }
        }
        is BSlider -> {
            var v by remember { mutableStateOf(b.value) }
            val steps = (((b.max - b.min) / b.step).toInt() - 1).coerceIn(0, 99)
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(b.label); Text(num(v.toDouble()) + if (b.unit.isNotBlank()) " ${b.unit}" else "", fontWeight = FontWeight.Bold) }
                Slider(v, { v = it }, valueRange = b.min..b.max, steps = steps, colors = SliderDefaults.colors(thumbColor = cs.primary, activeTrackColor = cs.primary, inactiveTrackColor = cs.outline))
                if (b.say.isNotBlank()) TextButton({ say(fill(b.say, num(v.toDouble()))) }, contentPadding = PaddingValues(0.dp)) { Text("تطبيق", fontSize = 13.sp) }
            }
        }
        is BInput -> {
            var t by remember { mutableStateOf("") }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(t, { t = it.take(300) }, Modifier.fillMaxWidth(), label = { Text(b.label.ifBlank { "اكتب هنا" }) }, placeholder = { if (b.hint.isNotBlank()) Text(b.hint) }, maxLines = 3, shape = RoundedCornerShape(16.dp))
                Button({ say(fill(b.say, t.trim())) }, enabled = t.isNotBlank(), shape = RoundedCornerShape(14.dp)) { Text(b.button) }
            }
        }
        is BChoice -> {
            var sel by remember { mutableStateOf(-1) }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (b.label.isNotBlank()) Text(b.label, fontWeight = FontWeight.SemiBold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    b.options.forEachIndexed { i, o ->
                        FilterChip(sel == i, { sel = i; if (b.say.isNotBlank()) say(fill(b.say, o)) else tick() }, { Text(o, fontSize = 13.sp) }, shape = RoundedCornerShape(50),
                            colors = FilterChipDefaults.filterChipColors(selectedContainerColor = cs.primary, selectedLabelColor = cs.onPrimary))
                    }
                }
            }
        }
        is BCountdown -> {
            var left by remember { mutableStateOf(b.seconds) }
            var run by remember { mutableStateOf(true) }
            LaunchedEffect(run) { while (run && left > 0) { delay(1000); left-- } }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(b.label, fontSize = 13.sp, color = cs.onSurfaceVariant)
                Text(clock(left), fontSize = 34.sp, fontWeight = FontWeight.Bold, style = TextStyle(textDirection = TextDirection.Ltr))
                LinearProgressIndicator(progress = { left.toFloat() / b.seconds }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = cs.primary, trackColor = cs.outline.copy(alpha = 0.5f))
                Row { TextButton({ tick(); run = !run }, enabled = left > 0) { Text(if (run) "إيقاف مؤقت" else "متابعة") }; TextButton({ tick(); left = b.seconds; run = true }) { Text("إعادة") } }
            }
        }
        is BTabs -> {
            var sel by remember { mutableStateOf(0) }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    b.tabs.forEachIndexed { i, (t, _) ->
                        FilterChip(sel == i, { tick(); sel = i }, { Text(t, fontSize = 13.sp) }, shape = RoundedCornerShape(50), colors = FilterChipDefaults.filterChipColors(selectedContainerColor = cs.primaryContainer, selectedLabelColor = cs.onPrimaryContainer))
                    }
                }
                AnimatedContent(sel, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "tab") { i ->
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { b.tabs.getOrNull(i)?.second?.forEach { RenderBlock(it, onSay) } }
                }
            }
        }
        is BAccordion -> {
            var open by remember { mutableStateOf(b.open) }
            val rot by animateFloatAsState(if (open) 90f else 0f, tween(200), label = "chev")
            Column(Modifier.animateContentSize()) {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { tick(); open = !open }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(b.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text("›", fontSize = 22.sp, modifier = Modifier.rotate(rot), color = cs.onSurfaceVariant)
                }
                AnimatedVisibility(open, enter = expandVertically(tween(220)) + fadeIn(), exit = shrinkVertically(tween(180)) + fadeOut()) {
                    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { b.blocks.forEach { RenderBlock(it, onSay) } }
                }
            }
        }
        is BRing -> {
            val p by animateFloatAsState(b.pct / 100f, tween(800), label = "ring")
            val track = cs.outline; val col = cs.primary
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val w = 8.dp.toPx()
                        drawArc(track, 0f, 360f, false, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), style = Stroke(w))
                        drawArc(col, -90f, 360f * p, false, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
                    }
                    Text("${b.pct}%", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(14.dp)); Text(b.label, Modifier.weight(1f))
            }
        }
        is BSpark -> if (b.values.size >= 2) {
            val line = Brand.Blue; val dot = cs.primary
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(b.label, fontSize = 13.sp, color = cs.onSurfaceVariant)
                    Text(num(b.values.last()) + if (b.unit.isNotBlank()) " ${b.unit}" else "", fontWeight = FontWeight.Bold)
                }
                Canvas(Modifier.fillMaxWidth().height(56.dp).padding(vertical = 6.dp)) {
                    val mn = b.values.min(); val mx = b.values.max(); val rng = (mx - mn).takeIf { it > 0 } ?: 1.0
                    fun pt(i: Int) = Offset(size.width * i / (b.values.size - 1), (size.height * (1 - (b.values[i] - mn) / rng)).toFloat())
                    val path = Path().apply { moveTo(pt(0).x, pt(0).y); for (i in 1 until b.values.size) lineTo(pt(i).x, pt(i).y) }
                    drawPath(path, line, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawCircle(dot, 4.dp.toPx(), pt(b.values.size - 1))
                }
            }
        }
    }
}

@Composable
private fun CountUp(value: String) {
    val target = value.replace(",", "").toDoubleOrNull()
    if (target == null) { Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold); return }
    val reduced = rememberReducedMotion()
    var go by remember { mutableStateOf(reduced) }
    LaunchedEffect(Unit) { go = true }
    val v by animateFloatAsState(if (go) target.toFloat() else 0f, tween(900), label = "count")
    val shown = if (value.contains('.')) String.format(Locale.US, "%.1f", v) else Math.round(v).toString()
    Text(shown, fontSize = 22.sp, fontWeight = FontWeight.Bold)
}

private fun num(v: Double) = if (v == Math.floor(v) && Math.abs(v) < 1e12) v.toLong().toString() else String.format(Locale.US, "%.2f", v)
private fun clock(s: Int) = if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s % 3600 / 60, s % 60) else String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
