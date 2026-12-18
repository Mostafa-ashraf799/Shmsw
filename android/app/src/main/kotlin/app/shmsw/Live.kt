package app.shmsw

import kotlinx.coroutines.runBlocking
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Shared state for the live sessions. A session is on only while its indicator is on:
 * the camera lives with the Live screen, the screen share lives with a foreground service + notification.
 * Frames are kept in memory only (latest one), never written to disk.
 */
object LiveHub {
    var cameraOn by mutableStateOf(false)
    var screenOn by mutableStateOf(false)
    @Volatile var cameraFrame: String? = null
    @Volatile var screenFrame: String? = null

    @Volatile var frameAt = 0L
    val active get() = cameraOn || screenOn

    /** While the user is inside shmsw itself, a screen frame would only show shmsw, so it is not attached (the model is told to look when needed). */
    private val screenAttachable get() = screenOn && !Assistant.appVisible

    /** Newest frames from every session that is currently on. */
    fun frames(): List<String> = buildList {
        if (cameraOn) cameraFrame?.let(::add)
        if (screenAttachable) screenFrame?.let(::add)
    }

    fun describeSources() = listOfNotNull("الكاميرا".takeIf { cameraOn }, "الشاشة".takeIf { screenAttachable }).joinToString(" + ")

    /** A screen frame taken with shmsw's own floating logo and bar hidden, so the model sees what is underneath them. */
    suspend fun freshScreenFrame(): String? {
        if (!screenOn) return null
        val t0 = android.os.SystemClock.elapsedRealtime()
        val hidden = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { Orb.setHidden(true) }
        try {
            if (hidden) {
                kotlinx.coroutines.delay(150)
                while (frameAt < t0 + 100 && android.os.SystemClock.elapsedRealtime() < t0 + 1300) kotlinx.coroutines.delay(60)
            }
            return screenFrame
        } finally { if (hidden) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.Main) { Orb.setHidden(false) } }
    }

    fun encode(b: Bitmap, maxSide: Int = 1280, rotate: Float = 0f): String {
        val s = minOf(1f, maxSide.toFloat() / maxOf(b.width, b.height))
        val m = Matrix().apply { postScale(s, s); postRotate(rotate) }
        val out = ByteArrayOutputStream()
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true).compress(Bitmap.CompressFormat.JPEG, 75, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun stopCamera() { cameraOn = false; cameraFrame = null }
}

/** Live camera preview + a frame grabber (about one frame per 0.8 s kept in memory). Runs only while this composable is on screen. */
@Composable
fun CameraPreview(modifier: Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val exec = androidx.compose.runtime.remember { Executors.newSingleThreadExecutor() }
    DisposableEffect(Unit) {
        onDispose {
            LiveHub.cameraFrame = null
            runCatching { ProcessCameraProvider.getInstance(ctx).get().unbindAll() }
            exec.shutdown()
        }
    }
    AndroidView(modifier = modifier, factory = { c ->
        val view = PreviewView(c)
        val future = ProcessCameraProvider.getInstance(c)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
            var last = 0L
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(ResolutionSelector.Builder().setResolutionStrategy(
                    ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)).build())
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(exec) { img ->
                val now = SystemClock.elapsedRealtime()
                if (now - last > 800) {
                    last = now
                    runCatching { LiveHub.cameraFrame = LiveHub.encode(img.toBitmap(), rotate = img.imageInfo.rotationDegrees.toFloat()) }
                }
                img.close()
            }
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(c))
        view
    })
}

/**
 * Reads replies aloud with the phone's own text-to-speech (no permission, works offline). The engine, speed and pitch are the
 * user's choice. While it speaks the floating logo moves with the words: Android doesn't expose the speaker's audio level to
 * an app without the recording permission, so the bars follow the speech progress instead.
 */
object Speaker {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var queued: String? = null
    private var engineUsed = ""
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    var speaking by mutableStateOf(false)
    /** Why speech is not working, in words for the user; null when fine. */
    var problem by mutableStateOf<String?>(null)
    var dataMissing by mutableStateOf(false)
    /** No speech engine is installed and server speech is off: the app shows what to do (see TtsHelpDialog). */
    var noEngine by mutableStateOf(false)
    private var warnedNoEngine = false
    fun hasEngine(ctx: Context) = ctx.packageManager.queryIntentServices(Intent("android.intent.action.TTS_SERVICE"), 0).isNotEmpty()

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(id: String?) { speaking = true; Orb.mode = OrbMode.SPEAKING }
        override fun onDone(id: String?) { finish() }
        @Deprecated("Deprecated in Java") override fun onError(id: String?) { problem = "المحرك رفض النطق. جرّب محركاً آخر من الإعدادات."; finish() }
        override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) { Orb.pushLevel(0.45f + 0.5f * ((end * 7 + start * 3) % 10) / 10f) }
    }
    internal fun cloudStarted() { speaking = true; Orb.mode = OrbMode.SPEAKING }
    internal fun cloudFinished(err: String? = null) { if (err != null) problem = err; finish() }
    private fun finish() { speaking = false; Orb.level = 0f; Orb.mode = OrbMode.IDLE; main.post { Orb.idleSoon(appCtx ?: return@post) } }
    private var appCtx: Context? = null

    /** Installed engines (package, label) for the settings screen. */
    fun engines(ctx: Context): List<Pair<String, String>> {
        val t = TextToSpeech(ctx.applicationContext, null)
        return try { t.engines.map { it.name to it.label } } finally { t.shutdown() }
    }

    fun speak(ctx: Context, text: String) {
        appCtx = ctx.applicationContext
        val clean = text.replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), " ").replace(Regex("[*_`#>]"), "").take(1500)
        if (clean.isBlank()) return
        if (VoiceRoute.ttsCloud(ctx)) { CloudTts.speak(ctx, clean) { speakLocal(ctx, clean) }; return }
        speakLocal(ctx, clean)
    }

    /** The phone's own engine: the automatic fallback when the server voice is unavailable. */
    internal fun speakLocal(ctx: Context, clean: String) {
        if (!hasEngine(ctx)) {
            finish()
            if (!warnedNoEngine) { warnedNoEngine = true; noEngine = true }
            return
        }
        if (tts != null && engineUsed != Prefs.ttsEngine) { tts?.shutdown(); tts = null; ready = false }
        if (tts == null) {
            queued = clean; engineUsed = Prefs.ttsEngine
            start(ctx.applicationContext, Prefs.ttsEngine, allowFallback = true)
        } else if (!ready) queued = clean else say(clean)
    }

    private fun start(app: Context, engine: String, allowFallback: Boolean) {
        var created: TextToSpeech? = null
        var failedEarly = false
        val init = TextToSpeech.OnInitListener { st ->
            val t = created
            if (st != TextToSpeech.SUCCESS || t == null) {
                if (t == null) failedEarly = true   // reported before the constructor returned
                runCatching { t?.shutdown() }
                if (tts === t) { tts = null; ready = false }
                if (engine.isNotBlank() && allowFallback) { start(app, "", allowFallback = false); return@OnInitListener }   // chosen engine is gone: try the default
                queued = null; problem = "تعذّر تشغيل محرك النطق. تأكد من وجود محرك تحويل نص إلى كلام في إعدادات الهاتف."
                return@OnInitListener
            }
            var r = t.setLanguage(Locale("ar"))
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                dataMissing = true
                r = t.setLanguage(Locale.getDefault())
                problem = if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) "المحرك لا يملك صوتاً عربياً ولا صوت لغة الهاتف. ثبّت بيانات الصوت." else "لا يوجد صوت عربي في المحرك الحالي؛ يُستخدم صوت لغة الهاتف."
                appCtxOrNull()?.let { Needs.ask(it, Need.VOICE_DATA) }
            } else { dataMissing = false; problem = null }
            t.setOnUtteranceProgressListener(listener)
            ready = true
            queued?.let { say(it) }; queued = null
        }
        created = if (engine.isBlank()) TextToSpeech(app, init) else TextToSpeech(app, init, engine)
        if (!failedEarly) tts = created
    }
    private fun appCtxOrNull() = appCtx

    private fun say(t: String) {
        speaking = true; Orb.mode = OrbMode.SPEAKING
        tts?.setSpeechRate(Prefs.ttsRate); tts?.setPitch(Prefs.ttsPitch)
        val r = tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "shmsw")
        if (r == TextToSpeech.ERROR) { problem = "فشل النطق. جرّب محركاً آخر."; speaking = false; Orb.mode = OrbMode.IDLE }
    }
    fun stop() { queued = null; CloudTts.stop(); tts?.stop(); speaking = false; Orb.level = 0f; Orb.mode = OrbMode.IDLE }
}

/**
 * Hands-free voice (blueprint §11, without a wake word): it listens only while the user has switched
 * "محادثة صوتية" on and the mic indicator is showing. Not in the background. Audio is not recorded by shmsw.
 */
class HandsFree(private val ctx: Context, private val onText: (String) -> Unit, private val onFail: (String) -> Unit, private val onPartial: (String) -> Unit = {}, private val onStage: (String) -> Unit = {}) {
    var listening by mutableStateOf(false); private set
    private var rec: SpeechRecognizer? = null
    private var errors = 0

    private val listener = object : RecognitionListener {
        override fun onResults(r: Bundle?) {
            listening = false; errors = 0; onStage("")
            r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onText)
        }
        override fun onError(code: Int) {
            listening = false
            when (code) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Unit           // silence: just listen again
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> onFail("صلاحية الميكروفون مطلوبة")
                else -> if (++errors >= 2) { errors = 0; onFail("خدمة التعرّف على الكلام في الهاتف لا تستجيب") }
            }
        }
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(v: Float) { Orb.pushLevel((v + 2f) / 12f) }
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(p: Bundle?) { p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onPartial) }
        override fun onEvent(t: Int, p: Bundle?) {}
    }

    fun listen() {
        if (listening) return
        listening = true
        onStage("🎤 أسمعك… تكلّم الآن")
        if (VoiceRoute.sttCloud(ctx)) {
            CloudStt.listenWith(ctx, 12, { pcm -> runBlocking { Api(ctx).transcribe(Base64.encodeToString(CloudStt.wav(pcm, 16000), Base64.NO_WRAP), Prefs.sttLang) } }, { onStage("⏳ جاري تحويل كلامك إلى نص…") }) { r ->
                listening = false; onStage("")
                r.onSuccess { if (it.isNotBlank()) onText(it) }
                 .onFailure { e -> if (e is ApiException) { VoiceRoute.sttFailed(e); fallback() } else onFail(e.message ?: "تعذّر تحويل الصوت إلى نص") }
            }
            return
        }
        fallback()
    }

    /** Server voice is off or failed: the phone recognizer. */
    private fun fallback() {
        listening = true
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { listening = false; onStage("")
            onFail("تعذّر تحويل الكلام." + (VoiceRoute.lastStt?.let { " سبب تعذّر الخادم: $it." } ?: "") + " الهاتف ليس فيه خدمة تعرّف على الكلام؛ اضبط نموذج الصوت من لوحة الإدارة (صفحة «الصوت») أو اكتب رسالتك"); return }
        val r = rec ?: SpeechRecognizer.createSpeechRecognizer(ctx).also { it.setRecognitionListener(listener); rec = it }
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.sttLang.ifBlank { Locale.getDefault().toLanguageTag() }))
    }

    fun stop() { listening = false; onStage(""); CloudStt.cancel(); rec?.cancel() }
    fun destroy() { rec?.destroy(); rec = null; listening = false }
}
