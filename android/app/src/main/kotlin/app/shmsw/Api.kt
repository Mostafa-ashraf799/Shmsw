package app.shmsw

import android.content.Context
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.coroutines.coroutineContext

const val REDIRECT = "shmsw://auth"

class ApiException(val code: String, message: String) : Exception(message)

data class Session(val access: String, val refresh: String, val expiresAt: Long, val email: String, val name: String)
data class ModelInfo(val slug: String, val name: String, val isDefault: Boolean)
data class Quota(
    val plan: String,
    val usedDaily: Long, val limitDaily: Long?,
    val usedMonthly: Long, val limitMonthly: Long?,
    val usedRequests: Long, val limitRequests: Long?,
)
data class Msg(val role: String, val content: String, val images: List<String> = emptyList())
data class Reply(val text: String, val modelName: String, val tokens: Long, val quota: Quota?, val cut: Boolean = false)

private fun b64url(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

/** Quota limits: JSON null (or -1) means "no limit". */
private fun JSONObject.limit(k: String): Long? = if (isNull(k) || getLong(k) < 0) null else getLong(k)

private fun parseQuota(j: JSONObject): Quota {
    val l = j.getJSONObject("limits"); val u = j.getJSONObject("used")
    return Quota(
        j.getJSONObject("plan").getString("name"),
        u.getLong("daily_tokens"), l.limit("daily_tokens"),
        u.getLong("monthly_tokens"), l.limit("monthly_tokens"),
        u.getLong("daily_requests"), l.limit("daily_requests"),
    )
}

class Api(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("shmsw_auth", Context.MODE_PRIVATE)
    private val base = BuildConfig.SUPABASE_URL
    private val key = BuildConfig.SUPABASE_KEY

    // ---------- session storage (app-private; wiped on uninstall) ----------
    fun load(): Session? = runCatching {
        val raw = prefs.getString("sess", null) ?: return null
        val j = JSONObject(String(Vault.open(Base64.decode(raw, Base64.NO_WRAP))))
        Session(j.getString("a"), j.optString("r"), j.getLong("e"), j.optString("m"), j.optString("n"))
    }.getOrNull()   // unreadable (e.g. restored on another phone) -> signed out

    private fun save(s: Session) {
        val j = JSONObject().put("a", s.access).put("r", s.refresh).put("e", s.expiresAt).put("m", s.email).put("n", s.name)
        prefs.edit().putString("sess", Base64.encodeToString(Vault.seal(j.toString().toByteArray()), Base64.NO_WRAP)).apply()
    }
    fun signOut() = prefs.edit().clear().apply()

    // ---------- OAuth (PKCE) ----------
    /** Returns the browser URL to open. The verifier is kept until the callback arrives. */
    fun beginOAuth(provider: String): Uri {
        val v = b64url(ByteArray(48).also { SecureRandom().nextBytes(it) })
        prefs.edit().putString("verifier", v).apply()
        val challenge = b64url(MessageDigest.getInstance("SHA-256").digest(v.toByteArray()))
        return Uri.parse("$base/auth/v1/authorize").buildUpon()
            .appendQueryParameter("provider", provider)
            .appendQueryParameter("redirect_to", REDIRECT)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "s256").build()
    }

    suspend fun finishOAuth(code: String): Session {
        val v = prefs.getString("verifier", null) ?: throw ApiException("no_verifier", "انتهت محاولة الدخول، حاول من جديد")
        val j = call("POST", "/auth/v1/token?grant_type=pkce", null, JSONObject().put("auth_code", code).put("code_verifier", v))
        prefs.edit().remove("verifier").apply()
        return parseSession(j as JSONObject).also(::save)
    }

    private fun parseSession(j: JSONObject): Session {
        val u = j.optJSONObject("user"); val meta = u?.optJSONObject("user_metadata")
        val exp = if (j.has("expires_at")) j.getLong("expires_at") else System.currentTimeMillis() / 1000 + j.optLong("expires_in", 3600)
        return Session(j.getString("access_token"), j.optString("refresh_token"), exp,
            u?.optString("email").orEmpty(), meta?.optString("full_name").orEmpty().ifBlank { meta?.optString("name").orEmpty() })
    }

    /** A valid access token, refreshing it a minute before expiry. */
    private suspend fun token(): String {
        var s = load() ?: throw ApiException("signed_out", "سجّل الدخول أولاً")
        if (s.expiresAt - 60 < System.currentTimeMillis() / 1000) {
            try {
                val j = call("POST", "/auth/v1/token?grant_type=refresh_token", null, JSONObject().put("refresh_token", s.refresh)) as JSONObject
                s = parseSession(j).also(::save)
            } catch (e: ApiException) { signOut(); throw ApiException("signed_out", "انتهت الجلسة، سجّل الدخول من جديد") }
        }
        return s.access
    }

    // ---------- app data ----------
    suspend fun models(): List<ModelInfo> {
        val a = call("POST", "/rest/v1/rpc/list_available_models", token(), JSONObject()) as JSONArray
        return (0 until a.length()).map { a.getJSONObject(it).let { m -> ModelInfo(m.getString("slug"), m.getString("display_name"), m.getBoolean("is_default")) } }
            .filter { it.slug != "stt" && it.slug != "stt2" && it.slug != "tts" }   // service models for speech, not for chat
    }

    suspend fun linkInfo(): JSONObject = call("POST", "/rest/v1/rpc/my_link_info", token(), JSONObject()) as JSONObject
    suspend fun rotateLink(): JSONObject = call("POST", "/rest/v1/rpc/rotate_link_secret", token(), JSONObject()) as JSONObject
    suspend fun quota(): Quota = parseQuota(call("POST", "/rest/v1/rpc/my_quota", token(), JSONObject()) as JSONObject)

    private fun messagesJson(system: String, history: List<Msg>): JSONArray {
        val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        history.forEachIndexed { i, m ->
            val o = JSONObject().put("role", m.role)
            if (m.images.isNotEmpty() && i == history.lastIndex && m.role == "user") {
                val parts = JSONArray().put(JSONObject().put("type", "text").put("text", m.content))
                m.images.forEach { parts.put(JSONObject().put("type", "image").put("media_type", "image/jpeg").put("data", it)) }
                o.put("content", parts)
            } else if (m.images.isNotEmpty()) o.put("content", m.content + "\n[أُرسل مرفق في رسالة سابقة]")
            else o.put("content", m.content)
            msgs.put(o)
        }
        return msgs
    }

    /** Images are attached only to the newest user message; older ones are replaced by a short note. */
    suspend fun chat(slug: String?, system: String, history: List<Msg>): Reply {
        val body = JSONObject().put("messages", messagesJson(system, history))
        if (slug != null) body.put("model", slug)
        val j = call("POST", "/functions/v1/shmsw-gateway", token(), body, timeoutMs = 120_000) as JSONObject
        return Reply(
            j.getJSONObject("message").getString("content"),
            j.getJSONObject("model").getString("name"),
            j.getJSONObject("usage").getLong("total_tokens"),
            j.optJSONObject("quota")?.let(::parseQuota),
        )
    }

    /**
     * Same as [chat] but the reply arrives piece by piece (server-sent events): [onText] gets the whole text so far, on the main thread.
     * Throws ApiException("stream_failed") when the stream breaks before finishing, so the caller can retry without streaming.
     */
    suspend fun chatStream(slug: String?, system: String, history: List<Msg>, onText: (String) -> Unit): Reply {
        val body = JSONObject().put("messages", messagesJson(system, history)).put("stream", true)
        if (slug != null) body.put("model", slug)
        val bearer = token()
        return withContext(Dispatchers.IO) {
            val c = URL(base + "/functions/v1/shmsw-gateway").openConnection() as HttpURLConnection
            val hook = coroutineContext[Job]?.invokeOnCompletion { if (it is CancellationException) c.disconnect() }
            try {
                c.requestMethod = "POST"; c.connectTimeout = 15_000; c.readTimeout = 120_000
                c.setRequestProperty("apikey", key); c.setRequestProperty("Authorization", "Bearer $bearer")
                c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("Accept", "text/event-stream")
                c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) }
                if (c.responseCode !in 200..299) throw errorOf(c.responseCode, c.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty())
                val sb = StringBuilder(); var last = 0L; var final: JSONObject? = null
                c.inputStream.bufferedReader().use { r ->
                    while (true) {
                        val line = r.readLine() ?: break
                        if (!line.startsWith("data:")) continue
                        val ev = runCatching { JSONObject(line.substring(5).trim()) }.getOrNull() ?: continue
                        when {
                            ev.has("delta") -> {
                                sb.append(ev.getString("delta"))
                                val now = System.currentTimeMillis()
                                if (now - last >= 45) { last = now; val s = sb.toString(); withContext(Dispatchers.Main) { onText(s) } }
                            }
                            ev.has("error") -> { val er = ev.optJSONObject("error"); throw ApiException(if (er?.optString("code") == "empty_reply") "empty_reply" else "stream_failed", er?.optString("message").orEmpty()) }
                            ev.optBoolean("done") -> final = ev
                        }
                    }
                }
                val f = final ?: throw ApiException("stream_failed", "انقطع الرد")
                val s = sb.toString(); withContext(Dispatchers.Main) { onText(s) }
                Reply(s, f.getJSONObject("model").getString("name"), f.getJSONObject("usage").getLong("total_tokens"), f.optJSONObject("quota")?.let(::parseQuota), cut = Regex("length|max_tokens", RegexOption.IGNORE_CASE).containsMatchIn(f.optString("finish_reason")))
            } catch (e: ApiException) { throw e
            } catch (e: java.io.IOException) { throw ApiException("stream_failed", "انقطع الاتصال")
            } finally { hook?.dispose(); c.disconnect() }
        }
    }

    // ---------- integrations (levels 1 and 3) ----------
    suspend fun integrations(): List<Integration> = parseIntegrations(call("POST", "/rest/v1/rpc/list_integrations", token(), JSONObject()) as JSONArray)

    /** Provider authorisation URL for the Custom Tab; the secret and tokens never reach the phone. */
    suspend fun integStart(slug: String): String =
        (call("POST", "/functions/v1/shmsw-integrations/start", token(), JSONObject().put("slug", slug)) as JSONObject).getString("url")

    suspend fun integDisconnect(slug: String) { call("POST", "/functions/v1/shmsw-integrations/disconnect", token(), JSONObject().put("slug", slug)) }

    /** Goes through the server proxy, which checks the admin's flags, attaches the token and caps the response. */
    suspend fun integCall(slug: String, method: String, path: String, query: JSONObject?, body: Any?): JSONObject {
        val b = JSONObject().put("slug", slug).put("method", method).put("path", path)
        if (query != null) b.put("query", query)
        if (body != null) b.put("body", body)
        return call("POST", "/functions/v1/shmsw-integrations/call", token(), b, timeoutMs = 40_000) as JSONObject
    }

    // ---------- web search (the Tavily key lives only on the server) ----------
    suspend fun search(query: String): JSONObject =
        call("POST", "/functions/v1/shmsw-search", token(), JSONObject().put("query", query), timeoutMs = 30_000) as JSONObject

    /** Server-side speech-to-text (Whisper-compatible model named "stt" in the admin page). Used when the phone has no recognizer. */
    suspend fun transcribe(audioB64: String, lang: String?): String {
        val b = JSONObject().put("audio_b64", audioB64).put("mime", "audio/wav")
        lang?.takeIf { it.isNotBlank() }?.let { b.put("lang", it.substringBefore('-').take(3)) }
        return (call("POST", "/functions/v1/shmsw-stt", token(), b, timeoutMs = 60_000) as JSONObject).optString("text")
    }

    /** Text to speech through the server (admin model with slug "tts"). Returns the audio bytes (mp3). */
    suspend fun speech(text: String): ByteArray {
        val o = call("POST", "/functions/v1/shmsw-tts", token(), JSONObject().put("text", text.take(1000)), timeoutMs = 60_000) as JSONObject
        return android.util.Base64.decode(o.getString("audio_b64"), android.util.Base64.DEFAULT)
    }

    // ---------- plumbing ----------
    private suspend fun call(method: String, path: String, bearer: String?, body: JSONObject?, timeoutMs: Int = 20_000): Any =
        withContext(Dispatchers.IO) {
            val c = URL(base + path).openConnection() as HttpURLConnection
            // Stop button: cancelling the coroutine closes the socket so the request really stops.
            val hook = coroutineContext[Job]?.invokeOnCompletion { if (it is CancellationException) c.disconnect() }
            try {
                c.requestMethod = method; c.connectTimeout = 15_000; c.readTimeout = timeoutMs
                c.setRequestProperty("apikey", key)
                c.setRequestProperty("Authorization", "Bearer ${bearer ?: key}")
                c.setRequestProperty("Content-Type", "application/json")
                if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toString().toByteArray()) } }
                val ok = c.responseCode in 200..299
                val text = (if (ok) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (!ok) throw errorOf(c.responseCode, text)
                val t = text.trim()
                if (t.startsWith("[")) JSONArray(t) else JSONObject(t)
            } catch (e: ApiException) { throw e
            } catch (e: java.io.IOException) { throw ApiException("network", "تعذّر الاتصال بالإنترنت")
            } finally { hook?.dispose(); c.disconnect() }
        }

    /** Maps gateway / Supabase errors to Arabic messages the user can act on. */
    private fun errorOf(status: Int, text: String): ApiException {
        val j = runCatching { JSONObject(text) }.getOrNull()
        val code = j?.optJSONObject("error")?.optString("code") ?: j?.optString("error_code") ?: status.toString()
        val msg = when (code) {
            "daily_token_limit" -> "وصلت حدّ التوكنات اليومي. يتجدد عند منتصف الليل بتوقيت القاهرة."
            "monthly_token_limit" -> "وصلت حدّ التوكنات الشهري."
            "daily_request_limit" -> "وصلت حدّ الطلبات اليومي."
            "ai_blocked" -> "تم إيقاف الذكاء الاصطناعي لحسابك."
            "banned" -> "هذا الحساب محظور."
            "search_disabled" -> "البحث في الإنترنت غير مفعّل من الإدارة."
            "search_limit" -> "وصلت حدّ البحث اليومي."
            "model_not_found" -> "هذا النموذج غير متاح الآن. اختر نموذجاً آخر."
            else -> j?.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                ?: j?.optString("msg")?.takeIf { it.isNotBlank() } ?: "حدث خطأ ($status)"
        }
        return ApiException(code, msg)
    }
}
