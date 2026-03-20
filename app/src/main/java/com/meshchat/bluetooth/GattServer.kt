package com.meshchat.bluetooth

import android.bluetooth.*
import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.meshchat.model.MeshMessage

/**
 * GattServer
 *
 * This phone acts as a BLE GATT server — it listens for incoming
 * connections from other MeshChat phones (who act as GATT clients).
 *
 * When a client writes to MESSAGE_CHAR_UUID, we deserialize the JSON
 * and pass it to [onMessageReceived] for the mesh relay engine to handle.
 */
class GattServer(
    private val context: Context,
    private val onMessageReceived: (MeshMessage, String) -> Unit,   // (message, senderAddress)
    private val onClientConnected: (String) -> Unit,
    private val onClientDisconnected: (String) -> Unit
) {

    private val tag = "GattServer"
    private val gson = Gson()

    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager

    private var gattServer: BluetoothGattServer? = null

    // Track all connected clients
    private val connectedClients = mutableMapOf<String, BluetoothDevice>()

    // ── Public API ────────────────────────────────────────────────────────────

    fun start() {
        gattServer = bluetoothManager.openGattServer(context, gattServerCallback)
        gattServer?.addService(buildService()) ?: Log.e(tag, "Failed to open GATT server")
        Log.d(tag, "GATT server started")
    }

    fun stop() {
        gattServer?.close()
        gattServer = null
        connectedClients.clear()
        Log.d(tag, "GATT server stopped")
    }

    /**
     * Send a message to all connected clients (notify them via characteristic change).
     */
    fun notifyClients(message: MeshMessage) {
        val characteristic = gattServer
            ?.getService(BleConstants.SERVICE_UUID)
            ?.getCharacteristic(BleConstants.MESSAGE_CHAR_UUID) ?: return

        val bytes = gson.toJson(message).toByteArray()
        if (bytes.size > BleConstants.MAX_PAYLOAD_BYTES) {
            Log.w(tag, "Message too large to send (${bytes.size} bytes)")
            return
        }

        characteristic.value = bytes
        connectedClients.values.forEach { device ->
            gattServer?.notifyCharacteristicChanged(device, characteristic, false)
        }
    }

    // ── Service definition ────────────────────────────────────────────────────

    private fun buildService(): BluetoothGattService {
        val service = BluetoothGattService(
            BleConstants.SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )

        // Message characteristic: write + notify
        val messageChar = BluetoothGattCharacteristic(
            BleConstants.MESSAGE_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE or
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )

        // CCCD descriptor — lets clients subscribe to notifications
        val cccd = BluetoothGattDescriptor(
            BleConstants.CCCD_UUID,
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
        )
        messageChar.addDescriptor(cccd)
        service.addCharacteristic(messageChar)

        return service
    }

    // ── GATT server callbacks ─────────────────────────────────────────────────

    private val gattServerCallback = object : BluetoothGattServerCallback() {

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedClients[device.address] = device
                    Log.d(tag, "Client connected: ${device.address}")
                    onClientConnected(device.address)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    connectedClients.remove(device.address)
                    Log.d(tag, "Client disconnected: ${device.address}")
                    onClientDisconnected(device.address)
                }
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            if (characteristic.uuid != BleConstants.MESSAGE_CHAR_UUID) return

            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)

            try {
                val json = String(value)
                val message = gson.fromJson(json, MeshMessage::class.java)
                Log.d(tag, "Received message from ${device.address}: ${message.body.take(40)}")
                onMessageReceived(message, device.address)
            } catch (e: Exception) {
                Log.e(tag, "Failed to parse incoming message: ${e.message}")
            }
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            // Client subscribing to notifications — just acknowledge
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }
    }
}
