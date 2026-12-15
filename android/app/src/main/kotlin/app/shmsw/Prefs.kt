package app.shmsw

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Every personal setting in one place. Values that change what is drawn are Compose state so the UI updates the moment
 * they change; the rest are read when needed. Stored on the phone only (the same file the older toggles already use).
 */
object Prefs {
    private var sp: SharedPreferences? = null
    private fun s() = sp ?: error("Prefs.init not called")

    // look and feel
    var theme by mutableStateOf("system"); private set          // system | light | dark
    var accent by mutableStateOf("orange"); private set         // orange | blue | green | violet | rose
    var fontScale by mutableStateOf(1f); private set            // 0.85 .. 1.4
    var haptics by mutableStateOf(true); private set
    var motion by mutableStateOf("on"); private set             // on | off
    var replyLength by mutableStateOf("normal"); private set    // short | normal | detailed
    var callName by mutableStateOf(""); private set
    var persona by mutableStateOf(""); private set               // user's own standing instructions for the assistant

    // voice
    var ttsEngine by mutableStateOf(""); private set            // "" = system default
    var ttsRate by mutableStateOf(1f); private set
    var ttsPitch by mutableStateOf(1f); private set
    var sttLang by mutableStateOf(""); private set              // "" = phone language
    var wakePhrases by mutableStateOf("hi shmsw, hey shmsw, هاي شمسو, يا شمسو"); private set
    var voiceInApp by mutableStateOf(true); private set         // wake-word commands run in the app (full tools) instead of a quick answer
    var wakeOn by mutableStateOf(false); private set            // the listening service is meant to be running

    // floating logo
    var orbSize by mutableStateOf(64); private set              // dp
    var orbOpacity by mutableStateOf(1f); private set
    var orbAlways by mutableStateOf(false); private set         // keep it on screen while listening
    var orbOnShare by mutableStateOf(true); private set
    var orbX by mutableStateOf(-1); private set                  // px, -1 = default corner
    var orbY by mutableStateOf(-1); private set

    // integrations: the user decides, not an admin
    private var integOff: Set<String> = emptySet()
    private var cloudWriteOn: Set<String> = emptySet()
    var integRev by mutableStateOf(0); private set               // bumps when the two sets change so lists redraw

    fun init(c: Context) {
        if (sp != null) return
        val p = c.applicationContext.getSharedPreferences("shmsw_settings", 0); sp = p
        theme = p.getString("theme", "system") ?: "system"; accent = p.getString("accent", "orange") ?: "orange"
        fontScale = p.getFloat("font_scale", 1f); haptics = p.getBoolean("haptics", true); motion = p.getString("motion", "on") ?: "on"
        replyLength = p.getString("reply_length", "normal") ?: "normal"; callName = p.getString("call_name", "") ?: ""; persona = p.getString("persona", "") ?: ""
        ttsEngine = p.getString("tts_engine", "") ?: ""; ttsRate = p.getFloat("tts_rate", 1f); ttsPitch = p.getFloat("tts_pitch", 1f)
        sttLang = p.getString("stt_lang", "") ?: ""; wakePhrases = p.getString("wake_phrases", wakePhrases) ?: wakePhrases
        voiceInApp = p.getBoolean("voice_in_app", true); wakeOn = p.getBoolean("wake_on", false)
        orbSize = p.getInt("orb_size", 64); orbOpacity = p.getFloat("orb_opacity", 1f); orbAlways = p.getBoolean("orb_always", false)
        orbOnShare = p.getBoolean("orb_on_share", true); orbX = p.getInt("orb_x", -1); orbY = p.getInt("orb_y", -1)
        integOff = p.getStringSet("integ_off", emptySet()) ?: emptySet(); cloudWriteOn = p.getStringSet("cloud_write", emptySet()) ?: emptySet()
    }

    private inline fun put(f: SharedPreferences.Editor.() -> Unit) { s().edit().apply(f).apply() }

    fun setTheme(v: String) { theme = v; put { putString("theme", v) } }
    fun setAccent(v: String) { accent = v; put { putString("accent", v) } }
    fun setFontScale(v: Float) { fontScale = v.coerceIn(0.85f, 1.4f); put { putFloat("font_scale", fontScale) } }
    fun setHaptics(v: Boolean) { haptics = v; put { putBoolean("haptics", v) } }
    fun setMotion(v: String) { motion = v; put { putString("motion", v) } }
    fun setReplyLength(v: String) { replyLength = v; put { putString("reply_length", v) } }
    fun setCallName(v: String) { callName = v.take(40); put { putString("call_name", callName) } }
    fun setPersona(v: String) { persona = v.take(600); put { putString("persona", persona) } }
    fun setTtsEngine(v: String) { ttsEngine = v; put { putString("tts_engine", v) } }
    fun setTtsRate(v: Float) { ttsRate = v.coerceIn(0.5f, 2f); put { putFloat("tts_rate", ttsRate) } }
    fun setTtsPitch(v: Float) { ttsPitch = v.coerceIn(0.5f, 2f); put { putFloat("tts_pitch", ttsPitch) } }
    fun setSttLang(v: String) { sttLang = v; put { putString("stt_lang", v) } }
    fun setWakePhrases(v: String) { wakePhrases = v.take(200); put { putString("wake_phrases", wakePhrases) } }
    fun setVoiceInApp(v: Boolean) { voiceInApp = v; put { putBoolean("voice_in_app", v) } }
    fun setWakeOn(v: Boolean) { wakeOn = v; put { putBoolean("wake_on", v) } }
    fun setOrbSize(v: Int) { orbSize = v.coerceIn(44, 120); put { putInt("orb_size", orbSize) } }
    fun setOrbOpacity(v: Float) { orbOpacity = v.coerceIn(0.35f, 1f); put { putFloat("orb_opacity", orbOpacity) } }
    fun setOrbAlways(v: Boolean) { orbAlways = v; put { putBoolean("orb_always", v) } }
    fun setOrbOnShare(v: Boolean) { orbOnShare = v; put { putBoolean("orb_on_share", v) } }
    fun setOrbPos(x: Int, y: Int) { orbX = x; orbY = y; put { putInt("orb_x", x); putInt("orb_y", y) } }

    fun wakeList(): List<String> = wakePhrases.split(',', '،', '\n').map { it.trim() }.filter { it.isNotEmpty() }.take(8)

    /** Apps the user switched off for the assistant (it will not open or drive them). */
    fun integOff(slug: String) = slug in integOff
    fun setIntegOff(slug: String, off: Boolean) { integOff = if (off) integOff + slug else integOff - slug; put { putStringSet("integ_off", integOff) }; integRev++ }
    fun cloudWrite(slug: String) = slug in cloudWriteOn
    fun setCloudWrite(slug: String, on: Boolean) { cloudWriteOn = if (on) cloudWriteOn + slug else cloudWriteOn - slug; put { putStringSet("cloud_write", cloudWriteOn) }; integRev++ }

    /** Server list -> what applies to this person: their own switches decide, nobody else's. */
    fun applyUser(l: List<Integration>): List<Integration> = l.map {
        val off = integOff(it.slug)
        if (it.cloud) it.copy(enabled = true, allowWrite = cloudWrite(it.slug))
        else it.copy(enabled = !off, allowOpen = !off, allowScreen = !off)
    }
}
