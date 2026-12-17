package app.shmsw

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Something the phone must switch on before a feature can work. The app explains it and takes the user to the exact screen. */
enum class Need(val title: String, val body: String, val button: String) {
    OVERLAY("السماح بالعرض فوق التطبيقات", "لإظهار شعار shmsw العائم فوق التطبيقات الأخرى (أثناء الاستماع أو مشاركة الشاشة) يلزم تفعيل «العرض فوق التطبيقات» لـ shmsw. اضغط «فتح الإعدادات»، فعّل المفتاح، ثم ارجع.", "فتح الإعدادات"),
    ACCESSIBILITY("تفعيل خدمة إمكانية الوصول", "للتحكم بالشاشة (القراءة والضغط والكتابة بموافقتك) يلزم تفعيل خدمة shmsw في «إمكانية الوصول». اضغط «فتح الإعدادات»، اختر shmsw من الخدمات، فعّلها ووافق، ثم ارجع.", "فتح الإعدادات"),
    MIC("السماح باستخدام الميكروفون", "هذه الميزة تحتاج صلاحية الميكروفون وهي غير مفعّلة. اضغط «فتح الإعدادات»، ثم «الأذونات»، ثم «الميكروفون»، واختر «السماح أثناء استخدام التطبيق».", "فتح الإعدادات"),
    CAMERA("السماح باستخدام الكاميرا", "هذه الميزة تحتاج صلاحية الكاميرا وهي غير مفعّلة. اضغط «فتح الإعدادات»، ثم «الأذونات»، ثم «الكاميرا»، واختر «السماح أثناء استخدام التطبيق».", "فتح الإعدادات"),
    NOTIFICATIONS("تفعيل الإشعارات", "التذكيرات وإشعار الاستماع والمشاركة يحتاجون الإشعارات، وهي مغلقة الآن. اضغط «فتح الإعدادات» وفعّلها.", "فتح الإعدادات"),
    VOICE_DATA("تثبيت صوت عربي", "محرك النطق في هاتفك لا يملك صوتاً عربياً. اضغط «فتح الإعدادات» ثم «محرك تحويل النص إلى كلام» وثبّت بيانات الصوت العربي أو اختر محركاً آخر يدعم العربية، ثم ارجع وجرّب.", "فتح الإعدادات"),
    CALENDAR("السماح بقراءة التقويم", "لقراءة مواعيدك يلزم السماح للتقويم. اضغط «فتح الإعدادات»، ثم «الأذونات»، ثم «التقويم»، واختر «السماح».", "فتح الإعدادات"),
    BATTERY("السماح بالعمل في الخلفية", "لكي لا يقتل النظام الاستماع الدائم لتوفير البطارية، اسمح لـ shmsw بالعمل دون قيود البطارية. اضغط «فتح الإعدادات»، ثم اختر shmsw وغيّر الإعداد إلى «غير مقيّد» أو «لا تحسّن».", "فتح الإعدادات"),
}

object Needs {
    var pending by mutableStateOf<Need?>(null); private set
    private val main = Handler(Looper.getMainLooper())

    fun missing(ctx: Context, n: Need): Boolean = when (n) {
        Need.OVERLAY -> !Settings.canDrawOverlays(ctx)
        Need.ACCESSIBILITY -> !ScreenControl.serviceConnected()
        Need.MIC -> ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        Need.CAMERA -> ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        Need.CALENDAR -> ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        Need.NOTIFICATIONS -> !NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        Need.VOICE_DATA -> Speaker.dataMissing
        Need.BATTERY -> !ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    }

    /** Safe from any thread. Does nothing if the setting is already on (so callers can just call it on failure). */
    fun ask(ctx: Context, n: Need) {
        val app = ctx.applicationContext
        main.post { if (missing(app, n)) pending = n }
    }

    fun dismiss() { pending = null }

    /** Called when the app returns to the front: if the user turned it on, the dialog goes away by itself. */
    fun recheck(ctx: Context) { pending?.let { if (it == Need.VOICE_DATA || !missing(ctx, it)) pending = null } }

    fun intent(ctx: Context, n: Need): Intent {
        val pkg = Uri.parse("package:${ctx.packageName}")
        val i = when (n) {
            Need.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg)
            Need.ACCESSIBILITY -> { ScreenControl.enableComponent(ctx); Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
            Need.MIC, Need.CAMERA, Need.CALENDAR -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
            Need.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
            Need.VOICE_DATA -> Intent("com.android.settings.TTS_SETTINGS")
            Need.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

@Composable
fun NeedDialog() {
    val n = Needs.pending ?: return
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = { Needs.dismiss() },
        title = { Text(n.title) },
        text = { Column { Text(n.body) } },
        dismissButton = { TextButton({ Needs.dismiss() }) { Text("ليس الآن") } },
        confirmButton = {
            TextButton({
                Needs.dismiss()
                try { ctx.startActivity(Needs.intent(ctx, n)) }
                catch (e: Exception) { runCatching { ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }) { Text(n.button) }
        },
    )
}
