package app.shmsw

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.math.sqrt

/**
 * Speech-to-text that runs entirely on the phone (Vosk). The user downloads a model once (zip, from the list below or from
 * any link, e.g. a Hugging Face "resolve" URL to a Vosk-format zip) and after that no audio leaves the device.
 */
object LocalModels {
    class Entry(val id: String, val title: String, val url: String, val mb: Int, val note: String)

    /** Official Vosk models. Note: there is no small Modern Standard Arabic model; the Arabic ones are large. */
    val catalog = listOf(
        Entry("ar-mgb2", "عربي فصيح (دقة جيدة)", "https://alphacephei.com/vosk/models/vosk-model-ar-mgb2-0.4.zip", 318, "كبير، يحتاج هاتفاً بذاكرة 4GB+"),
        Entry("ar-tn-small", "عربي تونسي (صغير)", "https://alphacephei.com/vosk/models/vosk-model-small-ar-tn-0.1-linto.zip", 158, "لهجة تونسية، أخفّ"),
        Entry("en-us-small", "English (خفيف جداً)", "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip", 40, "أسرع نموذج"),
        Entry("fr-small", "Français", "https://alphacephei.com/vosk/models/vosk-model-small-fr-0.22.zip", 41, ""),
        Entry("es-small", "Español", "https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip", 39, ""),
        Entry("de-small", "Deutsch", "https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip", 45, ""),
        Entry("tr-small", "Türkçe", "https://alphacephei.com/vosk/models/vosk-model-small-tr-0.3.zip", 35, ""),
        Entry("fa-small", "فارسی", "https://alphacephei.com/vosk/models/vosk-model-small-fa-0.42.zip", 53, ""),
    )

    var progress by mutableStateOf<Map<String, Float>>(emptyMap()); private set   // id -> 0..1, or -1 when the size is unknown
    var error by mutableStateOf<String?>(null)
    var rev by mutableStateOf(0); private set       // bumped when the set of installed models changes, so the UI refreshes
    private val cancel: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val main = Handler(Looper.getMainLooper())

    private fun root(ctx: Context) = File(ctx.filesDir, "vosk").apply { mkdirs() }
    fun dirOf(ctx: Context, id: String) = File(root(ctx), id)

    fun installed(ctx: Context): List<String> =
        root(ctx).listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") && (File(it, "am").isDirectory || File(it, "final.mdl").exists()) }
            ?.map { it.name }?.sorted().orEmpty()

    fun titleOf(id: String) = catalog.firstOrNull { it.id == id }?.title ?: id.removePrefix("custom-")
    fun sizeMb(ctx: Context, id: String): Int = dirOf(ctx, id).walkTopDown().filter { it.isFile }.sumOf { it.length() }.div(1_000_000).toInt()

    private fun setProgress(id: String, v: Float?) = main.post { progress = if (v == null) progress - id else progress + (id to v) }

    fun cancelDownload(id: String) { cancel.add(id) }

    fun delete(ctx: Context, id: String) {
        if (Prefs.sttLocalModel == id) { LocalStt.unload(); Prefs.putSttLocalModel("") }
        dirOf(ctx, id).deleteRecursively()
        rev++
    }

    fun customId(url: String): String =
        "custom-" + url.substringBefore('?').substringAfterLast('/').removeSuffix(".zip").replace(Regex("[^A-Za-z0-9._-]"), "_").take(40).ifEmpty { "model" }

    fun download(ctx: Context, id: String, url: String) {
        val app = ctx.applicationContext
        if (progress.containsKey(id)) return
        val u = runCatching { java.net.URI(url.trim()).toURL() }.getOrNull()
        if (u == null || u.protocol != "https") { error = "الرابط يجب أن يبدأ بـ https وينتهي بملف zip"; return }
        error = null; cancel.remove(id); setProgress(id, -1f)
        Thread {
            val base = root(app)
            val zip = File(base, ".$id.zip"); val tmp = File(base, ".$id.tmp")
            try {
                tmp.deleteRecursively(); zip.delete()
                val c = u.openConnection() as HttpURLConnection
                c.connectTimeout = 15000; c.readTimeout = 30000; c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "shmsw-android")
                if (c.responseCode !in 200..299) throw IllegalStateException("الخادم ردّ بالرمز ${c.responseCode}")
                val total = c.contentLengthLong
                if (total > 0 && base.usableSpace < total * 3) throw IllegalStateException("المساحة لا تكفي (يلزم نحو ${total * 3 / 1_000_000} MB)")
                var done = 0L
                c.inputStream.use { ins -> zip.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (id in cancel) throw InterruptedException()
                        val n = ins.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0) setProgress(id, (done.toFloat() / total * 0.9f).coerceAtMost(0.9f))
                    }
                } }
                setProgress(id, 0.92f)
                unzip(zip, tmp)
                val rootDir = findModelRoot(tmp) ?: throw IllegalStateException("الملف ليس نموذج Vosk (لم أجد مجلد am داخله)")
                val dest = File(base, id); dest.deleteRecursively()
                if (!rootDir.renameTo(dest)) { rootDir.copyRecursively(dest, true) }
                if (Prefs.sttLocalModel.isEmpty()) main.post { Prefs.putSttLocalModel(id); Prefs.putSttLocal(true) }
            } catch (e: InterruptedException) { error = "أُلغي التنزيل"
            } catch (e: Throwable) { error = (e.message ?: "تعذّر التنزيل").take(160)
            } finally { zip.delete(); tmp.deleteRecursively(); setProgress(id, null); main.post { rev++ } }
        }.apply { name = "shmsw-model-dl"; isDaemon = true }.start()
    }

    private fun unzip(zip: File, to: File) {
        to.mkdirs()
        val canon = to.canonicalPath + File.separator
        var budget = 3_000_000_000L
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            while (true) {
                val e = zin.nextEntry ?: break
                val f = File(to, e.name)
                if (!f.canonicalPath.startsWith(canon)) throw IllegalStateException("ملف مضغوط غير آمن")   // zip-slip guard
                if (e.isDirectory) { f.mkdirs(); continue }
                f.parentFile?.mkdirs()
                f.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) { val n = zin.read(buf); if (n < 0) break; budget -= n; if (budget < 0) throw IllegalStateException("الملف أكبر من المتوقع"); out.write(buf, 0, n) }
                }
            }
        }
    }

    /** The folder that holds "am/" (the zip usually wraps the model in one folder). */
    private fun findModelRoot(dir: File): File? {
        if (File(dir, "am").isDirectory || File(dir, "final.mdl").exists()) return dir
        return dir.listFiles()?.filter { it.isDirectory }?.firstNotNullOfOrNull { findModelRoot(it) }
    }
}

object LocalStt {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var model: Model? = null
    @Volatile private var loaded: String? = null
    @Volatile private var cancelled = false
    @Volatile var active = false; private set

    fun ready(ctx: Context) = Prefs.sttLocal && Prefs.sttLocalModel.isNotEmpty() && Prefs.sttLocalModel in LocalModels.installed(ctx)
    fun cancel() { cancelled = true }

    @Synchronized fun unload() { runCatching { model?.close() }; model = null; loaded = null }

    @Synchronized private fun load(ctx: Context): Model {
        val id = Prefs.sttLocalModel
        if (model != null && loaded == id) return model!!
        unload()
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        return Model(LocalModels.dirOf(ctx, id).absolutePath).also { model = it; loaded = id }
    }

    /** Listens for one phrase. [onPartial] gets the words as they are recognised; [done] gets the final text ("" = nothing said). Both run on the main thread. */
    fun listen(ctx: Context, maxSeconds: Int = 15, levelScale: Float = 1f, onPartial: (String) -> Unit = {}, done: (Result<String>) -> Unit) {
        val app = ctx.applicationContext
        if (active) return
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { done(Result.failure(IllegalStateException("صلاحية الميكروفون مطلوبة"))); return }
        active = true; cancelled = false
        Thread {
            val res = runCatching { run(app, maxSeconds, levelScale, onPartial) }
            active = false
            main.post { Orb.level = 0f; if (!cancelled) done(res.recoverCatching { throw IllegalStateException(readable(it)) }) }
        }.apply { name = "shmsw-local-stt"; isDaemon = true }.start()
    }

    private fun readable(t: Throwable) = when (t) {
        is OutOfMemoryError -> "الذاكرة لا تكفي لهذا النموذج. جرّب نموذجاً أصغر"
        is UnsatisfiedLinkError -> "مكتبة التعرّف المحلي لا تعمل على هذا الجهاز"
        else -> t.message ?: "تعذّر التعرّف المحلي"
    }

    private fun run(ctx: Context, maxSeconds: Int, levelScale: Float, onPartial: (String) -> Unit): String {
        val m = load(ctx)
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw IllegalStateException("الميكروفون غير متاح")
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException("تعذّر فتح الميكروفون (قد يكون مستخدماً الآن)") }
        val r = Recognizer(m, rate.toFloat())
        val chunk = ShortArray(rate / 10)
        var last = ""; var ticks = 0
        try {
            rec.startRecording()
            while (!cancelled && ticks < maxSeconds * 10) {
                val n = rec.read(chunk, 0, chunk.size)
                if (n <= 0) break
                ticks++
                var sum = 0.0; for (i in 0 until n) sum += chunk[i].toDouble() * chunk[i]
                Orb.pushLevel(((sqrt(sum / n) / 5000.0).toFloat() * levelScale).coerceIn(0f, 1f))
                if (r.acceptWaveForm(chunk, n)) {
                    val t = JSONObject(r.result).optString("text").trim()
                    if (t.isNotEmpty()) return t               // the engine decided the sentence ended
                } else {
                    val p = JSONObject(r.partialResult).optString("partial").trim()
                    if (p.isNotEmpty() && p != last) { last = p; main.post { if (!cancelled) onPartial(p) } }
                }
            }
            return JSONObject(r.finalResult).optString("text").trim()
        } finally { runCatching { rec.stop() }; rec.release(); runCatching { r.close() } }
    }
}
