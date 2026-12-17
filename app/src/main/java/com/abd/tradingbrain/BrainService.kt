package com.abd.tradingbrain

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

// خدمة أمامية تشغّل نفس محرك التداول الورقي في الخلفية كل ~60 ثانية.
// نوعها specialUse حتى لا يوقفها حدّ 6 ساعات المفروض على dataSync في أندرويد الحديث.
class BrainService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loopJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var state: BrainState

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        state = BrainStore.get(this)
        ensureChannels(this)
        state.eventListener = { title, text -> postEventNotification(this, title, text) }
        state.serviceRunning = true
        startForegroundWithNotification()
        acquireWakeLock()
        state.log("الخدمة الأمامية", "بدأ تشغيل المختبر الورقي في الخلفية: قياس وإدارة مراكز كل ~60 ثانية، بلا صفقات بأثر رجعي بعد أي انقطاع.")
        state.save()
        startLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            state.updateBackgroundEnabled(false)
            state.log("الخدمة الأمامية", "أُوقف التشغيل في الخلفية من الإشعار.")
            state.save()
            stopSelf()
            return START_NOT_STICKY
        }
        if (loopJob?.isActive != true) startLoop()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // إزالة التطبيق من الشاشات الأخيرة لا يجب أن تقتل المختبر إن كان مفعّلًا.
        if (::state.isInitialized && state.backgroundEnabled) {
            try {
                startBrainService(this)
            } catch (e: Exception) {
                // النظام منع إعادة البدء؛ فتح التطبيق مرة واحدة يكفي.
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        loopJob?.cancel()
        scope.cancel()
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (e: Exception) {
            // تجاهل: الخدمة تُغلق أصلًا.
        }
        wakeLock = null
        if (::state.isInitialized) {
            state.eventListener = null
            state.serviceRunning = false
            state.save()
        }
        super.onDestroy()
    }

    private fun startLoop() {
        if (loopJob?.isActive == true) return
        loopJob = scope.launch {
            while (isActive) {
                acquireWakeLock()
                try {
                    state.refresh()
                } catch (e: Exception) {
                    // refresh نفسها تعالج أخطاء الشبكة؛ أي خطأ آخر لا يقتل الحلقة.
                }
                updateNotification()
                delay(60_000L)
            }
        }
    }

    private fun acquireWakeLock() {
        try {
            val power = getSystemService(Context.POWER_SERVICE) as PowerManager
            val lock = power.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "TradingBrain:BackgroundEngine"
            )
            lock.setReferenceCounted(false)
            // قفل مؤقت يُجدَّد كل دورة بدل قفل دائم يستنزف البطارية إن علقت الحلقة.
            lock.acquire(10 * 60_000L)
            wakeLock = lock
        } catch (e: Exception) {
            // بلا قفل استيقاظ قد يتأخر التحديث عند إطفاء الشاشة على بعض الهواتف.
        }
    }

    private fun startForegroundWithNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            // تحديث الإشعار ثانوي؛ المحرك يستمر.
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 10, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, BrainService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(
            this, 11, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "الرصيد الورقي ${fmtMoney(state.equity())} — " +
            "مراكز مفتوحة ${state.positions.size} — آخر تحديث ${fmtTime(state.lastUpdate)}"
        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("مختبر عقل التداول يعمل في الخلفية (ورقي)")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "إيقاف", stopPending)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.abd.tradingbrain.action.STOP_BACKGROUND"
        const val CHANNEL_SERVICE = "trading_brain_service"
        const val CHANNEL_EVENTS = "trading_brain_events"
        const val NOTIFICATION_ID = 1001
    }
}

fun ensureChannels(context: Context) {
    if (Build.VERSION.SDK_INT < 26) return
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (manager.getNotificationChannel(BrainService.CHANNEL_SERVICE) == null) {
        manager.createNotificationChannel(
            NotificationChannel(
                BrainService.CHANNEL_SERVICE,
                "تشغيل عقل التداول في الخلفية",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "إشعار ثابت أثناء عمل محرك التداول الورقي في الخلفية"
            }
        )
    }
    if (manager.getNotificationChannel(BrainService.CHANNEL_EVENTS) == null) {
        manager.createNotificationChannel(
            NotificationChannel(
                BrainService.CHANNEL_EVENTS,
                "أحداث المراكز الورقية",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "فتح وإغلاق المراكز الورقية وبلوغ حد الخسارة اليومي"
            }
        )
    }
}

private val eventNotificationId = AtomicInteger(2000)

fun postEventNotification(context: Context, title: String, text: String) {
    try {
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context, 12, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, BrainService.CHANNEL_EVENTS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()
        val manager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(eventNotificationId.incrementAndGet(), notification)
    } catch (e: Exception) {
        // غياب إذن الإشعارات لا يعطّل المحرك.
    }
}

fun startBrainService(context: Context) {
    val intent = Intent(context, BrainService::class.java)
    ContextCompat.startForegroundService(context, intent)
}

fun stopBrainService(context: Context) {
    context.stopService(Intent(context, BrainService::class.java))
}

// إعادة التشغيل بعد إقلاع الهاتف إن كان مفتاح الخلفية مفعّلًا.
// بعض إصدارات أندرويد وشركات الهواتف قد تمنع بدء خدمة أمامية من الخلفية؛
// عندها يبدأ التشغيل تلقائيًا أول مرة يفتح فيها عبد التطبيق (موضّح في الواجهة).
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val prefs = context.getSharedPreferences("trading_brain", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("background_enabled", false)) return
        try {
            startBrainService(context)
        } catch (e: Exception) {
            // النظام منع البدء من الخلفية؛ فتح التطبيق مرة واحدة يعيد التشغيل.
        }
    }
}
