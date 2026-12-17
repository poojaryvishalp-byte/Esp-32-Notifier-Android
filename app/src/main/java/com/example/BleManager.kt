package com.example

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.os.*
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.ArrayDeque

@SuppressLint("MissingPermission")
object BleManager {
    private val service = UUID.fromString("12345678-1234-1234-1234-123456789abc")
    private val characteristic = UUID.fromString("abcd1234-ab12-cd34-ef56-abcdef123456")
    private val handler = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private var scanning = false
    private class Link(val name: String) {
        var gatt: BluetoothGatt? = null
        var ch: BluetoothGattCharacteristic? = null
        var ready = false
        var mtu = 23
        var busy = false
        val queue = ArrayDeque<String>()
    }
    private val bike = Link("ESP32-Notifier")
    private val dock = Link("ESP32-DeskDock")
    private val links = listOf(bike, dock)
    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    private val _bikeConnected = MutableStateFlow(false)
    val bikeConnected = _bikeConnected.asStateFlow()
    private val _dockConnected = MutableStateFlow(false)
    val dockConnected = _dockConnected.asStateFlow()
    private var latestBattery: String? = null
    private fun publish() {
        _bikeConnected.value = bike.ready
        _dockConnected.value = dock.ready
        _isConnected.value = bike.ready || dock.ready
    }
    fun initialize(context: Context) { this.context = context.applicationContext }
    private fun adapter() = (context?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val stopTimer = Runnable { stopScan() }
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            handler.post {
                val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull()
                val link = links.firstOrNull { it.name == name && it.gatt == null } ?: return@post
                connect(link, result.device)
                if (links.all { it.gatt != null }) stopScan()
            }
        }
        override fun onScanFailed(errorCode: Int) { handler.post { stopScan() } }
    }
    fun connectIfNeeded() { handler.post {
        val ctx = context ?: return@post
        val permissions = if (Build.VERSION.SDK_INT >= 31) arrayOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        if (permissions.any { ctx.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }) return@post
        if (scanning || links.all { it.gatt != null }) return@post
        try {
            val scanner = adapter()?.bluetoothLeScanner ?: return@post
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCallback)
            scanning = true
            handler.postDelayed(stopTimer, 20000)
        } catch (e: Exception) { Log.e("BleManager", "Scan failed", e) }
    } }
    private fun stopScan() {
        handler.removeCallbacks(stopTimer)
        if (scanning) runCatching { adapter()?.bluetoothLeScanner?.stopScan(scanCallback) }
        scanning = false
    }
    private fun close(link: Link) {
        val g = link.gatt
        link.gatt = null; link.ch = null; link.ready = false; link.busy = false; link.mtu = 23
        if (link === dock) link.queue.clear()
        runCatching { g?.close() }; publish()
    }
    fun reconnectNow() { handler.post { stopScan(); links.forEach { close(it) }; connectIfNeeded() } }
    private fun connect(link: Link, device: BluetoothDevice) {
        val ctx = context ?: return
        try {
            val g = device.connectGatt(ctx, false, callback(link), BluetoothDevice.TRANSPORT_LE)
            link.gatt = g
            handler.postDelayed({ if (link.gatt === g && !link.ready) close(link) }, 20000)
        } catch (e: Exception) { close(link) }
    }
    private fun callback(link: Link) = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) { handler.post {
            if (link.gatt !== g) return@post
            if (status != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) close(link)
            else if (state == BluetoothProfile.STATE_CONNECTED && !g.discoverServices()) close(link)
        } }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { handler.post {
            if (link.gatt !== g) return@post
            link.ch = g.getService(service)?.getCharacteristic(characteristic)
            if (status != BluetoothGatt.GATT_SUCCESS || link.ch == null) { close(link); return@post }
            if (!runCatching { g.requestMtu(247) }.getOrDefault(false)) ready(link)
        } }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { handler.post {
            if (link.gatt !== g) return@post
            if (status == BluetoothGatt.GATT_SUCCESS) link.mtu = mtu
            ready(link)
        } }
        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) { handler.post {
            if (link.gatt !== g) return@post
            link.busy = false
            if (status == BluetoothGatt.GATT_SUCCESS && link.queue.isNotEmpty()) link.queue.removeFirst()
            else if (status != BluetoothGatt.GATT_SUCCESS) { close(link); return@post }
            pump(link)
        } }
    }
    private fun ready(link: Link) {
        if (link.ready) return
        link.ready = true; publish()
        if (link === dock) latestBattery?.let { enqueue(link, it) }
        pump(link)
    }
    fun sendNotification(json: String) { handler.post { enqueue(bike, json); connectIfNeeded() } }
    fun sendBattery(json: String) { handler.post {
        latestBattery = json
        if (dock.ready) {
            // Keep the in-flight write, but replace older waiting battery samples.
            while (dock.queue.size > (if (dock.busy) 1 else 0)) dock.queue.removeLast()
            enqueue(dock, json)
        }
    } }
    private fun enqueue(link: Link, json: String) {
        if (link.queue.size >= 10) { if (link.busy) return else link.queue.removeFirst() }
        link.queue.addLast(json); pump(link)
    }
    private fun pump(link: Link) {
        val g = link.gatt ?: return
        val ch = link.ch ?: return
        if (!link.ready || link.busy || link.queue.isEmpty()) return
        val bytes = link.queue.first.toByteArray(Charsets.UTF_8)
        if (bytes.size > link.mtu - 3) { Log.w("BleManager", "Payload exceeds negotiated MTU"); link.queue.removeFirst(); pump(link); return }
        val ok = try {
            if (Build.VERSION.SDK_INT >= 33) g.writeCharacteristic(ch, bytes, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) == BluetoothStatusCodes.SUCCESS
            else { @Suppress("DEPRECATION") ch.value = bytes; ch.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE; @Suppress("DEPRECATION") g.writeCharacteristic(ch) }
        } catch (e: Exception) { false }
        if (ok) {
            link.busy = true
        } else handler.postDelayed({ if (link.gatt === g) pump(link) }, 200)
    }
}
