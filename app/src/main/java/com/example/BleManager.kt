package com.example

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque
import java.util.UUID

@SuppressLint("MissingPermission")
object BleManager {
    private const val TAG = "BleManager"
    private const val DEVICE_NAME = "ESP32-Notifier"
    private const val SCAN_TIMEOUT_MS = 20_000L
    private const val RECONNECT_DELAY_MS = 5_000L

    private val SERVICE_UUID = UUID.fromString("12345678-1234-1234-1234-123456789abc")
    private val CHAR_UUID = UUID.fromString("abcd1234-ab12-cd34-ef56-abcdef123456")

    private var appContext: Context? = null
    private var bluetoothGatt: BluetoothGatt? = null
    private var writableCharacteristic: BluetoothGattCharacteristic? = null
    private var isScanning = false
    private val handler = Handler(Looper.getMainLooper())
    private val pendingMessages = ArrayDeque<String>()

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val reconnectRunnable = Runnable { connectIfNeeded() }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult?) {
            val scanResult = result ?: return
            val device = scanResult.device
            val name = try {
                device.name ?: scanResult.scanRecord?.deviceName
            } catch (_: SecurityException) {
                scanResult.scanRecord?.deviceName
            }

            val advertisesTargetService = scanResult.scanRecord
                ?.serviceUuids
                ?.any { it.uuid == SERVICE_UUID } == true

            if (name == DEVICE_NAME || advertisesTargetService) {
                Log.d(TAG, "Target found: name=$name address=${device.address}")
                stopScan()
                connectToDevice(device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "BLE scan failed: $errorCode")
            isScanning = false
            scheduleReconnect()
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt?, status: Int, newState: Int) {
            if (gatt == null) return

            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(TAG, "GATT error status=$status newState=$newState")
                resetState(reconnect = true)
                return
            }

            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.d(TAG, "GATT connected; discovering services")
                    gatt.discoverServices()
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.d(TAG, "GATT disconnected")
                    resetState(reconnect = true)
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt?, status: Int) {
            if (gatt == null || status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(TAG, "Service discovery failed: $status")
                resetState(reconnect = true)
                return
            }

            val characteristic = gatt.getService(SERVICE_UUID)?.getCharacteristic(CHAR_UUID)
            if (characteristic == null) {
                Log.e(TAG, "Notifier characteristic not found")
                resetState(reconnect = true)
                return
            }

            writableCharacteristic = characteristic
            _isConnected.value = true
            handler.removeCallbacks(reconnectRunnable)
            Log.d(TAG, "ESP32 notifier ready")

            // MTU improvement is optional; connection remains usable if request fails.
            try { gatt.requestMtu(247) } catch (_: Exception) { }
            flushPending()
        }

        override fun onMtuChanged(gatt: BluetoothGatt?, mtu: Int, status: Int) {
            Log.d(TAG, "MTU=$mtu status=$status")
        }
    }

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    fun connectIfNeeded() {
        val context = appContext ?: return
        if (_isConnected.value || isScanning) return
        if (!hasPermissions(context)) return

        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter = manager.adapter ?: return
        if (!adapter.isEnabled) return
        val scanner = adapter.bluetoothLeScanner ?: return

        handler.removeCallbacks(reconnectRunnable)
        isScanning = true
        Log.d(TAG, "Scanning for $DEVICE_NAME or $SERVICE_UUID")

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        try {
            // Unfiltered scan is intentional: some ESP32 firmware advertises the name
            // but does not put the custom service UUID in the advertisement packet.
            scanner.startScan(null, settings, scanCallback)
            handler.postDelayed({
                if (isScanning) {
                    stopScan()
                    scheduleReconnect()
                }
            }, SCAN_TIMEOUT_MS)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to start BLE scan", e)
            isScanning = false
            scheduleReconnect()
        }
    }

    fun reconnectNow() {
        resetState(reconnect = false)
        connectIfNeeded()
    }

    private fun stopScan() {
        val context = appContext ?: return
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
        if (isScanning && adapter?.isEnabled == true) {
            try { adapter.bluetoothLeScanner?.stopScan(scanCallback) } catch (_: Exception) { }
        }
        isScanning = false
    }

    private fun connectToDevice(device: BluetoothDevice) {
        val context = appContext ?: return
        closeGatt()
        try {
            bluetoothGatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            } else {
                @Suppress("DEPRECATION")
                device.connectGatt(context, false, gattCallback)
            }
        } catch (e: Exception) {
            Log.e(TAG, "GATT connect failed", e)
            resetState(reconnect = true)
        }
    }

    private fun closeGatt() {
        try { bluetoothGatt?.close() } catch (_: Exception) { }
        bluetoothGatt = null
        writableCharacteristic = null
        _isConnected.value = false
    }

    private fun resetState(reconnect: Boolean) {
        stopScan()
        closeGatt()
        if (reconnect) scheduleReconnect()
    }

    private fun scheduleReconnect() {
        handler.removeCallbacks(reconnectRunnable)
        handler.postDelayed(reconnectRunnable, RECONNECT_DELAY_MS)
    }

    fun sendNotification(json: String) {
        if (!write(json)) {
            if (pendingMessages.size >= 10) pendingMessages.removeFirst()
            pendingMessages.addLast(json)
            connectIfNeeded()
        }
    }

    private fun flushPending() {
        if (!_isConnected.value) return
        var delay = 0L
        while (pendingMessages.isNotEmpty()) {
            val message = pendingMessages.removeFirst()
            handler.postDelayed({ write(message) }, delay)
            delay += 120L
        }
    }

    private fun write(json: String): Boolean {
        val gatt = bluetoothGatt ?: return false
        val characteristic = writableCharacteristic ?: return false
        if (!_isConnected.value) return false

        val bytes = json.toByteArray(Charsets.UTF_8)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val result = gatt.writeCharacteristic(
                    characteristic,
                    bytes,
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                )
                result == android.bluetooth.BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.value = bytes
                @Suppress("DEPRECATION")
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(characteristic)
            }
        } catch (e: Exception) {
            Log.e(TAG, "BLE write failed", e)
            resetState(reconnect = true)
            false
        }
    }

    private fun hasPermissions(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }
}
