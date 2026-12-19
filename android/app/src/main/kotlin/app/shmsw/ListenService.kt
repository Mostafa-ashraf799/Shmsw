package app.shmsw

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import android.util.Base64
import kotlinx.coroutines.runBlocking
import java.text.Normalizer
import java.util.Locale

// =====================================================================================================
// Always-listening for the wake phrase ("hi shmsw", "هاي شمسو"...). It is a visible foreground service: a permanent
// notification with a stop button, plus the system's own microphone indicator. Audio is handled by the phone's speech
// recogniser (on-device when the phone has one) and is never stored or sent by shmsw; only the words after the wake
// phrase are used, and they go to the cloud only through the usual send step.
//
// Limits worth knowing: it listens in short sessions and restarts, so a few words right after the phrase can be missed;
// some phones beep or throttle background recognition; Android won't start a microphone service by itself after a reboot,
// so it has to be switched on again from the app; and while the app is open the in-app mic is used instead.
// =====================================================================================================

class ListenService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var rec: SpeechRecognizer? = null
    private var wake: PowerManager.WakeLock? = null
    private var stopped = false
    private var commandMode = false
    private var errors = 0
    private var dictateCb: ((String) -> Unit)? = null
    private var commandDeadline = 0L

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            ACTION_STOP -> { shutdown(); return START_NOT_STICKY }
            ACTION_ONCE -> { beginCommand(); return START_STICKY }
            ACTION_DICTATE -> { beginCommand(dictate = true); return START_STICKY }
        }
        if (instance != null && !stopped) return START_STICKY
        instance = this; stopped = false
        val n = notification()
        if (Build.VERSION.SDK_INT >= 30) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(ID, n)
        wake = (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shmsw:listen").also { it.acquire() }
        Prefs.putWakeOn(true)
        loop()
        return START_STICKY
    }

    // ---- recogniser loop -------------------------------------------------------------------------------------
    private fun loop(delayMs: Long = 0) {
        if (stopped) return
        main.postDelayed({ startRec() }, delayMs)
    }

    private fun intent(partial: Boolean) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.sttLang.ifBlank { Locale.getDefault().toLanguageTag() })
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, partial)
        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)

    private fun newRecognizer(): SpeechRecognizer? {
        if (Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) return SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        return if (SpeechRecognizer.isRecognitionAvailable(this)) SpeechRecognizer.createSpeechRecognizer(this) else null
    }

    private fun startRec() {
        if (stopped) return
        // stand down while the app is open (it uses the mic itself) or while the assistant is talking (so it doesn't hear itself)
        if (Assistant.appVisible || Speaker.speaking) { loop(900); return }
        rec?.destroy(); rec = null
        if (!commandMode && Kws.ready(this) && !kwsFailed) { kwsListen(); return }
        val r = newRecognizer() ?: run {
            if (VoiceRoute.sttCloud(this)) { cloudListen(); return }   // no speech service on the phone: listen locally for voice, send only what is said to the server model
            Orb.mode = OrbMode.IDLE; loop(5000); return
        }
        rec = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onRmsChanged(v: Float) { if (commandMode) Orb.pushLevel((v + 2f) / 12f) else Orb.pushLevel(((v + 2f) / 12f) * 0.25f) }
            override fun onPartialResults(p: Bundle?) { p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (!commandMode) checkWake(it, final = false) } }
            override fun onResults(res: Bundle?) {
                errors = 0
                val t = res?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (commandMode) { finishCommand(t) } else if (!checkWake(t, final = true)) { if (woke) { woke = false; Orb.mode = OrbMode.IDLE; Orb.idleSoon(this@ListenService, 2500) }; loop(150) }
            }
            override fun onError(code: Int) {
                if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { shutdown(); return }
                if (commandMode) { if (System.currentTimeMillis() < commandDeadline && code != SpeechRecognizer.ERROR_RECOGNIZER_BUSY) { loop(120) } else endCommand() ; return }
                errors++
                loop(when (code) { SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 150L; else -> (400L * errors).coerceAtMost(5000L) })
            }
            override fun onReadyForSpeech(p: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, p: Bundle?) {}
        })
        runCatching { r.startListening(intent(partial = !commandMode)) }.onFailure { loop(1500) }
    }

    /** Offline keyword spotting: the mic is read here, locally; nothing is sent anywhere until the keyword is heard. */
    @Volatile private var kwsFailed = false
    @Volatile private var kwsRunning = false
    private fun kwsListen() {
        if (kwsRunning) return
        kwsRunning = true; Orb.mode = OrbMode.IDLE
        Thread {
            val heard = Kws.listen(this, stop = { stopped || commandMode || Assistant.appVisible || Speaker.speaking }, onLevel = { Orb.pushLevel((it * 6f).coerceIn(0f, 1f) * 0.25f) })
            kwsRunning = false
            main.post {
                if (stopped) return@post
                if (heard) {
                    ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60).startTone(ToneGenerator.TONE_PROP_ACK, 120)
                    beginCommand()
                } else {
                    // stopped on purpose (app opened, assistant talking) or the model could not run: after repeated failures fall back to the other engines
                    if (!(Assistant.appVisible || Speaker.speaking || commandMode)) { if (++kwsErrors >= 3) kwsFailed = true }
                    if (!commandMode) loop(700)
                }
            }
        }.apply { name = "shmsw-kws"; isDaemon = true }.start()
    }
    private var kwsErrors = 0

    /** One round without a phone recogniser: the mic is read locally (nothing leaves the phone while it is quiet); speech is sent to the admin's STT model. */
    private fun cloudListen() {
        if (CloudStt.active) { loop(500); return }
        val app = applicationContext
        CloudStt.listenWith(this, if (commandMode) 10 else 8, { pcm -> runBlocking { Api(app).transcribe(Base64.encodeToString(CloudStt.wav(pcm, 16000), Base64.NO_WRAP), Prefs.sttLang) } }) { res ->
            if (stopped) return@listenWith
            res.onSuccess { t ->
                errors = 0
                if (commandMode) { if (t.isNotBlank()) finishCommand(t) else if (System.currentTimeMillis() < commandDeadline) loop(100) else endCommand() }
                else if (t.isBlank() || !checkWake(t, final = true)) { if (woke) { woke = false; Orb.mode = OrbMode.IDLE }; loop(100) }
            }.onFailure { e ->
                if (e is ApiException) VoiceRoute.sttFailed(e)
                errors++
                if (commandMode) endCommand() else loop((1000L * errors).coerceAtMost(8000L))
            }
        }
    }

    // ---- wake phrase -----------------------------------------------------------------------------------------
    private var woke = false

    /** final=false: a partial transcript matched, so react at once (logo + tone) but let the sentence finish. final=true: act on it. */
    private fun checkWake(text: String, final: Boolean): Boolean {
        val m = WakeMatcher.find(text, Prefs.wakeList()) ?: return false
        if (!final) {
            if (!woke) { woke = true; ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60).startTone(ToneGenerator.TONE_PROP_ACK, 120); Orb.mode = OrbMode.LISTENING; Orb.show(this) }
            return true
        }
        if (!woke) { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 60).startTone(ToneGenerator.TONE_PROP_ACK, 120) }
        woke = false
        Orb.mode = OrbMode.LISTENING; Orb.show(this)
        val rest = m.rest.trim()
        if (rest.split(' ').filter { it.isNotEmpty() }.size >= 2) dispatch(rest) else beginCommand()
        return true
    }

    /** Listen for one command (after the wake phrase, a tap on the logo, or the mic button in the bar). */
    private fun beginCommand(dictate: Boolean = false) {
        commandMode = true; commandDeadline = System.currentTimeMillis() + 7000
        Orb.mode = OrbMode.LISTENING; Orb.show(this)
        if (instance == null) { instance = this }
        rec?.cancel(); loop(60)
    }

    private fun finishCommand(text: String) {
        val cb = dictateCb; dictateCb = null
        endCommand(keepOrb = true)
        if (text.isBlank()) { Orb.mode = OrbMode.IDLE; Orb.idleSoon(this); return }
        if (cb != null) { cb(text); Orb.mode = OrbMode.IDLE; return }
        dispatch(text)
    }

    private fun endCommand(keepOrb: Boolean = false) {
        commandMode = false; woke = false
        if (!keepOrb) { Orb.mode = OrbMode.IDLE; Orb.idleSoon(this) }
        loop(250)
    }

    private fun dispatch(text: String) {
        commandMode = false; woke = false
        Orb.mode = OrbMode.THINKING
        if (Prefs.voiceInApp) {
            Assistant.openInApp(this, text, send = true)
        } else {
            Orb.show(this)
            Assistant.quickAsk(this, text) { ans -> Orb.showReplyText(ans) }
        }
        Orb.idleSoon(this, 12000)
        loop(1200)
    }

    // ---- service plumbing ------------------------------------------------------------------------------------
    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "الاستماع لكلمة التنبيه", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, ListenService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val first = Prefs.wakeList().firstOrNull() ?: "hi shmsw"
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("shmsw يستمع")
            .setContentText("قل «$first» لبدء الحديث. الصوت لا يُسجَّل ولا يُرسل.")
            .setOngoing(true).setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "إيقاف الاستماع", stop).build()
    }

    private fun shutdown() {
        stopped = true; instance = null
        main.removeCallbacksAndMessages(null)
        runCatching { rec?.destroy() }; rec = null
        runCatching { wake?.release() }; wake = null
        Prefs.putWakeOn(false); Orb.mode = OrbMode.IDLE; Orb.hide()
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
    }

    override fun onDestroy() { if (!stopped) { stopped = true; runCatching { rec?.destroy() }; runCatching { wake?.release() }; instance = null }; super.onDestroy() }

    companion object {
        const val ACTION_STOP = "app.shmsw.LISTEN_STOP"; const val ACTION_ONCE = "app.shmsw.LISTEN_ONCE"; const val ACTION_DICTATE = "app.shmsw.LISTEN_DICTATE"
        private const val CHANNEL = "listen"; private const val ID = 78
        @Volatile private var instance: ListenService? = null
        val running get() = instance != null

        fun start(ctx: Context) { ctx.startForegroundService(Intent(ctx, ListenService::class.java)) }
        fun stop(ctx: Context) { ctx.startService(Intent(ctx, ListenService::class.java).setAction(ACTION_STOP)) }

        /** Push-to-talk from the logo. Works only while the listener (a visible service) is running. */
        fun listenOnce(ctx: Context) {
            if (instance != null) ctx.startService(Intent(ctx, ListenService::class.java).setAction(ACTION_ONCE))
            else Assistant.openInApp(ctx, "", send = false)
        }

        /** Speak into the ask bar. */
        fun dictate(ctx: Context, cb: (String) -> Unit) {
            val s = instance
            if (s == null) { Orb.mode = OrbMode.IDLE; return }
            s.dictateCb = cb
            ctx.startService(Intent(ctx, ListenService::class.java).setAction(ACTION_DICTATE))
        }
    }
}

/** Finds the wake phrase in what the recogniser heard, tolerating the way engines mangle "shmsw" (shamsu, sam so, شمسو، شمس...). */
object WakeMatcher {
    class Hit(val rest: String)

    private fun norm(s: String): String {
        val n = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
            .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
            .replace(Regex("[أإآٱ]"), "ا").replace('ى', 'ي').replace('ة', 'ه')
        return n.replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun dist(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) { var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) { val t = dp[j]; dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1); prev = t } }
        return dp[b.length]
    }

    fun find(heard: String, phrases: List<String>): Hit? {
        val orig = heard.trim().split(Regex("\\s+"))
        val toks = orig.map { norm(it) }
        for (ph in phrases) {
            val pt = norm(ph).split(' ').filter { it.isNotEmpty() }
            if (pt.isEmpty() || toks.size < pt.size) continue
            val target = pt.joinToString("")
            for (i in 0..toks.size - pt.size) {
                val cand = toks.subList(i, i + pt.size).joinToString("")
                val tol = if (target.length <= 6) 1 else 2
                if (cand.isNotEmpty() && dist(cand, target) <= tol) return Hit(orig.drop(i + pt.size).joinToString(" "))
            }
        }
        return null
    }
}
