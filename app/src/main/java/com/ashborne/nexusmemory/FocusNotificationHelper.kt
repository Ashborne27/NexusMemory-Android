package com.ashborne.nexusmemory

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

object FocusController {
    const val CHANNEL_ID = "nexusmemory_focus_channel"
    const val NOTIFICATION_ID = 2704
    const val ACTION_CLOSE_OTHERS = "com.ashborne.nexusmemory.action.FOCUS_CLOSE_OTHERS"
    const val ACTION_RELEASE_TRAFFIC = "com.ashborne.nexusmemory.action.FOCUS_RELEASE_TRAFFIC"
    const val ACTION_OPEN_APP = "com.ashborne.nexusmemory.action.FOCUS_OPEN_APP"
    const val ACTION_PICK_FOCUS_APPS = "com.ashborne.nexusmemory.action.FOCUS_PICK_APPS"

    private val _focusActive = MutableStateFlow(false)
    val focusActive: StateFlow<Boolean> = _focusActive

    private val _pinnedPackages = MutableStateFlow<Set<String>>(emptySet())
    val pinnedPackages: StateFlow<Set<String>> = _pinnedPackages

    private val _lastFocusEvent = MutableStateFlow<String?>(null)
    val lastFocusEvent: StateFlow<String?> = _lastFocusEvent

    fun setFocusActive(active: Boolean) {
        _focusActive.value = active
    }

    fun setPinnedPackages(pkgs: Set<String>) {
        _pinnedPackages.value = pkgs.toSet()
    }

    fun dispatchEvent(action: String) {
        _lastFocusEvent.value = action
    }

    fun consumeEvent(): String? {
        val current = _lastFocusEvent.value
        _lastFocusEvent.value = null
        return current
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mode Focus NexusMemory",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Contrôle rapide des applications épinglées et libération des autres apps"
                setShowBadge(false)
            }
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    fun showOrUpdateNotification(context: Context, focusOn: Boolean, pinnedCount: Int, statusText: String? = null) {
        ensureChannel(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            action = ACTION_OPEN_APP
        }
        val openPending = PendingIntent.getActivity(
            context,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val closeOthersIntent = Intent(context, FocusActionReceiver::class.java).apply {
            action = ACTION_CLOSE_OTHERS
        }
        val closeOthersPending = PendingIntent.getBroadcast(
            context,
            11,
            closeOthersIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val releaseIntent = Intent(context, FocusActionReceiver::class.java).apply {
            action = ACTION_RELEASE_TRAFFIC
        }
        val releasePending = PendingIntent.getBroadcast(
            context,
            12,
            releaseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val useOverlayReceiver = FocusOverlayManager.canDrawOverlays(context)
        val pickAppsIntent = if (useOverlayReceiver) {
            Intent(context, com.ashborne.nexusmemory.receiver.FocusOverlayReceiver::class.java).apply {
                action = ACTION_PICK_FOCUS_APPS
            }
        } else {
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                action = ACTION_PICK_FOCUS_APPS
            }
        }

        val pickAppsPending = if (useOverlayReceiver) {
            PendingIntent.getBroadcast(
                context,
                13,
                pickAppsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getActivity(
                context,
                13,
                pickAppsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val title = if (focusOn) {
            "Focus actif • $pinnedCount app(s) épinglée(s)"
        } else {
            "NexusMemory • Prêt ($pinnedCount épinglée(s))"
        }
        val body = statusText ?: if (focusOn) {
            "Autres apps fermées. Appuie sur Libérer pour tout rouvrir."
        } else {
            "Ferme les apps non épinglées ou libère l'accès."
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openPending)
            .setOngoing(focusOn)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Choisir apps", pickAppsPending)
            .addAction(0, "Fermer autres", closeOthersPending)
            .addAction(0, "Libérer", releasePending)

        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
        } catch (_: SecurityException) {
            // Permission POST_NOTIFICATIONS non encore accordée sur Android 13+
        }
    }

    fun dismissNotification(context: Context) {
        val title = if (focusOn) {
            "Focus actif • $pinnedCount app(s) exclue(s)"
        } else {
            "Focus inactif • $pinnedCount app(s) exclue(s)"
        }
        val body = statusText ?: if (focusOn) {
            "Embargo actif : $pinnedCount app(s) exclue(s)"
        } else {
            "Appuie sur Choisir ou Fermer pour gérer les apps"
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openPending)
            .setOngoing(focusOn)
            .setSilent(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notif)
    }
}

class FocusActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val act = intent?.action ?: return
        val appCtx = context.applicationContext
        if (act == FocusController.ACTION_CLOSE_OTHERS) {
            val pinned = ShizukuEmbargoExecutor.loadSavedPinned(appCtx)
            ShizukuEmbargoExecutor.startEmbargo(appCtx, emptyList(), pinned)
            val targets = ShizukuEmbargoExecutor.computeTargets(appCtx, emptyList(), pinned)
            FocusController.showOrUpdateNotification(
                appCtx,
                true,
                pinned.size,
                "Embargo actif : ${targets.size} autres apps ciblées"
            )
            return
        }
        if (act == FocusController.ACTION_RELEASE_TRAFFIC) {
            ShizukuEmbargoExecutor.stopEmbargo(appCtx)
            val pinned = ShizukuEmbargoExecutor.loadSavedPinned(appCtx)
            FocusController.showOrUpdateNotification(
                appCtx,
                false,
                pinned.size,
                "Trafic libéré : autres apps autorisées"
            )
            return
        }
    }
}
