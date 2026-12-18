package app.shmsw

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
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
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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

private val Sky = Brand.Blue
private val Violet = Brand.Blue        // "working" accent
private val Amber = Brand.Warn
private val Green = Brand.Ok
private val Live = Brand.Danger

/** Buttons that start a session; each one asks for consent first (see Home). */
private class Starters(val photo: () -> Unit, val live: () -> Unit, val screen: () -> Unit, val voice: () -> Unit)

class MainActivity : ComponentActivity() {
    private val vm: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        handle(intent)
        setContent {
            ShmswTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (vm.session == null) SignIn() else Home()
                    NeedDialog()
                    VoiceHelpDialog(vm)
                    TtsHelpDialog()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    override fun onStop() { super.onStop(); Assistant.appVisible = false; vm.onStopped() }
    override fun onResume() { super.onResume(); Needs.recheck(this); Assistant.appVisible = true; Orb.hideIfUnpinned(); vm.onResumed() }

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
            i.hasExtra("voice_cmd") -> i.getStringExtra("voice_cmd")?.takeIf { it.isNotBlank() }?.take(1000)?.let(vm::onVoiceText)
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
        Box(Modifier.fillMaxSize()) {
            WaveBackdrop(Modifier.fillMaxWidth().height(240.dp).align(Alignment.Center).offset(y = (-90).dp).alpha(0.5f))
            Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                LogoMark(128.dp, intro = true, alive = true)
                Spacer(Modifier.height(22.dp))
                Text("shmsw", fontSize = 34.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("from", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(5.dp))
                    Text("KMTAa", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(22.dp))
                Text("مساعدك الذكي على الهاتف.\nيسمع، ويشوف، وينفّذ بدلاً عنك.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, lineHeight = 26.sp)
                Spacer(Modifier.height(34.dp))
                Button({ openBrowser("google") }, Modifier.fillMaxWidth().height(54.dp), enabled = !vm.busy, shape = RoundedCornerShape(18.dp)) { Text("الدخول عبر Google", fontWeight = FontWeight.SemiBold) }
                Spacer(Modifier.height(10.dp))
                OutlinedButton({ openBrowser("github") }, Modifier.fillMaxWidth().height(54.dp), enabled = !vm.busy, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)) { Text("الدخول عبر GitHub") }
                Spacer(Modifier.height(16.dp))
                Text("لا يُرسل شيء إلى الذكاء الاصطناعي إلا بعد موافقتك.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                if (vm.busy) { Spacer(Modifier.height(18.dp)); Bars(active = true, height = 22.dp) }
                vm.error?.let { Spacer(Modifier.height(14.dp)); Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            }
        }
    }

    // ------------------------------------------------------------------ home: navigation + session consent + permissions
    @Composable
    private fun Home() {
        val ctx = LocalContext.current
        // first launch: if the phone cannot recognise speech, offer the on-device model once instead of failing later
        // notifications are switched on automatically: ask for the permission at launch; if it was refused for good, explain how to enable it
        val notifAsk = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok -> if (!ok) Needs.ask(ctx, Need.NOTIFICATIONS) }
        LaunchedEffect(Unit) {
            if (Needs.missing(ctx, Need.NOTIFICATIONS)) {
                if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notifAsk.launch(Manifest.permission.POST_NOTIFICATIONS)
                else Needs.ask(ctx, Need.NOTIFICATIONS)
            }
        }
        LaunchedEffect(Unit) { if (!Prefs.voiceAsked) { Prefs.putVoiceAsked(); if (!SpeechOptions.available(ctx)) vm.voiceHelp = true } }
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
        val photoPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) launchPhoto() else Needs.ask(this, Need.CAMERA) }
        val livePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startLiveCamera() else Needs.ask(this, Need.CAMERA) }
        val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.handsFree = true else Needs.ask(this, Need.MIC) }
        val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            val d = r.data
            if (r.resultCode == Activity.RESULT_OK && d != null) { ScreenShareService.start(ctx, r.resultCode, d); vm.onScreenShareStarted() }
        }

        fun launchProjection(entireScreen: Boolean) {
            val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
            // Android 14+: the system dialog itself lets the user pick one app or the whole screen
            projection.launch(if (Build.VERSION.SDK_INT >= 34)
                mpm.createScreenCaptureIntent(if (entireScreen) MediaProjectionConfig.createConfigForDefaultDisplay() else MediaProjectionConfig.createConfigForUserChoice())
            else mpm.createScreenCaptureIntent())
        }

        // Hands-free voice loop: listen -> send -> speak -> listen again, only while the switch is on.
        val hf = remember { HandsFree(ctx, { vm.onVoiceText(it) }, { vm.handsFree = false; vm.voiceHint = ""; vm.error = it }, onPartial = { vm.draft = it }, onStage = { vm.voiceHint = it }) }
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
            voice = { if (vm.handsFree) { vm.handsFree = false; hf.stop() } else if (!SpeechOptions.available(ctx)) vm.voiceHelp = true else ask = "voice" },
        )

        val reduced = rememberReducedMotion()
        AnimatedContent(
            vm.screen,
            transitionSpec = {
                if (reduced) EnterTransition.None togetherWith ExitTransition.None
                else (fadeIn(tween(240, delayMillis = 60)) + slideInVertically(tween(300)) { it / 28 }) togetherWith fadeOut(tween(120))
            },
            label = "screen",
        ) { screen ->
            when (screen) {
                Screen.CHAT -> Chat(starters)
                Screen.LIVE -> LiveScreen(starters)
                Screen.HISTORY -> HistoryScreen(vm)
                Screen.MEMORY -> MemoryScreen(vm)
                Screen.LOG -> LogScreen(vm)
                Screen.SETTINGS -> SettingsScreen(vm)
                Screen.CAMERAS -> CamerasScreen(vm)
                Screen.REMINDERS -> RemindersScreen(vm)
                Screen.ROUTINES -> RoutinesScreen(vm)
                Screen.INTEGRATIONS -> IntegrationsScreen(vm)
                Screen.QR -> QrScreen(vm)
                Screen.LINKED -> LinkedScreen(vm)
                Screen.SKILLS -> SkillsScreen(vm)
            }
        }
        QrShowDialog(vm)
        vm.pending?.let { SendConsent(it) }
        VoiceBubble(hf.listening, vm.voiceHint) { vm.handsFree = false; hf.stop() }

        if (ask == "screen") {
            var ctl by remember { mutableStateOf(false) }
            fun startShare(all: Boolean) {
                ask = null
                if (ctl) { ScreenControl.enableComponent(ctx); if (ScreenControl.serviceConnected()) vm.armScreenControl() else Needs.ask(ctx, Need.ACCESSIBILITY) }
                launchProjection(all)
            }
            AlertDialog(
                onDismissRequest = { ask = null }, title = { Text("مشاركة الشاشة") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("اختر ما يراه المساعد. يظهر إشعار دائم فيه زر إيقاف، وتظهر الفقاعة العائمة فوق أي تطبيق وتتحرك مع الصوت. لا يُرسل شيء إلا عندما تسأل، ومعه لقطة واحدة. التطبيقات المحمية تظهر سوداء.")
                        if (Build.VERSION.SDK_INT < 34) Text("على هذا الإصدار من أندرويد تتاح الشاشة كلها فقط. اختيار تطبيق واحد يبدأ من أندرويد 14.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (Prefs.orbOnShare && !Assistant.canOverlay(ctx)) {
                            OutlinedButton({ ask = null; Needs.ask(ctx, Need.OVERLAY) }, Modifier.fillMaxWidth()) { Text("منح إذن الفقاعة العائمة") }
                        }
                        Row(Modifier.fillMaxWidth().clickable { ctl = !ctl }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(ctl, { ctl = it })
                            Column {
                                Text("اسمح للمساعد بالتحكم بالشاشة", fontWeight = FontWeight.Bold)
                                Text("يضغط ويكتب ويمرّر وهو يرى الشاشة ويتحقق بعد كل خطوة. كل خطوة تحتاج موافقتك (إلا لو فعّلت الموافقة التلقائية)، ويتوقف بزر الإيقاف. يحتاج تفعيل «خدمة إمكانية الوصول» مرة واحدة.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        TextButton({ ask = null }) { Text("إلغاء") }
                    }
                },
                confirmButton = { Button({ startShare(true) }) { Text("الشاشة كلها") } },
                dismissButton = { if (Build.VERSION.SDK_INT >= 34) OutlinedButton({ startShare(false) }) { Text("تطبيق معيّن") } },
            )
        }
        ask?.takeIf { it != "screen" }?.let { which ->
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
                    title = { Row(verticalAlignment = Alignment.CenterVertically) { LogoMark(30.dp, intro = true); Spacer(Modifier.width(6.dp)); ModelPicker() } },
                    actions = {
                        StopButton()
                        Box {
                            TextButton({ menu = true }) { Text("⋮", fontSize = 22.sp) }
                            DropdownMenu(menu, { menu = false }) {
                                                DropdownMenuItem({ Text("محادثة جديدة") }, { menu = false; vm.newChat() })
                                DropdownMenuItem({ Text("سجل المحادثات") }, { menu = false; vm.go(Screen.HISTORY) })
                                DropdownMenuItem({ Text("الأجهزة المرتبطة") }, { menu = false; vm.go(Screen.LINKED) })
                                DropdownMenuItem({ Text("المهارات") }, { menu = false; vm.go(Screen.SKILLS) })
                                DropdownMenuItem({ Text("الإعدادات") }, { menu = false; vm.go(Screen.SETTINGS) })
                                DropdownMenuItem({ Text("خروج") }, { menu = false; vm.signOut() })
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            },
            bottomBar = { Composer(st) },
        ) { pad -> ChatBody(Modifier.padding(pad).fillMaxSize(), st) }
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
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            },
            bottomBar = { Composer(st) },
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                CameraPreview(Modifier.fillMaxWidth().weight(0.42f))
                ChatBody(Modifier.fillMaxWidth().weight(0.58f), st)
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
    private fun ChatBody(modifier: Modifier, st: Starters) {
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
                EmptyState(Modifier.weight(1f).fillMaxWidth(), st)
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(visible) { Appear { when (it) { is Bubble -> BubbleView(it); is ActionItem -> ActionCard(it) } } }
                    if (vm.busy) item { Appear { Thinking() } }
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
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (vm.busy || vm.status == Status.LISTENING) Bars(active = true, height = 14.dp) else Box(Modifier.size(9.dp).clip(CircleShape).background(color))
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
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(if (limit == null) "توكنات اليوم: ${q.usedDaily} (بلا حد)" else "توكنات اليوم: ${q.usedDaily} من $limit", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (limit != null && limit > 0) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { (q.usedDaily.toFloat() / limit).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    @Composable
    private fun BubbleView(m: Bubble) {
        if (m.role == "user") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                Surface(
                    shape = RoundedCornerShape(22.dp, 22.dp, 22.dp, 6.dp), color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.widthIn(max = 320.dp).animateContentSize(),
                ) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        m.attachment?.let { Text("📎 $it", fontSize = 12.sp) }
                        if (m.images.isNotEmpty() && m.attachment == null) Text("🖼 ${m.images.size} لقطة مرفقة", fontSize = 12.sp)
                        Text(m.text, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        } else {
            // assistant: no bubble. The text sits on the canvas with the small logo mark at its start.
            Row(Modifier.fillMaxWidth().animateContentSize(), verticalAlignment = Alignment.Top) {
                Box(Modifier.padding(top = 6.dp)) { LogoMark(22.dp) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (m.text.startsWith("🔊 ")) {
                        val ctx = LocalContext.current
                        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.widthIn(max = 320.dp)) {
                            Row(Modifier.padding(start = 6.dp, end = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                TextButton({ Speaker.speak(ctx, m.text.removePrefix("🔊 ")) }) { Text("▶", fontSize = 18.sp) }
                                Text(m.text.removePrefix("🔊 "), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    } else
                    GenUi.split(m.text).forEach { seg ->
                        when (seg) {
                            is Seg.Md -> Text(seg.text, style = MaterialTheme.typography.bodyLarge)
                            // a card's buttons only fill the composer and send through the normal consent step
                            is Seg.Ui -> GenUiCard(seg.card) { say -> if (!vm.busy) { vm.draft = say; vm.send() } }
                        }
                    }
                }
            }
        }
    }

    /** Assistant is working: the same three bars as the logo, moving. */
    @Composable
    private fun Thinking() {
        Row(Modifier.fillMaxWidth().semantics { contentDescription = "جارٍ التفكير" }, verticalAlignment = Alignment.CenterVertically) {
            Bars(active = true, height = 18.dp)
            Spacer(Modifier.width(10.dp))
            Text("أفكّر…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    @Composable
    private fun EmptyState(modifier: Modifier, st: Starters) {
        Column(modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            LogoMark(76.dp, alive = true)
            Spacer(Modifier.height(18.dp))
            Text("بماذا أساعدك؟", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("اكتب، أو تحدّث، أو دعني أرى ما أمامك", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            // the one big card: voice, because the logo is a voice mark
            Surface(
                Modifier.fillMaxWidth().clickable(onClickLabel = "محادثة صوتية") { st.voice() },
                shape = RoundedCornerShape(22.dp), color = Brand.Navy, contentColor = Color.White,
            ) {
                Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("محادثة صوتية", fontWeight = FontWeight.Bold)
                        Text("تحدّث وأنا أسمع وأردّ", fontSize = 12.5.sp, color = Color.White.copy(alpha = 0.75f))
                    }
                    Bars(active = true, height = 30.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StarterTile("التقط صورة", Modifier.weight(1f), st.photo) { Glyph("camera", Brand.Blue) }
                StarterTile("شارك الشاشة", Modifier.weight(1f), st.screen) { Glyph("screen", Brand.Orange) }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SuggestionChip({ vm.draft = "ابحث لي عن آخر الأخبار في مصر" }, { Text("آخر الأخبار", fontSize = 13.sp) }, shape = RoundedCornerShape(50))
                SuggestionChip({ vm.draft = "قارن لي بين خيارين في جدول" }, { Text("قارن لي", fontSize = 13.sp) }, shape = RoundedCornerShape(50))
                SuggestionChip({ vm.draft = "ذكّرني بعد ساعة" }, { Text("ذكّرني", fontSize = 13.sp) }, shape = RoundedCornerShape(50))
            }
        }
    }

    @Composable
    private fun StarterTile(label: String, modifier: Modifier, onClick: () -> Unit, icon: @Composable () -> Unit) {
        Surface(
            modifier.clickable(onClickLabel = label) { onClick() }, shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                icon()
                Text(label, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
            }
        }
    }

    /** A step the agent wants to run. Read-only tools run by themselves; the rest wait for a tap. */
    @Composable
    private fun ActionCard(a: ActionItem) {
        Card(Modifier.fillMaxWidth().animateContentSize(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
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

        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).navigationBarsPadding().imePadding()) {
            vm.incoming?.let { IncomingCard(it) }
            vm.attachment?.let { a ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("📎 ${a.name} · ${kindLabel(a)}", Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(vm::clearAttachment) { Text("إزالة") }
                }
            }
            val slashQ = UserSkills.slashQuery(vm.draft)
            if (slashQ != null) {
                LaunchedEffect(Unit) { UserSkills.load(ctx) }
                val hits = UserSkills.items.filter { it.name.contains(slashQ) }.take(8)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (hits.isEmpty()) Text(if (UserSkills.items.isEmpty()) "لا توجد مهارات بعد — أضفها من الإعدادات ← المهارات" else "لا توجد مهارة بهذا الاسم", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    hits.forEach { s -> AssistChip({ vm.draft = UserSkills.complete(vm.draft, s.name) }, { Text("/" + s.name) }) }
                }
            }
            // floating pill: plus | field | mic | send
            Surface(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), shape = RoundedCornerShape(30.dp),
                color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline), shadowElevation = 6.dp,
            ) {
                Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        RoundBtn(40.dp, "إرفاق أو بدء جلسة", MaterialTheme.colorScheme.surfaceVariant) { plus = true }
                        DropdownMenu(plus, { plus = false }) {
                            DropdownMenuItem({ Text("التقاط صورة") }, { plus = false; st.photo() })
                            DropdownMenuItem({ Text("مسح رمز QR") }, { plus = false; vm.go(Screen.QR) })
                            DropdownMenuItem({ Text("اختيار ملف أو صورة") }, { plus = false; picker.launch(arrayOf("image/*", "application/pdf", "text/*", "application/json", "application/xml")) })
                            DropdownMenuItem({ Text(if (LiveHub.cameraOn) "الكاميرا الحية (تعمل)" else "الكاميرا الحية") }, { plus = false; if (LiveHub.cameraOn) vm.go(Screen.LIVE) else st.live() })
                            DropdownMenuItem({ Text(if (LiveHub.screenOn) "إيقاف مشاركة الشاشة" else "مشاركة الشاشة") }, { plus = false; if (LiveHub.screenOn) ScreenShareService.stop(ctx) else st.screen() })
                            DropdownMenuItem({ Text(if (vm.handsFree) "إيقاف المحادثة الصوتية" else "محادثة صوتية مستمرة") }, { plus = false; st.voice() })
                        }
                    }
                    TextField(
                        vm.draft, { vm.draft = it }, Modifier.weight(1f), placeholder = { Text(vm.voiceHint.ifEmpty { "اكتب رسالة…" }) }, maxLines = 5,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
                        ),
                    )
                    val dictHf = remember { HandsFree(ctx, { vm.draft = (vm.draft + " " + it).trim(); vm.setListening(false) }, { vm.setListening(false); vm.voiceHint = ""; vm.error = it }, onStage = { vm.voiceHint = it }) }
                    DisposableEffect(Unit) { onDispose { dictHf.destroy() } }
                    RoundBtn(46.dp, "إملاء بالصوت", MaterialTheme.colorScheme.surfaceVariant) {
                        if (!SpeechOptions.available(ctx)) { vm.voiceHelp = true; return@RoundBtn }
                        if (VoiceRoute.sttCloud(ctx) || !SpeechOptions.systemDictation(ctx)) {
                            if (Needs.missing(ctx, Need.MIC)) { Needs.ask(ctx, Need.MIC); return@RoundBtn }
                            if (dictHf.listening) { dictHf.stop(); vm.setListening(false) } else { vm.setListening(true); dictHf.listen() }
                            return@RoundBtn
                        }
                        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            .putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدّث الآن")
                        try { vm.setListening(true); dictate.launch(i) } catch (e: ActivityNotFoundException) { vm.setListening(false); vm.voiceHelp = true }
                    }
                    Spacer(Modifier.width(6.dp))
                    val canSend = !vm.busy && (vm.draft.isNotBlank() || vm.attachment != null)
                    RoundBtn(46.dp, "إرسال", if (canSend) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, enabled = canSend) { vm.send() }
                }
            }
        }
    }

    @Composable
    private fun RoundBtn(size: androidx.compose.ui.unit.Dp, label: String, bg: Color, enabled: Boolean = true, onClick: () -> Unit) {
        Box(
            Modifier.size(size).clip(CircleShape).background(bg).clickable(enabled = enabled, onClickLabel = label) { onClick() }.semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            when (label) {
                "إرسال" -> Text("↑", fontSize = 20.sp, color = Brand.Navy, fontWeight = FontWeight.Bold)
                "إملاء بالصوت" -> Bars(active = false, height = 16.dp)
                else -> Text("＋", fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurface)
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
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun SendConsent(p: PendingSend) {
        ModalBottomSheet(
            onDismissRequest = vm::cancelSend, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 22.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("إرسال إلى الذكاء الاصطناعي؟", style = MaterialTheme.typography.titleLarge)
                Text("سيُرسل إلى الخادم السحابي ما يلي فقط:", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                var n = 0
                if (p.text.isNotEmpty()) SendRow(++n, "رسالتك", "«${p.text.take(120)}»")
                p.attachment?.let { a ->
                    SendRow(++n, kindLabel(a), buildString {
                        append("${a.name} (حوالي ${a.approxKb} ك.ب)")
                        a.text?.let { append("\n«${it.take(160).replace('\n', ' ')}…»") }
                        if (a.kind == "pdf") append("\nتُرسل الصفحات كصور.")
                    })
                }
                if (p.live.isNotEmpty()) SendRow(++n, "لقطة حية", LiveHub.describeSources())
                if (p.memory.isNotEmpty()) SendRow(++n, "${p.memory.size} عنصر من ذاكرتك المحلية", "يمكنك إيقاف ذلك من الإعدادات")
                Text("لا يُرسل أي شيء آخر من هاتفك.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(vm::confirmSend, Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(18.dp)) { Text("إرسال", fontWeight = FontWeight.SemiBold) }
                OutlinedButton(vm::cancelSend, Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)) { Text("إلغاء") }
            }
        }
    }

    @Composable
    private fun SendRow(n: Int, title: String, sub: String) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
            Text("$n", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Column { Text(title, fontWeight = FontWeight.Medium); if (sub.isNotBlank()) Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Messages ease in once; scrolling back to them later shows them at rest (the state survives scrolling off-screen). */
@Composable
private fun Appear(content: @Composable () -> Unit) {
    val reduced = rememberReducedMotion()
    var shown by rememberSaveable { mutableStateOf(reduced) }
    LaunchedEffect(Unit) { shown = true }
    AnimatedVisibility(shown, enter = if (reduced) EnterTransition.None else fadeIn(tween(220)) + slideInVertically(tween(280)) { it / 10 }) { content() }
}
