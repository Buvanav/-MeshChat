package com.meshchat.bluetooth

import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.os.ParcelUuid
import android.util.Log

/**
 * BleAdvertiser
 *
 * Makes this phone visible to nearby MeshChat peers by advertising
 * our custom BLE service UUID. Other phones scanning for SERVICE_UUID
 * will discover us and initiate a connection.
 */
class BleAdvertiser(private val context: Context) {

    private val tag = "BleAdvertiser"

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager

    private val advertiser: BluetoothLeAdvertiser?
        get() = bluetoothManager.adapter?.bluetoothLeAdvertiser

    private var isAdvertising = false

    // ── Public API ────────────────────────────────────────────────────────────

    fun startAdvertising(deviceName: String) {
        if (isAdvertising) return

        val adapter = bluetoothManager.adapter ?: run {
            Log.e(tag, "Bluetooth not available")
            return
        }

        // Set the device name so scanners can identify us as MeshChat
        adapter.name = BleConstants.DEVICE_NAME_PREFIX + deviceName.take(8)

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .build()

        // Include our service UUID so scanners can filter for us
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .addServiceUuid(ParcelUuid(BleConstants.SERVICE_UUID))
            .build()

        advertiser?.startAdvertising(settings, data, advertiseCallback) ?: run {
            Log.e(tag, "BLE advertising not supported on this device")
        }
    }

    fun stopAdvertising() {
        if (!isAdvertising) return
        advertiser?.stopAdvertising(advertiseCallback)
        isAdvertising = false
        Log.d(tag, "Advertising stopped")
    }

    // ── Callbacks ─────────────────────────────────────────────────────────────

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            isAdvertising = true
            Log.d(tag, "Advertising started — device visible to peers")
        }

        override fun onStartFailure(errorCode: Int) {
            isAdvertising = false
            val reason = when (errorCode) {
                ADVERTISE_FAILED_ALREADY_STARTED     -> "already started"
                ADVERTISE_FAILED_DATA_TOO_LARGE      -> "data too large"
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "BLE advertising not supported"
                ADVERTISE_FAILED_INTERNAL_ERROR      -> "internal error"
                ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "too many advertisers"
                else -> "unknown error $errorCode"
            }
            Log.e(tag, "Advertising failed: $reason")
        }
    }
}
