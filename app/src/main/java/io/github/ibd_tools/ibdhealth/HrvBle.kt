package io.github.ibd_tools.ibdhealth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import java.util.UUID

/**
 * Minimal BLE client for the standard heart rate profile (service 0x180D, measurement 0x2A37), e.g. Polar H10.
 * Own implementation following the Bluetooth SIG specification (no third-party code base). The caller must have
 * obtained the permissions (BLUETOOTH_SCAN/CONNECT) beforehand. Callbacks arrive on binder threads.
 */
@SuppressLint("MissingPermission")
class HrvBle(private val ctx: Context) {
    companion object {
        val HR_SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
        val HR_MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
        val CCC: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val SCAN_TIMEOUT_MS = 15_000L
        const val CONNECT_TIMEOUT_MS = 20_000L   // from connection setup to the first packet
        const val SILENCE_TIMEOUT_MS = 10_000L   // without a new packet during the measurement
        const val MAX_RECONNECTS = 2
    }

    interface Listener {
        fun onStatus(text: String)
        fun onPacket(p: HrmPacket)
        fun onFailed(reason: String)
    }

    private val adapter: BluetoothAdapter? = (ctx.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private var gatt: BluetoothGatt? = null
    private var scanCb: ScanCallback? = null
    private var listener: Listener? = null
    private var stopped = true
    private var device: BluetoothDevice? = null
    private var reconnects = 0
    private var gotPacket = false
    private val watchdog = Runnable { fail(if (gotPacket) ctx.getString(R.string.hrv_ble_no_more_data, SILENCE_TIMEOUT_MS / 1000) else ctx.getString(R.string.hrv_ble_no_heart_data)) }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    val available get() = adapter != null
    val enabled get() = adapter?.isEnabled == true

    /** Scans for a device with the heart rate service. A remembered [preferredAddress] is preferred, otherwise “Polar H10”. */
    fun start(preferredAddress: String?, l: Listener) {
        stop()
        listener = l; stopped = false; reconnects = 0; gotPacket = false; device = null
        val scanner = adapter?.bluetoothLeScanner ?: return fail(ctx.getString(R.string.hrv_ble_unavailable))
        l.onStatus(ctx.getString(R.string.hrv_ble_searching))
        var best: ScanResult? = null
        var done = false
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, r: ScanResult) {
                if (done) return
                val name = r.scanRecord?.deviceName ?: r.device.name.orEmpty()
                val preferred = r.device.address == preferredAddress
                val polar = name.startsWith("Polar H10")
                if (preferred || (preferredAddress == null && polar)) { done = true; main.post { connectTo(r.device) } }
                else if (best == null || r.rssi > best!!.rssi) best = r
            }
            override fun onScanFailed(errorCode: Int) { fail(ctx.getString(R.string.hrv_ble_scan_failed, errorCode)) }
        }
        scanCb = cb
        scanner.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(HR_SERVICE)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        main.postDelayed({
            if (stopped || done) return@postDelayed
            done = true
            val b = best
            if (b != null) connectTo(b.device) else fail(ctx.getString(R.string.hrv_ble_no_strap))
        }, SCAN_TIMEOUT_MS)
    }

    private fun stopScan() {
        scanCb?.let { runCatching { adapter?.bluetoothLeScanner?.stopScan(it) } }
        scanCb = null
    }

    private fun connectTo(d: BluetoothDevice) {
        if (stopped) return
        stopScan()
        device = d
        status(ctx.getString(R.string.hrv_ble_connecting, d.name ?: d.address))
        arm(CONNECT_TIMEOUT_MS)
        gatt = d.connectGatt(ctx.applicationContext, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (stopped) return
                if (newState == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
                else if (newState == BluetoothProfile.STATE_DISCONNECTED) main.post {
                    if (stopped) return@post
                    val d = device
                    if (d != null && reconnects < MAX_RECONNECTS) {
                        reconnects++
                        runCatching { g.close() }; gatt = null
                        status(ctx.getString(R.string.hrv_ble_reconnecting, reconnects, MAX_RECONNECTS))
                        connectTo(d)
                    } else fail(ctx.getString(R.string.hrv_ble_disconnected, status))
                }
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) return fail(ctx.getString(R.string.hrv_ble_services_unreadable, status))
                val ch = g.getService(HR_SERVICE)?.getCharacteristic(HR_MEASUREMENT)
                    ?: return fail(ctx.getString(R.string.hrv_ble_no_hr_service))
                if (!g.setCharacteristicNotification(ch, true)) return fail(ctx.getString(R.string.hrv_ble_notify_not_enabled))
                val cccd = ch.getDescriptor(CCC) ?: return fail(ctx.getString(R.string.hrv_ble_notify_not_enabled))
                if (g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) != android.bluetooth.BluetoothStatusCodes.SUCCESS)
                    fail(ctx.getString(R.string.hrv_ble_notify_request_failed))
            }
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) return fail(ctx.getString(R.string.hrv_ble_notify_rejected, status))
                connectedAddress = g.device.address
                status(ctx.getString(R.string.hrv_ble_connected, g.device.name ?: g.device.address))
            }
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                if (c.uuid != HR_MEASUREMENT) return
                val pkt = HrvCore.parseHrm(value) ?: return
                main.post {
                    if (stopped) return@post
                    gotPacket = true; arm(SILENCE_TIMEOUT_MS)
                    listener?.onPacket(pkt)
                }
            }
        }, BluetoothDevice.TRANSPORT_LE)
    }

    /** Address of the last successfully connected device (to remember it). */
    var connectedAddress: String? = null
        private set

    /** All callbacks run on the main thread; after [stop] nothing arrives anymore. */
    private fun status(t: String) { val l = listener; main.post { if (!stopped) l?.onStatus(t) } }

    private fun arm(ms: Long) { main.removeCallbacks(watchdog); main.postDelayed(watchdog, ms) }

    private fun fail(reason: String) {
        main.post {
            if (stopped) return@post
            val l = listener
            stop()
            l?.onFailed(reason)
        }
    }

    fun stop() {
        stopped = true
        main.removeCallbacksAndMessages(null)
        device = null
        stopScan()
        gatt?.let { runCatching { it.disconnect(); it.close() } }
        gatt = null
    }
}
