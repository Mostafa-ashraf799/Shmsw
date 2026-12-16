package app.shmsw

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar

private const val DAY = 24L * 3600 * 1000

/**
 * Proactive messages (blueprint §12.7): only rules the user created. A notification only — never
 * opens the mic or camera. Quiet hours and a daily cap apply, and each one says why it appeared.
 */
object Reminders {
    const val CHANNEL = "reminders"

    fun schedule(ctx: Context, r: Reminder) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending(ctx, r.id))   // inexact: no special permission
    }

    fun cancel(ctx: Context, id: Long) { ctx.getSystemService(AlarmManager::class.java).cancel(pending(ctx, id)) }

    private fun pending(ctx: Context, id: Long) = PendingIntent.getBroadcast(
        ctx, (id % Int.MAX_VALUE).toInt(), Intent(ctx, ReminderReceiver::class.java).putExtra("id", id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun notificationsAllowed(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun inQuietHours(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences("shmsw_settings", 0)
        if (!p.getBoolean("quiet_on", true)) return false
        val from = p.getInt("quiet_from", 22); val to = p.getInt("quiet_to", 7)
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (from <= to) h in from until to else (h >= from || h < to)
    }

    /** At most 5 proactive notifications per day. */
    fun takeDailySlot(ctx: Context): Boolean {
        val p = ctx.getSharedPreferences("shmsw_settings", 0)
        val day = System.currentTimeMillis() / DAY
        val n = if (p.getLong("cap_day", -1) == day) p.getInt("cap_n", 0) else 0
        if (n >= 5) return false
        p.edit().putLong("cap_day", day).putInt("cap_n", n + 1).apply()
        return true
    }

    /** A message from the assistant (not a reminder the user created): shown as a notification when the logo cannot be drawn. */
    fun message(ctx: Context, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("messages", "رسائل المساعد", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(ctx, "messages")
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("shmsw")
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build()
        nm.notify((System.nanoTime() % Int.MAX_VALUE).toInt(), n)
    }

    fun notify(ctx: Context, r: Reminder) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "التذكيرات", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).putExtra("prefill", r.text).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder).setContentTitle("shmsw")
            .setContentText(r.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(r.text + "\n\nسبب ظهور هذا الإشعار: أنشأتَ هذا التذكير بنفسك."))
            .setContentIntent(open).setAutoCancel(true).build()
        nm.notify((r.id % Int.MAX_VALUE).toInt(), n)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val store = LocalStore(ctx)
        val r = store.reminders().firstOrNull { it.id == i.getLongExtra("id", -1) } ?: return
        if (r.daily) { val next = r.copy(at = r.at + DAY); store.putReminder(next); Reminders.schedule(ctx, next) } else store.removeReminder(r.id)
        when {
            !Reminders.notificationsAllowed(ctx) -> store.audit("reminder_suppressed", "الإشعارات غير مفعّلة: ${r.text}")
            Reminders.inQuietHours(ctx) -> store.audit("reminder_suppressed", "ساعات الهدوء: ${r.text}")
            !Reminders.takeDailySlot(ctx) -> store.audit("reminder_suppressed", "تجاوز الحد اليومي: ${r.text}")
            else -> {
                Reminders.notify(ctx, r); store.audit("reminder_shown", r.text)
                if (Assistant.canOverlay(ctx) && !Assistant.appVisible) Orb.notifyReply(ctx, "⏰ " + r.text)   // the logo pops up with the message too
            }
        }
    }
}

/** Alarms are cleared on reboot, so we re-arm the user's reminders. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED) return
        val store = LocalStore(ctx); val now = System.currentTimeMillis()
        store.reminders().forEach { r ->
            if (r.at > now) Reminders.schedule(ctx, r)
            else if (r.daily) { var at = r.at; while (at <= now) at += DAY; val n = r.copy(at = at); store.putReminder(n); Reminders.schedule(ctx, n) }
            else store.removeReminder(r.id)
        }
    }
}
