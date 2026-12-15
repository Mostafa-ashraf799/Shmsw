package app.shmsw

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

    val active get() = cameraOn || screenOn

    /** Newest frames from every session that is currently on. */
    fun frames(): List<String> = buildList {
        if (cameraOn) cameraFrame?.let(::add)
        if (screenOn) screenFrame?.let(::add)
    }

    fun describeSources() = listOfNotNull("الكاميرا".takeIf { cameraOn }, "الشاشة".takeIf { screenOn }).joinToString(" + ")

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

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(id: String?) { speaking = true; Orb.mode = OrbMode.SPEAKING }
        override fun onDone(id: String?) { finish() }
        @Deprecated("Deprecated in Java") override fun onError(id: String?) { finish() }
        override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) { Orb.pushLevel(0.45f + 0.5f * ((end * 7 + start * 3) % 10) / 10f) }
    }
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
        if (tts != null && engineUsed != Prefs.ttsEngine) { tts?.shutdown(); tts = null; ready = false }
        if (tts == null) {
            queued = clean; engineUsed = Prefs.ttsEngine
            val init = TextToSpeech.OnInitListener { st ->
                if (st == TextToSpeech.SUCCESS) {
                    val r = tts?.setLanguage(Locale("ar"))
                    if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts?.language = Locale.getDefault()
                    tts?.setOnUtteranceProgressListener(listener)
                    ready = true
                    queued?.let { say(it) }; queued = null
                }
            }
            tts = if (Prefs.ttsEngine.isBlank()) TextToSpeech(ctx.applicationContext, init) else TextToSpeech(ctx.applicationContext, init, Prefs.ttsEngine)
        } else if (!ready) queued = clean else say(clean)
    }

    private fun say(t: String) {
        speaking = true; Orb.mode = OrbMode.SPEAKING
        tts?.setSpeechRate(Prefs.ttsRate); tts?.setPitch(Prefs.ttsPitch)
        tts?.speak(t, TextToSpeech.QUEUE_FLUSH, null, "shmsw")
    }
    fun stop() { queued = null; tts?.stop(); speaking = false; Orb.level = 0f; Orb.mode = OrbMode.IDLE }
}

/**
 * Hands-free voice (blueprint §11, without a wake word): it listens only while the user has switched
 * "محادثة صوتية" on and the mic indicator is showing. Not in the background. Audio is not recorded by shmsw.
 */
class HandsFree(private val ctx: Context, private val onText: (String) -> Unit, private val onFail: (String) -> Unit) {
    var listening by mutableStateOf(false); private set
    private var rec: SpeechRecognizer? = null
    private var errors = 0

    private val listener = object : RecognitionListener {
        override fun onResults(r: Bundle?) {
            listening = false; errors = 0
            r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let(onText)
        }
        override fun onError(code: Int) {
            listening = false
            when (code) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Unit           // silence: just listen again
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> onFail("صلاحية الميكروفون مطلوبة")
                else -> if (++errors >= 3) onFail("تعذّر التعرف على الصوت. حاول لاحقاً.")
            }
        }
        override fun onReadyForSpeech(p: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(v: Float) { Orb.pushLevel((v + 2f) / 12f) }
        override fun onBufferReceived(b: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(p: Bundle?) {}
        override fun onEvent(t: Int, p: Bundle?) {}
    }

    fun listen() {
        if (listening) return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { onFail("لا توجد خدمة للتعرف على الصوت على هذا الهاتف"); return }
        val r = rec ?: SpeechRecognizer.createSpeechRecognizer(ctx).also { it.setRecognitionListener(listener); rec = it }
        listening = true
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.sttLang.ifBlank { Locale.getDefault().toLanguageTag() }))
    }

    fun stop() { listening = false; rec?.cancel() }
    fun destroy() { rec?.destroy(); rec = null; listening = false }
}
