package app.shmsw

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class AuditEntry(val time: Long, val type: String, val summary: String)
data class MemoryItem(val id: Long, val text: String)
/** A camera the user added by hand (JPEG snapshot URL). Password is stored only inside the encrypted file. */
data class ExtCamera(val id: Long, val name: String, val url: String, val user: String, val pass: String, val lastOk: Long)
data class Reminder(val id: Long, val text: String, val at: Long, val daily: Boolean)
data class SavedMsg(val role: String, val text: String, val model: String, val att: String?, val hidden: Boolean)
data class ChatRec(val id: Long, val title: String, val updated: Long, val msgs: List<SavedMsg>)
data class Routine(val id: Long, val name: String, val steps: List<Call>)

/** Local, encrypted storage. Nothing here is uploaded. */
class LocalStore(private val ctx: Context) {
    private fun file(n: String) = File(ctx.filesDir, n)

    private fun read(f: File): JSONArray =
        runCatching { JSONArray(String(Vault.open(f.readBytes()))) }.getOrDefault(JSONArray())

    private fun write(f: File, a: JSONArray) = runCatching { f.writeBytes(Vault.seal(a.toString().toByteArray())) }

    private fun <T> readList(n: String, parse: (JSONObject) -> T): List<T> {
        val a = read(file(n)); return (0 until a.length()).mapNotNull { runCatching { parse(a.getJSONObject(it)) }.getOrNull() }
    }

    private fun writeList(n: String, items: List<JSONObject>) = write(file(n), JSONArray().also { a -> items.forEach(a::put) })

    // ---- audit log: what was asked, what ran, what data was shared (never passwords or tokens) ----
    @Synchronized fun audit(type: String, summary: String) {
        val old = readList("audit.bin") { AuditEntry(it.getLong("t"), it.getString("type"), it.getString("s")) }.takeLast(499)
        val all = old.map { JSONObject().put("t", it.time).put("type", it.type).put("s", it.summary) } +
            JSONObject().put("t", System.currentTimeMillis()).put("type", type).put("s", summary.take(160))
        writeList("audit.bin", all)
    }
    @Synchronized fun auditList(): List<AuditEntry> =
        readList("audit.bin") { AuditEntry(it.getLong("t"), it.getString("type"), it.getString("s")) }.reversed()
    @Synchronized fun clearAudit() { file("audit.bin").delete() }

    // ---- chat history: kept on this phone only, encrypted. Images are not kept (they are large); text and tool results are. ----
    @Synchronized fun chats(): List<ChatRec> = readList("chats.bin") { o ->
        val a = o.getJSONArray("m")
        ChatRec(o.getLong("id"), o.getString("t"), o.getLong("u"), (0 until a.length()).map { i ->
            val m = a.getJSONObject(i)
            SavedMsg(m.getString("r"), m.getString("x"), m.optString("o", m.getString("x")), m.optString("a").ifEmpty { null }, m.optBoolean("h"))
        })
    }.sortedByDescending { it.updated }
    @Synchronized fun saveChat(c: ChatRec) {
        val others = chats().filter { it.id != c.id }.take(49)
        val all = listOf(c) + others
        writeList("chats.bin", all.map { r ->
            JSONObject().put("id", r.id).put("t", r.title).put("u", r.updated).put("m", JSONArray().also { a ->
                r.msgs.forEach { m -> a.put(JSONObject().put("r", m.role).put("x", m.text).put("o", m.model).put("a", m.att ?: "").put("h", m.hidden)) }
            })
        })
    }
    @Synchronized fun deleteChat(id: Long) {
        writeList("chats.bin", chats().filter { it.id != id }.map { r ->
            JSONObject().put("id", r.id).put("t", r.title).put("u", r.updated).put("m", JSONArray().also { a ->
                r.msgs.forEach { m -> a.put(JSONObject().put("r", m.role).put("x", m.text).put("o", m.model).put("a", m.att ?: "").put("h", m.hidden)) }
            })
        })
    }
    @Synchronized fun clearChats() { file("chats.bin").delete() }

    // ---- memory: only what the user chose to save ----
    @Synchronized fun memory(): List<MemoryItem> = readList("memory.bin") { MemoryItem(it.getLong("id"), it.getString("text")) }
    @Synchronized fun addMemory(text: String) {
        val all = memory() + MemoryItem(System.nanoTime() / 1000, text.take(300))
        writeList("memory.bin", all.map { JSONObject().put("id", it.id).put("text", it.text) })
    }
    @Synchronized fun deleteMemory(id: Long) =
        writeList("memory.bin", memory().filter { it.id != id }.map { JSONObject().put("id", it.id).put("text", it.text) })

    // ---- long-term memory: when it grows, only the relevant items (plus the newest) go to the model ----
    private fun words(t: String): Set<String> = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).map { it.removePrefix("ال") }.filter { it.length >= 2 }.toSet()
    private fun overlap(a: Set<String>, b: Set<String>): Int = a.count { w -> w in b || (w.length >= 4 && b.any { x -> x.length >= 4 && (x.startsWith(w) || w.startsWith(x)) }) }

    @Synchronized fun relevantMemory(query: String, max: Int = 25): List<MemoryItem> {
        val all = memory(); if (all.size <= max) return all
        val q = words(query)
        val hits = all.map { it to overlap(words(it.text), q) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
        return (hits.take(max - 10) + all.takeLast(10)).distinct().take(max)
    }

    // ---- historical memory: search what was said in earlier chats (visible messages only, never tool results) ----
    data class HistoryHit(val chat: String, val time: Long, val who: String, val text: String)
    @Synchronized fun searchHistory(query: String, skipChat: Long = -1, limit: Int = 6): List<HistoryHit> {
        val q = words(query); if (q.isEmpty()) return emptyList()
        val hits = mutableListOf<Pair<Int, HistoryHit>>()
        chats().filter { it.id != skipChat }.forEach { c ->
            c.msgs.filter { !it.hidden && !it.text.startsWith("🔊 ") && !it.text.startsWith("💬 ") }.forEach { m ->
                val sc = overlap(q, words(m.text)); if (sc > 0) hits += sc to HistoryHit(c.title, c.updated, if (m.role == "user") "المستخدم" else "المساعد", m.text.take(240))
            }
        }
        return hits.sortedWith(compareByDescending<Pair<Int, HistoryHit>> { it.first }.thenByDescending { it.second.time }).take(limit).map { it.second }
    }

    // ---- external cameras (blueprint §6.2) ----
    @Synchronized fun cameras(): List<ExtCamera> = readList("cams.bin") {
        ExtCamera(it.getLong("id"), it.getString("name"), it.getString("url"), it.optString("u"), it.optString("p"), it.optLong("ok"))
    }
    private fun saveCams(l: List<ExtCamera>) = writeList("cams.bin", l.map {
        JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("u", it.user).put("p", it.pass).put("ok", it.lastOk)
    })
    @Synchronized fun addCamera(c: ExtCamera) = saveCams(cameras() + c)
    @Synchronized fun deleteCamera(id: Long) = saveCams(cameras().filter { it.id != id })
    @Synchronized fun markCameraOk(id: Long) = saveCams(cameras().map { if (it.id == id) it.copy(lastOk = System.currentTimeMillis()) else it })

    // ---- reminders / proactive rules the user created ----
    @Synchronized fun reminders(): List<Reminder> = readList("rem.bin") { Reminder(it.getLong("id"), it.getString("text"), it.getLong("at"), it.optBoolean("d")) }
    private fun saveRem(l: List<Reminder>) = writeList("rem.bin", l.map { JSONObject().put("id", it.id).put("text", it.text).put("at", it.at).put("d", it.daily) })
    @Synchronized fun putReminder(r: Reminder) = saveRem(reminders().filter { it.id != r.id } + r)
    @Synchronized fun removeReminder(id: Long) = saveRem(reminders().filter { it.id != id })

    // ---- routines: saved sequences of allow-listed tool calls ----
    @Synchronized fun routines(): List<Routine> = readList("routines.bin") { j ->
        val s = j.getJSONArray("steps")
        Routine(j.getLong("id"), j.getString("name"), (0 until s.length()).map { Call(s.getJSONObject(it).getString("tool"), s.getJSONObject(it).getJSONObject("args")) })
    }
    private fun saveRoutines(l: List<Routine>) = writeList("routines.bin", l.map { r ->
        JSONObject().put("id", r.id).put("name", r.name).put("steps", JSONArray().also { a -> r.steps.forEach { a.put(JSONObject().put("tool", it.name).put("args", it.args)) } })
    })
    @Synchronized fun addRoutine(r: Routine) = saveRoutines(routines() + r)
    @Synchronized fun deleteRoutine(id: Long) = saveRoutines(routines().filter { it.id != id })
}
