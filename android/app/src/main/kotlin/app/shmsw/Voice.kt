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
        if (active) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { done(Result.failure(IllegalStateException("صلاحية الميكروفون مطلوبة"))); return }
        active = true; cancelled = false
        Thread {
            val res = runCatching { record(maxSeconds)?.let { wav -> runBlocking { Api(app).transcribe(Base64.encodeToString(wav, Base64.NO_WRAP), Prefs.sttLang) } }.orEmpty() }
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
        return wav(pcm.toByteArray(), rate)
    }

    private fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val out = ByteArrayOutputStream(44 + pcm.size)
        fun i32(v: Int) { out.write(v and 255); out.write(v shr 8 and 255); out.write(v shr 16 and 255); out.write(v shr 24 and 255) }
        fun i16(v: Int) { out.write(v and 255); out.write(v shr 8 and 255) }
        out.write("RIFF".toByteArray()); i32(36 + pcm.size); out.write("WAVEfmt ".toByteArray()); i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
        out.write("data".toByteArray()); i32(pcm.size); out.write(pcm)
        return out.toByteArray()
    }
}

/** What speech features this phone has, shown in settings so a failure is explained instead of silent. */
object VoiceCheck {
    fun recognizer(ctx: Context): String = when {
        android.os.Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) -> "ondevice"
        SpeechRecognizer.isRecognitionAvailable(ctx) -> "system"
        else -> "none"
    }
}
