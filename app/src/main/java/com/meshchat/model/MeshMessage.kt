package com.meshchat.model

import java.util.UUID

/**
 * A single mesh network message packet.
 *
 * @param id        Unique message ID — used to detect duplicates and prevent relay loops
 * @param from      Sender's device ID
 * @param to        Destination device ID, or "*" for broadcast to all
 * @param body      The actual text content
 * @param ttl       Time-To-Live: decremented at each hop; dropped when it reaches 0
 * @param timestamp Unix millis when the message was created
 * @param type      MESSAGE (chat) or ACK (delivery confirmation)
 */
data class MeshMessage(
    val id: String = UUID.randomUUID().toString(),
    val from: String,
    val to: String = "*",
    val body: String,
    val ttl: Int = 7,
    val timestamp: Long = System.currentTimeMillis(),
    val type: MessageType = MessageType.MESSAGE
)

enum class MessageType {
    MESSAGE,
    ACK,
    DISCOVER   // peer announces themselves on the network
}

/**
 * Represents a connected peer device in our mesh.
 */
data class MeshPeer(
    val deviceId: String,
    val deviceName: String,
    val rssi: Int = 0,          // signal strength (dBm) — used for routing
    val isConnected: Boolean = false,
    val lastSeen: Long = System.currentTimeMillis()
)

/**
 * A chat message as displayed in the UI.
 */
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val fromId: String,
    val fromName: String,
    val body: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isMine: Boolean = false,
    val delivered: Boolean = false,
    val hops: Int = 0           // how many relays it passed through
)
