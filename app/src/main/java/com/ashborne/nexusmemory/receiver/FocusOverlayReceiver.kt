package com.ashborne.nexusmemory.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ashborne.nexusmemory.FocusOverlayManager

class FocusOverlayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "com.ashborne.nexusmemory.action.FOCUS_PICK_APPS") {
            FocusOverlayManager.showFromNotification(context.applicationContext)
        }
    }
}
