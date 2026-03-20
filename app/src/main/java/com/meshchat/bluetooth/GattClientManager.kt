package com.meshchat.bluetooth

import android.bluetooth.*
import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.meshchat.model.MeshMessage
import kotlinx.coroutines.*

/**
 * GattClientManager
 *
 * Manages outgoing BLE connections to discovered peers (GATT clients).
 * For each peer we discover via BleScanner, we open a GATT connection,
 * request MTU expansion, and subscribe to their notifications so we
 * receive messages they send.
 *
 * To SEND a message, we write to the peer's MESSAGE_CHAR_UUID.
 */
class GattClientManager(
    private val context: Context,
    private val onMessageReceived: (MeshMessage, String) -> Unit,
    private val onPeerConnected: (String) -> Unit,
    private val onPeerDisconnected: (String) -> Unit
) {

    private val tag = "GattClient"
    private val gson = Gson()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // deviceAddress → BluetoothGatt connection
    private val connections = mutableMapOf<String, BluetoothGatt>()

    // deviceAddress → writable MESSAGE characteristic
    private val messageChars = mutableMapOf<String, BluetoothGattCharacteristic>()

    // ── Public API ────────────────────────────────────────────────────────────

    fun connectToPeer(device: BluetoothDevice) {
        if (connections.containsKey(device.address)) {
            Log.d(tag, "Already connected to ${device.address}")
            return
        }
        Log.d(tag, "Connecting to ${device.address}")
        device.connectGatt(context, false, buildGattCallback(device.address))
    }

    fun disconnectAll() {
        connections.values.forEach { it.disconnect(); it.close() }
        connections.clear()
        messageChars.clear()
    }

    /**
     * Write a mesh message to a specific connected peer.
     * Returns true if the write was enqueued successfully.
     */
    fun sendToPeer(address: String, message: MeshMessage): Boolean {
        val gatt = connections[address] ?: return false
        val char = messageChars[address] ?: return false

        val bytes = gson.toJson(message).toByteArray()
        if (bytes.size > BleConstants.MAX_PAYLOAD_BYTES) {
            Log.w(tag, "Message too large (${bytes.size} bytes) — skipping")
            return false
        }

        char.value = bytes
        val success = gatt.writeCharacteristic(char)
        if (!success) Log.w(tag, "Write failed to $address")
        return success
    }

    /**
     * Broadcast a message to every connected peer.
     */
    fun broadcastToAll(message: MeshMessage) {
        connections.keys.forEach { address ->
            sendToPeer(address, message)
        }
    }

    fun connectedAddresses(): Set<String> = connections.keys.toSet()

    // ── GATT callback factory ─────────────────────────────────────────────────

    private fun buildGattCallback(address: String) = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.d(tag, "Connected to $address — requesting MTU")
                    connections[address] = gatt
                    // Request larger MTU for bigger message payloads
                    gatt.requestMtu(512)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.d(tag, "Disconnected from $address")
                    connections.remove(address)
                    messageChars.remove(address)
                    gatt.close()
                    onPeerDisconnected(address)
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.d(tag, "MTU changed to $mtu — discovering services")
            gatt.discoverServices()
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.e(tag, "Service discovery failed for $address")
                return
            }

            val service = gatt.getService(BleConstants.SERVICE_UUID)
            if (service == null) {
                Log.e(tag, "MeshChat service not found on $address — not a peer")
                gatt.disconnect()
                return
            }

            val messageChar = service.getCharacteristic(BleConstants.MESSAGE_CHAR_UUID)
            if (messageChar == null) {
                Log.e(tag, "Message characteristic not found on $address")
                return
            }

            messageChars[address] = messageChar

            // Subscribe to notifications so the server can push messages to us
            gatt.setCharacteristicNotification(messageChar, true)
            val cccd = messageChar.getDescriptor(BleConstants.CCCD_UUID)
            cccd?.let {
                it.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(it)
            }

            Log.d(tag, "Peer $address ready — subscribed to notifications")
            onPeerConnected(address)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid != BleConstants.MESSAGE_CHAR_UUID) return
            try {
                val json = String(characteristic.value)
                val message = gson.fromJson(json, MeshMessage::class.java)
                Log.d(tag, "Notification from $address: ${message.body.take(40)}")
                onMessageReceived(message, address)
            } catch (e: Exception) {
                Log.e(tag, "Failed to parse notification: ${e.message}")
            }
        }
    }
}
