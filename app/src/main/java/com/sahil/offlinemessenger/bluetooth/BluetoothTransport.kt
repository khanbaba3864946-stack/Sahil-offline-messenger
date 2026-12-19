package com.sahil.offlinemessenger.bluetooth

import android.Manifest
import android.os.Build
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
    const val INSECURE_SERVICE_NAME = "SahilOfflineMessengerInsecure"
    val SERVICE_UUID: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    const val PROTOCOL_VERSION = 1
    const val DISCOVERY_SETTLE_DELAY_MS = 350L
    const val SDP_FETCH_TIMEOUT_MS = 2_000L
    const val CONNECT_TIMEOUT_MS = 12_000L
    const val HEARTBEAT_INTERVAL_MS = 15_000L
    const val STALE_LINK_TIMEOUT_MS = 45_000L
    const val MAX_AUTO_RECONNECT_ATTEMPTS = 4
    const val DISCOVERABLE_DURATION_SECONDS = 300
}

enum class RfcommDialStep(val usesInsecureSocket: Boolean, val refreshesSdpFirst: Boolean) {
    SECURE(usesInsecureSocket = false, refreshesSdpFirst = false),
    INSECURE(usesInsecureSocket = true, refreshesSdpFirst = false),
    SDP_REFRESH_SECURE(usesInsecureSocket = false, refreshesSdpFirst = true),
    SDP_REFRESH_INSECURE(usesInsecureSocket = true, refreshesSdpFirst = true)
}

/**
 * Chooses RFCOMM socket dial order for maximum reliability across OEM Android phones
 * (including OPPO ColorOS and Infinix XOS).
 * - Bonded phones try encrypted RFCOMM first, then insecure fallback, then SDP refresh.
 * - Unpaired phones try insecure RFCOMM first so ColorOS/XOS pairing dialogs do not abort
 *   the initial socket handshake with "read ret: -1".
 */
object RfcommDialPlan {
    fun stepsForBondState(isBonded: Boolean): List<RfcommDialStep> {
        return if (isBonded) {
            listOf(
                RfcommDialStep.SECURE,
                RfcommDialStep.INSECURE,
                RfcommDialStep.SDP_REFRESH_SECURE,
                RfcommDialStep.SDP_REFRESH_INSECURE
            )
        } else {
            listOf(
                RfcommDialStep.INSECURE,
                RfcommDialStep.SECURE,
                RfcommDialStep.SDP_REFRESH_INSECURE
            )
        }
    }
}

/**
 * Centralizes Android 12+ (API 31+) vs Android 11- (API 30-) Bluetooth permission requirements
 * and honest radio state resolution.
 */
object BluetoothPermissionHelper {
    const val ANDROID_12_API_LEVEL = 31

    fun requiredPermissionsForSdk(sdkInt: Int): List<String> {
        return if (sdkInt >= ANDROID_12_API_LEVEL) {
            listOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE
            )
        } else {
            listOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }

    fun missingPermissionsForSdk(
        sdkInt: Int,
        isGranted: (String) -> Boolean
    ): List<String> {
        return requiredPermissionsForSdk(sdkInt).filterNot(isGranted)
    }

    fun coreMessagingPermissionsGranted(
        sdkInt: Int,
        isGranted: (String) -> Boolean
    ): Boolean {
        return if (sdkInt >= ANDROID_12_API_LEVEL) {
            isGranted(Manifest.permission.BLUETOOTH_CONNECT) &&
                isGranted(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            isGranted(Manifest.permission.BLUETOOTH) &&
                isGranted(Manifest.permission.BLUETOOTH_ADMIN) &&
                (isGranted(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    isGranted(Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    fun resolveBaselineState(
        hasAdapter: Boolean,
        adapterEnabled: Boolean,
        hasCorePermissions: Boolean
    ): BluetoothConnectionState {
        return when {
            !hasAdapter -> BluetoothConnectionState.AdapterUnavailable
            !hasCorePermissions -> BluetoothConnectionState.PermissionRequired
            !adapterEnabled -> BluetoothConnectionState.BluetoothDisabled
            else -> BluetoothConnectionState.Offline
        }
    }

    fun currentRequiredPermissions(): Array<String> =
        requiredPermissionsForSdk(Build.VERSION.SDK_INT).toTypedArray()
}

sealed interface BluetoothConnectionState {
    /** No active peer connection; device is strictly offline. */
    data object Offline : BluetoothConnectionState

    /** Device has no Bluetooth hardware adapter. */
    data object AdapterUnavailable : BluetoothConnectionState

    /** Device has Bluetooth hardware, but the radio is currently turned OFF. */
    data object BluetoothDisabled : BluetoothConnectionState

    /** Android 12+ Nearby Devices (or legacy Bluetooth/Location) permission not yet granted. */
    data object PermissionRequired : BluetoothConnectionState

    /** Server RFCOMM sockets listening for nearby family devices. */
    data object ListeningForFamilyPeers : BluetoothConnectionState

    /** Actively dialing a nearby family device over RFCOMM. */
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

    /** Hardware or socket failure; no active connection exists. */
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

    fun isLinkStale(
        lastActivityMillis: Long,
        nowMillis: Long,
        timeoutMillis: Long = SahilBluetoothProtocol.STALE_LINK_TIMEOUT_MS
    ): Boolean = (nowMillis - lastActivityMillis) > timeoutMillis

    fun describeSocketFailure(rawMessage: String?): String {
        val lower = rawMessage.orEmpty().lowercase()
        return when {
            lower.contains("read ret: -1") || lower.contains("socket might closed") || lower.contains("connection refused") ->
                "Peer RFCOMM socket closed or timed out (read ret: -1). Tap Start Listening on the other phone, keep both apps open, and retry."
            lower.contains("timeout") || lower.contains("timed out") ->
                "Connection timed out waiting for peer RFCOMM listener. Ensure the other phone tapped Start Listening and is in Bluetooth range."
            lower.contains("permission") || lower.contains("securityexception") ->
                "Bluetooth permission missing. Grant Nearby Devices permission and try again."
            lower.contains("disabled") || lower.contains("adapter") ->
                "Bluetooth is turned off. Turn on Bluetooth on both phones."
            else ->
                rawMessage?.takeIf { it.isNotBlank() } ?: "Bluetooth RFCOMM link interrupted."
        }
    }
}

enum class PeerBondStatus {
    NONE,
    BONDING,
    BONDED
}

data class DiscoveredBluetoothPeer(
    val name: String,
    val address: String,
    val isPaired: Boolean,
    val bondStatus: PeerBondStatus = if (isPaired) PeerBondStatus.BONDED else PeerBondStatus.NONE,
    val rssi: Int? = null
)

object BluetoothPeerListReducer {
    /**
     * Merges a newly found Bluetooth Classic device into the existing list,
     * deduplicating by MAC address while preserving non-blank device names and latest RSSI.
     */
    fun mergeDiscoveredPeer(
        existing: List<DiscoveredBluetoothPeer>,
        incoming: DiscoveredBluetoothPeer
    ): List<DiscoveredBluetoothPeer> {
        val normalizedIncomingAddr = incoming.address.trim()
        if (normalizedIncomingAddr.isEmpty()) return existing

        val idx = existing.indexOfFirst { it.address.equals(normalizedIncomingAddr, ignoreCase = true) }
        val updatedList = if (idx == -1) {
            existing + incoming.copy(address = normalizedIncomingAddr)
        } else {
            val current = existing[idx]
            val mergedName = when {
                incoming.name.isNotBlank() && !isPlaceholderName(incoming.name) -> incoming.name
                current.name.isNotBlank() && !isPlaceholderName(current.name) -> current.name
                incoming.name.isNotBlank() -> incoming.name
                else -> current.name
            }
            val merged = current.copy(
                name = mergedName,
                isPaired = current.isPaired || incoming.isPaired,
                bondStatus = incoming.bondStatus,
                rssi = incoming.rssi ?: current.rssi
            )
            existing.toMutableList().apply { set(idx, merged) }
        }

        return updatedList.sortedWith(
            compareByDescending<DiscoveredBluetoothPeer> { it.isPaired }
                .thenByDescending { it.rssi ?: Int.MIN_VALUE }
                .thenBy { it.name.lowercase() }
        )
    }

    private fun isPlaceholderName(name: String): Boolean {
        val lower = name.trim().lowercase()
        return lower == "nearby device" || lower == "paired device" || lower == "unknown device"
    }
}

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

data class PeerConnectedEvent(
    val peerName: String,
    val address: String
)

/**
 * Abstraction for nearby offline Bluetooth messaging transport.
 * Guarantees honesty: sendPacket() returns false unless an active socket session exists.
 */
interface BluetoothTransport {
    val connectionState: StateFlow<BluetoothConnectionState>
    val pairedFamilyPeers: StateFlow<List<DiscoveredBluetoothPeer>>
    val nearbyPeers: StateFlow<List<DiscoveredBluetoothPeer>>
    val isDiscovering: StateFlow<Boolean>
    val isListening: StateFlow<Boolean>
    val isDiscoverable: StateFlow<Boolean>
    val localDeviceName: StateFlow<String>
    val missingPermissions: StateFlow<List<String>>
    val statusNotice: StateFlow<String?>
    val incomingPackets: Flow<IncomingBluetoothPacket>
    val deliveryAcks: Flow<OutgoingAckEvent>
    val peerConnectedEvents: Flow<PeerConnectedEvent>

    fun refreshRadioAndPermissions()
    fun startListeningServer()
    fun startDiscovery()
    fun stopDiscovery()
    fun pairWithDevice(address: String)
    fun clearStatusNotice()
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
