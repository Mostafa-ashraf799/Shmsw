package app.shmsw

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import java.io.File

private val Navy = Color(0xFF0B1230)
private val Sky = Color(0xFF1F8FD6)
private val Violet = Color(0xFF7C6CF0)
private val Amber = Color(0xFFD98A00)
private val Green = Color(0xFF2E9E6B)
private val Live = Color(0xFFD93025)

private val LightColors = lightColorScheme(
    primary = Navy, onPrimary = Color.White, secondary = Sky, background = Color(0xFFF3F6FE), onBackground = Navy,
    surface = Color.White, onSurface = Navy, surfaceVariant = Color(0xFFE6ECFA), onSurfaceVariant = Color(0xFF3B4566),
    primaryContainer = Navy, onPrimaryContainer = Color.White,
)
private val DarkColors = darkColorScheme(
    primary = Sky, onPrimary = Navy, secondary = Sky, background = Color(0xFF0B1230), onBackground = Color(0xFFE8EEFF),
    surface = Color(0xFF141C3F), onSurface = Color(0xFFE8EEFF), surfaceVariant = Color(0xFF1E2850), onSurfaceVariant = Color(0xFFB4BFE0),
    primaryContainer = Color(0xFF1F5E96), onPrimaryContainer = Color.White,
)

/** Buttons that start a session; each one asks for consent first (see Home). */
private class Starters(val photo: () -> Unit, val live: () -> Unit, val screen: () -> Unit, val voice: () -> Unit)

class MainActivity : ComponentActivity() {
    private val vm: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (vm.session == null) SignIn() else Home()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    override fun onStop() { super.onStop(); vm.onStopped() }
    override fun onResume() { super.onResume(); vm.onResumed() }

    /** OAuth return, text/image shared into shmsw, selected-text menu, and notification taps. */
    private fun handle(i: Intent?) {
        i ?: return
        val u: Uri? = i.data
        if (u != null && u.scheme == "shmsw") {
            when (u.host) {
                "integrations" -> vm.onIntegrationReturn(u.getQueryParameter("connected")?.takeIf { it.length <= 41 }, u.getQueryParameter("error")?.take(40))
                "connect" -> u.getQueryParameter("slug")?.takeIf { Regex("^[a-z0-9][a-z0-9_-]{1,40}$").matches(it) }?.let(vm::onConnectLink)
                else -> u.getQueryParameter("code")?.let { vm.onOAuthCode(it) } ?: u.getQueryParameter("error_description")?.let { vm.onOAuthError(it) }
            }
        }
        when {
            i.action == Intent.ACTION_SEND && i.type?.startsWith("text/") == true -> i.getStringExtra(Intent.EXTRA_TEXT)?.let(vm::onIncomingText)
            i.action == Intent.ACTION_SEND && i.type?.startsWith("image/") == true ->
                streamUri(i)?.let { vm.attach(it, fromPicker = false) }
            i.action == Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.let(vm::onIncomingText)
            i.hasExtra("prefill") -> i.getStringExtra("prefill")?.let(vm::onPrefill)
        }
        setIntent(Intent())
    }

    @Suppress("DEPRECATION")
    private fun streamUri(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM)

    private fun openBrowser(provider: String) { CustomTabsIntent.Builder().build().launchUrl(this, vm.api.beginOAuth(provider)) }

    // ------------------------------------------------------------------ sign-in
    @Composable
    private fun SignIn() {
        Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("shmsw", fontSize = 40.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("مساعدك الذكي على الهاتف", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(36.dp))
            Button({ openBrowser("google") }, Modifier.fillMaxWidth().height(52.dp), enabled = !vm.busy) { Text("الدخول عبر Google") }
            Spacer(Modifier.height(12.dp))
            OutlinedButton({ openBrowser("github") }, Modifier.fillMaxWidth().height(52.dp), enabled = !vm.busy) { Text("الدخول عبر GitHub") }
            if (vm.busy) { Spacer(Modifier.height(20.dp)); CircularProgressIndicator() }
            vm.error?.let { Spacer(Modifier.height(16.dp)); Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }

    // ------------------------------------------------------------------ home: navigation + session consent + permissions
    @Composable
    private fun Home() {
        val ctx = LocalContext.current
        BackHandler(vm.screen != Screen.CHAT) {
            vm.go(when (vm.screen) { Screen.CAMERAS, Screen.REMINDERS, Screen.ROUTINES, Screen.MEMORY, Screen.LOG, Screen.INTEGRATIONS -> Screen.SETTINGS; Screen.QR -> Screen.INTEGRATIONS; else -> Screen.CHAT })
        }
        fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

        var ask by remember { mutableStateOf<String?>(null) }          // which consent dialog is open
        var shotFile by remember { mutableStateOf<File?>(null) }

        val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val f = shotFile
            if (ok && f != null) vm.attach(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f), fromPicker = false) else vm.onCameraCancelled()
        }
        fun launchPhoto() {
            val f = File(File(ctx.cacheDir, "shots").apply { mkdirs() }, "shot.jpg"); shotFile = f
            vm.status = Status.PREPARING
            camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f))
        }
        val photoPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) launchPhoto() else vm.error = "صلاحية الكاميرا مطلوبة" }
        val livePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startLiveCamera() else vm.error = "صلاحية الكاميرا مطلوبة للجلسة الحية" }
        val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.handsFree = true else vm.error = "صلاحية الميكروفون مطلوبة" }
        val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val d = r.data
            if (r.resultCode == Activity.RESULT_OK && d != null) { ScreenShareService.start(ctx, r.resultCode, d); vm.onScreenShareStarted() }
        }

        // Hands-free voice loop: listen -> send -> speak -> listen again, only while the switch is on.
        val hf = remember { HandsFree(ctx, { vm.onVoiceText(it) }, { vm.handsFree = false; vm.error = it }) }
        DisposableEffect(Unit) { onDispose { hf.destroy() } }
        LaunchedEffect(hf.listening) { vm.setListening(hf.listening) }
        LaunchedEffect(vm.handsFree, vm.status, Speaker.speaking, hf.listening, vm.pending) {
            if (!vm.handsFree) { if (hf.listening) hf.stop(); return@LaunchedEffect }
            if (!hf.listening && !Speaker.speaking && vm.pending == null && vm.status in setOf(Status.READY, Status.DONE, Status.FAILED, Status.LISTENING)) {
                delay(600)
                if (vm.handsFree && !Speaker.speaking && !vm.busy && vm.pending == null) hf.listen()
            }
        }

        val starters = Starters(
            photo = { ask = "photo" }, live = { ask = "camera" }, screen = { ask = "screen" },
            voice = { if (vm.handsFree) { vm.handsFree = false; hf.stop() } else ask = "voice" },
        )

        when (vm.screen) {
            Screen.CHAT -> Chat(starters)
            Screen.LIVE -> LiveScreen(starters)
            Screen.MEMORY -> MemoryScreen(vm)
            Screen.LOG -> LogScreen(vm)
            Screen.SETTINGS -> SettingsScreen(vm)
            Screen.CAMERAS -> CamerasScreen(vm)
            Screen.REMINDERS -> RemindersScreen(vm)
            Screen.ROUTINES -> RoutinesScreen(vm)
            Screen.INTEGRATIONS -> IntegrationsScreen(vm)
            Screen.QR -> QrScreen(vm)
        }
        QrShowDialog(vm)
        vm.pending?.let { SendConsent(it) }

        ask?.let { which ->
            val (title, body, ok) = when (which) {
                "photo" -> Triple("التقاط صورة", "سيفتح التطبيق كاميرا الهاتف لالتقاط صورة واحدة. لن تُرسل إلى الذكاء الاصطناعي إلا بعد أن تراجع ما سيُرسل وتوافق.", "فتح الكاميرا")
                "camera" -> Triple("تشغيل الكاميرا الحية", "ستعمل كاميرا الهاتف طوال الجلسة وسيظهر مؤشر أحمر دائم. كل رسالة تُرسلها خلال الجلسة تتضمن أحدث لقطة وتذهب إلى الذكاء الاصطناعي. زر «إيقاف» ينهي الجلسة في أي لحظة.", "تشغيل")
                "screen" -> Triple("مشاركة الشاشة", "سيطلب النظام موافقتك أيضاً. يبقى إشعار دائم طوال الجلسة فيه زر إيقاف وخانة «اسأل» لتسأل عن أي تطبيق أمامك. لا يُرسل شيء إلا عندما تسأل، ومعه لقطة واحدة فقط. التطبيقات المحمية تظهر سوداء.", "متابعة")
                else -> Triple("محادثة صوتية مستمرة", "يستمع التطبيق بعد كل رد طالما الخاصية مفعّلة والتطبيق مفتوح أمامك، ويظهر مؤشر دائم. يُحوَّل الكلام إلى نص بخدمة التعرف على الصوت في هاتفك (قد تعتمد على Google)، ولا يحتفظ shmsw بأي تسجيل.", "تفعيل")
            }
            AlertDialog(
                onDismissRequest = { ask = null }, title = { Text(title) }, text = { Text(body) },
                dismissButton = { TextButton({ ask = null }) { Text("إلغاء") } },
                confirmButton = {
                    TextButton({
                        ask = null
                        when (which) {
                            "photo" -> if (granted(Manifest.permission.CAMERA)) launchPhoto() else photoPerm.launch(Manifest.permission.CAMERA)
                            "camera" -> if (granted(Manifest.permission.CAMERA)) vm.startLiveCamera() else livePerm.launch(Manifest.permission.CAMERA)
                            "screen" -> projection.launch(ctx.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
                            else -> if (granted(Manifest.permission.RECORD_AUDIO)) vm.handsFree = true else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }) { Text(ok) }
                },
            )
        }
    }

    // ------------------------------------------------------------------ chat
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Chat(st: Starters) {
        var menu by remember { mutableStateOf(false) }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { ModelPicker() },
                    actions = {
                        StopButton()
                        Box {
                            TextButton({ menu = true }) { Text("⋮", fontSize = 22.sp) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text("محادثة جديدة") }, { menu = false; vm.newChat() })
                                DropdownMenuItem({ Text("الإعدادات") }, { menu = false; vm.go(Screen.SETTINGS) })
                                DropdownMenuItem({ Text("خروج") }, { menu = false; vm.signOut() })
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            },
            bottomBar = { Composer(st) },
        ) { pad -> ChatBody(Modifier.padding(pad).fillMaxSize()) }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LiveScreen(st: Starters) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = { Text("الكاميرا الحية") },
                    navigationIcon = { TextButton({ vm.go(Screen.CHAT) }) { Text("رجوع") } },
                    actions = { StopButton(always = true) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                )
            },
            bottomBar = { Composer(st) },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                CameraPreview(Modifier.fillMaxWidth().weight(0.42f))
                ChatBody(Modifier.fillMaxWidth().weight(0.58f))
            }
        }
    }

    /** Always one tap away while anything is running (blueprint §10: emergency stop). */
    @Composable
    private fun StopButton(always: Boolean = false) {
        val running = vm.busy || vm.status == Status.AWAITING || vm.attachment != null || vm.status == Status.LISTENING || LiveHub.active || ScreenControl.armed || vm.handsFree || Speaker.speaking
        if (always || running)
            FilledTonalButton({ vm.stopAll() }, colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) { Text("إيقاف") }
    }

    @Composable
    private fun ChatBody(modifier: Modifier) {
        val list = rememberLazyListState()
        LaunchedEffect(vm.items.size, vm.status) { if (vm.items.isNotEmpty()) list.animateScrollToItem(vm.items.size - 1) }
        var saveAsk by remember { mutableStateOf(false) }
        var routineName by remember { mutableStateOf("") }
        Column(modifier) {
            LiveBanner()
            StatusStrip()
            vm.quota?.let { QuotaBar(it) }
            val visible = vm.items.filter { it !is Bubble || !it.hidden }
            if (visible.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("اكتب أو تحدّث، أو أرفق صورة أو ملفاً", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(visible) { when (it) { is Bubble -> BubbleView(it); is ActionItem -> ActionCard(it) } }
                }
            }
            if (vm.lastTask.isNotEmpty() && !vm.busy && vm.status != Status.AWAITING)
                TextButton({ saveAsk = true }, Modifier.padding(horizontal = 8.dp)) { Text("حفظ هذه الخطوات كروتين (${vm.lastTask.size})") }
            vm.error?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error) }
        }
        if (saveAsk) AlertDialog(
            onDismissRequest = { saveAsk = false }, title = { Text("حفظ كروتين") },
            text = { OutlinedTextField(routineName, { routineName = it.take(40) }, label = { Text("اسم الروتين") }, singleLine = true) },
            confirmButton = { TextButton({ vm.saveRoutine(routineName); routineName = ""; saveAsk = false }, enabled = routineName.isNotBlank()) { Text("حفظ") } },
            dismissButton = { TextButton({ saveAsk = false }) { Text("إلغاء") } },
        )
    }

    /** The permanent on-screen indicator for camera / screen / microphone (blueprint §10). */
    @Composable
    private fun LiveBanner() {
        val parts = listOfNotNull("الكاميرا تعمل".takeIf { LiveHub.cameraOn }, "الشاشة تُشارك".takeIf { LiveHub.screenOn }, "الميكروفون مفعّل".takeIf { vm.handsFree }, "التحكم بالشاشة مفعّل".takeIf { ScreenControl.armed })
        if (parts.isEmpty()) return
        Row(Modifier.fillMaxWidth().background(Live).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(Color.White))
            Spacer(Modifier.width(8.dp))
            Text(parts.joinToString(" · "), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    @Composable
    private fun StatusStrip() {
        val color = when (vm.status) {
            Status.READY, Status.DONE -> Green
            Status.FAILED, Status.STOPPED -> MaterialTheme.colorScheme.error
            Status.AWAITING -> Amber
            else -> Violet
        }
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(vm.status.label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    private fun ModelPicker() {
        var open by remember { mutableStateOf(false) }
        val current = vm.models.firstOrNull { it.slug == vm.selected } ?: vm.models.firstOrNull { it.isDefault } ?: vm.models.firstOrNull()
        Box {
            TextButton({ open = true }, enabled = vm.models.isNotEmpty()) { Text(current?.name ?: "لا توجد نماذج", fontWeight = FontWeight.SemiBold) }
            DropdownMenu(open, { open = false }) { vm.models.forEach { m -> DropdownMenuItem({ Text(m.name) }, { vm.selected = m.slug; open = false }) } }
        }
    }

    @Composable
    private fun QuotaBar(q: Quota) {
        val limit = q.limitDaily
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(if (limit == null) "توكنات اليوم: ${q.usedDaily} (بلا حد)" else "توكنات اليوم: ${q.usedDaily} من $limit", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (limit != null && limit > 0) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { (q.usedDaily.toFloat() / limit).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = Sky)
            }
        }
    }

    @Composable
    private fun BubbleView(m: Bubble) {
        val mine = m.role == "user"
        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.Start else Arrangement.End) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                contentColor = if (mine) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.widthIn(max = 320.dp),
            ) {
                Column(Modifier.padding(12.dp)) {
                    m.attachment?.let { Text("📎 $it", fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp)) }
                    if (m.images.isNotEmpty() && m.attachment == null) Text("🖼 ${m.images.size} لقطة مرفقة", fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                    Text(m.text)
                }
            }
        }
    }

    /** A step the agent wants to run. Read-only tools run by themselves; the rest wait for a tap. */
    @Composable
    private fun ActionCard(a: ActionItem) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(14.dp)) {
                Text("خطوة", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(a.desc, fontWeight = FontWeight.SemiBold)
                if (a.tainted && a.state == StepState.PENDING)
                    Text("⚠ جاء هذا الاقتراح بعد إرسال صورة أو ملف أو لقطة. تأكد أنك تريده فعلاً.", fontSize = 12.sp, color = Amber, modifier = Modifier.padding(top = 6.dp))
                when (a.state) {
                    StepState.PENDING -> Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ vm.decide(a, Decision.APPROVE) }) { Text("تنفيذ") }
                        if (!a.tainted && !a.sensitive) OutlinedButton({ vm.decide(a, Decision.APPROVE_REST) }) { Text("وما تبقى") }
                        OutlinedButton({ vm.decide(a, Decision.REJECT) }) { Text("رفض") }
                    }
                    StepState.RUNNING -> Text("جارٍ التنفيذ…", Modifier.padding(top = 8.dp), color = Violet)
                    StepState.DONE -> Text("✓ ${a.result}", Modifier.padding(top = 8.dp), color = Green)
                    StepState.FAILED -> Text("✗ ${a.result}", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
                    StepState.REJECTED -> Text("تم الرفض", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    // ------------------------------------------------------------------ composer
    @Composable
    private fun Composer(st: Starters) {
        val ctx = LocalContext.current
        var plus by remember { mutableStateOf(false) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            vm.attach(uri, fromPicker = true)
        }
        val dictate = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            vm.setListening(false)
            if (r.resultCode == Activity.RESULT_OK) r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { vm.draft = (vm.draft + " " + it).trim() }
        }

        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).navigationBarsPadding().imePadding()) {
            vm.incoming?.let { IncomingCard(it) }
            vm.attachment?.let { a ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("📎 ${a.name} · ${kindLabel(a)}", Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(vm::clearAttachment) { Text("إزالة") }
                }
            }
            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.Bottom) {
                Box {
                    OutlinedButton({ plus = true }, Modifier.height(56.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("＋", fontSize = 20.sp) }
                    DropdownMenu(plus, { plus = false }) {
                        DropdownMenuItem({ Text("التقاط صورة") }, { plus = false; st.photo() })
                        DropdownMenuItem({ Text("اختيار ملف أو صورة") }, { plus = false; picker.launch(arrayOf("image/*", "application/pdf", "text/*", "application/json", "application/xml")) })
                        DropdownMenuItem({ Text(if (LiveHub.cameraOn) "الكاميرا الحية (تعمل)" else "الكاميرا الحية") }, { plus = false; if (LiveHub.cameraOn) vm.go(Screen.LIVE) else st.live() })
                        DropdownMenuItem({ Text(if (LiveHub.screenOn) "إيقاف مشاركة الشاشة" else "مشاركة الشاشة") }, { plus = false; if (LiveHub.screenOn) ScreenShareService.stop(ctx) else st.screen() })
                        DropdownMenuItem({ Text(if (vm.handsFree) "إيقاف المحادثة الصوتية" else "محادثة صوتية مستمرة") }, { plus = false; st.voice() })
                    }
                }
                Spacer(Modifier.width(6.dp))
                OutlinedTextField(vm.draft, { vm.draft = it }, Modifier.weight(1f), placeholder = { Text("اكتب رسالة…") }, maxLines = 5, shape = RoundedCornerShape(20.dp))
                Spacer(Modifier.width(6.dp))
                OutlinedButton({
                    val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدّث الآن")
                    try { vm.setListening(true); dictate.launch(i) } catch (e: ActivityNotFoundException) { vm.setListening(false); vm.error = "لا يوجد تطبيق للتعرف على الصوت على هذا الهاتف" }
                }, Modifier.height(56.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("🎤") }
                Spacer(Modifier.width(6.dp))
                Button(vm::send, enabled = !vm.busy && (vm.draft.isNotBlank() || vm.attachment != null), modifier = Modifier.height(56.dp)) { Text("إرسال") }
            }
        }
    }

    /** Text shared into shmsw (share sheet / selected-text menu): nothing is sent until a button is tapped. */
    @Composable
    private fun IncomingCard(t: String) {
        Card(Modifier.fillMaxWidth().padding(10.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(12.dp)) {
                Text("نص وصل إلى shmsw", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(t.take(200).replace('\n', ' ') + if (t.length > 200) "…" else "", fontSize = 13.sp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip({ vm.quick("لخّص النص التالي باختصار") }, { Text("لخّص") })
                    AssistChip({ vm.quick("ترجم النص التالي إلى العربية، واذكر النص الأصلي أولاً") }, { Text("ترجم عربي") })
                    AssistChip({ vm.quick("Translate the following text into English, showing the original first") }, { Text("EN") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip({ vm.quick("أعد صياغة النص التالي بشكل أوضح") }, { Text("أعد الصياغة") })
                    AssistChip({ vm.quick("اشرح النص التالي ببساطة") }, { Text("اشرح") })
                    TextButton(vm::dismissIncoming) { Text("تجاهل") }
                }
            }
        }
    }

    private fun kindLabel(a: Attachment) = when (a.kind) {
        "image" -> "صورة"
        "pdf" -> "PDF (${a.images.size} صفحات)"
        else -> "نص${if (a.truncated) " (مقتطع)" else ""}"
    }

    // ------------------------------------------------------------------ consent before anything leaves the phone
    @Composable
    private fun SendConsent(p: PendingSend) {
        AlertDialog(
            onDismissRequest = vm::cancelSend,
            title = { Text("إرسال إلى الذكاء الاصطناعي؟") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("سيُرسل إلى الخادم السحابي ما يلي فقط:")
                    if (p.text.isNotEmpty()) Text("• رسالتك: «${p.text.take(120)}»")
                    p.attachment?.let { a ->
                        Text("• ${kindLabel(a)}: ${a.name} (حوالي ${a.approxKb} ك.ب)")
                        a.text?.let { Text("«${it.take(200).replace('\n', ' ')}…»", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (a.kind == "pdf") Text("تُرسل الصفحات كصور.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (p.live.isNotEmpty()) Text("• لقطة حية من: ${LiveHub.describeSources()}")
                    if (p.memory.isNotEmpty()) Text("• ${p.memory.size} عنصر من ذاكرتك المحلية (يمكنك إيقاف ذلك من الإعدادات)")
                    Text("لا يُرسل أي شيء آخر من هاتفك.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = { TextButton(vm::confirmSend) { Text("إرسال") } },
            dismissButton = { TextButton(vm::cancelSend) { Text("إلغاء") } },
        )
    }
}
