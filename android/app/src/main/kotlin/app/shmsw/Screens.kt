package app.shmsw

import android.Manifest
import android.os.Build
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(vm: ChatViewModel, title: String, back: Screen = Screen.CHAT, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { TextButton({ vm.go(back) }) { Text("رجوع") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { pad -> Column(Modifier.padding(pad).fillMaxSize().padding(16.dp), content = content) }
}

@Composable private fun Hint(t: String) = Text(t, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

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
            Card(Modifier.fillMaxWidth()) {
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
            Card(Modifier.fillMaxWidth()) {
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
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Text(c.name, fontWeight = FontWeight.SemiBold)
                    Hint(if (c.lastOk == 0L) "لم يُختبر بعد" else "آخر اتصال ناجح: ${fmt.format(Date(c.lastOk))}")
                    Row { TextButton({ vm.testCamera(c) }) { Text("اختبار") }; TextButton({ vm.deleteCamera(c.id) }) { Text("حذف", color = MaterialTheme.colorScheme.error) } }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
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
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(r.text); Hint("${if (r.daily) "يومياً" else "مرة واحدة"} · ${fmt.format(Date(r.at))}") }
                    TextButton({ vm.deleteReminder(r.id) }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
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
            Card(Modifier.fillMaxWidth()) {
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
fun SettingsScreen(vm: ChatViewModel) = Page(vm, "الإعدادات") {
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    @Composable fun Toggle(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Hint(sub) }
            Switch(on, set)
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Toggle("إرسال الذاكرة المحلية مع كل طلب", "مغلق افتراضياً. عند تفعيله يُطلب منك تأكيد كل إرسال يتضمن الذاكرة.", vm.shareMemory, vm::updateShareMemory)
            Toggle("قراءة الردود بصوت عالٍ", "يستخدم صوت النظام ولا يحتاج صلاحية.", vm.speakReplies, vm::setSpeak)
            Toggle("ساعات الهدوء (10م – 7ص)", "لا تظهر إشعارات التذكير خلالها.", vm.quietOn, vm::setQuiet)
            if (Build.VERSION.SDK_INT >= 33) OutlinedButton({ notif.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text("السماح بالإشعارات") }
            Spacer(Modifier.height(12.dp))
            OutlinedButton({ vm.go(Screen.MEMORY) }, Modifier.fillMaxWidth()) { Text("الذاكرة المحلية") }
            OutlinedButton({ vm.go(Screen.ROUTINES) }, Modifier.fillMaxWidth()) { Text("الروتينات") }
            OutlinedButton({ vm.go(Screen.REMINDERS) }, Modifier.fillMaxWidth()) { Text("التذكيرات والمبادرات") }
            OutlinedButton({ vm.go(Screen.INTEGRATIONS) }, Modifier.fillMaxWidth()) { Text("التكاملات والتحكم بالتطبيقات") }
            OutlinedButton({ vm.go(Screen.CAMERAS) }, Modifier.fillMaxWidth()) { Text("الكاميرات الخارجية") }
            OutlinedButton({ vm.go(Screen.LOG) }, Modifier.fillMaxWidth()) { Text("سجل العمليات") }
            Spacer(Modifier.height(16.dp))
            Text("ما يعرفه shmsw الآن", fontWeight = FontWeight.SemiBold)
            vm.twinSummary().forEach { Hint("• $it") }
            Spacer(Modifier.height(12.dp))
            Hint("الحساب: ${vm.session?.email.orEmpty()}")
            Spacer(Modifier.height(8.dp))
            Hint("الكاميرا الحية والميكروفون ومشاركة الشاشة لا تبدأ إلا بزرّ منك، ويظهر لها مؤشر دائم، وزر «إيقاف» في أعلى الشاشة ينهيها كلها فوراً.")
        }
    }
}
