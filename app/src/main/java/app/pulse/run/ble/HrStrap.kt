package app.pulse.run.ble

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
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import java.util.UUID

/**
 * A Bluetooth heart-rate strap (standard Heart Rate service). Scans for straps to pick one. Between [use] and
 * [disconnect] it stays connected to that one and reconnects when it drops. A strap talks to one app at a time, so
 * the engine uses it only during a workout. [bpm] is fresh for a few seconds after each reading.
 */
class HrStrap(private val ctx: Context, private val onChange: () -> Unit) {
    data class Found(val address: String, val name: String)

    private val main = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private var gatt: BluetoothGatt? = null
    private var address = ""
    private var lastBpmMs = 0L
    @Volatile private var bpmValue = 0

    var connected = false; private set
    val found = LinkedHashMap<String, Found>()
    var scanning = false; private set

    val available get() = adapter != null
    val bpm: Int get() = if (System.currentTimeMillis() - lastBpmMs < 5000) bpmValue else 0

    /** Connects to this strap, or lets go of the one in use when [addr] is blank. Fine to call again with the same one. */
    fun use(addr: String) {
        if (addr == address) return
        disconnect()
        address = addr
        if (addr.isNotBlank()) connect()
    }

    private fun connect() {
        val a = adapter ?: return
        if (!a.isEnabled || address.isBlank()) { retry(); return }
        try {
            val dev: BluetoothDevice = a.getRemoteDevice(address)
            gatt = dev.connectGatt(ctx, false, callback)
        } catch (e: Exception) {
            Log.w(TAG, "connect", e); retry()
        }
    }

    private fun retry() {
        main.removeCallbacks(reconnect)
        if (address.isNotBlank()) main.postDelayed(reconnect, 10_000)
    }

    private val reconnect = Runnable { gatt?.close(); gatt = null; connect() }

    fun disconnect() {
        main.removeCallbacks(reconnect)
        try { gatt?.disconnect(); gatt?.close() } catch (e: Exception) {}
        gatt = null
        connected = false
        address = ""
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                main.post {
                    g.close()
                    // Not for a link that was let go in the meantime: that would grab the strap again.
                    if (gatt === g) { gatt = null; connected = false; retry() }
                    onChange()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val ch = g.getService(HR_SERVICE)?.getCharacteristic(HR_MEASUREMENT) ?: return
            g.setCharacteristicNotification(ch, true)
            ch.getDescriptor(CCCD)?.let {
                it.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(it)
            }
            main.post { if (gatt === g) { connected = true; onChange() } }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            val v = ch.value ?: return
            if (v.isEmpty()) return
            val wide = v[0].toInt() and 1 == 1
            val bpm = if (wide && v.size >= 3) (v[1].toInt() and 0xFF) or ((v[2].toInt() and 0xFF) shl 8) else if (v.size >= 2) v[1].toInt() and 0xFF else 0
            if (bpm in 25..250) { bpmValue = bpm; lastBpmMs = System.currentTimeMillis() }
        }
    }

    // ---- picking a strap

    fun scan(seconds: Int = 15) {
        val a = adapter ?: return
        val scanner = a.bluetoothLeScanner ?: return
        found.clear()
        scanning = true
        try {
            scanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(HR_SERVICE)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                scanCb,
            )
        } catch (e: SecurityException) {
            scanning = false
            return
        }
        main.postDelayed({ stopScan() }, seconds * 1000L)
        onChange()
    }

    fun stopScan() {
        if (!scanning) return
        scanning = false
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (e: Exception) {}
        onChange()
    }

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, r: ScanResult) {
            val addr = r.device.address
            val name = r.scanRecord?.deviceName ?: r.device.name ?: "Heart-rate strap"
            main.post { if (found.put(addr, Found(addr, name)) == null) onChange() }
        }
    }

    companion object {
        private const val TAG = "PulseHr"
        val HR_SERVICE: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
        val HR_MEASUREMENT: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
