package com.meshchat.bluetooth

import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import com.meshchat.model.MeshPeer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * BleScanner
 *
 * Continuously scans for nearby phones advertising our SERVICE_UUID.
 * Emits discovered peers via [discoveredPeers] StateFlow.
 *
 * Scanning runs in cycles (SCAN_PERIOD_MS on → SCAN_PAUSE_MS off) to
 * save battery while still detecting new peers quickly.
 */
class BleScanner(
    private val context: Context,
    private val onPeerFound: (MeshPeer) -> Unit
) {

    private val tag = "BleScanner"

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager

    private val scanner: BluetoothLeScanner?
        get() = bluetoothManager.adapter?.bluetoothLeScanner

    private val handler = Handler(Looper.getMainLooper())
    private var isScanning = false

    private val _discoveredPeers = MutableStateFlow<List<MeshPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<MeshPeer>> = _discoveredPeers

    // Track seen devices to avoid duplicate callbacks
    private val seenDevices = mutableMapOf<String, MeshPeer>()

    // ── Scan filter — only find other MeshChat phones ─────────────────────────

    private val scanFilters = listOf(
        ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(BleConstants.SERVICE_UUID))
            .build()
    )

    private val scanSettings = ScanSettings.Builder()
        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
        .build()

    // ── Public API ────────────────────────────────────────────────────────────

    fun startScanning() {
        if (isScanning) return
        scanCycle()
    }

    fun stopScanning() {
        isScanning = false
        handler.removeCallbacksAndMessages(null)
        scanner?.stopScan(scanCallback)
        Log.d(tag, "Scanning stopped")
    }

    // ── Scan cycle logic ──────────────────────────────────────────────────────

    private fun scanCycle() {
        Log.d(tag, "Starting scan cycle")
        isScanning = true
        scanner?.startScan(scanFilters, scanSettings, scanCallback) ?: run {
            Log.e(tag, "BLE scanner not available")
            return
        }

        // Stop after SCAN_PERIOD_MS, then pause, then repeat
        handler.postDelayed({
            scanner?.stopScan(scanCallback)
            Log.d(tag, "Scan paused — resuming in ${BleConstants.SCAN_PAUSE_MS}ms")

            if (isScanning) {
                handler.postDelayed({ scanCycle() }, BleConstants.SCAN_PAUSE_MS)
            }
        }, BleConstants.SCAN_PERIOD_MS)
    }

    // ── Callbacks ─────────────────────────────────────────────────────────────

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            val name   = device.name ?: return  // ignore unnamed devices

            // Only process MeshChat phones (name starts with our prefix)
            if (!name.startsWith(BleConstants.DEVICE_NAME_PREFIX)) return

            val peer = MeshPeer(
                deviceId   = device.address,
                deviceName = name.removePrefix(BleConstants.DEVICE_NAME_PREFIX),
                rssi       = result.rssi,
                isConnected = false
            )

            // Only notify if this is a new or updated peer
            if (seenDevices[peer.deviceId]?.rssi != peer.rssi) {
                seenDevices[peer.deviceId] = peer
                _discoveredPeers.value = seenDevices.values.toList()
                onPeerFound(peer)
                Log.d(tag, "Peer found: ${peer.deviceName} (${peer.deviceId}) RSSI=${peer.rssi}")
            }
        }

        override fun onScanFailed(errorCode: Int) {
            val reason = when (errorCode) {
                SCAN_FAILED_ALREADY_STARTED              -> "already started"
                SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "registration failed"
                SCAN_FAILED_FEATURE_UNSUPPORTED          -> "BLE not supported"
                SCAN_FAILED_INTERNAL_ERROR               -> "internal error"
                else                                     -> "error $errorCode"
            }
            Log.e(tag, "Scan failed: $reason")
        }
    }
}
