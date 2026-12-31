package com.jimyvon.rowdeck.ble

import android.Manifest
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
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import androidx.core.content.ContextCompat
import com.jimyvon.rowdeck.model.HeartRateState
import com.jimyvon.rowdeck.telemetry.LiveTelemetryBus
import java.util.UUID

/**
 * Standard Bluetooth LE Heart Rate Monitor (0x180D / 0x2A37) client for RowDeck.
 *
 * Works with:
 *   - Apple Watch via free BLE bridge apps (HeartCast, Echo)
 *   - Standard BLE chest straps & armbands (Polar H10, Wahoo TICKR, Coospo, Garmin Broadcast)
 */
class BleHeartRateClient(private val context: Context) {

    data class ScannedHrDevice(
        val address: String,
        val name: String,
        val rssi: Int,
        val hasHrServiceUuid: Boolean
    )

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter?
        get() = btManager?.adapter

    private val mainHandler = Handler(Looper.getMainLooper())
    private var gatt: BluetoothGatt? = null
    private var activeAddress: String? = null
    private var activeName: String? = null
    private var isScanning = false
    private var scanListener: ((List<ScannedHrDevice>) -> Unit)? = null
    private val discovered = LinkedHashMap<String, ScannedHrDevice>()

    private val scanStopRunnable = Runnable { stopScan() }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val addr = device.address ?: return
            val record = result.scanRecord
            val uuids = record?.serviceUuids.orEmpty()
            val hasHrUuid = uuids.any { it.uuid == HR_SERVICE_UUID }
            val rawName = record?.deviceName ?: safeDeviceName(device) ?: ""
            val nameLooksLikeHr = HR_NAME_KEYWORDS.any { rawName.contains(it, ignoreCase = true) }

            if (!hasHrUuid && !nameLooksLikeHr) return

            val displayName = rawName.ifBlank { "HR Monitor (${addr.takeLast(5)})" }
            val entry = ScannedHrDevice(
                address = addr,
                name = displayName,
                rssi = result.rssi,
                hasHrServiceUuid = hasHrUuid
            )
            val prev = discovered[addr]
            if (prev == null || prev.name != entry.name || kotlin.math.abs(prev.rssi - entry.rssi) >= 5) {
                discovered[addr] = entry
                val sorted = discovered.values.sortedWith(
                    compareByDescending<ScannedHrDevice> { it.hasHrServiceUuid }
                        .thenByDescending { it.rssi }
                )
                mainHandler.post { scanListener?.invoke(sorted) }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.w(TAG, "BLE scan failed: errorCode=$errorCode")
            isScanning = false
            publishState(connected = false, bpm = 0, status = "Scan error ($errorCode)")
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val name = activeName ?: safeDeviceName(gatt.device) ?: "HR Monitor"
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                Log.i(TAG, "Connected to HR GATT: $name (${gatt.device.address})")
                publishState(connected = true, bpm = LiveTelemetryBus.heartRate.value.bpm, deviceName = name, status = "Reading HR...")
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                Log.i(TAG, "Disconnected from HR GATT: $name (status=$status)")
                if (this@BleHeartRateClient.gatt === gatt) {
                    val savedAddr = getSavedDeviceAddress()
                    val keepAuto = savedAddr != null && savedAddr == gatt.device.address
                    publishState(
                        connected = false,
                        bpm = 0,
                        deviceName = if (keepAuto) (getSavedDeviceName() ?: name) else "",
                        status = if (keepAuto) "Waiting for ${getSavedDeviceName() ?: "HR"}..." else "Not connected"
                    )
                    if (!keepAuto) {
                        closeGattInternal()
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "Service discovery failed: $status")
                return
            }
            val hrService = gatt.getService(HR_SERVICE_UUID)
            val hrChar = hrService?.getCharacteristic(HR_MEASUREMENT_UUID)
            if (hrChar == null) {
                Log.w(TAG, "Device does not expose 0x180D / 0x2A37")
                publishState(connected = false, bpm = 0, status = "No HR service on device")
                return
            }
            gatt.setCharacteristicNotification(hrChar, true)
            val cccd = hrChar.getDescriptor(CCCD_UUID)
            if (cccd != null) {
                @Suppress("DEPRECATION")
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }
            publishState(
                connected = true,
                bpm = LiveTelemetryBus.heartRate.value.bpm,
                deviceName = activeName ?: "HR Monitor",
                status = "Connected"
            )
        }

        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid == HR_MEASUREMENT_UUID) {
                parseAndPublish(characteristic.value)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == HR_MEASUREMENT_UUID) {
                parseAndPublish(value)
            }
        }
    }

    fun hasBlePermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun requiredPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun isBluetoothReady(): Boolean = adapter?.isEnabled == true

    fun getSavedDeviceAddress(): String? = prefs.getString(KEY_SAVED_ADDR, null)
    fun getSavedDeviceName(): String? = prefs.getString(KEY_SAVED_NAME, null)

    /**
     * Automatically attaches a passive BLE autoConnect listener for the last paired
     * HR monitor so HeartCast / Echo / chest straps reconnect the instant they start.
     */
    @SuppressLint("MissingPermission")
    fun autoReconnectSavedIfReady() {
        val savedAddr = getSavedDeviceAddress() ?: return
        val savedName = getSavedDeviceName() ?: "HR Monitor"
        if (!hasBlePermissions() || !isBluetoothReady()) return
        if (gatt != null && activeAddress == savedAddr) return
        connectInternal(savedAddr, savedName, autoConnect = true)
    }

    @SuppressLint("MissingPermission")
    fun startScan(timeoutMs: Long = 15_000L, onDevicesUpdated: (List<ScannedHrDevice>) -> Unit): Boolean {
        if (!hasBlePermissions()) return false
        val bt = adapter ?: return false
        if (!bt.isEnabled) return false
        val scanner = bt.bluetoothLeScanner ?: return false

        stopScan()
        discovered.clear()
        scanListener = onDevicesUpdated
        isScanning = true

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        return try {
            scanner.startScan(null, settings, scanCallback)
            mainHandler.postDelayed(scanStopRunnable, timeoutMs)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start BLE scan", t)
            isScanning = false
            false
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        mainHandler.removeCallbacks(scanStopRunnable)
        if (!isScanning) return
        isScanning = false
        try {
            if (hasBlePermissions()) {
                adapter?.bluetoothLeScanner?.stopScan(scanCallback)
            }
        } catch (_: Throwable) {
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String, displayName: String) {
        stopScan()
        prefs.edit()
            .putString(KEY_SAVED_ADDR, address)
            .putString(KEY_SAVED_NAME, displayName)
            .apply()
        connectInternal(address, displayName, autoConnect = false)
    }

    @SuppressLint("MissingPermission")
    private fun connectInternal(address: String, displayName: String, autoConnect: Boolean) {
        if (!hasBlePermissions() || !isBluetoothReady()) return
        closeGattInternal()
        val device = try {
            adapter?.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            null
        } ?: return

        activeAddress = address
        activeName = displayName
        publishState(
            connected = false,
            bpm = 0,
            deviceName = displayName,
            status = if (autoConnect) "Waiting for $displayName..." else "Connecting to $displayName..."
        )
        gatt = try {
            device.connectGatt(context, autoConnect, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (t: Throwable) {
            Log.e(TAG, "connectGatt failed", t)
            publishState(connected = false, bpm = 0, status = "Connect failed")
            null
        }
    }

    fun disconnectAndForget() {
        stopScan()
        prefs.edit().remove(KEY_SAVED_ADDR).remove(KEY_SAVED_NAME).apply()
        closeGattInternal()
        publishState(connected = false, bpm = 0, deviceName = "", status = "Not connected")
    }

    fun shutdown() {
        stopScan()
        closeGattInternal()
    }

    @SuppressLint("MissingPermission")
    private fun closeGattInternal() {
        val current = gatt
        gatt = null
        activeAddress = null
        if (current != null) {
            try {
                current.disconnect()
            } catch (_: Throwable) {
            }
            try {
                current.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun parseAndPublish(bytes: ByteArray?) {
        if (bytes == null || bytes.size < 2) return
        val flags = bytes[0].toInt() and 0xFF
        val isUint16 = (flags and 0x01) != 0
        val hasEnergyExpended = (flags and 0x08) != 0
        val hasRrIntervals = (flags and 0x10) != 0

        var offset = 1
        val bpm = if (isUint16 && bytes.size >= 3) {
            offset += 2
            (bytes[1].toInt() and 0xFF) or ((bytes[2].toInt() and 0xFF) shl 8)
        } else {
            offset += 1
            bytes[1].toInt() and 0xFF
        }
        if (hasEnergyExpended) {
            offset += 2
        }

        val rrList = mutableListOf<Int>()
        if (hasRrIntervals) {
            while (offset + 1 < bytes.size) {
                val rawTicks = (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
                offset += 2
                // Standard BLE 0x2A37 RR-interval units are 1/1024 second
                val rrMs = (rawTicks * 1000.0 / 1024.0).toInt()
                if (rrMs in 250..2200) {
                    rrList.add(rrMs)
                }
            }
        }

        if (bpm in 30..240) {
            publishState(
                connected = true,
                bpm = bpm,
                deviceName = activeName ?: getSavedDeviceName() ?: "HR Monitor",
                status = "Live",
                rrIntervalsMs = rrList
            )
        }
    }

    private fun publishState(
        connected: Boolean,
        bpm: Int,
        deviceName: String = activeName ?: "",
        status: String,
        rrIntervalsMs: List<Int> = emptyList()
    ) {
        LiveTelemetryBus.publishHeartRate(
            HeartRateState(
                bpm = bpm,
                connected = connected,
                deviceName = deviceName,
                status = status,
                updatedAtMs = System.currentTimeMillis(),
                rrIntervalsMs = rrIntervalsMs
            )
        )
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice?): String? {
        return try {
            device?.name
        } catch (_: SecurityException) {
            null
        }
    }

    companion object {
        private const val TAG = "RowDeckBleHR"
        private const val PREFS_NAME = "rowdeck_hr_prefs"
        private const val KEY_SAVED_ADDR = "saved_hr_addr"
        private const val KEY_SAVED_NAME = "saved_hr_name"

        val HR_SERVICE_UUID: UUID = UUID.fromString("0000180d-0000-1000-8000-00805f9b34fb")
        val HR_MEASUREMENT_UUID: UUID = UUID.fromString("00002a37-0000-1000-8000-00805f9b34fb")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val HR_SERVICE_PARCEL_UUID: ParcelUuid = ParcelUuid(HR_SERVICE_UUID)

        private val HR_NAME_KEYWORDS = listOf(
            "HeartCast", "Echo", "BlueHeart", "Polar", "Wahoo", "TICKR",
            "Garmin", "HRM", "Coospo", "Scosche", "Rhythm", "Verity", "Myzone"
        )
    }
}
