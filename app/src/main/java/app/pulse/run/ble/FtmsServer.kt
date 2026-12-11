package app.pulse.run.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import app.pulse.run.core.Ftms
import java.util.UUID

/**
 * Shows the treadmill as a Bluetooth fitness machine, so apps such as Zwift can follow the run. It only reports;
 * it accepts no control, so nothing outside the app can change the belt.
 */
class FtmsServer(private val ctx: Context) {
    private val manager = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private var server: BluetoothGattServer? = null
    private var data: BluetoothGattCharacteristic? = null
    private val subscribers = HashSet<BluetoothDevice>()
    private var advertising = false

    val clientCount get() = synchronized(subscribers) { subscribers.size }

    fun start() {
        val m = manager ?: return
        val adapter = m.adapter ?: return
        if (!adapter.isEnabled || server != null) return
        try {
            val s = m.openGattServer(ctx, callback) ?: return
            val service = BluetoothGattService(uuid(Ftms.SERVICE), BluetoothGattService.SERVICE_TYPE_PRIMARY)
            val feature = BluetoothGattCharacteristic(uuid(Ftms.FEATURE), BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ)
            feature.value = Ftms.feature()
            val d = BluetoothGattCharacteristic(uuid(Ftms.TREADMILL_DATA), BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
            d.addDescriptor(BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
            service.addCharacteristic(feature)
            service.addCharacteristic(d)
            s.addService(service)
            server = s
            data = d
            advertise()
        } catch (e: SecurityException) {
            Log.w(TAG, "no Bluetooth permission", e)
        }
    }

    private fun advertise() {
        val adv = manager?.adapter?.bluetoothLeAdvertiser ?: return
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setConnectable(true)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .build()
        val pu = ParcelUuid(uuid(Ftms.SERVICE))
        val adData = AdvertiseData.Builder()
            .addServiceUuid(pu)
            .addServiceData(pu, Ftms.ADVERT_DATA)
            .build()
        val scan = AdvertiseData.Builder().setIncludeDeviceName(true).build()
        adv.startAdvertising(settings, adData, scan, advCb)
    }

    private val advCb = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) { advertising = true }
        override fun onStartFailure(errorCode: Int) { advertising = false; Log.w(TAG, "advertising failed: $errorCode") }
    }

    fun stop() {
        try { if (advertising) manager?.adapter?.bluetoothLeAdvertiser?.stopAdvertising(advCb) } catch (e: Exception) {}
        advertising = false
        try { server?.close() } catch (e: Exception) {}
        server = null
        synchronized(subscribers) { subscribers.clear() }
    }

    fun publish(kmh: Double, distanceM: Double, inclinePct: Double, hr: Int, elapsedS: Int) {
        val s = server ?: return
        val ch = data ?: return
        val targets = synchronized(subscribers) { subscribers.toList() }
        if (targets.isEmpty()) return
        ch.value = Ftms.treadmillData(kmh, distanceM, inclinePct, hr, elapsedS)
        for (dev in targets) try { s.notifyCharacteristicChanged(dev, ch, false) } catch (e: Exception) {}
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState != BluetoothProfile.STATE_CONNECTED) synchronized(subscribers) { subscribers.remove(device) }
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, ch: BluetoothGattCharacteristic) {
            val v = ch.value ?: ByteArray(0)
            val part = if (offset < v.size) v.copyOfRange(offset, v.size) else ByteArray(0)
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part)
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
            val on = synchronized(subscribers) { device in subscribers }
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0,
                if (on) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
                                              preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?) {
            if (descriptor.uuid == CCCD) {
                val on = value != null && value.isNotEmpty() && (value[0].toInt() and 1) == 1
                synchronized(subscribers) { if (on) subscribers.add(device) else subscribers.remove(device) }
            }
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
        }
    }

    companion object {
        private const val TAG = "PulseFtms"
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        fun uuid(short: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(short))
    }
}
