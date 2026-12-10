package cn.shiyi.memory.index

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import cn.shiyi.memory.MainActivity
import cn.shiyi.memory.R

class IndexWatchService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var observing = false
    private var lastTriggerMs: Long? = null
    private val pendingCheck = Runnable { checkGallery() }
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = checkGallery()
    }

    private fun checkGallery() {
        if (!observing || !watchEnabled() || !MediaIndexer.canReadGallery(this)) return
        val now = SystemClock.elapsedRealtime()
        val last = lastTriggerMs
        handler.removeCallbacks(pendingCheck)
        if (shouldTrigger(last, now, WATCH_INTERVAL_MS)) {
            lastTriggerMs = now
            IndexSchedule.scheduleImmediate(this)
        } else if (last != null) {
            // 窗口结束后补查一次，覆盖首次扫描之后写入的照片。
            handler.postDelayed(pendingCheck, WATCH_INTERVAL_MS - (now - last))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTIFICATION_ID, notification())
            if (!watchEnabled()) {
                stopSelf()
            } else if (!observing) {
                contentResolver.registerContentObserver(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer
                )
                observing = true
            }
        } catch (_: SecurityException) {
            stopSelf()
        } catch (_: IllegalStateException) {
            // 系统可能在服务提升为前台时拒绝启动。
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(pendingCheck)
        if (observing) {
            observing = false
            contentResolver.unregisterContentObserver(observer)
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun watchEnabled() = getSharedPreferences("settings", MODE_PRIVATE)
        .getBoolean(WATCH_SERVICE_ENABLED, false)

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "后台索引", NotificationManager.IMPORTANCE_LOW)
        )
        val openMain = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val contentIntent = PendingIntent.getActivity(this, 0, openMain, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shiyi)
            .setContentTitle("后台留意新照片")
            .setContentText("正在留意新照片，拍完会自动整理")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .build()
    }

    private companion object {
        const val CHANNEL_ID = "background_index"
        const val NOTIFICATION_ID = 1301
    }
}
