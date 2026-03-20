package com.meshchat.mesh

import android.util.Log
import com.meshchat.bluetooth.GattClientManager
import com.meshchat.bluetooth.GattServer
import com.meshchat.model.ChatMessage
import com.meshchat.model.MeshMessage
import com.meshchat.model.MessageType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.LinkedList

/**
 * RelayEngine
 *
 * The core mesh logic. Every incoming message passes through here.
 *
 * Algorithm:
 *   1. Check seenIds — if already processed, DROP (prevents relay loops)
 *   2. If message is FOR ME → display in chat UI
 *   3. If message is a BROADCAST ("*") → display AND forward
 *   4. If message is for someone ELSE and TTL > 0 → forward (relay)
 *   5. Decrement TTL before forwarding (drops at 0 → prevents infinite loops)
 *
 * The "seen IDs cache" is the critical loop-prevention mechanism.
 * Without it, Phone A → B → C → B → C → ... would loop forever.
 */
class RelayEngine(
    val myDeviceId: String,
    val myDeviceName: String,
    private val gattServer: GattServer,
    private val gattClient: GattClientManager
) {

    private val tag = "RelayEngine"

    // ── Seen message cache ────────────────────────────────────────────────────
    // Stores the IDs of recently processed messages.
    // Using a LinkedList as a bounded queue: when full, drop the oldest entry.
    private val seenIds = LinkedList<String>()

    // ── Routing table ─────────────────────────────────────────────────────────
    // Maps a destination deviceId → the peer address (next hop) that best
    // reaches it. Updated as we receive messages from various sources.
    // Simple flooding (broadcast to all) is used when we don't know the route.
    private val routingTable = mutableMapOf<String, String>()

    // ── Exposed state for UI ──────────────────────────────────────────────────
    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages

    private val _connectedPeers = MutableStateFlow<Set<String>>(emptySet())
    val connectedPeers: StateFlow<Set<String>> = _connectedPeers

    // ── Main entry point ──────────────────────────────────────────────────────

    /**
     * Handle any incoming mesh message (from server write or client notification).
     * [senderAddress] is the BLE MAC of the immediate sender (not the originator).
     */
    fun onIncoming(message: MeshMessage, senderAddress: String) {

        // ── Step 1: Duplicate check ───────────────────────────────────────────
        if (message.id in seenIds) {
            Log.d(tag, "DUPLICATE — dropping ${message.id.take(8)}")
            return
        }
        markSeen(message.id)

        // Update routing table: we now know senderAddress can reach message.from
        routingTable[message.from] = senderAddress
        Log.d(tag, "Routing: ${message.from.take(8)} reachable via $senderAddress")

        when (message.type) {

            MessageType.MESSAGE -> handleChatMessage(message, senderAddress)

            MessageType.ACK -> handleAck(message)

            MessageType.DISCOVER -> {
                // Peer announcing itself — nothing to display, just record the route
                Log.d(tag, "DISCOVER from ${message.from} via $senderAddress")
            }
        }
    }

    // ── Chat message handling ─────────────────────────────────────────────────

    private fun handleChatMessage(message: MeshMessage, senderAddress: String) {
        val forMe = message.to == myDeviceId || message.to == "*"

        // ── Step 2/3: Display if addressed to me (or broadcast) ───────────────
        if (forMe) {
            Log.d(tag, "Message FOR ME from ${message.from}: ${message.body.take(40)}")
            val hops = BleConstants_MAX_TTL - message.ttl   // calculate hop count
            appendToChat(
                ChatMessage(
                    id        = message.id,
                    fromId    = message.from,
                    fromName  = message.from.take(8),     // use full name from DISCOVER in real app
                    body      = message.body,
                    timestamp = message.timestamp,
                    isMine    = false,
                    hops      = maxOf(0, hops)
                )
            )
            // Send ACK back to originator
            sendAck(message)
        }

        // ── Step 4/5: Forward if TTL allows ───────────────────────────────────
        val shouldForward = message.ttl > 0 && (message.to != myDeviceId)
        if (shouldForward) {
            val forwarded = message.copy(ttl = message.ttl - 1)
            Log.d(tag, "RELAYING ${forwarded.id.take(8)} TTL=${forwarded.ttl} to=${forwarded.to}")
            forwardMessage(forwarded, excludeAddress = senderAddress)
        }
    }

    private fun handleAck(message: MeshMessage) {
        if (message.to == myDeviceId) {
            Log.d(tag, "ACK received for message from ${message.from}")
            // Mark the matching sent message as delivered
            _chatMessages.value = _chatMessages.value.map { chat ->
                if (chat.id == message.body) chat.copy(delivered = true) else chat
            }
        } else if (message.ttl > 0) {
            // Forward the ACK toward the original sender
            val forwarded = message.copy(ttl = message.ttl - 1)
            forwardMessage(forwarded, excludeAddress = message.from)
        }
    }

    // ── Sending ───────────────────────────────────────────────────────────────

    /**
     * Send a new message from this device into the mesh.
     */
    fun sendMessage(body: String, toDeviceId: String = "*") {
        val message = MeshMessage(
            from = myDeviceId,
            to   = toDeviceId,
            body = body,
            ttl  = BleConstants_MAX_TTL
        )

        // Add to our own chat immediately (optimistic UI)
        appendToChat(
            ChatMessage(
                id       = message.id,
                fromId   = myDeviceId,
                fromName = myDeviceName,
                body     = body,
                isMine   = true,
                hops     = 0
            )
        )

        // Mark as seen so we don't relay our own message back to ourselves
        markSeen(message.id)

        // Flood to all connected peers
        gattClient.broadcastToAll(message)
        gattServer.notifyClients(message)

        Log.d(tag, "Sent message: ${body.take(40)}")
    }

    private fun sendAck(originalMessage: MeshMessage) {
        val ack = MeshMessage(
            from = myDeviceId,
            to   = originalMessage.from,
            body = originalMessage.id,   // reference the original message ID
            ttl  = BleConstants_MAX_TTL,
            type = com.meshchat.model.MessageType.ACK
        )
        markSeen(ack.id)
        gattClient.broadcastToAll(ack)
        gattServer.notifyClients(ack)
    }

    /**
     * Forward a message to all peers EXCEPT the one who sent it to us.
     * This prevents sending a message straight back where it came from.
     */
    private fun forwardMessage(message: MeshMessage, excludeAddress: String) {
        // Try direct route first
        val directRoute = routingTable[message.to]
        if (directRoute != null && directRoute != excludeAddress) {
            gattClient.sendToPeer(directRoute, message)
        } else {
            // No known route → flood to everyone except sender
            gattClient.connectedAddresses()
                .filter { it != excludeAddress }
                .forEach { address -> gattClient.sendToPeer(address, message) }

            // Also notify server-connected clients (phones connected TO us)
            gattServer.notifyClients(message)
        }
    }

    // ── Peer tracking ─────────────────────────────────────────────────────────

    fun onPeerConnected(address: String) {
        _connectedPeers.value = _connectedPeers.value + address
        Log.d(tag, "Peer connected: $address — total peers: ${_connectedPeers.value.size}")
    }

    fun onPeerDisconnected(address: String) {
        _connectedPeers.value = _connectedPeers.value - address
        routingTable.values.removeAll { it == address }
        Log.d(tag, "Peer disconnected: $address")
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun markSeen(id: String) {
        seenIds.add(id)
        if (seenIds.size > SEEN_CACHE_SIZE) {
            seenIds.poll()  // drop oldest
        }
    }

    private fun appendToChat(message: ChatMessage) {
        _chatMessages.value = (_chatMessages.value + message)
            .sortedBy { it.timestamp }
            .takeLast(200)   // keep at most 200 messages in memory
    }

    companion object {
        private const val SEEN_CACHE_SIZE = 500
        private const val BleConstants_MAX_TTL = 7
    }
}