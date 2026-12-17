package app.shmsw

import android.app.ActivityManager
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Environment
import android.os.StatFs
import android.provider.CalendarContract
import android.util.Base64
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.pow

/** Small offline helpers the assistant can call instead of guessing (maths, dates, units, device facts). All read-only or app-private. */
private fun JSONObject.num(k: String): Double? = if (has(k) && !isNull(k)) optString(k).trim().replace(',', '.').toDoubleOrNull() else null
private fun nice(d: Double): String {
    if (d.isNaN() || d.isInfinite()) err("النتيجة غير معرّفة (قسمة على صفر أو قيمة غير صالحة)")
    return BigDecimal(d).round(MathContext(12)).stripTrailingZeros().toPlainString()
}
private fun arDigits(s: String): String = buildString { s.forEach { c -> append(if (c in '٠'..'٩') ('0' + (c - '٠')) else c) } }
private val AR = Locale("ar")

/** Recursive-descent evaluator: + - * / % ^ ( ) and sqrt sin cos tan asin acos atan log ln abs round floor ceil exp, pi, e. */
private class CalcParser(val s: String) {
    var i = 0
    private fun peek(): Char = if (i < s.length) s[i] else '\u0000'
    private fun ws() { while (peek() == ' ') i++ }
    fun parse(): Double { val v = expr(); ws(); if (i != s.length) err("تعبير غير صالح قرب «${s.substring(i).take(10)}»"); return v }
    private fun expr(): Double {
        var v = term()
        while (true) { ws(); val c = peek(); if (c == '+') { i++; v += term() } else if (c == '-') { i++; v -= term() } else return v }
    }
    private fun term(): Double {
        var v = power()
        while (true) { ws(); val c = peek(); if (c == '*') { i++; v *= power() } else if (c == '/') { i++; v /= power() } else if (c == '%') { i++; v %= power() } else return v }
    }
    private fun power(): Double { val b = unary(); ws(); if (peek() == '^') { i++; return b.pow(power()) }; return b }
    private fun unary(): Double { ws(); if (peek() == '-') { i++; return -unary() }; if (peek() == '+') { i++; return unary() }; return atom() }
    private fun atom(): Double {
        ws()
        if (peek() == '(') { i++; val v = expr(); ws(); if (peek() != ')') err("قوس ناقص"); i++; return v }
        if (peek().isDigit() || peek() == '.') { val st = i; while (peek().isDigit() || peek() == '.') i++; return s.substring(st, i).toDoubleOrNull() ?: err("رقم غير صالح") }
        if (peek().isLetter()) {
            val st = i; while (peek().isLetter()) i++
            val n = s.substring(st, i)
            if (n == "pi") return Math.PI
            if (n == "e") return Math.E
            ws(); if (peek() != '(') err("رمز غير معروف: $n")
            i++; val a = expr(); ws(); if (peek() != ')') err("قوس ناقص"); i++
            return when (n) {
                "sqrt" -> Math.sqrt(a); "sin" -> Math.sin(Math.toRadians(a)); "cos" -> Math.cos(Math.toRadians(a)); "tan" -> Math.tan(Math.toRadians(a))
                "asin" -> Math.toDegrees(Math.asin(a)); "acos" -> Math.toDegrees(Math.acos(a)); "atan" -> Math.toDegrees(Math.atan(a))
                "log" -> Math.log10(a); "ln" -> Math.log(a); "abs" -> abs(a); "round" -> Math.rint(a); "floor" -> Math.floor(a); "ceil" -> Math.ceil(a); "exp" -> Math.exp(a)
                else -> err("دالة غير معروفة: $n")
            }
        }
        err("تعبير غير صالح")
    }
}

private val UNITS: Map<String, Pair<String, Double>> = buildMap {
    fun add(cat: String, f: Double, vararg names: String) = names.forEach { put(it, cat to f) }
    add("length", 0.001, "mm", "مم"); add("length", 0.01, "cm", "سم"); add("length", 1.0, "m", "متر", "م"); add("length", 1000.0, "km", "كم")
    add("length", 0.0254, "in", "inch", "بوصة"); add("length", 0.3048, "ft", "foot", "قدم"); add("length", 0.9144, "yd", "ياردة"); add("length", 1609.344, "mi", "mile", "ميل")
    add("mass", 1e-6, "mg"); add("mass", 0.001, "g", "جرام", "غرام"); add("mass", 1.0, "kg", "كيلو", "كجم"); add("mass", 1000.0, "ton", "طن")
    add("mass", 0.45359237, "lb", "رطل", "باوند"); add("mass", 0.028349523125, "oz", "أوقية")
    add("volume", 0.001, "ml", "مل"); add("volume", 1.0, "l", "لتر"); add("volume", 3.785411784, "gal", "جالون"); add("volume", 0.2365882365, "cup", "كوب"); add("volume", 0.0295735295625, "floz")
    add("speed", 1.0, "m/s", "ms"); add("speed", 1 / 3.6, "km/h", "kmh", "kph"); add("speed", 0.44704, "mph"); add("speed", 0.514444, "knot", "عقدة")
    add("data", 1.0, "b", "byte", "بايت"); add("data", 1024.0, "kb"); add("data", 1024.0.pow(2), "mb", "ميجا"); add("data", 1024.0.pow(3), "gb", "جيجا"); add("data", 1024.0.pow(4), "tb")
    add("time", 1.0, "s", "sec", "ثانية"); add("time", 60.0, "min", "دقيقة"); add("time", 3600.0, "h", "hr", "ساعة"); add("time", 86400.0, "day", "يوم"); add("time", 604800.0, "week", "أسبوع")
    add("area", 1.0, "m2"); add("area", 1e6, "km2"); add("area", 1e4, "ha", "هكتار"); add("area", 0.09290304, "ft2"); add("area", 4046.8564224, "acre", "فدان_أمريكي"); add("area", 4200.83, "فدان")
    add("temp", 0.0, "c", "celsius", "مئوية"); add("temp", 0.0, "f", "fahrenheit", "فهرنهايت"); add("temp", 0.0, "k", "kelvin")
}

private val ZONES = mapOf(
    "القاهرة" to "Africa/Cairo", "cairo" to "Africa/Cairo", "الرياض" to "Asia/Riyadh", "riyadh" to "Asia/Riyadh", "دبي" to "Asia/Dubai", "dubai" to "Asia/Dubai",
    "الكويت" to "Asia/Kuwait", "بغداد" to "Asia/Baghdad", "عمان" to "Asia/Amman", "بيروت" to "Asia/Beirut", "الدوحة" to "Asia/Qatar", "الدار البيضاء" to "Africa/Casablanca",
    "لندن" to "Europe/London", "london" to "Europe/London", "باريس" to "Europe/Paris", "paris" to "Europe/Paris", "برلين" to "Europe/Berlin", "berlin" to "Europe/Berlin",
    "اسطنبول" to "Europe/Istanbul", "إسطنبول" to "Europe/Istanbul", "istanbul" to "Europe/Istanbul", "موسكو" to "Europe/Moscow", "moscow" to "Europe/Moscow",
    "نيويورك" to "America/New_York", "new york" to "America/New_York", "لوس انجلوس" to "America/Los_Angeles", "los angeles" to "America/Los_Angeles", "تورنتو" to "America/Toronto",
    "طوكيو" to "Asia/Tokyo", "tokyo" to "Asia/Tokyo", "بكين" to "Asia/Shanghai", "beijing" to "Asia/Shanghai", "دلهي" to "Asia/Kolkata", "delhi" to "Asia/Kolkata",
    "سيدني" to "Australia/Sydney", "sydney" to "Australia/Sydney", "utc" to "UTC", "gmt" to "UTC",
)

private object Stopwatch { var startAt = 0L; var accumulated = 0L; var running = false; val laps = mutableListOf<Long>()
    fun ms() = accumulated + if (running) System.currentTimeMillis() - startAt else 0L
    fun fmt(ms: Long) = "%d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms % 1000 / 100)
}

private val HIJRI_MONTHS = listOf("محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة", "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة")

private fun parseDate(s: String): LocalDate = try { LocalDate.parse(arDigits(s.trim())) } catch (e: Exception) { err("التاريخ لازم يكون بصيغة yyyy-MM-dd مثل 2026-12-25") }
private fun weekday(d: LocalDate) = d.dayOfWeek.getDisplayName(TextStyle.FULL, AR)

private fun todoPrefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("shmsw_todo", Context.MODE_PRIVATE)
private fun todoList(ctx: Context): JSONArray = runCatching { JSONArray(todoPrefs(ctx).getString("items", "[]")) }.getOrDefault(JSONArray())

private fun roman(n: Int): String {
    val v = intArrayOf(1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1); val r = arrayOf("M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I")
    var x = n; val sb = StringBuilder(); for (i in v.indices) while (x >= v[i]) { sb.append(r[i]); x -= v[i] }; return sb.toString()
}
private fun unroman(s: String): Int {
    val m = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100, 'D' to 500, 'M' to 1000); var t = 0
    for (i in s.indices) { val a = m[s[i]] ?: err("رقم روماني غير صالح"); val b = if (i + 1 < s.length) m[s[i + 1]] ?: err("رقم روماني غير صالح") else 0; t += if (a < b) -a else a }
    return t
}

object ExtraTools {
    val defs: List<ToolDef> = listOf(
        ToolDef("calculator", """{"expr"}""", "آلة حاسبة دقيقة: + - * / % ^ وأقواس ودوال sqrt sin cos tan log ln abs round floor ceil exp وثوابت pi e (الزوايا بالدرجات). استعملها لأي حساب بدل التخمين", Risk.SAFE,
            check = { if (it.ok("expr", 200)) null else "التعبير مطلوب" }, describe = { "حساب: ${it.s("expr").take(60)}" },
            run = { _, a -> ToolResult(nice(CalcParser(arDigits(a.s("expr")).lowercase().replace("×", "*").replace("÷", "/").replace("**", "^").replace("٫", ".").replace(" ", "")).parse())) }),
        ToolDef("percent", """{"mode","a","b"}""", "نسب مئوية. mode: of (a٪ من b) | change (التغيّر من a إلى b) | add (b زائد a٪) | sub (b ناقص a٪) | ratio (a كم ٪ من b)", Risk.SAFE,
            check = { if (it.num("a") == null || it.num("b") == null) "a و b أرقام مطلوبة" else if (it.s("mode") !in setOf("of", "change", "add", "sub", "ratio")) "mode غير صالح" else null },
            describe = { "حساب نسبة" }, run = { _, x ->
                val a = x.num("a")!!; val b = x.num("b")!!
                ToolResult(when (x.s("mode")) {
                    "of" -> "${nice(a)}٪ من ${nice(b)} = ${nice(a / 100 * b)}"
                    "change" -> "التغيّر من ${nice(a)} إلى ${nice(b)} = ${nice((b - a) / a * 100)}٪"
                    "add" -> "${nice(b)} + ${nice(a)}٪ = ${nice(b * (1 + a / 100))}"
                    "sub" -> "${nice(b)} − ${nice(a)}٪ = ${nice(b * (1 - a / 100))}"
                    else -> "${nice(a)} هي ${nice(a / b * 100)}٪ من ${nice(b)}"
                })
            }),
        ToolDef("unit_convert", """{"value","from","to"}""", "تحويل وحدات: طول (mm cm m km in ft yd mi) كتلة (mg g kg ton lb oz) حجم (ml l gal cup) سرعة (km/h mph m/s knot) بيانات (b kb mb gb tb) زمن (s min h day week) مساحة (m2 km2 ha ft2 acre فدان) حرارة (c f k)", Risk.SAFE,
            check = { if (it.num("value") == null || !it.ok("from", 20) || !it.ok("to", 20)) "value و from و to مطلوبة" else null },
            describe = { "تحويل ${it.s("value")} ${it.s("from")} إلى ${it.s("to")}" }, run = { _, a ->
                val v = a.num("value")!!; val f = a.s("from").lowercase(); val t = a.s("to").lowercase()
                val uf = UNITS[f] ?: err("وحدة غير معروفة: $f"); val ut = UNITS[t] ?: err("وحدة غير معروفة: $t")
                if (uf.first != ut.first) err("لا يمكن التحويل بين ${uf.first} و ${ut.first}")
                val out = if (uf.first == "temp") {
                    val c = when (f) { "f", "fahrenheit", "فهرنهايت" -> (v - 32) * 5 / 9; "k", "kelvin" -> v - 273.15; else -> v }
                    when (t) { "f", "fahrenheit", "فهرنهايت" -> c * 9 / 5 + 32; "k", "kelvin" -> c + 273.15; else -> c }
                } else v * uf.second / ut.second
                ToolResult("${nice(v)} $f = ${nice(out)} $t")
            }),
        ToolDef("world_clock", """{"zone"}""", "الوقت الآن في مدينة أو منطقة زمنية (اسم مدينة مثل القاهرة/دبي/لندن/طوكيو أو معرّف مثل Asia/Tokyo)", Risk.SAFE,
            check = { if (it.ok("zone", 40)) null else "zone مطلوب" }, describe = { "وقت ${it.s("zone")}" }, run = { _, a ->
                val z = a.s("zone"); val id = ZONES[z.lowercase()] ?: z
                val zone = try { ZoneId.of(id) } catch (e: Exception) { err("منطقة زمنية غير معروفة: $z") }
                ToolResult(ZonedDateTime.now(zone).format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm (VV, xxx)", AR)))
            }),
        ToolDef("date_math", """{"from"?,"to"?,"add_days"?}""", "حسابات التواريخ (yyyy-MM-dd): بـ add_days يعطي التاريخ بعد/قبل عدد أيام من from (الافتراضي اليوم) مع اسم اليوم. بـ to يعطي عدد الأيام بين from (الافتراضي اليوم) و to. وبلا شيء يعطي معلومات اليوم", Risk.SAFE,
            describe = { "حساب تواريخ" }, run = { _, a ->
                val from = if (a.s("from").isNotEmpty()) parseDate(a.s("from")) else LocalDate.now()
                when {
                    a.num("add_days") != null -> { val d = from.plusDays(a.num("add_days")!!.toLong()); ToolResult("${d} (${weekday(d)})") }
                    a.s("to").isNotEmpty() -> {
                        val to = parseDate(a.s("to")); val days = ChronoUnit.DAYS.between(from, to)
                        ToolResult("من $from إلى $to: $days يوم (${days / 7} أسبوع و${abs(days) % 7} يوم) — ${if (days < 0) "في الماضي" else "في المستقبل"}")
                    }
                    else -> ToolResult("$from (${weekday(from)})، اليوم رقم ${from.dayOfYear} من السنة، الأسبوع ${from.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR)}")
                }
            }),
        ToolDef("hijri_date", """{"date"?}""", "التاريخ الهجري (أم القرى) لتاريخ ميلادي yyyy-MM-dd (الافتراضي اليوم)", Risk.SAFE, describe = { "تحويل إلى هجري" }, run = { _, a ->
            val d = if (a.s("date").isNotEmpty()) parseDate(a.s("date")) else LocalDate.now()
            val c = android.icu.util.IslamicCalendar().apply {
                setCalculationType(android.icu.util.IslamicCalendar.CalculationType.ISLAMIC_UMALQURA)
                timeInMillis = d.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
            ToolResult("$d ميلادي = ${c.get(android.icu.util.Calendar.DAY_OF_MONTH)} ${HIJRI_MONTHS[c.get(android.icu.util.Calendar.MONTH)]} ${c.get(android.icu.util.Calendar.YEAR)} هـ")
        }),
        ToolDef("calendar_agenda", """{"days"?}""", "قراءة مواعيد تقويم الهاتف القادمة (عدد الأيام 1–30، الافتراضي 3). تحتاج صلاحية التقويم", Risk.SAFE,
            describe = { "قراءة مواعيد التقويم" }, run = { e, a ->
                if (ContextCompat.checkSelfPermission(e.ctx, android.Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) throw NeedException(Need.CALENDAR, "صلاحية التقويم غير مفعّلة")
                val days = (a.num("days") ?: 3.0).toInt().coerceIn(1, 30)
                val now = System.currentTimeMillis()
                val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now); ContentUris.appendId(it, now + days * 86_400_000L) }.build()
                val fmt = java.text.SimpleDateFormat("EEE d MMM HH:mm", AR)
                val lines = mutableListOf<String>()
                e.ctx.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION), null, null, "begin ASC")?.use { c ->
                    while (c.moveToNext() && lines.size < 20) lines += "${fmt.format(java.util.Date(c.getLong(1)))}${if (c.getInt(2) == 1) " (طوال اليوم)" else ""} — ${c.getString(0).orEmpty().take(80)}${c.getString(3)?.takeIf { it.isNotBlank() }?.let { " @ ${it.take(40)}" } ?: ""}"
                }
                ToolResult(lines.joinToString("\n").ifEmpty { "لا مواعيد في الأيام القادمة" }, untrusted = true)
            }),
        ToolDef("stopwatch", """{"action"}""", "ساعة إيقاف داخل التطبيق: start | lap | stop | reset | status", Risk.SAFE,
            check = { if (it.s("action") in setOf("start", "lap", "stop", "reset", "status")) null else "action غير صالح" }, describe = { "ساعة الإيقاف: ${it.s("action")}" }, run = { _, a ->
                val sw = Stopwatch
                when (a.s("action")) {
                    "start" -> { if (!sw.running) { sw.startAt = System.currentTimeMillis(); sw.running = true }; ToolResult("بدأت ساعة الإيقاف") }
                    "lap" -> { if (!sw.running) err("الساعة غير شغالة"); sw.laps += sw.ms(); ToolResult("لفّة ${sw.laps.size}: ${Stopwatch.fmt(sw.laps.last())}") }
                    "stop" -> { if (sw.running) { sw.accumulated = sw.ms(); sw.running = false }; ToolResult("توقفت عند ${Stopwatch.fmt(sw.accumulated)}") }
                    "reset" -> { sw.running = false; sw.accumulated = 0; sw.laps.clear(); ToolResult("صُفّرت") }
                    else -> ToolResult("${if (sw.running) "شغالة" else "متوقفة"}: ${Stopwatch.fmt(sw.ms())}" + if (sw.laps.isEmpty()) "" else "\nاللفّات: " + sw.laps.joinToString(" | ") { Stopwatch.fmt(it) })
                }
            }),
        ToolDef("random_pick", """{"kind","min"?,"max"?,"options"?}""", "عشوائية آمنة: kind = number (بين min و max) | dice (نرد 1-6) | coin (ملك أو كتابة) | pick (اختيار من options مفصولة بفواصل)", Risk.SAFE,
            check = { if (it.s("kind") in setOf("number", "dice", "coin", "pick")) null else "kind غير صالح" }, describe = { "اختيار عشوائي" }, run = { _, a ->
                val r = SecureRandom()
                ToolResult(when (a.s("kind")) {
                    "dice" -> "النرد: ${r.nextInt(6) + 1}"
                    "coin" -> if (r.nextBoolean()) "ملك" else "كتابة"
                    "pick" -> { val o = a.s("options").split(',', '،').map { it.trim() }.filter { it.isNotEmpty() }; if (o.size < 2) err("options تحتاج خيارين على الأقل"); "الاختيار: ${o[r.nextInt(o.size)]}" }
                    else -> { val lo = (a.num("min") ?: 1.0).toLong(); val hi = (a.num("max") ?: 100.0).toLong(); if (hi < lo) err("max أصغر من min"); "الرقم: ${lo + (r.nextDouble() * (hi - lo + 1)).toLong()}" }
                })
            }),
        ToolDef("password_gen", """{"length"?,"symbols"?}""", "توليد كلمة سر قوية عشوائية (الطول 8–64، الافتراضي 16)", Risk.SAFE, describe = { "توليد كلمة سر" }, run = { _, a ->
            val n = (a.num("length") ?: 16.0).toInt().coerceIn(8, 64)
            val chars = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789" + if (a.optBoolean("symbols", true)) "!@#\$%^&*-_=+?" else ""
            val r = SecureRandom(); ToolResult((1..n).map { chars[r.nextInt(chars.length)] }.joinToString(""))
        }),
        ToolDef("hash_text", """{"text","algo"?}""", "بصمة نص: md5 | sha1 | sha256 (الافتراضي) | sha512", Risk.SAFE,
            check = { if (it.ok("text", 5000)) null else "text مطلوب" }, describe = { "حساب بصمة" }, run = { _, a ->
                val algo = when (a.s("algo").lowercase()) { "md5" -> "MD5"; "sha1" -> "SHA-1"; "sha512" -> "SHA-512"; else -> "SHA-256" }
                ToolResult(MessageDigest.getInstance(algo).digest(a.getString("text").toByteArray()).joinToString("") { "%02x".format(it) })
            }),
        ToolDef("base64_tool", """{"text","mode"}""", "ترميز Base64: mode = encode | decode", Risk.SAFE,
            check = { if (it.ok("text", 5000) && it.s("mode") in setOf("encode", "decode")) null else "text و mode (encode|decode) مطلوبان" }, describe = { "Base64 ${it.s("mode")}" }, run = { _, a ->
                ToolResult(if (a.s("mode") == "encode") Base64.encodeToString(a.getString("text").toByteArray(), Base64.NO_WRAP) else String(Base64.decode(a.s("text"), Base64.DEFAULT)).take(3000), untrusted = a.s("mode") == "decode")
            }),
        ToolDef("url_codec", """{"text","mode"}""", "ترميز/فك ترميز الروابط: mode = encode | decode", Risk.SAFE,
            check = { if (it.ok("text", 3000) && it.s("mode") in setOf("encode", "decode")) null else "text و mode مطلوبان" }, describe = { "ترميز رابط" }, run = { _, a ->
                ToolResult(if (a.s("mode") == "encode") java.net.URLEncoder.encode(a.getString("text"), "UTF-8") else java.net.URLDecoder.decode(a.getString("text"), "UTF-8"))
            }),
        ToolDef("text_stats", """{"text"}""", "عدّ الكلمات والحروف والأسطر والجمل في نص", Risk.SAFE, check = { if (it.ok("text", 20000)) null else "text مطلوب" }, describe = { "إحصاءات نص" }, run = { _, a ->
            val t = a.getString("text")
            ToolResult("كلمات: ${t.trim().split(Regex("\\s+")).count { it.isNotEmpty() }}، حروف: ${t.length}، بدون مسافات: ${t.count { !it.isWhitespace() }}، أسطر: ${t.lines().size}، جمل: ${t.split(Regex("[.!؟?]+")).count { it.isNotBlank() }}")
        }),
        ToolDef("uuid_gen", "{}", "توليد معرّف UUID عشوائي", Risk.SAFE, describe = { "توليد UUID" }, run = { _, _ -> ToolResult(UUID.randomUUID().toString()) }),
        ToolDef("storage_info", "{}", "المساحة الحرة والكلية في تخزين الهاتف", Risk.SAFE, describe = { "قراءة المساحة" }, run = { _, _ ->
            val s = StatFs(Environment.getDataDirectory().path); val gb = 1024.0 * 1024 * 1024
            ToolResult("حر ${nice(s.availableBytes / gb)} GB من ${nice(s.totalBytes / gb)} GB")
        }),
        ToolDef("ram_info", "{}", "الذاكرة العشوائية (RAM) الحرة والكلية", Risk.SAFE, describe = { "قراءة RAM" }, run = { e, _ ->
            val mi = ActivityManager.MemoryInfo(); (e.ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi); val mb = 1024.0 * 1024
            ToolResult("حرة ${nice(mi.availMem / mb)} MB من ${nice(mi.totalMem / mb)} MB${if (mi.lowMemory) " (الذاكرة منخفضة)" else ""}")
        }),
        ToolDef("network_info", "{}", "حالة الاتصال: واي فاي أو بيانات أو لا اتصال", Risk.SAFE, describe = { "فحص الاتصال" }, run = { e, _ ->
            val cm = e.ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            ToolResult(when {
                caps == null -> "لا يوجد اتصال بالإنترنت"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "متصل عبر واي فاي"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "متصل عبر بيانات الجوال"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "متصل عبر كابل"
                else -> "متصل"
            } + if (caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) " (دون وصول فعلي للإنترنت)" else "")
        }),
        ToolDef("tip_split", """{"total","people"?,"tip_percent"?}""", "تقسيم فاتورة مع البقشيش: الإجمالي وعدد الأشخاص ونسبة البقشيش", Risk.SAFE,
            check = { if ((it.num("total") ?: -1.0) < 0) "total مطلوب" else null }, describe = { "تقسيم فاتورة" }, run = { _, a ->
                val t = a.num("total")!!; val n = (a.num("people") ?: 1.0).toInt().coerceAtLeast(1); val p = a.num("tip_percent") ?: 0.0
                val all = t * (1 + p / 100); ToolResult("الإجمالي مع البقشيش ${nice(all)}، نصيب كل واحد (من $n) = ${nice(all / n)}")
            }),
        ToolDef("loan_calc", """{"amount","annual_rate","months"}""", "القسط الشهري لقرض: المبلغ ونسبة الفائدة السنوية ٪ وعدد الأشهر", Risk.SAFE,
            check = { if (it.num("amount") == null || it.num("annual_rate") == null || it.num("months") == null) "amount و annual_rate و months مطلوبة" else null },
            describe = { "حساب قسط" }, run = { _, a ->
                val p = a.num("amount")!!; val n = a.num("months")!!.toInt().coerceAtLeast(1); val r = a.num("annual_rate")!! / 1200
                val pay = if (r == 0.0) p / n else p * r / (1 - (1 + r).pow(-n.toDouble()))
                ToolResult("القسط الشهري ${nice(pay)}، إجمالي المدفوع ${nice(pay * n)}، الفوائد ${nice(pay * n - p)}")
            }),
        ToolDef("bmi", """{"weight_kg","height_cm"}""", "مؤشر كتلة الجسم", Risk.SAFE,
            check = { if ((it.num("weight_kg") ?: 0.0) <= 0 || (it.num("height_cm") ?: 0.0) <= 0) "الوزن بالكيلو والطول بالسنتيمتر مطلوبان" else null }, describe = { "حساب BMI" }, run = { _, a ->
                val h = a.num("height_cm")!! / 100; val b = a.num("weight_kg")!! / (h * h)
                ToolResult("BMI = ${nice(b)} (${when { b < 18.5 -> "نحافة"; b < 25 -> "وزن طبيعي"; b < 30 -> "وزن زائد"; else -> "سمنة" }}). مؤشر عام وليس تشخيصاً طبياً")
            }),
        ToolDef("roman_numeral", """{"value"}""", "تحويل رقم (1–3999) إلى روماني أو العكس", Risk.SAFE, check = { if (it.ok("value", 15)) null else "value مطلوب" }, describe = { "رقم روماني" }, run = { _, a ->
            val v = arDigits(a.s("value")).uppercase(); val n = v.toIntOrNull()
            ToolResult(if (n != null) { if (n !in 1..3999) err("الرقم بين 1 و3999"); "$n = ${roman(n)}" } else "$v = ${unroman(v)}")
        }),
        ToolDef("search_history", """{"query"}""", "البحث في محادثات المستخدم السابقة (الذاكرة التاريخية): يعيد مقتطفات من رسائل قديمة تخص الموضوع. استعملها عندما يقول «زي ما قلتلك قبل كده» أو يسأل عن شيء تحدثتما فيه", Risk.ASK,
            check = { if (it.ok("query", 120)) null else "query مطلوب" }, describe = { "البحث في محادثاتك السابقة عن «${it.s("query").take(40)}»" }, run = { e, a ->
                val h = e.store.searchHistory(a.s("query"))
                val f = java.text.SimpleDateFormat("yyyy-MM-dd", AR)
                ToolResult(h.joinToString("\n") { "[${f.format(java.util.Date(it.time))} · ${it.chat.take(30)}] ${it.who}: ${it.text}" }.ifEmpty { "لا شيء مطابق في المحادثات السابقة" })
            }),
        ToolDef("todo", """{"action","text"?,"id"?}""", "قائمة مهام صغيرة داخل التطبيق: add (text) | list | done (id) | remove (id) | clear_done", Risk.SAFE,
            check = { if (it.s("action") in setOf("add", "list", "done", "remove", "clear_done")) null else "action غير صالح" }, describe = { "قائمة المهام: ${it.s("action")}" }, run = { e, a ->
                val list = todoList(e.ctx)
                fun save(l: JSONArray) = todoPrefs(e.ctx).edit().putString("items", l.toString()).apply()
                fun items() = (0 until list.length()).map { list.getJSONObject(it) }
                when (a.s("action")) {
                    "add" -> { if (a.s("text").isEmpty()) err("text مطلوب"); val id = (items().maxOfOrNull { it.getInt("id") } ?: 0) + 1; list.put(JSONObject().put("id", id).put("text", a.s("text").take(200)).put("done", false)); save(list); ToolResult("أُضيفت المهمة $id") }
                    "done", "remove" -> {
                        val id = a.optInt("id", -1); val o = items().firstOrNull { it.getInt("id") == id } ?: err("لا توجد مهمة بالرقم $id")
                        val out = JSONArray(); items().forEach { if (it.getInt("id") != id) out.put(it) else if (a.s("action") == "done") out.put(o.put("done", true)) }
                        save(out); ToolResult(if (a.s("action") == "done") "تمت المهمة $id" else "حُذفت المهمة $id")
                    }
                    "clear_done" -> { val out = JSONArray(); items().forEach { if (!it.getBoolean("done")) out.put(it) }; save(out); ToolResult("مُسحت المنجزة") }
                    else -> ToolResult(items().joinToString("\n") { "${it.getInt("id")}. [${if (it.getBoolean("done")) "x" else " "}] ${it.getString("text")}" }.ifEmpty { "لا مهام" })
                }
            }),
    )
}
