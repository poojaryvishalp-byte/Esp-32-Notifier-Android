package com.example

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import org.json.JSONObject

class NotificationListener : NotificationListenerService() {
    companion object {
        private const val TAG = "NotificationListener"
        private const val MAX_TITLE = 72
        private const val MAX_MESSAGE = 120
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        BleManager.initialize(applicationContext)
        BleManager.connectIfNeeded()
        Log.d(TAG, "Notification listener connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val item = sbn ?: return
        if (item.packageName == packageName) return

        val notification = item.notification ?: return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty().trim()
        val normalText = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        val text = if (bigText.isNotBlank()) bigText else normalText
        if (title.isBlank() && text.isBlank()) return

        val payload = JSONObject().apply {
            // Existing firmware-compatible fields
            put("a", item.packageName)
            put("t", title.take(MAX_TITLE))
            put("m", text.take(MAX_MESSAGE))
            // ESP32 can optionally use this to play /7.mp3 for a notification.
            put("s", 7)
        }.toString()

        DiagnosticTracker.updatePayload(payload)
        BleManager.sendNotification(payload)
        Log.d(TAG, "TX: $payload")
    }
}
