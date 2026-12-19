package app.shmsw

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Offline wake word with sherpa-onnx keyword spotting (open source). The small model is NOT in the APK: the app downloads it
 * from a link the owner chooses (a folder URL holding encoder/decoder/joiner/tokens, or one .zip). While quiet, nothing leaves the phone;
 * after the keyword the command is recorded and handled as usual.
 */
object Kws {
    // the official sherpa-onnx release on GitHub (the phone downloads straight from GitHub; no shmsw server in between)
    private const val DEFAULT_BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01-mobile.tar.bz2"
    private val NAMES = listOf("encoder" to "encoder-epoch-12-avg-2-chunk-16-left-64.onnx", "decoder" to "decoder-epoch-12-avg-2-chunk-16-left-64.onnx", "joiner" to "joiner-epoch-12-avg-2-chunk-16-left-64.onnx", "tokens" to "tokens.txt")
    const val MAX_BYTES = 80L * 1024 * 1024

    fun defaultUrl() = DEFAULT_BASE
    private fun dir(ctx: Context) = File(ctx.filesDir, "kws").apply { mkdirs() }
    fun ready(ctx: Context) = listOf("encoder.onnx", "decoder.onnx", "joiner.onnx", "tokens.txt").all { File(dir(ctx), it).length() > 0 }
    fun sizeMb(ctx: Context) = (dir(ctx).listFiles()?.sumOf { it.length() } ?: 0L) / (1024 * 1024)
    fun delete(ctx: Context) { release(); dir(ctx).listFiles()?.forEach { it.delete() } }

    // ---------- download (progress: percent 0..100 or -1 when unknown) ----------
    fun download(ctx: Context, url: String, progress: (Int) -> Unit): Result<Unit> = runCatching {
        require(url.startsWith("https://")) { "الرابط يجب أن يبدأ بـ https://" }
        release()
        val d = dir(ctx); val tmp = File(ctx.cacheDir, "kws-dl").apply { deleteRecursively(); mkdirs() }
        try {
            val plain = url.substringBefore('?').lowercase()
            if (plain.endsWith(".tar.bz2")) {
                untarBz2(url, tmp, progress)   // streamed: decompressed while it downloads, only the needed files are kept
            } else if (plain.endsWith(".zip")) {
                val zf = File(tmp, "m.zip"); fetch(url, zf) { progress(it) }
                unzip(zf, tmp)
            } else {
                val base = if (url.endsWith("/")) url else "$url/"
                NAMES.forEachIndexed { i, (_, fn) -> fetch(base + fn, File(tmp, fn)) { p -> progress(if (p < 0) -1 else (i * 100 + p) / NAMES.size) } }
            }
            // pick one file per role (prefer the plain name over int8 variants, which may not match each other)
            val all = tmp.walkTopDown().filter { it.isFile }.toList()
            fun pick(prefix: String) = all.filter { it.name.startsWith(prefix) && it.name.endsWith(".onnx") }.sortedBy { if ("int8" in it.name) 0 else 1 }.firstOrNull()
            val enc = pick("encoder"); val dec = pick("decoder"); val joi = pick("joiner"); val tok = all.firstOrNull { it.name == "tokens.txt" }
            check(enc != null && dec != null && joi != null && tok != null) { "الحزمة ناقصة: لازم encoder وdecoder وjoiner وtokens.txt" }
            d.listFiles()?.forEach { it.delete() }
            enc.copyTo(File(d, "encoder.onnx")); dec.copyTo(File(d, "decoder.onnx")); joi.copyTo(File(d, "joiner.onnx")); tok.copyTo(File(d, "tokens.txt"))
            all.firstOrNull { it.name == "keywords.txt" }?.copyTo(File(d, "keywords-pack.txt"), overwrite = true)
        } finally { tmp.deleteRecursively() }
        progress(100)
    }

    private fun fetch(url: String, out: File, progress: (Int) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 60_000; c.instanceFollowRedirects = true
        try {
            check(c.responseCode in 200..299) { "تعذّر التنزيل (HTTP ${c.responseCode}) من ${url.substringAfterLast('/')}" }
            val total = c.contentLengthLong; var got = 0L
            c.inputStream.use { i -> out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    got += n; check(got <= MAX_BYTES) { "الملف أكبر من الحد (${MAX_BYTES / 1024 / 1024}MB)" }
                    o.write(buf, 0, n); if (total > 0) progress((got * 100 / total).toInt()) else progress(-1)
                }
            } }
        } finally { c.disconnect() }
    }

    /** Download + bunzip2 + untar in one pass over the connection. Keeps encoder/decoder/joiner/tokens(/keywords) only. */
    private fun untarBz2(url: String, to: File, progress: (Int) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 60_000; c.instanceFollowRedirects = true
        try {
            check(c.responseCode in 200..299) { "تعذّر التنزيل (HTTP ${c.responseCode})" }
            val total = c.contentLengthLong; var got = 0L; var written = 0L; var haveInt8Encoder = false
            val counting = object : java.io.FilterInputStream(c.inputStream) {
                override fun read(): Int = super.read().also { if (it >= 0) got++ }
                override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) { got += it; if (total > 0) progress(minOf(99, (got * 100 / total).toInt())) else progress(-1) } }
            }
            org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
                org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream(java.io.BufferedInputStream(counting, 256 * 1024))
            ).use { tar ->
                while (true) {
                    val e = tar.nextEntry ?: break
                    if (e.isDirectory) continue
                    val name = e.name.substringAfterLast('/')
                    val want = name == "tokens.txt" || name == "keywords.txt" || (name.endsWith(".onnx") && (name.startsWith("decoder") || name.startsWith("joiner") || name.startsWith("encoder")))
                    if (!want || (name.startsWith("encoder") && "int8" !in name && haveInt8Encoder)) continue
                    if (name.startsWith("encoder") && "int8" in name) haveInt8Encoder = true
                    File(to, name).outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) { val n = tar.read(buf); if (n < 0) break; written += n; check(written <= MAX_BYTES * 2) { "الأرشيف كبير جداً" }; o.write(buf, 0, n) }
                    }
                }
            }
        } finally { c.disconnect() }
    }

    private fun unzip(zip: File, to: File) {
        var total = 0L
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val name = e.name.substringAfterLast('/')   // flat: never trust paths inside an archive
                if (name.isEmpty() || name.startsWith(".")) continue
                File(to, name).outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) { val n = z.read(buf); if (n < 0) break; total += n; check(total <= MAX_BYTES * 2) { "الأرشيف كبير جداً" }; o.write(buf, 0, n) }
                }
            }
        }
    }

    // ---------- keywords: Latin phrases from the wake list, cut into the model's own vocabulary ----------
    private fun keywordLines(ctx: Context): List<String> {
        val vocab = File(dir(ctx), "tokens.txt").readLines().mapNotNull { it.trim().split(' ', '\t').firstOrNull()?.takeIf { t -> t.isNotEmpty() } }.toHashSet()
        val out = ArrayList<String>()
        Prefs.wakeList().filter { p -> p.all { it in 'a'..'z' || it in 'A'..'Z' || it == ' ' } }.forEach { phrase ->
            val toks = ArrayList<String>()
            for (w in phrase.uppercase().split(' ').filter { it.isNotEmpty() }) {
                var rest = "▁$w"
                while (rest.isNotEmpty()) {
                    var len = rest.length
                    while (len > 0 && rest.substring(0, len) !in vocab) len--
                    if (len == 0) { toks.clear(); break }   // a letter the model doesn't know: skip this phrase
                    toks.add(rest.substring(0, len)); rest = rest.substring(len)
                }
                if (toks.isEmpty()) break
            }
            if (toks.isNotEmpty()) out.add(toks.joinToString(" ") + " :1.5 #0.25")
        }
        return out
    }

    @Volatile private var spotter: KeywordSpotter? = null
    @Volatile private var builtFor = ""

    @Synchronized fun release() { runCatching { spotter?.release() }; spotter = null; builtFor = "" }

    @Synchronized private fun spotter(ctx: Context): KeywordSpotter? {
        val sig = Prefs.wakePhrases
        if (spotter != null && builtFor == sig) return spotter
        release()
        val lines = keywordLines(ctx).ifEmpty { return null }
        val d = dir(ctx); val kf = File(d, "keywords.txt"); kf.writeText(lines.joinToString("\n") + "\n")
        val cfg = KeywordSpotterConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(encoder = File(d, "encoder.onnx").path, decoder = File(d, "decoder.onnx").path, joiner = File(d, "joiner.onnx").path),
                tokens = File(d, "tokens.txt").path, modelType = "zipformer2", numThreads = 1,
            ),
            keywordsFile = kf.path,
        )
        spotter = KeywordSpotter(null, cfg); builtFor = sig
        return spotter
    }

    /** Blocks (call from a worker thread) until a keyword is heard (true), [stop] says so, or something fails (false). The mic is released before returning. */
    fun listen(ctx: Context, stop: () -> Boolean, onLevel: (Float) -> Unit = {}): Boolean {
        val sp = runCatching { spotter(ctx) }.getOrNull() ?: return false
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val rec = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, rate))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        val stream = sp.createStream()
        val shorts = ShortArray(rate / 10); val floats = FloatArray(shorts.size)
        try {
            rec.startRecording()
            while (!stop()) {
                val n = rec.read(shorts, 0, shorts.size)
                if (n <= 0) return false
                var sum = 0.0
                for (i in 0 until n) { floats[i] = shorts[i] / 32768f; sum += floats[i] * floats[i] }
                onLevel(kotlin.math.sqrt(sum / n).toFloat())
                stream.acceptWaveform(if (n == floats.size) floats else floats.copyOf(n), rate)
                while (sp.isReady(stream)) sp.decode(stream)
                if (sp.getResult(stream).keyword.isNotEmpty()) { sp.reset(stream); return true }
            }
            return false
        } catch (e: Throwable) { return false
        } finally { runCatching { rec.stop() }; rec.release(); runCatching { stream.release() } }
    }
}
