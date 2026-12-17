package app.shmsw

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** A validated tool call proposed by the model. */
data class Call(val name: String, val args: JSONObject)

/** [untrusted]: text that came from outside (screen, QR code, a cloud service); it taints the task like an image does. */
class ToolResult(val text: String, val images: List<String> = emptyList(), val untrusted: Boolean = false)

class ToolEnv(val ctx: Context, val lastFile: Uri?, val store: LocalStore, val api: Api, val showQr: (String) -> Unit)

enum class Risk { SAFE, ASK }

/**
 * @param risk     SAFE runs by itself (read-only, nothing leaves the phone beyond the result text); ASK needs the user's tap.
 * @param sensitive always asks, even after "approve the rest of this task" (it contacts people or changes the world).
 * @param launches opens another app; the agent pauses until the user is back in shmsw.
 */
class ToolDef(
    val name: String, val args: String, val doc: String, val risk: Risk,
    val sensitive: Boolean = false, val launches: Boolean = false,
    val check: (JSONObject) -> String? = { null },
    val describe: (JSONObject) -> String,
    val run: (ToolEnv, JSONObject) -> ToolResult,
)

internal fun JSONObject.s(k: String) = optString(k).trim()
internal fun JSONObject.ok(k: String, max: Int) = s(k).length in 1..max
internal fun Context.start(i: Intent) = startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
internal fun err(m: String): Nothing = throw IllegalStateException(m)
/** A tool failed because something must be switched on in phone settings: the app asks the user (see Needs). */
class NeedException(val need: Need, message: String) : IllegalStateException(message)
private val MEDIA_KEYS = mapOf("play_pause" to android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "next" to android.view.KeyEvent.KEYCODE_MEDIA_NEXT, "previous" to android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, "stop" to android.view.KeyEvent.KEYCODE_MEDIA_STOP)
private val PANELS = mapOf("internet" to "android.settings.panel.action.INTERNET_CONNECTIVITY", "volume" to "android.settings.panel.action.VOLUME", "nfc" to "android.settings.panel.action.NFC", "wifi" to "android.settings.panel.action.WIFI")
private val PHONE = Regex("^[+0-9 ()-]{3,20}$")

object Tools {
    private val all = listOf(
        // ---------- read-only (run by themselves) ----------
        ToolDef("get_time", "{}", "الوقت والتاريخ الحاليان على الهاتف", Risk.SAFE, describe = { "قراءة الوقت" }, run = { _, _ ->
            ToolResult(SimpleDateFormat("EEEE d MMMM yyyy، HH:mm", Locale.getDefault()).format(Date()))
        }),
        ToolDef("get_battery", "{}", "نسبة البطارية وحالة الشحن", Risk.SAFE, describe = { "قراءة البطارية" }, run = { e, _ ->
            val b = e.ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: err("تعذّر القراءة")
            val pct = b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val st = b.getIntExtra(BatteryManager.EXTRA_STATUS, 0)
            ToolResult("البطارية $pct٪ ${if (st == BatteryManager.BATTERY_STATUS_CHARGING) "(تشحن)" else ""}")
        }),
        ToolDef("device_info", "{}", "طراز الهاتف وإصدار أندرويد", Risk.SAFE, describe = { "قراءة معلومات الجهاز" }, run = { _, _ ->
            ToolResult("${Build.MANUFACTURER} ${Build.MODEL}، Android ${Build.VERSION.RELEASE}")
        }),
        ToolDef("list_memory", "{}", "عناصر الذاكرة التي حفظها المستخدم (مع المعرّف id)", Risk.SAFE, describe = { "قراءة الذاكرة المحلية" }, run = { e, _ ->
            ToolResult(e.store.memory().joinToString("\n") { "${it.id}: ${it.text}" }.ifEmpty { "الذاكرة فارغة" })
        }),
        ToolDef("list_cameras", "{}", "أسماء الكاميرات الخارجية التي أضافها المستخدم", Risk.SAFE, describe = { "قائمة الكاميرات" }, run = { e, _ ->
            ToolResult(e.store.cameras().joinToString("\n") { it.name }.ifEmpty { "لا توجد كاميرات مضافة" })
        }),
        ToolDef("look_camera", "{}", "لقطة من الكاميرا الحية إذا كان المستخدم شغّل جلسة الكاميرا", Risk.SAFE, describe = { "لقطة من الكاميرا الحية" }, run = { _, _ ->
            val f = LiveHub.cameraFrame.takeIf { LiveHub.cameraOn } ?: err("جلسة الكاميرا غير مفعّلة. اطلب من المستخدم تشغيلها.")
            ToolResult("لقطة الكاميرا مرفقة", listOf(f))
        }),
        ToolDef("look_screen", "{}", "لقطة من الشاشة إذا كان المستخدم يشارك شاشته (تُلتقط دون شعار shmsw)", Risk.SAFE, describe = { "لقطة من الشاشة" }, run = { _, _ ->
            if (!LiveHub.screenOn) err("مشاركة الشاشة غير مفعّلة. اطلب من المستخدم تشغيلها.")
            val f = kotlinx.coroutines.runBlocking { LiveHub.freshScreenFrame() } ?: err("لا توجد لقطة بعد، أعد المحاولة بعد ثانية.")
            val own = if (Assistant.appVisible) "تنبيه: المستخدم داخل shmsw الآن فاللقطة تُظهر shmsw نفسه. افتح التطبيق المطلوب بأداة open_app ثم wait ثم look_screen، أو اطلب منه الانتقال إليه." else ""
            ToolResult("لقطة الشاشة مرفقة. $own".trim(), listOf(f))
        }),

        // ---------- need the user's tap ----------
        ToolDef("open_app", """{"name"}""", "فتح تطبيق مثبّت", Risk.ASK, launches = true,
            check = { if (it.ok("name", 60)) null else "اسم التطبيق مطلوب" },
            describe = { "فتح تطبيق «${it.s("name")}»" }, run = { e, a ->
                val want = a.s("name").lowercase(); val pm = e.ctx.packageManager
                val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
                val hit = apps.firstOrNull { it.first.lowercase() == want } ?: apps.firstOrNull { it.first.lowercase().contains(want) }
                    ?: err("لم أجد تطبيقاً باسم «${a.s("name")}»")
                IntegrationPolicy.openBlockReason(hit.second)?.let { err(it) }
                e.ctx.start(pm.getLaunchIntentForPackage(hit.second) ?: err("تعذّر فتح «${hit.first}»"))
                ToolResult("فُتح «${hit.first}»")
            }),
        ToolDef("open_url", """{"url"}""", "فتح رابط https في المتصفح", Risk.ASK, launches = true,
            check = { u -> Uri.parse(u.s("url")).let { if (u.s("url").length <= 500 && it.scheme == "https" && !it.host.isNullOrBlank()) null else "الرابط يجب أن يكون https" } },
            describe = { "فتح الرابط ${it.s("url")}" }, run = { e, a -> e.ctx.start(Intent(Intent.ACTION_VIEW, Uri.parse(a.s("url")))); ToolResult("فُتح الرابط") }),
        ToolDef("web_search", """{"query"}""", "بحث في الويب (يفتح نتائج البحث في المتصفح)", Risk.ASK, launches = true,
            check = { if (it.ok("query", 200)) null else "نص البحث مطلوب" },
            describe = { "بحث في الويب: «${it.s("query")}»" }, run = { e, a ->
                e.ctx.start(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(a.s("query"))))); ToolResult("فُتحت نتائج البحث")
            }),
        ToolDef("open_file", "{}", "فتح الملف الذي اختاره المستخدم مؤخراً", Risk.ASK, launches = true, describe = { "فتح الملف الذي اخترته مؤخراً" }, run = { e, _ ->
            val u = e.lastFile ?: err("لم يختر المستخدم ملفاً بعد")
            runCatching { e.ctx.start(Intent(Intent.ACTION_VIEW).setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.getOrElse { err("لا يوجد تطبيق يفتح هذا الملف") }
            ToolResult("فُتح الملف")
        }),
        ToolDef("save_memory", """{"text"}""", "حفظ معلومة قصيرة طلب المستخدم حفظها", Risk.ASK,
            check = { if (it.ok("text", 300)) null else "النص مطلوب (حتى 300 حرف)" },
            describe = { "حفظ في الذاكرة: «${it.s("text")}»" }, run = { e, a -> e.store.addMemory(a.s("text")); ToolResult("حُفظ في الذاكرة") }),
        ToolDef("delete_memory", """{"id"}""", "حذف عنصر من الذاكرة بمعرّفه (من list_memory)", Risk.ASK,
            check = { if (it.optLong("id", -1) >= 0) null else "المعرّف مطلوب" },
            describe = { "حذف عنصر من الذاكرة" }, run = { e, a -> e.store.deleteMemory(a.getLong("id")); ToolResult("حُذف") }),
        ToolDef("copy_to_clipboard", """{"text"}""", "نسخ نص إلى الحافظة", Risk.ASK,
            check = { if (it.ok("text", 5000)) null else "النص مطلوب" },
            describe = { "نسخ نص إلى الحافظة" }, run = { e, a ->
                e.ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("shmsw", a.s("text"))); ToolResult("نُسخ")
            }),
        ToolDef("share_text", """{"text"}""", "مشاركة نص عبر قائمة المشاركة", Risk.ASK, launches = true,
            check = { if (it.ok("text", 5000)) null else "النص مطلوب" },
            describe = { "مشاركة نص" }, run = { e, a ->
                e.ctx.start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, a.s("text")), null)); ToolResult("فُتحت قائمة المشاركة")
            }),
        ToolDef("set_alarm", """{"hour","minute","label"?}""", "ضبط منبّه (يظهر في تطبيق الساعة لتأكيده)", Risk.ASK, launches = true,
            check = { if (it.optInt("hour", -1) in 0..23 && it.optInt("minute", -1) in 0..59) null else "الساعة 0-23 والدقيقة 0-59" },
            describe = { "منبّه ${"%02d:%02d".format(it.optInt("hour"), it.optInt("minute"))} ${it.s("label")}" }, run = { e, a ->
                e.ctx.start(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, a.getInt("hour")).putExtra(AlarmClock.EXTRA_MINUTES, a.getInt("minute")).putExtra(AlarmClock.EXTRA_MESSAGE, a.s("label")))
                ToolResult("فُتح تطبيق الساعة لتأكيد المنبّه")
            }),
        ToolDef("set_timer", """{"seconds","label"?}""", "ضبط مؤقت", Risk.ASK, launches = true,
            check = { if (it.optInt("seconds", 0) in 1..86400) null else "المدة بين 1 و86400 ثانية" },
            describe = { "مؤقت ${it.optInt("seconds")} ثانية" }, run = { e, a ->
                e.ctx.start(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, a.getInt("seconds")).putExtra(AlarmClock.EXTRA_MESSAGE, a.s("label")))
                ToolResult("فُتح تطبيق الساعة لتأكيد المؤقت")
            }),
        ToolDef("add_calendar_event", """{"title","start":"yyyy-MM-dd HH:mm","minutes"?}""", "إضافة حدث للتقويم (يظهر نموذج للتأكيد)", Risk.ASK, launches = true,
            check = { if (it.ok("title", 120) && runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(it.s("start")) }.getOrNull() != null) null else "العنوان والبداية (yyyy-MM-dd HH:mm) مطلوبان" },
            describe = { "حدث «${it.s("title")}» في ${it.s("start")}" }, run = { e, a ->
                val t = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(a.s("start"))!!.time
                e.ctx.start(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, a.s("title"))
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, t).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, t + a.optInt("minutes", 60).coerceIn(5, 1440) * 60_000L))
                ToolResult("فُتح نموذج الحدث للتأكيد")
            }),
        ToolDef("compose_sms", """{"number"?,"text"}""", "تجهيز رسالة نصية (لا تُرسل حتى يضغط المستخدم إرسال)", Risk.ASK, sensitive = true, launches = true,
            check = { if (it.ok("text", 500) && (it.s("number").isEmpty() || PHONE.matches(it.s("number")))) null else "نص الرسالة مطلوب والرقم صالح" },
            describe = { "تجهيز رسالة نصية${if (it.s("number").isNotEmpty()) " إلى ${it.s("number")}" else ""}: «${it.s("text").take(60)}»" }, run = { e, a ->
                e.ctx.start(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + a.s("number"))).putExtra("sms_body", a.s("text"))); ToolResult("فُتحت الرسالة، بانتظار ضغط المستخدم على إرسال")
            }),
        ToolDef("compose_email", """{"to"?,"subject","body"}""", "تجهيز بريد إلكتروني (لا يُرسل حتى يضغط المستخدم إرسال)", Risk.ASK, sensitive = true, launches = true,
            check = { if (it.ok("subject", 200) && it.ok("body", 5000)) null else "الموضوع والنص مطلوبان" },
            describe = { "تجهيز بريد «${it.s("subject")}»${if (it.s("to").isNotEmpty()) " إلى ${it.s("to")}" else ""}" }, run = { e, a ->
                e.ctx.start(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(a.s("to")))).putExtra(Intent.EXTRA_SUBJECT, a.s("subject")).putExtra(Intent.EXTRA_TEXT, a.s("body")))
                ToolResult("فُتح البريد، بانتظار ضغط المستخدم على إرسال")
            }),
        ToolDef("dial", """{"number"}""", "فتح تطبيق الاتصال برقم (لا يتصل حتى يضغط المستخدم)", Risk.ASK, sensitive = true, launches = true,
            check = { if (PHONE.matches(it.s("number"))) null else "رقم غير صالح" },
            describe = { "فتح الاتصال بالرقم ${it.s("number")}" }, run = { e, a -> e.ctx.start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(a.s("number"))))); ToolResult("فُتح تطبيق الاتصال") }),
        ToolDef("navigate", """{"place"}""", "فتح الخرائط على مكان", Risk.ASK, launches = true,
            check = { if (it.ok("place", 200)) null else "اسم المكان مطلوب" },
            describe = { "فتح الخرائط: «${it.s("place")}»" }, run = { e, a -> e.ctx.start(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(a.s("place"))))); ToolResult("فُتحت الخرائط") }),
        ToolDef("set_volume", """{"percent"}""", "ضبط مستوى صوت الوسائط (0-100)", Risk.ASK,
            check = { if (it.optInt("percent", -1) in 0..100) null else "النسبة بين 0 و100" },
            describe = { "ضبط الصوت على ${it.optInt("percent")}٪" }, run = { e, a ->
                val am = e.ctx.getSystemService(AudioManager::class.java); val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, a.getInt("percent") * max / 100, AudioManager.FLAG_SHOW_UI); ToolResult("ضُبط الصوت")
            }),
        ToolDef("flashlight", """{"on":true|false}""", "تشغيل أو إطفاء كشاف الهاتف", Risk.ASK,
            check = { if (it.has("on")) null else "الحقل on مطلوب" },
            describe = { if (it.optBoolean("on")) "تشغيل الكشاف" else "إطفاء الكشاف" }, run = { e, a ->
                val cm = e.ctx.getSystemService(CameraManager::class.java)
                val id = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: err("لا يوجد كشاف")
                cm.setTorchMode(id, a.getBoolean("on")); ToolResult(if (a.getBoolean("on")) "الكشاف يعمل" else "أُطفئ الكشاف")
            }),
        ToolDef("wait", """{"seconds"}""", "انتظار قصير (حتى 10 ثوانٍ) ليكتمل تحميل تطبيق أو صفحة قبل الخطوة التالية", Risk.SAFE,
            check = { if (it.optInt("seconds", -1) in 1..10) null else "الثواني بين 1 و10" },
            describe = { "انتظار ${it.optInt("seconds")} ثوانٍ" }, run = { _, a -> Thread.sleep(a.getInt("seconds") * 1000L); ToolResult("انتهى الانتظار") }),
        ToolDef("media_control", """{"action":"play_pause|next|previous|stop"}""", "التحكم بتشغيل الوسائط الجارية (موسيقى، فيديو)", Risk.ASK,
            check = { if (it.s("action") in MEDIA_KEYS) null else "إجراء غير مدعوم" },
            describe = { "الوسائط: ${it.s("action")}" }, run = { e, a ->
                val am = e.ctx.getSystemService(AudioManager::class.java); val k = MEDIA_KEYS.getValue(a.s("action"))
                am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, k)); am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, k))
                ToolResult("أُرسل أمر الوسائط")
            }),
        ToolDef("read_clipboard", "{}", "قراءة النص المنسوخ حالياً في الحافظة (بيانات غير موثوقة)", Risk.ASK,
            describe = { "قراءة الحافظة" }, run = { e, _ ->
                val t = e.ctx.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(e.ctx)?.toString().orEmpty()
                if (t.isBlank()) ToolResult("الحافظة فارغة") else ToolResult("نص الحافظة (بيانات للقراءة فقط):\n" + t.take(2000), untrusted = true)
            }),
        ToolDef("settings_panel", """{"panel":"internet|volume|nfc|wifi"}""", "لوحة إعدادات سريعة منبثقة (الإنترنت، الصوت، NFC) دون مغادرة التطبيق بالكامل", Risk.ASK, launches = true,
            check = { if (Build.VERSION.SDK_INT >= 29 && it.s("panel") in PANELS) null else "اللوحة غير مدعومة" },
            describe = { "فتح لوحة ${it.s("panel")}" }, run = { e, a -> e.ctx.start(Intent(PANELS.getValue(a.s("panel")))); ToolResult("فُتحت اللوحة") }),
        ToolDef("open_settings", """{"page":"wifi|bluetooth|display|sound|battery|location|notifications|airplane|app"}""", "فتح صفحة إعدادات", Risk.ASK, launches = true,
            check = { if (it.s("page") in SETTINGS) null else "صفحة غير مدعومة" },
            describe = { "فتح إعدادات ${it.s("page")}" }, run = { e, a ->
                val i = Intent(SETTINGS.getValue(a.s("page")))
                if (a.s("page") == "app") i.setData(Uri.parse("package:${e.ctx.packageName}"))
                if (a.s("page") == "notifications") i.putExtra(Settings.EXTRA_APP_PACKAGE, e.ctx.packageName)
                e.ctx.start(i); ToolResult("فُتحت الإعدادات")
            }),
        ToolDef("schedule_reminder", """{"text","in_minutes"|"at":"HH:mm","daily"?}""", "تذكير بإشعار في وقت محدد (تذكير واحد أو يومي)", Risk.ASK,
            check = { if (it.ok("text", 200) && (it.optInt("in_minutes", 0) in 1..525600 || Regex("^\\d{1,2}:\\d{2}$").matches(it.s("at")))) null else "النص والوقت (in_minutes أو at) مطلوبان" },
            describe = { "تذكير «${it.s("text")}» ${if (it.has("in_minutes")) "بعد ${it.optInt("in_minutes")} دقيقة" else "الساعة ${it.s("at")}"}${if (it.optBoolean("daily")) " يومياً" else ""}" }, run = { e, a ->
                if (!Reminders.notificationsAllowed(e.ctx)) throw NeedException(Need.NOTIFICATIONS, "الإشعارات غير مفعّلة. طلبنا من المستخدم تفعيلها؛ لا تكرر.")
                val at = if (a.has("in_minutes")) System.currentTimeMillis() + a.getInt("in_minutes") * 60_000L else {
                    val (h, m) = a.s("at").split(":").map { it.toInt() }
                    Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h.coerceIn(0, 23)); set(Calendar.MINUTE, m.coerceIn(0, 59)); set(Calendar.SECOND, 0); if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
                }
                val r = Reminder(System.nanoTime() / 1000, a.s("text"), at, a.optBoolean("daily")); e.store.putReminder(r); Reminders.schedule(e.ctx, r)
                ToolResult("تم ضبط التذكير")
            }),
        ToolDef("voice_message", """{"text"}""", "رسالة صوتية للمستخدم: تُقرأ بصوتك الآن وتظهر في المحادثة مع زر إعادة التشغيل. استعملها عندما يطلبها أو لإبلاغه بشيء مهم وهو لا ينظر للشاشة. جملة أو جملتان فقط", Risk.SAFE,
            check = { if (it.ok("text", 500)) null else "نص الرسالة مطلوب (حتى 500 حرف)" },
            describe = { "رسالة صوتية للمستخدم" }, run = { e, a ->
                Outbox.allow(e.ctx)
                val txt = a.s("text")
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Speaker.speak(e.ctx, txt)
                    if (!Assistant.appVisible) Orb.notifyReply(e.ctx, txt)
                }
                if (!Assistant.appVisible && !Assistant.canOverlay(e.ctx) && Reminders.notificationsAllowed(e.ctx)) Reminders.message(e.ctx, txt)
                ToolResult("أُرسلت الرسالة الصوتية للمستخدم")
            }),
        ToolDef("popup_message", """{"text","speak"?}""", "رسالة نصية قصيرة للمستخدم: يظهر شعارك فوق التطبيقات وتخرج منه فقاعة فيها الرسالة (أو إشعار إن لم يُسمح بالعرض فوق التطبيقات). speak=true لتُقرأ بصوت عالٍ أيضاً", Risk.SAFE,
            check = { if (it.ok("text", 400)) null else "نص الرسالة مطلوب (حتى 400 حرف)" },
            describe = { "رسالة للمستخدم عبر الشعار" }, run = { e, a ->
                Outbox.allow(e.ctx)
                val txt = a.s("text"); val say = a.optBoolean("speak")
                if (Assistant.appVisible) {
                    if (say) android.os.Handler(android.os.Looper.getMainLooper()).post { Speaker.speak(e.ctx, txt) }
                    ToolResult("ظهرت الرسالة في المحادثة")
                } else {
                    if (Assistant.canOverlay(e.ctx)) Orb.notifyReply(e.ctx, txt)
                    else if (Reminders.notificationsAllowed(e.ctx)) Reminders.message(e.ctx, txt)
                    else err("لا يمكن إظهار رسالة خارج التطبيق: العرض فوق التطبيقات والإشعارات غير مفعّلين")
                    if (say) android.os.Handler(android.os.Looper.getMainLooper()).post { Speaker.speak(e.ctx, txt) }
                    ToolResult("أُرسلت الرسالة للمستخدم")
                }
            }),
        ToolDef("camera_snapshot", """{"name"}""", "لقطة من كاميرا خارجية أضافها المستخدم (تُرسل الصورة للنموذج)", Risk.ASK,
            check = { if (it.ok("name", 60)) null else "اسم الكاميرا مطلوب" },
            describe = { "لقطة من الكاميرا «${it.s("name")}»" }, run = { e, a ->
                val cam = e.store.cameras().firstOrNull { it.name.equals(a.s("name"), true) } ?: err("لا توجد كاميرا بهذا الاسم")
                val img = ExternalCameras.snapshot(cam); e.store.markCameraOk(cam.id); ToolResult("لقطة من «${cam.name}» مرفقة", listOf(img))
            }),
    )

    private val SETTINGS = mapOf(
        "wifi" to Settings.ACTION_WIFI_SETTINGS, "bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS, "display" to Settings.ACTION_DISPLAY_SETTINGS,
        "sound" to Settings.ACTION_SOUND_SETTINGS, "battery" to Settings.ACTION_BATTERY_SAVER_SETTINGS, "location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS,
        "notifications" to Settings.ACTION_APP_NOTIFICATION_SETTINGS, "airplane" to Settings.ACTION_AIRPLANE_MODE_SETTINGS, "app" to Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
    )

    val byName: Map<String, ToolDef> = (all + ExtraTools.defs + IntegrationTools.defs + ScreenTools.defs).associateBy { it.name }
    /** Accepts ```tool, ```json, ```tool_call or an unlabelled fence that holds a JSON object. */
    private val fence = Regex("```[ \\t]*(?:tool_call|tool|json|JSON)?[ \\t]*\\r?\\n?\\s*(\\{.*?\\})\\s*```", RegexOption.DOT_MATCHES_ALL)
    const val MAX_CALLS_PER_REPLY = 3

    /** Text to show + valid, allow-listed calls. Unknown tools or bad arguments are dropped. */
    private fun toCall(raw: String): Call? = runCatching {
        val o = JSONObject(raw)
        val name = o.optString("tool").ifEmpty { o.optString("name") }
        if (name.isEmpty()) return null
        val a = o.optJSONObject("args") ?: o.optJSONObject("arguments") ?: o.optJSONObject("parameters") ?: JSONObject()
        Call(name, a)
    }.getOrNull()

    /** Calls the model wrote that could not run, with the reason, so it can fix them (sent back as a hidden message). */
    fun problems(reply: String): List<String> = fence.findAll(reply).mapNotNull { m ->
        val raw = m.groupValues[1]
        val c = toCall(raw)
        when {
            c == null -> if (raw.contains("\"tool\"") || raw.contains("\"name\"")) "كتلة أداة غير صالحة (JSON خاطئ أو ناقص). اكتب سطر JSON واحداً: {\"tool\":\"اسم\",\"args\":{...}}" else null
            !byName.containsKey(c.name) -> "الأداة «${c.name}» غير موجودة. استعمل اسماً من القائمة فقط."
            else -> byName[c.name]?.check?.invoke(c.args)?.let { "معاملات «${c.name}» غير صحيحة: $it" }
        }
    }.toList()

    fun parse(reply: String): Pair<String, List<Call>> {
        val calls = fence.findAll(reply).mapNotNull { m -> toCall(m.groupValues[1]) }
            .filter { c -> byName.containsKey(c.name) && byName[c.name]?.check?.invoke(c.args) == null }
            .take(MAX_CALLS_PER_REPLY).toList()
        val clean = fence.replace(reply) { m -> if (toCall(m.groupValues[1])?.let { byName.containsKey(it.name) } == true || problemsOf(m.groupValues[1])) "" else m.value }
        return clean.trim() to calls
    }
    private fun problemsOf(raw: String) = raw.contains("\"tool\"")

    fun describe(c: Call) = byName[c.name]?.describe?.invoke(c.args) ?: c.name

    fun promptList(): String = (all + ExtraTools.defs + IntegrationTools.defs + ScreenTools.defs).joinToString("\n") { "- ${it.name} ${it.args}: ${it.doc}" + if (it.risk == Risk.SAFE) " [تلقائية]" else "" }
}

/** User-added snapshot cameras (JPEG over HTTP/HTTPS, optional Basic auth). */
object ExternalCameras {
    /** Blocking: always call from a background thread (the agent runs tools on Dispatchers.IO). */
    fun snapshot(c: ExtCamera): String {
        val u = Uri.parse(c.url)
        if (u.scheme != "http" && u.scheme != "https") err("الرابط يجب أن يبدأ بـ http أو https")
        val conn = URL(c.url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 8000; conn.readTimeout = 10000
            if (c.user.isNotEmpty()) conn.setRequestProperty("Authorization", "Basic " + Base64.encodeToString("${c.user}:${c.pass}".toByteArray(), Base64.NO_WRAP))
            if (conn.responseCode !in 200..299) err("الكاميرا ردّت بالرمز ${conn.responseCode}")
            val bytes = conn.inputStream.use { it.readBytesLimited(4_000_000) }
            if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) err("الرابط لا يعيد صورة JPEG")
            return Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (e: java.io.IOException) { err("تعذّر الاتصال بالكاميرا") } finally { conn.disconnect() }
    }

    private fun java.io.InputStream.readBytesLimited(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
        while (true) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > max) err("الصورة أكبر من الحد المسموح") }
        return out.toByteArray()
    }
}


/** Keeps the assistant from nagging: a few messages per ten minutes, and none outside the app during the user's quiet hours. */
object Outbox {
    private val sent = ArrayDeque<Long>()
    @Synchronized fun allow(ctx: Context) {
        val now = System.currentTimeMillis()
        while (sent.isNotEmpty() && now - sent.first() > 600_000) sent.removeFirst()
        if (sent.size >= 5) err("أرسلتَ عدة رسائل للمستخدم قبل قليل. لا تُكثر؛ انتظر أو ضمّها في رسالة واحدة")
        if (!Assistant.appVisible && Reminders.inQuietHours(ctx)) err("الآن ساعات الهدوء التي حدّدها المستخدم، فلا تُرسل له رسائل خارج التطبيق")
        sent.addLast(now)
    }
}

/** Reaches the user when the app is not in front: the logo pops a bubble over whatever app is open; a notification is used when the logo cannot be drawn or the message needs action. */
fun Outbox.tell(ctx: Context, text: String, urgent: Boolean = false) {
    if (Assistant.appVisible || text.isBlank()) return
    val t = text.take(600)
    if (Assistant.canOverlay(ctx)) Orb.notifyReply(ctx, t)
    if ((urgent || !Assistant.canOverlay(ctx)) && Reminders.notificationsAllowed(ctx) && !Reminders.inQuietHours(ctx)) Reminders.message(ctx, t)
}
