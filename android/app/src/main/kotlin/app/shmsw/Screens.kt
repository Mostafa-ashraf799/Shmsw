package app.shmsw

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date

@Composable
fun Page(vm: ChatViewModel, title: String, back: Screen = Screen.CHAT, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            TextButton({ vm.go(back) }) { Text("رجوع ›") }
        }
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), content = content)
    }
}

@Composable private fun Hint(t: String) = Text(t, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun HistoryScreen(vm: ChatViewModel) = Page(vm, "سجل المحادثات") {
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    var confirmAll by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Hint("محادثاتك محفوظة على هاتفك فقط ومشفّرة. اضغط على محادثة لمتابعتها.") }
        TextButton({ confirmAll = true }, enabled = vm.chatList.isNotEmpty()) { Text("مسح الكل") }
    }
    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("مسح كل المحادثات؟") }, text = { Text("لا يمكن التراجع عن هذا.") },
        confirmButton = { TextButton({ vm.clearChats(); confirmAll = false }) { Text("مسح") } },
        dismissButton = { TextButton({ confirmAll = false }) { Text("إلغاء") } },
    )
    if (vm.chatList.isEmpty()) Hint("لا توجد محادثات محفوظة بعد.")
    LazyColumn(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(vm.chatList, key = { it.id }) { c ->
            Panel(Modifier.fillMaxWidth().clickable { vm.openChat(c) }) {
                Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.title, maxLines = 2, fontWeight = FontWeight.Medium)
                        Hint("${fmt.format(Date(c.updated))} · ${c.msgs.count { !it.hidden }} رسالة")
                    }
                    TextButton({ vm.deleteChat(c) }) { Text("حذف") }
                }
            }
        }
    }
}

@Composable
fun MemoryScreen(vm: ChatViewModel) = Page(vm, "الذاكرة المحلية") {
    var text by remember { mutableStateOf("") }
    Hint("تُحفظ هنا على هاتفك فقط، مشفّرة. لا تُرسل للسحابة إلا إذا فعّلت ذلك من الإعدادات.")
    Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(text, { text = it.take(300) }, Modifier.weight(1f), placeholder = { Text("أضف معلومة…") }, singleLine = true)
        Spacer(Modifier.width(8.dp))
        Button({ vm.addMemory(text); text = "" }, enabled = text.isNotBlank()) { Text("حفظ") }
    }
    if (vm.memoryItems.isEmpty()) Hint("لا توجد عناصر محفوظة.")
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(vm.memoryItems, key = { it.id }) { m ->
            Panel(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.text, Modifier.weight(1f))
                    TextButton({ vm.deleteMemory(m.id) }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
}

private fun auditLabel(t: String) = when (t) {
    "sent_to_cloud" -> "أُرسل للسحابة"; "send_cancelled" -> "إلغاء إرسال"; "action_proposed" -> "خطوة مقترحة"
    "action_approved" -> "وافقت"; "action_rejected" -> "رفضت"; "action_done" -> "نُفّذ"; "action_failed" -> "فشل التنفيذ"
    "stop" -> "إيقاف طارئ"; "session_started" -> "بدء جلسة"; "routine_run" -> "تشغيل روتين"
    "reminder_shown" -> "تذكير ظهر"; "reminder_suppressed" -> "تذكير أُخفي"; else -> t
}

@Composable
fun LogScreen(vm: ChatViewModel) = Page(vm, "سجل العمليات") {
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Hint("ما طلبته، وما نُفّذ، وما شُورك مع السحابة. محفوظ على هاتفك فقط.") }
        TextButton(vm::clearLog, enabled = vm.auditItems.isNotEmpty()) { Text("مسح") }
    }
    if (vm.auditItems.isEmpty()) Hint("السجل فارغ.")
    LazyColumn(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(vm.auditItems) { e ->
            Panel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Hint("${auditLabel(e.type)} · ${fmt.format(Date(e.time))}")
                    Text(e.summary)
                }
            }
        }
    }
}

@Composable
fun CamerasScreen(vm: ChatViewModel) = Page(vm, "الكاميرات الخارجية", back = Screen.SETTINGS) {
    var name by remember { mutableStateOf("") }; var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }; var pass by remember { mutableStateOf("") }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Hint("أضف كاميرا IP بنفسك عبر رابط لقطة JPEG (مثل http://192.168.1.20/snapshot.jpg). لا تُستخدم إلا الكاميرات التي تضيفها هنا، وكلمة المرور تُحفظ مشفّرة. بعض الكاميرات لا تدعم هذه الطريقة (مثل RTSP فقط).")
    vm.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    LazyColumn(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(vm.cameras, key = { it.id }) { c ->
            Panel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(c.name, fontWeight = FontWeight.SemiBold)
                    Hint(if (c.lastOk == 0L) "لم يُختبر بعد" else "آخر اتصال ناجح: ${fmt.format(Date(c.lastOk))}")
                    Row { TextButton({ vm.testCamera(c) }) { Text("اختبار") }; TextButton({ vm.deleteCamera(c.id) }) { Text("حذف", color = MaterialTheme.colorScheme.error) } }
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("إضافة كاميرا", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("الاسم (مثل: المدخل)") }, singleLine = true)
                    OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("رابط اللقطة") }, singleLine = true)
                    OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text("المستخدم (اختياري)") }, singleLine = true)
                    OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("كلمة المرور (اختياري)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    Button({ vm.addCamera(name, url, user, pass); name = ""; url = ""; user = ""; pass = "" },
                        enabled = name.isNotBlank() && (url.startsWith("http://") || url.startsWith("https://"))) { Text("إضافة") }
                }
            }
        }
    }
}

@Composable
fun RemindersScreen(vm: ChatViewModel) = Page(vm, "التذكيرات والمبادرات", back = Screen.SETTINGS) {
    var text by remember { mutableStateOf("") }; var hh by remember { mutableStateOf("9") }; var mm by remember { mutableStateOf("0") }
    val fmt = remember { DateFormat.getTimeInstance(DateFormat.SHORT) }
    Hint("shmsw لا يبدأ محادثة من تلقاء نفسه إلا بقواعد تنشئها أنت هنا (أو تطلبها منه). إشعار فقط، ولا يفتح الميكروفون أو الكاميرا. تُطبَّق ساعات الهدوء وحد أقصى 5 إشعارات يومياً.")
    LazyColumn(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(vm.reminders, key = { it.id }) { r ->
            Panel(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(r.text); Hint("${if (r.daily) "يومياً" else "مرة واحدة"} · ${fmt.format(Date(r.at))}") }
                    TextButton({ vm.deleteReminder(r.id) }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("تذكير يومي جديد", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(text, { text = it.take(200) }, Modifier.fillMaxWidth(), label = { Text("النص") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(hh, { hh = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), label = { Text("الساعة (0-23)") }, singleLine = true)
                        OutlinedTextField(mm, { mm = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f), label = { Text("الدقيقة") }, singleLine = true)
                    }
                    Button({ vm.addDailyReminder(text, hh.toIntOrNull()?.coerceIn(0, 23) ?: 9, mm.toIntOrNull()?.coerceIn(0, 59) ?: 0); text = "" }, enabled = text.isNotBlank()) { Text("إضافة") }
                }
            }
        }
    }
}

@Composable
fun RoutinesScreen(vm: ChatViewModel) = Page(vm, "الروتينات", back = Screen.SETTINGS) {
    Hint("روتين = سلسلة خطوات حفظتها بعد مهمة ناجحة. تُعرض الخطوات قبل التشغيل، وتُطلب موافقتك على كل خطوة تغيّر شيئاً كالعادة.")
    if (vm.routines.isEmpty()) Hint("\nلا توجد روتينات. أنجز مهمة من عدة خطوات ثم اضغط «حفظ كروتين».")
    LazyColumn(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(vm.routines, key = { it.id }) { r ->
            Panel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(r.name, fontWeight = FontWeight.SemiBold)
                    r.steps.forEachIndexed { i, c -> Hint("${i + 1}. ${Tools.describe(c)}") }
                    Row { Button({ vm.runRoutine(r) }) { Text("تشغيل") }; Spacer(Modifier.width(8.dp)); TextButton({ vm.deleteRoutine(r.id) }) { Text("حذف", color = MaterialTheme.colorScheme.error) } }
                }
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(top = 18.dp)) {
        Text(title, Modifier.padding(start = 6.dp, bottom = 8.dp), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Panel(Modifier.fillMaxWidth()) { Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), content = content) }
    }
}

@Composable
private fun SwitchRow(title: String, sub: String = "", on: Boolean, set: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); if (sub.isNotBlank()) Hint(sub) }
        Switch(on, set, colors = SwitchDefaults.colors(checkedTrackColor = cs.primary, checkedThumbColor = Color.White, uncheckedTrackColor = cs.outline, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent, checkedBorderColor = Color.Transparent))
    }
}

@Composable
private fun NavRow(title: String, sub: String = "", onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); if (sub.isNotBlank()) Hint(sub) }
        Text("›", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Picker(label: String, options: List<Pair<T, String>>, selected: T, set: (T) -> Unit) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(label, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (v, t) ->
                FilterChip(v == selected, { set(v) }, { Text(t, fontSize = 13.sp) }, shape = RoundedCornerShape(50),
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary))
            }
        }
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, set: (Float) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(label, fontWeight = FontWeight.SemiBold); Text(shown, color = cs.onSurfaceVariant) }
        Slider(value, set, valueRange = range, colors = SliderDefaults.colors(thumbColor = cs.primary, activeTrackColor = cs.primary, inactiveTrackColor = cs.outline))
    }
}

private val ACCENTS = listOf("orange" to Brand.Orange, "blue" to Brand.Blue, "green" to Color(0xFF2E9E6B), "violet" to Color(0xFF7C5CD6), "rose" to Color(0xFFD6457A))

@Composable
fun SettingsScreen(vm: ChatViewModel) = Page(vm, "الإعدادات") {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var wake by remember { mutableStateOf(Prefs.wakeOn && ListenService.running) }
    var overlayOk by remember { mutableStateOf(Assistant.canOverlay(ctx)) }
    var note by remember { mutableStateOf("") }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun startWake() {
        Prefs.putWakeOn(true); ListenService.start(ctx); wake = true
        // what the listener needs to be useful: the floating logo (overlay), then not being killed in the background
        when { Needs.missing(ctx, Need.OVERLAY) -> Needs.ask(ctx, Need.OVERLAY); Needs.missing(ctx, Need.BATTERY) -> Needs.ask(ctx, Need.BATTERY) }
    }
    val micAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notif.launch(Manifest.permission.POST_NOTIFICATIONS)
            startWake()
        } else Needs.ask(ctx, Need.MIC)
    }
    LaunchedEffect(Unit) { overlayOk = Assistant.canOverlay(ctx) }
    val engines = remember { Speaker.engines(ctx) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        // quota card
        item {
            val q = vm.quota
            Surface(Modifier.fillMaxWidth().padding(top = 6.dp), shape = RoundedCornerShape(22.dp), color = cs.primaryContainer) {
                Column(Modifier.padding(18.dp)) {
                    Text("خطتك: ${q?.plan ?: "—"}", color = cs.onPrimaryContainer, fontWeight = FontWeight.Bold)
                    if (q != null) {
                        val lim = q.limitDaily
                        Text(if (lim == null || lim < 0) "استهلاك اليوم: ${q.usedDaily} توكن (بلا حد)" else "استهلاك اليوم: ${q.usedDaily} من $lim", color = cs.onPrimaryContainer.copy(alpha = 0.8f), fontSize = 13.sp)
                        if (lim != null && lim > 0) { Spacer(Modifier.height(10.dp)); LinearProgressIndicator(progress = { (q.usedDaily.toFloat() / lim).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape), color = Brand.Orange, trackColor = Color.White.copy(alpha = 0.18f)) }
                    }
                    Text(vm.session?.email.orEmpty(), color = cs.onPrimaryContainer.copy(alpha = 0.7f), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }

        // voice: wake word
        item {
            Group("الاستماع الدائم") {
                SwitchRow("نداء «hi shmsw»", "يبقى يسمع حتى والتطبيق مغلق، ويظهر شعار يتفاعل مع صوتك. يظهر إشعار دائم عندما يكون مفعّلاً.", wake) { on ->
                    note = ""
                    if (!on) { Prefs.putWakeOn(false); ListenService.stop(ctx); wake = false }
                    else if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) micAsk.launch(Manifest.permission.RECORD_AUDIO)
                    else startWake()
                }
                if (note.isNotBlank()) Text(note, color = cs.error, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                var phrases by remember { mutableStateOf(Prefs.wakePhrases) }
                OutlinedTextField(phrases, { phrases = it; Prefs.putWakePhrases(it) }, Modifier.fillMaxWidth().padding(vertical = 6.dp), label = { Text("عبارات النداء (افصل بفاصلة)") }, shape = RoundedCornerShape(16.dp), maxLines = 3)
                SwitchRow("تنفيذ الأوامر الصوتية داخل التطبيق", "مغلق = رد سريع في الشعار العائم بلا أدوات.", Prefs.voiceInApp, Prefs::putVoiceInApp)
                Hint("قد يتوقف الاستماع بعد إعادة تشغيل الهاتف في أندرويد 14 أو أحدث: افتح الإعدادات وفعّله من جديد. ويتوقف مؤقتاً أثناء فتح التطبيق.")
                Spacer(Modifier.height(8.dp))
            }
        }

        // floating logo
        item {
            Group("الشعار العائم") {
                if (!overlayOk) {
                    Text("لإظهار الشعار فوق التطبيقات الأخرى يلزم السماح بالعرض فوق التطبيقات.", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    TextButton({ Needs.ask(ctx, Need.OVERLAY) }) { Text("تفعيل السماح") }
                    TextButton({ overlayOk = Assistant.canOverlay(ctx) }) { Text("تحقّقت، حدّث") }
                } else Text("✓ السماح بالعرض فوق التطبيقات مفعّل", color = Brand.Ok, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
                SliderRow("الحجم", Prefs.orbSize.toFloat(), 44f..120f, "${Prefs.orbSize}") { Prefs.putOrbSize(it.toInt()) }
                SliderRow("الشفافية", Prefs.orbOpacity, 0.35f..1f, "${(Prefs.orbOpacity * 100).toInt()}%") { Prefs.putOrbOpacity(it) }
                SwitchRow("يظهر أثناء مشاركة الشاشة", "عند الخروج من التطبيق وأنت تشارك.", Prefs.orbOnShare, Prefs::putOrbOnShare)
                SwitchRow("يبقى ظاهراً دائماً", "طالما الاستماع يعمل.", Prefs.orbAlways) { Prefs.putOrbAlways(it); if (!it) Orb.hideIfUnpinned() else if (overlayOk && ListenService.running) Orb.show(ctx, pin = false) }
                Row {
                    TextButton({ Prefs.setOrbPos(-1, -1); note = "" }) { Text("إعادة الموضع") }
                    TextButton({ if (overlayOk) Orb.show(ctx, hideAfterMs = 4000) }, enabled = overlayOk) { Text("تجربة") }
                }
                Hint("اسحبه لأي مكان. ضغطتان تفتحان شريط الكتابة والكلام، والضغطة الواحدة تبدأ الاستماع، و✕ تخفيه.")
                Spacer(Modifier.height(8.dp))
            }
        }

        // voice engine
        item {
            Group("الصوت") {
                SwitchRow("قراءة الردود بصوت عالٍ", "", vm.speakReplies, vm::setSpeak)
                if (engines.isNotEmpty()) Picker("محرك النطق", listOf("" to "الافتراضي") + engines.map { it.first to it.second }, Prefs.ttsEngine) { Prefs.putTtsEngine(it); Speaker.stop() }
                SliderRow("السرعة", Prefs.ttsRate, 0.5f..2f, String.format("%.1f×", Prefs.ttsRate)) { Prefs.putTtsRate(it) }
                SliderRow("النبرة", Prefs.ttsPitch, 0.5f..2f, String.format("%.1f", Prefs.ttsPitch)) { Prefs.putTtsPitch(it) }
                Picker("لغة التعرّف على الكلام", listOf("" to "لغة الهاتف", "ar-EG" to "مصري", "ar-SA" to "عربي", "en-US" to "English"), Prefs.sttLang) { Prefs.putSttLang(it) }
                SwitchRow("تحويل الكلام إلى نص عبر الخادم", "للهواتف بلا خدمة تعرّف على الكلام (مثل هواوي بلا خدمات جوجل). يحتاج نموذج باسم stt في لوحة الأدمن.", Prefs.sttCloud, Prefs::putSttCloud)
                LocalVoiceSettings(ctx)
                val recog = remember { VoiceCheck.recognizer(ctx) }
                var heard by remember { mutableStateOf("") }
                val tester = remember { HandsFree(ctx, { heard = "سمعتُ: $it" }, { heard = "⚠ $it" }) }
                Hint("التعرّف على الكلام: " + when (recog) { "ondevice" -> "✓ على الجهاز"; "system" -> "✓ خدمة النظام"; else -> "✗ لا توجد خدمة في الهاتف" + (if (Prefs.sttCloud) "" else "، فعّل التحويل عبر الخادم") })
                Hint("النطق: ${engines.size} محرك" + (Speaker.problem?.let { " · ⚠ $it" } ?: ""))
                Row {
                    TextButton({ Speaker.speak(ctx, "أهلاً، أنا شمسو. هذا صوتي بالإعدادات الحالية.") }) { Text("تجربة الصوت") }
                    TextButton({
                        if (Needs.missing(ctx, Need.MIC)) Needs.ask(ctx, Need.MIC) else { heard = "أتكلم الآن…"; tester.listen() }
                    }) { Text("تجربة الميكروفون") }
                }
                if (heard.isNotBlank()) Text(heard, fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
                DisposableEffect(Unit) { onDispose { tester.destroy() } }
            }
        }

        // look
        item {
            Group("الشكل") {
                Picker("السمة", listOf("system" to "حسب الهاتف", "light" to "فاتح", "dark" to "داكن"), Prefs.theme) { Prefs.putTheme(it) }
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("لون التمييز", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ACCENTS.forEach { (k, c) ->
                            Box(Modifier.size(34.dp).clip(CircleShape).background(c).clickable { Prefs.putAccent(k) }, contentAlignment = Alignment.Center) {
                                if (Prefs.accent == k) Text("✓", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                SliderRow("حجم الخط", Prefs.fontScale, 0.85f..1.4f, "${(Prefs.fontScale * 100).toInt()}%") { Prefs.putFontScale(it) }
                SwitchRow("الاهتزاز عند اللمس", "", Prefs.haptics, Prefs::putHaptics)
                SwitchRow("الحركات والانتقالات", "أوقفها لو تفضّل واجهة ساكنة.", Prefs.motion != "off") { Prefs.putMotion(if (it) "on" else "off") }
            }
        }

        // assistant personality
        item {
            Group("أسلوب المساعد") {
                Picker("طول الردود", listOf("short" to "قصير", "normal" to "عادي", "detailed" to "مفصّل"), Prefs.replyLength) { Prefs.putReplyLength(it) }
                var nm by remember { mutableStateOf(Prefs.callName) }
                OutlinedTextField(nm, { nm = it; Prefs.putCallName(it) }, Modifier.fillMaxWidth().padding(vertical = 6.dp), label = { Text("ينادوك بإيه؟") }, singleLine = true, shape = RoundedCornerShape(16.dp))
                var ps by remember { mutableStateOf(Prefs.persona) }
                OutlinedTextField(ps, { ps = it; Prefs.putPersona(it) }, Modifier.fillMaxWidth().padding(bottom = 8.dp), label = { Text("تعليماتك الدائمة للمساعد") }, placeholder = { Text("مثال: رد بالمصري وبمزاح خفيف") }, shape = RoundedCornerShape(16.dp), minLines = 2, maxLines = 5)
            }
        }

        // approvals
        item {
            var askAll by remember { mutableStateOf(false) }
            Group("الموافقة على خطوات المساعد") {
                Picker("عند تنفيذ المساعد لخطوة", listOf(0 to "اسألني في كل مرة", 1 to "وافق تلقائياً على الخطوات العادية", 2 to "وافق تلقائياً على كل شيء"), Prefs.approveMode) { if (it == 2) askAll = true else Prefs.putApproveMode(it) }
                Hint(when (Prefs.approveMode) {
                    0 -> "تظهر لك بطاقة موافقة لكل خطوة تغيّر شيئاً (فتح تطبيق، ضبط منبّه...)."
                    1 -> "لا تظهر بطاقات للخطوات العادية. تبقى الخطوات الحساسة (الإرسال والاتصال وغيرها) تطلب موافقتك."
                    else -> "لا تظهر أي بطاقات موافقة. استثناء واحد للأمان: خطوة حساسة بُنيت على محتوى من الإنترنت أو من شاشة/QR/ملف ما زالت تسألك، لأن ذلك المحتوى قد يحاول خداع المساعد."
                })
                Hint("تقدر توقف المهمة في أي لحظة بزر الإيقاف. كل ما يُنفَّذ تلقائياً يُسجَّل في سجل العمليات. أذونات أندرويد نفسها (الميكروفون، العرض فوق التطبيقات…) لا يمكن لأي تطبيق الموافقة عليها عنك.")
            }
            if (askAll) AlertDialog(
                onDismissRequest = { askAll = false },
                title = { Text("الموافقة التلقائية على كل شيء؟") },
                text = { Text("سينفّذ المساعد ما يراه مناسباً دون أن يسألك، بما في ذلك إرسال رسائل واتصالات وتغييرات في الإعدادات. أنت المسؤول عمّا يحدث. هل تريد المتابعة؟") },
                confirmButton = { TextButton({ Prefs.putApproveMode(2); askAll = false }) { Text("نعم، فعّلها") } },
                dismissButton = { TextButton({ askAll = false }) { Text("إلغاء") } },
            )
        }

        // privacy
        item {
            Group("الخصوصية") {
                SwitchRow("إرسال الذاكرة المحلية مع كل طلب", "مغلق افتراضياً. عند تفعيله يُطلب تأكيد كل إرسال.", vm.shareMemory, vm::updateShareMemory)
                SwitchRow("ساعات الهدوء (10م – 7ص)", "لا تظهر إشعارات التذكير خلالها.", vm.quietOn, vm::setQuiet)
                if (Needs.missing(ctx, Need.NOTIFICATIONS)) TextButton({ if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS) else Needs.ask(ctx, Need.NOTIFICATIONS) }) { Text("تفعيل الإشعارات") }
            }
        }

        // places
        item {
            Group("المزيد") {
                NavRow("التكاملات والتحكم بالتطبيقات", "أنت من يربط ويفصل ويسمح") { vm.go(Screen.INTEGRATIONS) }
                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                NavRow("مسح رمز QR") { vm.go(Screen.QR) }
                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                NavRow("الذاكرة المحلية") { vm.go(Screen.MEMORY) }
                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                NavRow("الروتينات") { vm.go(Screen.ROUTINES) }
                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                NavRow("التذكيرات والمبادرات") { vm.go(Screen.REMINDERS) }
                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                NavRow("الكاميرات الخارجية") { vm.go(Screen.CAMERAS) }
                HorizontalDivider(color = cs.outline.copy(alpha = 0.5f))
                NavRow("سجل العمليات") { vm.go(Screen.LOG) }
            }
        }

        item {
            Spacer(Modifier.height(18.dp))
            Text("ما يعرفه shmsw الآن", fontWeight = FontWeight.SemiBold)
            vm.twinSummary().forEach { Hint("• $it") }
            Spacer(Modifier.height(10.dp))
            Hint("الكاميرا الحية والميكروفون ومشاركة الشاشة لا تبدأ إلا بزرّ منك، ولها مؤشر دائم وزر «إيقاف» ينهيها كلها فوراً.")
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                LogoMark(30.dp); Spacer(Modifier.width(8.dp)); Hint("shmsw · from KMTAa")
            }
        }
    }
}


/** On-device speech recognition: switch, installed/available models with download progress, and a custom link. */
@Composable
private fun LocalVoiceSettings(ctx: android.content.Context) {
    val installed = remember(LocalModels.rev) { LocalModels.installed(ctx) }
    var custom by remember { mutableStateOf("") }
    var confirmDel by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(vertical = 6.dp)) {
        Text("التعرّف على الكلام على الجهاز (بدون إنترنت)", fontWeight = FontWeight.SemiBold)
        Hint("نزّل نموذجاً مرة واحدة، وبعدها يُحوَّل صوتك إلى نص داخل هاتفك ولا يخرج منه. يعمل أيضاً مع كلمة التنبيه على الهواتف بلا خدمة صوتية.")
        SwitchRow("استعمال النموذج المحلي", if (installed.isEmpty()) "نزّل نموذجاً أولاً" else "", Prefs.sttLocal && installed.isNotEmpty()) { Prefs.putSttLocal(it && installed.isNotEmpty()) }
        installed.forEach { id ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(Prefs.sttLocalModel == id, { Prefs.putSttLocalModel(id); LocalStt.unload(); Prefs.putSttLocal(true) })
                Column(Modifier.weight(1f)) { Text(LocalModels.titleOf(id)); Hint("${LocalModels.sizeMb(ctx, id)} MB على الهاتف") }
                TextButton({ confirmDel = id }) { Text("حذف") }
            }
        }
        Text("نماذج متاحة", Modifier.padding(top = 10.dp), fontWeight = FontWeight.Medium)
        LocalModels.catalog.filter { it.id !in installed }.forEach { m ->
            val pr = LocalModels.progress[m.id]
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(m.title); Hint("${m.mb} MB" + if (m.note.isNotEmpty()) " · ${m.note}" else "")
                    if (pr != null) { if (pr < 0f) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp)) else LinearProgressIndicator({ pr }, Modifier.fillMaxWidth().padding(top = 4.dp)) }
                }
                if (pr == null) TextButton({ LocalModels.download(ctx, m.id, m.url) }) { Text("تنزيل") }
                else TextButton({ LocalModels.cancelDownload(m.id) }) { Text("إلغاء") }
            }
        }
        Text("رابط نموذج آخر", Modifier.padding(top = 10.dp), fontWeight = FontWeight.Medium)
        Hint("ملف zip بصيغة Vosk من أي مصدر، مثل رابط resolve من Hugging Face. تأكد من مصدره قبل التنزيل.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(custom, { custom = it.take(400) }, Modifier.weight(1f), placeholder = { Text("https://…/model.zip") }, singleLine = true)
            TextButton({ val id = LocalModels.customId(custom); LocalModels.download(ctx, id, custom); custom = "" }, enabled = custom.startsWith("https://")) { Text("تنزيل") }
        }
        LocalModels.error?.let { Text("⚠ $it", color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    }
    confirmDel?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmDel = null },
            title = { Text("حذف النموذج؟") }, text = { Text(LocalModels.titleOf(id)) },
            confirmButton = { TextButton({ LocalModels.delete(ctx, id); confirmDel = null }) { Text("حذف") } },
            dismissButton = { TextButton({ confirmDel = null }) { Text("إلغاء") } },
        )
    }
}
