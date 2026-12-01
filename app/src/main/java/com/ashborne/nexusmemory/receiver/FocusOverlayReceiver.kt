package com.ashborne.nexusmemory.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ashborne.nexusmemory.FocusNotificationHelper
import com.ashborne.nexusmemory.FocusOverlayManager

class FocusOverlayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            FocusNotificationHelper.ACTION_PICK_FOCUS_APPS -> {
                FocusOverlayManager.showFromNotification(context.applicationContext)
            }
        }
    }
}
