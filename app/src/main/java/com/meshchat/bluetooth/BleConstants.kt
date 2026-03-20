package com.meshchat.bluetooth

import java.util.UUID

object BleConstants {

    // ── Service & Characteristic UUIDs ──────────────────────────────────────
    // Every phone uses these same UUIDs so they can discover each other

    /** Main MeshChat BLE service */
    val SERVICE_UUID: UUID = UUID.fromString("0000ABCD-0000-1000-8000-00805F9B34FB")

    /** Characteristic for sending/receiving mesh messages */
    val MESSAGE_CHAR_UUID: UUID = UUID.fromString("0000ABCE-0000-1000-8000-00805F9B34FB")

    /** Characteristic for peer discovery handshake */
    val DISCOVER_CHAR_UUID: UUID = UUID.fromString("0000ABCF-0000-1000-8000-00805F9B34FB")

    /** Client Characteristic Configuration Descriptor — needed for notifications */
    val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")

    // ── Mesh Routing ─────────────────────────────────────────────────────────

    /** Maximum hops a message can travel before being dropped */
    const val MAX_TTL = 7

    /** How many recent message IDs to keep to detect duplicates */
    const val SEEN_CACHE_SIZE = 500

    /** Maximum BLE payload in bytes (ATT MTU minus 3 bytes overhead) */
    const val MAX_PAYLOAD_BYTES = 509

    // ── Scanning / Advertising ───────────────────────────────────────────────

    /** How long to scan for peers before pausing (ms) */
    const val SCAN_PERIOD_MS = 10_000L

    /** Pause between scan cycles (ms) */
    const val SCAN_PAUSE_MS = 5_000L

    /** App-specific name prefix so we only connect to MeshChat phones */
    const val DEVICE_NAME_PREFIX = "MCH_"
}
