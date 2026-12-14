package com.sahil.offlinemessenger.bluetooth

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.util.UUID

/**
 * Custom RFCOMM UUID for Sahil Offline Messenger nearby peer-to-peer chat.
 * Operates strictly over local Bluetooth radio with zero internet or cloud relays.
 */
object SahilBluetoothProtocol {
    const val SERVICE_NAME = "SahilOfflineMessenger"
    val SERVICE_UUID: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    const val PROTOCOL_VERSION = 1
    const val CONNECT_TIMEOUT_MS = 10_000L
    const val HEARTBEAT_INTERVAL_MS = 15_000L
    const val MAX_AUTO_RECONNECT_ATTEMPTS = 4
}

sealed interface BluetoothConnectionState {
    /** No active peer connection; device is strictly offline. */
    data object Offline : BluetoothConnectionState

    /** Device has no Bluetooth hardware or Bluetooth radio is turned off. */
    data object AdapterUnavailableOrDisabled : BluetoothConnectionState

    /** Android 12+ BLUETOOTH_SCAN / BLUETOOTH_CONNECT runtime permission not yet granted. */
    data object PermissionRequired : BluetoothConnectionState

    /** Server RFCOMM socket listening for nearby paired family devices. */
    data object ListeningForFamilyPeers : BluetoothConnectionState

    /** Actively dialing a paired family device over RFCOMM. */
    data class Connecting(val peerName: String, val address: String) : BluetoothConnectionState

    /** Socket dropped or timed out; retrying connection with backoff while keeping listener ready. */
    data class Reconnecting(
        val peerName: String,
        val address: String,
        val attempt: Int,
        val maxAttempts: Int,
        val reason: String
    ) : BluetoothConnectionState

    /** Real RFCOMM socket open and verified with a nearby peer. */
    data class Connected(val peerName: String, val address: String) : BluetoothConnectionState

    /** Hardware or socket failure; no connection exists. */
    data class Error(val message: String) : BluetoothConnectionState
}

sealed interface BluetoothFrame {
    data class Hello(val senderName: String) : BluetoothFrame
    data class Text(
        val packetId: String,
        val body: String,
        val timestampMillis: Long,
        val senderName: String? = null
    ) : BluetoothFrame

    data class Ack(val packetId: String) : BluetoothFrame
    data object Ping : BluetoothFrame
    data object Pong : BluetoothFrame
}

/**
 * Pure frame serializer/parser for newline-delimited RFCOMM JSON messaging.
 * Multi-line message bodies remain safe because JSONObject escapes newlines.
 */
object SahilBluetoothCodec {
    fun encodeHello(senderName: String): String = JSONObject().apply {
        put("v", SahilBluetoothProtocol.PROTOCOL_VERSION)
        put("type", "HELLO")
        put("senderName", senderName)
    }.toString()

    fun encodeText(
        packetId: String,
        body: String,
        timestampMillis: Long,
        senderName: String? = null
    ): String = JSONObject().apply {
        put("v", SahilBluetoothProtocol.PROTOCOL_VERSION)
        put("type", "TEXT")
        put("packetId", packetId)
        put("body", body)
        put("timestampMillis", timestampMillis)
        if (!senderName.isNullOrBlank()) {
            put("senderName", senderName)
        }
    }.toString()

    fun encodeAck(packetId: String): String = JSONObject().apply {
        put("v", SahilBluetoothProtocol.PROTOCOL_VERSION)
        put("type", "ACK")
        put("packetId", packetId)
    }.toString()

    fun encodePing(): String = JSONObject().apply {
        put("v", SahilBluetoothProtocol.PROTOCOL_VERSION)
        put("type", "PING")
    }.toString()

    fun encodePong(): String = JSONObject().apply {
        put("v", SahilBluetoothProtocol.PROTOCOL_VERSION)
        put("type", "PONG")
    }.toString()

    fun decode(rawJson: String, fallbackTimestampMillis: Long = System.currentTimeMillis()): BluetoothFrame? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        return when (obj.optString("type")) {
            "HELLO" -> {
                val senderName = obj.optString("senderName").trim()
                if (senderName.isNotEmpty()) BluetoothFrame.Hello(senderName) else null
            }
            "TEXT" -> {
                val packetId = obj.optString("packetId").trim()
                val body = obj.optString("body")
                val timestamp = obj.optLong("timestampMillis", fallbackTimestampMillis)
                val senderName = obj.optString("senderName").trim().ifEmpty { null }
                if (packetId.isNotEmpty() && body.isNotBlank()) {
                    BluetoothFrame.Text(
                        packetId = packetId,
                        body = body,
                        timestampMillis = timestamp,
                        senderName = senderName
                    )
                } else {
                    null
                }
            }
            "ACK" -> {
                val packetId = obj.optString("packetId").trim()
                if (packetId.isNotEmpty()) BluetoothFrame.Ack(packetId) else null
            }
            "PING" -> BluetoothFrame.Ping
            "PONG" -> BluetoothFrame.Pong
            else -> null
        }
    }
}

object ReconnectBackoffPolicy {
    fun delayMillisForAttempt(attempt: Int): Long {
        if (attempt <= 1) return 2_500L
        return when (attempt) {
            2 -> 5_000L
            3 -> 9_000L
            else -> 12_000L
        }
    }

    fun isMessagingConnectionActive(state: BluetoothConnectionState): Boolean =
        state is BluetoothConnectionState.Connected

    fun describeSocketFailure(rawMessage: String?): String {
        val lower = rawMessage.orEmpty().lowercase()
        return when {
            lower.contains("read ret: -1") || lower.contains("socket might closed") || lower.contains("timeout") ->
                "Peer RFCOMM socket closed or timed out (read ret: -1). Open Sahil Offline Messenger on both paired phones."
            lower.contains("permission") ->
                "Bluetooth permission missing. Grant Nearby Devices permission."
            else ->
                rawMessage?.takeIf { it.isNotBlank() } ?: "Bluetooth RFCOMM link interrupted."
        }
    }
}

data class DiscoveredBluetoothPeer(
    val name: String,
    val address: String,
    val isPaired: Boolean
)

data class IncomingBluetoothPacket(
    val packetId: String,
    val senderAddress: String,
    val senderName: String,
    val body: String,
    val timestampMillis: Long
)

data class OutgoingAckEvent(
    val packetId: String,
    val peerAddress: String
)

/**
 * Abstraction for nearby offline Bluetooth messaging transport.
 * Guarantees honesty: sendPacket() returns false unless an active socket session exists.
 */
interface BluetoothTransport {
    val connectionState: StateFlow<BluetoothConnectionState>
    val pairedFamilyPeers: StateFlow<List<DiscoveredBluetoothPeer>>
    val incomingPackets: Flow<IncomingBluetoothPacket>
    val deliveryAcks: Flow<OutgoingAckEvent>

    fun refreshRadioAndPermissions()
    fun startListeningServer()
    fun stopTransport()
    fun connectToPeer(address: String)
    fun disconnectActivePeer()

    /**
     * Attempts to transmit a packet over an active BluetoothSocket.
     * Returns true ONLY if bytes were flushed to a live peer socket; returns false when offline.
     */
    suspend fun sendPacket(
        packetId: String,
        targetAddress: String?,
        body: String,
        timestampMillis: Long
    ): Boolean
}
