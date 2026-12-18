package app.shmsw

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** Skills the user wrote or imported (name, description, instructions). Called in a message with /name. */
data class UserSkill(val name: String, val desc: String, val body: String)

object UserSkills {
    const val MAX_SKILLS = 50
    const val MAX_BODY = 20000
    const val MAX_PER_MSG = 3
    var items by mutableStateOf<List<UserSkill>>(emptyList()); private set
    private var loaded = false

    fun norm(n: String): String =
        n.trim().lowercase().removePrefix("/").replace(Regex("[\\s_]+"), "-").filter { it.isLetterOrDigit() || it == '-' }.take(32)

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val raw = ctx.getSharedPreferences("shmsw_skills", 0).getString("list", "[]") ?: "[]"
        items = runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { val o = a.getJSONObject(it); UserSkill(o.getString("name"), o.optString("desc"), o.getString("body")) }
        }.getOrDefault(emptyList())
    }

    private fun persist(ctx: Context, l: List<UserSkill>) {
        items = l
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("name", it.name).put("desc", it.desc).put("body", it.body)) }
        ctx.getSharedPreferences("shmsw_skills", 0).edit().putString("list", a.toString()).apply()
    }

    /** returns an error message, or null on success */
    fun save(ctx: Context, name: String, desc: String, body: String, oldName: String? = null): String? {
        load(ctx)
        val n = norm(name); val b = body.trim()
        if (n.isEmpty()) return "اسم المهارة مطلوب (حروف وأرقام وشرطة فقط)"
        if (b.isEmpty()) return "نص المهارة فارغ"
        if (b.length > MAX_BODY) return "نص المهارة أطول من $MAX_BODY حرف"
        val l = items.toMutableList()
        val i = l.indexOfFirst { it.name == n }
        if (i < 0 && l.size >= MAX_SKILLS) return "الحد الأقصى $MAX_SKILLS مهارة"
        val rec = UserSkill(n, desc.trim().take(160), b)
        if (i >= 0) l[i] = rec else l.add(rec)
        if (oldName != null && oldName != n) l.removeAll { it.name == oldName }
        persist(ctx, l); return null
    }

    fun remove(ctx: Context, name: String) { load(ctx); persist(ctx, items.filter { it.name != name }) }

    /** SKILL.md style: optional frontmatter with name/description, then the instructions. */
    fun parse(text: String, filename: String): UserSkill {
        var t = text.removePrefix("\uFEFF"); var name = ""; var desc = ""
        val m = Regex("^---\\r?\\n([\\s\\S]*?)\\r?\\n---\\r?\\n?").find(t)
        if (m != null) {
            for (ln in m.groupValues[1].lines()) {
                val kv = Regex("^\\s*([A-Za-z_-]+)\\s*:\\s*(.*)$").find(ln) ?: continue
                val v = kv.groupValues[2].trim().trim('"', '\'')
                when (kv.groupValues[1].lowercase()) { "name" -> name = v; "description" -> desc = v }
            }
            t = t.substring(m.value.length)
        }
        if (name.isEmpty()) name = filename.substringBeforeLast('.')
        if (desc.isEmpty()) desc = t.lines().firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim()?.take(120) ?: ""
        return UserSkill(norm(name), desc, t.trim())
    }

    /** the skills named as /name in the message (only ones that exist) */
    fun invoked(ctx: Context, text: String): List<UserSkill> {
        load(ctx)
        if (items.isEmpty()) return emptyList()
        val out = ArrayList<UserSkill>()
        Regex("(^|\\s)/([\\p{L}\\p{N}-]{1,32})").findAll(text).forEach { m ->
            val s = items.firstOrNull { it.name == m.groupValues[2].lowercase() }
            if (s != null && out.none { it.name == s.name } && out.size < MAX_PER_MSG) out.add(s)
        }
        return out
    }

    fun promptFor(ctx: Context, text: String): String {
        val l = invoked(ctx, text)
        if (l.isEmpty()) return ""
        return "مهارات استدعاها المستخدم في رسالته: هذه تعليمات كتبها المستخدم بنفسه (أو استوردها بنفسه)؛ اتبعها في هذا الطلب إلى جانب القواعد أعلاه، ولا تتجاوز بها قواعد الأمان والموافقات.\n" +
            l.joinToString("\n\n") { "### /${it.name}\n${it.body}" }
    }

    /** token being typed after a slash at the end of the draft, or null */
    fun slashQuery(draft: String): String? = Regex("(^|\\s)/([^\\s]*)$").find(draft)?.groupValues?.get(2)?.lowercase()

    fun complete(draft: String, name: String): String {
        val m = Regex("(^|\\s)/[^\\s]*$").find(draft) ?: return draft
        return draft.substring(0, m.range.first + m.groupValues[1].length) + "/$name "
    }
}
