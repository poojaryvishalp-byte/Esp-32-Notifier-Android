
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

        private const val MAPS_PACKAGE = "com.google.android.apps.maps"
        private const val DIALER_PACKAGE = "com.google.android.dialer"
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

    private fun sendCallEnded(sbn: StatusBarNotification) {
        val payload = JSONObject().apply {
            put("a", sbn.packageName)
            put("t", getTitle(sbn).take(MAX_TITLE))
            put("m", getMessage(sbn).take(MAX_MESSAGE))
            put("s", 7)
            put("event", "call_ended")
        }.toString()

        BleManager.sendNotification(payload)
        Log.d(TAG, "CALL ENDED EVENT SENT: $payload")
    }

    private fun sendNavigationEnded() {
        val payload = JSONObject().apply {
            put("a", MAPS_PACKAGE)
            put("event", "navigation_ended")
        }.toString()

        BleManager.sendNotification(payload)
        Log.d(TAG, "MAPS NAVIGATION ENDED EVENT SENT: $payload")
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

        val callText = "$title $text".lowercase()

        // ANSWERED CALL / ACTIVE CALL DETECTED
        if (
            item.packageName == DIALER_PACKAGE &&
            callText.contains("ongoing call")
        ) {
            Log.d(TAG, "Active call detected - clearing incoming screen")
            sendCallEnded(item)
            return
        }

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

        // GOOGLE MAPS NAVIGATION ENDED
        if (item.packageName == MAPS_PACKAGE) {
            Log.d(TAG, "Google Maps notification removed")
            sendNavigationEnded()
            return
        }

        // CALL NOTIFICATION REMOVED
        if (item.packageName != DIALER_PACKAGE) {
            return
        }

        val callText = "${getTitle(item)} ${getMessage(item)}".lowercase()

        if (
            callText.contains("incoming") ||
            item.notification.category == Notification.CATEGORY_CALL
        ) {
            Log.d(TAG, "Call notification removed")
            sendCallEnded(item)
        }
    }
}
