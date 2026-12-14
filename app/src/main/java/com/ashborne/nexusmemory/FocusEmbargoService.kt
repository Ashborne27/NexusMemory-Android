package com.ashborne.nexusmemory

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat

class FocusEmbargoService : Service() {
    companion object {
        const val CHANNEL_ID = "nexus_focus_embargo_service"
        const val NOTIFICATION_ID = 4099
        const val ACTION_START = "com.ashborne.nexusmemory.service.START_EMBARGO"
        const val ACTION_STOP = "com.ashborne.nexusmemory.service.STOP_EMBARGO"

        fun startService(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, FocusEmbargoService::class.java).apply {
                action = ACTION_START
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }

        fun stopService(context: Context) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, FocusEmbargoService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                appCtx.stopService(intent)
            } catch (_: Throwable) {
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var ticker: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Embargo Focus actif en arrière-plan"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopLoop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                startForeground(NOTIFICATION_ID, buildNotification("Embargo Focus actif en arrière-plan"))
                startLoop()
            }
        }
        return START_STICKY
    }

    private fun startLoop() {
        stopLoop()
        val r = object : Runnable {
            override fun run() {
                if (!FocusController.focusActive.value && !ShizukuEmbargoExecutor.isPersistedActive(applicationContext)) {
                    stopLoop()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return
                }
                ShizukuEmbargoExecutor.tickFromService(applicationContext)
                handler.postDelayed(this, 10_000L)
            }
        }
        ticker = r
        handler.postDelayed(r, 10_000L)
    }

    private fun stopLoop() {
        ticker?.let { handler.removeCallbacks(it) }
        ticker = null
    }

    override fun onDestroy() {
        stopLoop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Service d'embargo Focus",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Maintient l'embargo actif en arrière-plan"
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val reqCode = NOTIFICATION_ID
        val pendingFlags = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        } else {
            android.app.PendingIntent.FLAG_UPDATE_CURRENT
        }
        val contentIntent = android.app.PendingIntent.getActivity(this, reqCode, openIntent, pendingFlags)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentIntent(contentIntent)
            .setAutoCancel(false)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle("NexusMemory Focus")
            .setContentText(content)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }
}
