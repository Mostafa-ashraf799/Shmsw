package app.shmsw

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

data class VoiceModelInfo(val id: String, val title: String, val url: String, val sizeMb: Int)

/**
 * Optional offline speech-to-text: the user downloads an open-source Vosk model (a zip) once, and from then on it runs on the
 * phone with no internet. It is the second engine after the server model and before the phone's own recognizer.
 * Nothing is downloaded unless the user presses the button; audio never leaves the phone with this engine.
 */
object LocalModels {
    val catalog = listOf(
        VoiceModelInfo("ar-tn-small", "عربي (خفيف)", "https://alphacephei.com/vosk/models/vosk-model-small-ar-tn-0.1-linto.zip", 158),
        VoiceModelInfo("en-small", "English (خفيف جداً)", "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip", 40),
    )

    var progress by mutableStateOf(-1f); private set       // -1 idle, 0..1 downloading, 2 unpacking
    var busyId by mutableStateOf(""); private set
    var error by mutableStateOf<String?>(null); private set
    @Volatile private var cancel = false
    private var model: org.vosk.Model? = null
    private var modelId = ""
    var rev by mutableStateOf(0); private set               // bumps when the installed list changes

    private fun root(ctx: Context) = File(ctx.applicationContext.filesDir, "voice-models").apply { mkdirs() }
    fun dir(ctx: Context, id: String) = File(root(ctx), id)
    fun installed(ctx: Context): List<String> = root(ctx).listFiles()?.filter { it.isDirectory && File(it, ".ok").exists() }?.map { it.name }?.sorted().orEmpty()
    fun usable(ctx: Context) = Prefs.voiceMode >= 0 && Prefs.localModel.isNotBlank() && File(dir(ctx, Prefs.localModel), ".ok").exists()

    fun remove(ctx: Context, id: String) {
        if (modelId == id) { runCatching { model?.close() }; model = null; modelId = "" }
        dir(ctx, id).deleteRecursively(); if (Prefs.localModel == id) Prefs.putLocalModel(""); rev++
    }

    fun cancelDownload() { cancel = true }

    /** Downloads [url] (a Vosk model zip) and unpacks it under [id]. Runs on its own thread; progress is observable. */
    fun download(ctx: Context, id: String, url: String) {
        if (busyId.isNotEmpty()) return
        if (!url.startsWith("https://")) { error = "الرابط لازم يبدأ بـ https://"; return }
        val app = ctx.applicationContext
        busyId = id; progress = 0f; error = null; cancel = false
        Thread {
            val tmp = File(app.cacheDir, "model-$id.zip")
            val out = dir(app, id)
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 20_000; c.readTimeout = 30_000
                if (c.responseCode !in 200..299) throw IllegalStateException("الخادم رد بالخطأ ${c.responseCode}")
                val total = c.contentLengthLong
                c.inputStream.use { ins -> tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024); var done = 0L
                    while (true) {
                        if (cancel) throw IllegalStateException("أُلغي التنزيل")
                        val n = ins.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        if (total > 0) progress = (done.toFloat() / total).coerceAtMost(0.99f)
                    }
                } }
                progress = 2f
                out.deleteRecursively(); out.mkdirs()
                val canon = out.canonicalPath
                ZipInputStream(tmp.inputStream().buffered()).use { z ->
                    while (true) {
                        val e = z.nextEntry ?: break
                        val f = File(out, e.name)
                        if (!f.canonicalPath.startsWith(canon + File.separator)) continue     // never write outside the model folder
                        if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { z.copyTo(it) } }
                    }
                }
                // the zip holds one folder; flatten it so the model root is dir(id)
                val inner = out.listFiles()?.singleOrNull { it.isDirectory && !File(out, "am").exists() }
                if (inner != null) { inner.listFiles()?.forEach { it.renameTo(File(out, it.name)) }; inner.deleteRecursively() }
                if (!File(out, "am").exists() && !File(out, "conf").exists()) throw IllegalStateException("الملف ليس نموذج Vosk صالحاً")
                File(out, ".ok").writeText("1")
                Prefs.putLocalModel(id)
            } catch (e: Throwable) {
                out.deleteRecursively()
                error = e.message?.take(120) ?: "فشل التنزيل"
            } finally { tmp.delete(); progress = -1f; busyId = ""; rev++ }
        }.apply { name = "shmsw-model-dl"; isDaemon = true }.start()
    }

    /** Runs on the recording thread: 16 kHz mono PCM -> text. Loads the model on first use (a few seconds). */
    fun transcribe(ctx: Context, pcm: ByteArray): String {
        val id = Prefs.localModel
        synchronized(this) {
            if (model == null || modelId != id) {
                runCatching { model?.close() }
                model = org.vosk.Model(dir(ctx, id).absolutePath); modelId = id
            }
            org.vosk.Recognizer(model, 16000f).use { r ->
                r.acceptWaveForm(pcm, pcm.size)
                return JSONObject(r.finalResult).optString("text")
            }
        }
    }
}

/** Settings block for the optional local models. */
@Composable
fun LocalVoiceSettings() {
    val ctx = LocalContext.current
    val have = remember(LocalModels.rev) { LocalModels.installed(ctx) }
    var custom by remember { mutableStateOf("") }
    Text("نماذج صوت محلية (اختياري)", fontSize = 15.sp)
    Text("تعمل بدون إنترنت. تُستعمل لو الخادم غير متاح. التنزيل مرة واحدة ويحتاج مساحة.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LocalModels.catalog.forEach { m ->
        val isIn = m.id in have
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.title + " · ${m.sizeMb} MB", fontSize = 14.sp)
                if (isIn) Text(if (Prefs.localModel == m.id) "✓ مفعّل" else "منزّل", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                LocalModels.busyId == m.id -> TextButton({ LocalModels.cancelDownload() }) { Text("إلغاء") }
                isIn && Prefs.localModel != m.id -> TextButton({ Prefs.putLocalModel(m.id) }) { Text("استعمال") }
                isIn -> TextButton({ LocalModels.remove(ctx, m.id) }) { Text("حذف") }
                else -> TextButton({ LocalModels.download(ctx, m.id, m.url) }, enabled = LocalModels.busyId.isEmpty()) { Text("تنزيل") }
            }
        }
    }
    have.filter { id -> LocalModels.catalog.none { it.id == id } }.forEach { id ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text("$id" + if (Prefs.localModel == id) " ✓" else "", Modifier.weight(1f), fontSize = 14.sp)
            if (Prefs.localModel != id) TextButton({ Prefs.putLocalModel(id) }) { Text("استعمال") }
            TextButton({ LocalModels.remove(ctx, id) }) { Text("حذف") }
        }
    }
    if (LocalModels.busyId.isNotEmpty()) {
        val p = LocalModels.progress
        if (p in 0f..1f) LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().padding(vertical = 6.dp)) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
        Text(if (p in 0f..1f) "جاري التنزيل ${(p * 100).toInt()}%" else "جاري فك الضغط…", fontSize = 12.sp)
    }
    LocalModels.error?.let { Text("⚠ $it", fontSize = 13.sp, color = MaterialTheme.colorScheme.error) }
    OutlinedTextField(custom, { custom = it }, Modifier.fillMaxWidth().padding(top = 6.dp), label = { Text("رابط نموذج Vosk آخر (zip)") }, singleLine = true)
    TextButton({ if (custom.isNotBlank()) { LocalModels.download(ctx, "custom-" + (custom.hashCode().toUInt().toString(16)), custom.trim()); custom = "" } }, enabled = custom.startsWith("https://") && LocalModels.busyId.isEmpty()) { Text("تنزيل من الرابط") }
}
