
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

    private fun getTitle(sbn: StatusBarNotification): String {
        return sbn.notification.extras
            ?.getCharSequence(Notification.EXTRA_TITLE)
            ?.toString()
            ?.trim()
            .orEmpty()
    }

    private fun getMessage(sbn: StatusBarNotification): String {
        val extras = sbn.notification.extras ?: return ""

        val bigText = extras
            .getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?.toString()
            ?.trim()
            .orEmpty()

        val normalText = extras
            .getCharSequence(Notification.EXTRA_TEXT)
            ?.toString()
            ?.trim()
            .orEmpty()

        return if (bigText.isNotBlank()) bigText else normalText
    }

    private fun isIncomingCall(sbn: StatusBarNotification): Boolean {
        if (sbn.packageName != "com.google.android.dialer") {
            return false
        }

        val combined = "${getTitle(sbn)} ${getMessage(sbn)}"
            .lowercase()

        return combined.contains("incoming") ||
                sbn.notification.category == Notification.CATEGORY_CALL
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {

        val item = sbn ?: return

        if (item.packageName == packageName) return

        val notification = item.notification ?: return

        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            return
        }

        val title = getTitle(item)
        val text = getMessage(item)

        if (title.isBlank() && text.isBlank()) return

        val payload = JSONObject().apply {
            put("a", item.packageName)
            put("t", title.take(MAX_TITLE))
            put("m", text.take(MAX_MESSAGE))
            put("s", 7)
        }.toString()

        DiagnosticTracker.updatePayload(payload)
        BleManager.sendNotification(payload)

        Log.d(TAG, "TX: $payload")
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {

        val item = sbn ?: return

        // Only handle removal of incoming-call notifications.
        if (!isIncomingCall(item)) return

        val title = getTitle(item)
        val text = getMessage(item)

        // Special event telling ESP32 that the call notification disappeared.
        val payload = JSONObject().apply {
            put("a", item.packageName)
            put("t", title.take(MAX_TITLE))
            put("m", text.take(MAX_MESSAGE))
            put("s", 7)
            put("event", "call_ended")
        }.toString()

        BleManager.sendNotification(payload)

        Log.d(TAG, "CALL ENDED: $payload")
    }
}
