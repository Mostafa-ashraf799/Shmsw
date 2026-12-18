package app.shmsw

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import android.util.Base64
import androidx.core.content.ContextCompat
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import kotlin.math.sqrt

/**
 * Speech-to-text without a phone recognizer: records one short phrase (stops by itself after a pause), wraps it as WAV
 * and sends it to the server, which transcribes it with the model the admin named "stt". Audio is not stored anywhere.
 */
object CloudStt {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var cancelled = false
    @Volatile var active = false; private set

    fun cancel() { cancelled = true }

    /** Result is delivered on the main thread. An empty string means nothing was said. */
    fun listen(ctx: Context, maxSeconds: Int = 12, done: (Result<String>) -> Unit) {
        val app = ctx.applicationContext
        listenWith(ctx, maxSeconds, { pcm -> runBlocking { Api(app).transcribe(Base64.encodeToString(wav(pcm, 16000), Base64.NO_WRAP), Prefs.sttLang) } }, done = done)
    }

    /** Records one phrase and hands the raw 16 kHz mono PCM to [process] on the worker thread (used by the server and the local model). */
    fun listenWith(ctx: Context, maxSeconds: Int, process: (ByteArray) -> String, onRecorded: (() -> Unit)? = null, done: (Result<String>) -> Unit) {
        val app = ctx.applicationContext
        if (active) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { done(Result.failure(IllegalStateException("صلاحية الميكروفون مطلوبة"))); return }
        active = true; cancelled = false
        Thread {
            val res = runCatching { record(maxSeconds)?.also { if (onRecorded != null) main.post { onRecorded() } }?.let(process).orEmpty() }
            active = false
            main.post { Orb.level = 0f; if (!cancelled) done(res) }
        }.apply { name = "shmsw-cloud-stt"; isDaemon = true }.start()
    }

    private fun record(maxSeconds: Int): ByteArray? {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw IllegalStateException("الميكروفون غير متاح")
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate / 2))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException("تعذّر فتح الميكروفون (قد يكون مستخدماً الآن)") }
        val pcm = ByteArrayOutputStream()
        val chunk = ShortArray(rate / 10)   // 100 ms
        var spoke = false; var quiet = 0; var elapsed = 0
        try {
            rec.startRecording()
            while (!cancelled && elapsed < maxSeconds * 10) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n <= 0) break
                var sum = 0.0; for (i in 0 until n) sum += chunk[i].toDouble() * chunk[i]
                val rms = sqrt(sum / n)
                Orb.pushLevel((rms / 5000.0).toFloat().coerceIn(0f, 1f))
                val bytes = ByteArray(n * 2); for (i in 0 until n) { bytes[2 * i] = (chunk[i].toInt() and 0xFF).toByte(); bytes[2 * i + 1] = (chunk[i].toInt() shr 8).toByte() }
                pcm.write(bytes)
                elapsed++
                if (rms > 700) { spoke = true; quiet = 0 } else quiet++
                if (spoke && quiet >= 12) break           // ~1.2 s of silence after speech
                if (!spoke && elapsed >= 60) return null    // nothing said in 6 s
            }
        } finally { runCatching { rec.stop() }; rec.release() }
        if (!spoke) return null
        return pcm.toByteArray()
    }

    internal fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun i32(v: Int) { out.write(v and 255); out.write(v shr 8 and 255); out.write(v shr 16 and 255); out.write(v shr 24 and 255) }
        fun i16(v: Int) { out.write(v and 255); out.write(v shr 8 and 255) }
        out.write("RIFF".toByteArray()); i32(36 + pcm.size); out.write("WAVEfmt ".toByteArray()); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
        out.write("data".toByteArray()); i32(pcm.size); out.write(pcm)
        return out.toByteArray()
    }
}

/**
 * Which engine speaks / listens: the server model first (set by the admin as "stt" / "tts"), and when it is missing,
 * offline or over quota the next engine takes over at once, without telling the user. A failed engine is skipped for a while.
 */
object VoiceRoute {
    @Volatile private var sttDown = 0L
    @Volatile private var ttsDown = 0L
    private fun long(e: Throwable) = e is ApiException && (e.code.endsWith("_not_configured") || e.code == "signed_out")
    private fun signedIn(ctx: Context) = Api(ctx).load() != null
    fun sttCloud(ctx: Context) = Prefs.voiceMode == 0 && System.currentTimeMillis() > sttDown && signedIn(ctx)
    fun ttsCloud(ctx: Context) = Prefs.voiceMode == 0 && System.currentTimeMillis() > ttsDown && signedIn(ctx)
    @Volatile var lastStt: String? = null
    fun sttFailed(e: Throwable) { lastStt = e.message?.take(160); sttDown = System.currentTimeMillis() + if (long(e)) 30 * 60_000L else 90_000L }
    fun ttsFailed(e: Throwable) { ttsDown = System.currentTimeMillis() + if (long(e)) 30 * 60_000L else 90_000L }
}

/** What speech features this phone has, shown in settings so a failure is explained instead of silent. */
object VoiceCheck {
    fun recognizer(ctx: Context): String = when {
        android.os.Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) -> "ondevice"
        SpeechRecognizer.isRecognitionAvailable(ctx) -> "system"
        else -> "none"
    }
}

/** Speech from the server (open-source or hosted TTS behind an OpenAI-compatible endpoint); used when the phone has no engine or the user chose it. */
object CloudTts {
    private var player: android.media.MediaPlayer? = null
    @Volatile private var gen = 0
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun stop() { gen++; main.post { runCatching { player?.stop() }; runCatching { player?.release() }; player = null } }

    fun speak(ctx: android.content.Context, text: String, fallback: (() -> Unit)? = null) {
        val app = ctx.applicationContext; val my = ++gen
        Speaker.cloudStarted()
        Thread {
            try {
                val bytes = kotlinx.coroutines.runBlocking { Api(app).speech(text) }
                if (my != gen) return@Thread
                val f = java.io.File(app.cacheDir, "tts-$my.mp3").apply { writeBytes(bytes) }
                main.post {
                    if (my != gen) { f.delete(); return@post }
                    runCatching { player?.release() }
                    player = android.media.MediaPlayer().apply {
                        setDataSource(f.absolutePath)
                        setOnCompletionListener { f.delete(); Speaker.cloudFinished() }
                        setOnErrorListener { _, _, _ -> f.delete(); VoiceRoute.ttsFailed(IllegalStateException("play")); if (fallback != null) fallback() else Speaker.cloudFinished("تعذّر تشغيل الصوت القادم من الخادم"); true }
                        setOnPreparedListener { start() }
                        prepareAsync()
                    }
                }
            } catch (e: Throwable) {
                if (my == gen) main.post {
                    VoiceRoute.ttsFailed(e)
                    if (fallback != null) fallback() else Speaker.cloudFinished(e.message?.take(120) ?: "تعذّر النطق عبر الخادم")
                }
            }
        }.apply { name = "shmsw-cloud-tts"; isDaemon = true }.start()
    }
}
