
package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log

class BleConnectionService : Service() {

    companion object {
        private const val TAG = "BleConnectionService"
        private const val CHANNEL_ID = "esp32_ble_connection"
        private const val NOTIFICATION_ID = 1001
        private const val CHECK_INTERVAL = 5000L
    }

    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private val connectionMonitor = object : Runnable {
        override fun run() {
            if (!running) return

            try {
                BleManager.connectIfNeeded()
            } catch (e: Exception) {
                Log.e(TAG, "Connection monitoring error", e)
            }

            handler.postDelayed(this, CHECK_INTERVAL)
        }
    }

    override fun onCreate() {
        super.onCreate()

        createNotificationChannel()

        Log.d(TAG, "Background BLE service created")
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        try {
            val notification = createNotification()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }

            BleManager.initialize(applicationContext)

            if (!running) {
                running = true

                handler.removeCallbacks(connectionMonitor)
                handler.post(connectionMonitor)
            }

            Log.d(TAG, "Background BLE monitoring active")

        } catch (e: Exception) {
            Log.e(TAG, "Unable to start BLE foreground service", e)
            stopSelf()
        }

        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ESP32 Bluetooth Connection",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the ESP32 notification display connected"
                setShowBadge(false)
            }

            val manager =
                getSystemService(NotificationManager::class.java)

            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {

        val openAppIntent = Intent(this, MainActivity::class.java)

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )

        val builder =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_ID)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
        }

        return builder
            .setContentTitle("ESP32 Notifier")
            .setContentText("Automatically searching and maintaining Bluetooth connection")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Do not stop the BLE service when the app is removed
        // from the recent-apps screen.
        Log.d(TAG, "App task removed; BLE service remains active")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(connectionMonitor)

        Log.d(TAG, "BLE service destroyed")

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
