package com.example

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import android.util.Log
import org.json.JSONObject

class BleConnectionService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var registered = false
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_BATTERY_CHANGED) sendBattery(intent)
        }
    }
    private fun sendBattery(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val json = JSONObject().put("battery", level * 100 / scale)
            .put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || (status == BatteryManager.BATTERY_STATUS_FULL && plugged != 0))
        if (intent.hasExtra(BatteryManager.EXTRA_TEMPERATURE)) json.put("temperature", intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0)
        BleManager.sendBattery(json.toString())
    }
    private val monitor = object : Runnable {
        override fun run() {
            if (!running) return
            BleManager.connectIfNeeded()
            handler.postDelayed(this, 5000)
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val channel = "esp32_ble_connection"
            getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(channel, "ESP32 Bluetooth Connection", NotificationManager.IMPORTANCE_LOW))
            val pending = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(this, channel).setContentTitle("ESP32 Notifier").setContentText("Bike and desk dock connection monitoring").setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setContentIntent(pending).setOngoing(true).build()
            if (Build.VERSION.SDK_INT >= 29) startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(1001, notification)
            BleManager.initialize(applicationContext)
            if (!registered) {
                val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                val sticky = if (Build.VERSION.SDK_INT >= 33) registerReceiver(batteryReceiver, filter, Context.RECEIVER_EXPORTED) else registerReceiver(batteryReceiver, filter)
                registered = true
                sticky?.let { sendBattery(it) }
            }
            if (!running) { running = true; handler.post(monitor) }
        } catch (e: Exception) { Log.e("BleConnectionService", "Service failed", e); stopSelf() }
        return START_STICKY
    }
    override fun onDestroy() {
        running = false; handler.removeCallbacks(monitor)
        if (registered) { unregisterReceiver(batteryReceiver); registered = false }
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
