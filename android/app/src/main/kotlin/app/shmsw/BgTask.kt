package app.shmsw

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/**
 * Keeps a running request alive when the user leaves the app. It is a visible foreground service (notification with a stop
 * button) that lives only while a task is running; the phone's own indicator also shows it. It does no work itself.
 */
object BgTask {
    private var count = 0
    private var wake: PowerManager.WakeLock? = null
    @Volatile var onStop: (() -> Unit)? = null

    @Synchronized fun begin(ctx: Context) {
        val app = ctx.applicationContext
        if (count++ > 0) return
        runCatching { app.startForegroundService(Intent(app, TaskService::class.java)) }
        wake = runCatching { (app.getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "shmsw:task").also { it.acquire(15 * 60_000L) } }.getOrNull()
    }

    @Synchronized fun end(ctx: Context) {
        if (count == 0) return
        if (--count > 0) return
        val app = ctx.applicationContext
        runCatching { wake?.takeIf { it.isHeld }?.release() }; wake = null
        runCatching { app.stopService(Intent(app, TaskService::class.java)) }
    }
}

class TaskService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == ACTION_STOP) { BgTask.onStop?.invoke(); stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "مهمة قيد التنفيذ", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 2, Intent(this, TaskService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync).setContentTitle("shmsw يعمل على طلبك")
            .setContentText("يكمل في الخلفية وسيخبرك عند الانتهاء أو إن احتاج موافقتك.")
            .setOngoing(true).setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "إيقاف", stop).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(ID, n)
        return START_NOT_STICKY
    }

    companion object { const val ACTION_STOP = "app.shmsw.TASK_STOP"; private const val CHANNEL = "task"; private const val ID = 79 }
}
