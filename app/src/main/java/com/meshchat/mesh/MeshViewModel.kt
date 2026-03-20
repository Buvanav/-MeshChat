package com.meshchat.mesh

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meshchat.bluetooth.BleAdvertiser
import com.meshchat.bluetooth.BleScanner
import com.meshchat.bluetooth.GattClientManager
import com.meshchat.bluetooth.GattServer
import com.meshchat.model.ChatMessage
import com.meshchat.model.MeshMessage
import com.meshchat.model.MeshPeer
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

class MeshViewModel(application: Application) : AndroidViewModel(application) {

    private val tag = "MeshViewModel"
    private val context: Context = application

    private val prefs = context.getSharedPreferences("meshchat", Context.MODE_PRIVATE)

    val myDeviceId: String = prefs.getString("device_id", null) ?: run {
        val newId = UUID.randomUUID().toString().take(12)
        prefs.edit().putString("device_id", newId).apply()
        newId
    }

    val myDeviceName: String = prefs.getString("device_name", null) ?: run {
        val adjectives = listOf("Swift", "Brave", "Quiet", "Bold", "Calm", "Sharp", "Bright", "Agile")
        val nouns      = listOf("Wolf", "Hawk", "Bear", "Fox", "Lynx", "Puma", "Raven", "Ibis")
        val name = "${adjectives.random()}${nouns.random()}"
        prefs.edit().putString("device_name", name).apply()
        name
    }

    // ── Fix: use lateinit + lambdas to break the circular dependency ──────────

    private lateinit var relayEngine: RelayEngine

    private val gattServer: GattServer = GattServer(
        context              = context,
        onMessageReceived    = { msg: MeshMessage, addr: String -> if (::relayEngine.isInitialized) relayEngine.onIncoming(msg, addr) },
        onClientConnected    = { addr: String -> if (::relayEngine.isInitialized) relayEngine.onPeerConnected(addr) },
        onClientDisconnected = { addr: String -> if (::relayEngine.isInitialized) relayEngine.onPeerDisconnected(addr) }
    )

    private val gattClient: GattClientManager = GattClientManager(
        context            = context,
        onMessageReceived  = { msg: MeshMessage, addr: String -> if (::relayEngine.isInitialized) relayEngine.onIncoming(msg, addr) },
        onPeerConnected    = { addr: String -> if (::relayEngine.isInitialized) relayEngine.onPeerConnected(addr) },
        onPeerDisconnected = { addr: String -> if (::relayEngine.isInitialized) relayEngine.onPeerDisconnected(addr) }
    )

    private val advertiser = BleAdvertiser(context)

    private val _discoveredPeers = MutableStateFlow<List<MeshPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<MeshPeer>> = _discoveredPeers

    private val _isBluetoothReady = MutableStateFlow(false)
    val isBluetoothReady: StateFlow<Boolean> = _isBluetoothReady

    private val _statusMessage = MutableStateFlow("Starting mesh...")
    val statusMessage: StateFlow<String> = _statusMessage

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages

    private val _connectedPeers = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeers: StateFlow<Set<String>> = _connectedPeers

    private val scanner = BleScanner(context) { peer ->
        val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val device: BluetoothDevice? = runCatching {
            bluetoothManager.adapter.getRemoteDevice(peer.deviceId)
        }.getOrNull()
        device?.let { gattClient.connectToPeer(it) }

        _discoveredPeers.value = (_discoveredPeers.value + peer)
            .distinctBy { it.deviceId }
            .sortedByDescending { it.rssi }
    }

    init {
        // Initialize relayEngine after gattServer and gattClient are ready
        relayEngine = RelayEngine(
            myDeviceId   = myDeviceId,
            myDeviceName = myDeviceName,
            gattServer   = gattServer,
            gattClient   = gattClient
        )

        // Mirror relayEngine state into our own StateFlows
        viewModelScope.launch {
            relayEngine.chatMessages.collect { _chatMessages.value = it }
        }
        viewModelScope.launch {
            relayEngine.connectedPeers.collect { peers ->
                _connectedPeers.value = peers
                _statusMessage.value = when {
                    peers.isEmpty() -> "No peers — searching..."
                    peers.size == 1 -> "1 peer connected"
                    else            -> "${peers.size} peers connected"
                }
            }
        }
    }

    fun startMesh() {
        viewModelScope.launch {
            try {
                gattServer.start()
                advertiser.startAdvertising(myDeviceName)
                scanner.startScanning()
                _isBluetoothReady.value = true
                _statusMessage.value = "Mesh active — scanning for peers"
                Log.d(tag, "Mesh started as $myDeviceName ($myDeviceId)")
            } catch (e: SecurityException) {
                _statusMessage.value = "Bluetooth permission denied"
                Log.e(tag, "Permission denied: ${e.message}")
            }
        }
    }

    fun sendMessage(text: String) {
        if (text.isBlank()) return
        relayEngine.sendMessage(text)
    }

    override fun onCleared() {
        super.onCleared()
        advertiser.stopAdvertising()
        scanner.stopScanning()
        gattServer.stop()
        gattClient.disconnectAll()
        Log.d(tag, "Mesh stopped")
    }
}