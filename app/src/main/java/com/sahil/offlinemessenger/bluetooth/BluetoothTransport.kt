package com.sahil.offlinemessenger.bluetooth

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * Custom RFCOMM UUID for Sahil Offline Messenger nearby peer-to-peer chat.
 * Operates strictly over local Bluetooth radio with zero internet or cloud relays.
 */
object SahilBluetoothProtocol {
    const val SERVICE_NAME = "SahilOfflineMessenger"
    val SERVICE_UUID: UUID = UUID.fromString("fa87c0d0-afac-11de-8a39-0800200c9a66")
    const val PROTOCOL_VERSION = 1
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

    /** Real RFCOMM socket open and verified with a nearby peer. */
    data class Connected(val peerName: String, val address: String) : BluetoothConnectionState

    /** Hardware or socket failure; no connection exists. */
    data class Error(val message: String) : BluetoothConnectionState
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
