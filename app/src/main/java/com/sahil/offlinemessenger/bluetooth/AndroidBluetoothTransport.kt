package com.sahil.offlinemessenger.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Real Android Bluetooth Classic (RFCOMM) offline transport implementation.
 * Zero internet sockets, zero cloud brokers, and zero fabricated delivery states.
 */
class AndroidBluetoothTransport(
    private val context: Context
) : BluetoothTransport {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val _connectionState =
        MutableStateFlow<BluetoothConnectionState>(BluetoothConnectionState.Offline)
    override val connectionState: StateFlow<BluetoothConnectionState> =
        _connectionState.asStateFlow()

    private val _pairedFamilyPeers =
        MutableStateFlow<List<DiscoveredBluetoothPeer>>(emptyList())
    override val pairedFamilyPeers: StateFlow<List<DiscoveredBluetoothPeer>> =
        _pairedFamilyPeers.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<IncomingBluetoothPacket>(extraBufferCapacity = 32)
    override val incomingPackets: Flow<IncomingBluetoothPacket> = _incomingPackets.asSharedFlow()

    private val _deliveryAcks = MutableSharedFlow<OutgoingAckEvent>(extraBufferCapacity = 32)
    override val deliveryAcks: Flow<OutgoingAckEvent> = _deliveryAcks.asSharedFlow()

    private var serverJob: Job? = null
    private var readerJob: Job? = null
    private var serverSocket: BluetoothServerSocket? = null
    private var activeSocket: BluetoothSocket? = null
    private var activeWriter: BufferedWriter? = null

    init {
        refreshRadioAndPermissions()
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_SCAN
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    override fun refreshRadioAndPermissions() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _pairedFamilyPeers.value = emptyList()
            _connectionState.value = BluetoothConnectionState.AdapterUnavailableOrDisabled
            return
        }
        if (!hasBluetoothPermissions()) {
            _pairedFamilyPeers.value = emptyList()
            _connectionState.value = BluetoothConnectionState.PermissionRequired
            return
        }

        try {
            val bonded = adapter.bondedDevices.orEmpty().map { device ->
                DiscoveredBluetoothPeer(
                    name = device.name ?: "Paired Device",
                    address = device.address,
                    isPaired = true
                )
            }
            _pairedFamilyPeers.value = bonded

            if (activeSocket?.isConnected == true) {
                val remote = activeSocket?.remoteDevice
                _connectionState.value = BluetoothConnectionState.Connected(
                    peerName = remote?.name ?: "Nearby Peer",
                    address = remote?.address.orEmpty()
                )
            } else if (serverJob?.isActive == true) {
                _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
            } else {
                _connectionState.value = BluetoothConnectionState.Offline
            }
        } catch (_: SecurityException) {
            _pairedFamilyPeers.value = emptyList()
            _connectionState.value = BluetoothConnectionState.PermissionRequired
        }
    }

    @SuppressLint("MissingPermission")
    override fun startListeningServer() {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _connectionState.value = BluetoothConnectionState.AdapterUnavailableOrDisabled
            return
        }
        if (!hasBluetoothPermissions()) {
            _connectionState.value = BluetoothConnectionState.PermissionRequired
            return
        }

        stopTransport()
        _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers

        serverJob = scope.launch {
            try {
                val listeningSocket = adapter.listenUsingRfcommWithServiceRecord(
                    SahilBluetoothProtocol.SERVICE_NAME,
                    SahilBluetoothProtocol.SERVICE_UUID
                )
                serverSocket = listeningSocket
                val clientSocket = listeningSocket.accept()
                listeningSocket.close()
                serverSocket = null
                attachConnectedSocket(clientSocket)
            } catch (_: SecurityException) {
                _connectionState.value = BluetoothConnectionState.PermissionRequired
            } catch (e: IOException) {
                if (isActive) {
                    _connectionState.value = BluetoothConnectionState.Offline
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun connectToPeer(address: String) {
        val adapter = bluetoothAdapter
        if (adapter == null || !adapter.isEnabled) {
            _connectionState.value = BluetoothConnectionState.AdapterUnavailableOrDisabled
            return
        }
        if (!hasBluetoothPermissions()) {
            _connectionState.value = BluetoothConnectionState.PermissionRequired
            return
        }

        stopTransport()
        scope.launch {
            try {
                val device: BluetoothDevice = adapter.getRemoteDevice(address)
                val peerName = device.name ?: "Family Device"
                _connectionState.value = BluetoothConnectionState.Connecting(peerName, address)
                adapter.cancelDiscovery()

                val socket = device.createRfcommSocketToServiceRecord(
                    SahilBluetoothProtocol.SERVICE_UUID
                )
                socket.connect()
                attachConnectedSocket(socket)
            } catch (_: SecurityException) {
                _connectionState.value = BluetoothConnectionState.PermissionRequired
            } catch (e: IOException) {
                _connectionState.value = BluetoothConnectionState.Error(
                    e.message ?: "Unable to open Bluetooth link with peer"
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun attachConnectedSocket(socket: BluetoothSocket) {
        activeSocket = socket
        activeWriter = BufferedWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8))
        val remoteName = socket.remoteDevice?.name ?: "Family Peer"
        val remoteAddress = socket.remoteDevice?.address.orEmpty()
        _connectionState.value = BluetoothConnectionState.Connected(remoteName, remoteAddress)

        readerJob = scope.launch {
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            try {
                while (isActive && socket.isConnected) {
                    val line = reader.readLine() ?: break
                    handleIncomingFrame(line, remoteName, remoteAddress)
                }
            } catch (_: IOException) {
                // Socket disconnected
            } finally {
                closeSocketQuietly()
                _connectionState.value = BluetoothConnectionState.Offline
            }
        }
    }

    private suspend fun handleIncomingFrame(
        rawJson: String,
        remoteName: String,
        remoteAddress: String
    ) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        when (obj.optString("type")) {
            "TEXT" -> {
                val packetId = obj.optString("packetId")
                val body = obj.optString("body")
                val timestamp = obj.optLong("timestampMillis", System.currentTimeMillis())
                if (packetId.isNotBlank() && body.isNotBlank()) {
                    _incomingPackets.emit(
                        IncomingBluetoothPacket(
                            packetId = packetId,
                            senderAddress = remoteAddress,
                            senderName = remoteName,
                            body = body,
                            timestampMillis = timestamp
                        )
                    )
                    // Send explicit ACK frame back to peer
                    sendAckFrame(packetId)
                }
            }
            "ACK" -> {
                val packetId = obj.optString("packetId")
                if (packetId.isNotBlank()) {
                    _deliveryAcks.emit(OutgoingAckEvent(packetId, remoteAddress))
                }
            }
        }
    }

    private fun sendAckFrame(packetId: String) {
        val writer = activeWriter ?: return
        val ack = JSONObject().apply {
            put("v", SahilBluetoothProtocol.PROTOCOL_VERSION)
            put("type", "ACK")
            put("packetId", packetId)
        }
        runCatching {
            writer.write(ack.toString())
            writer.newLine()
            writer.flush()
        }
    }

    override suspend fun sendPacket(
        packetId: String,
        targetAddress: String?,
        body: String,
        timestampMillis: Long
    ): Boolean = withContext(Dispatchers.IO) {
        val socket = activeSocket
        val writer = activeWriter
        val state = _connectionState.value

        if (socket == null || !socket.isConnected || writer == null ||
            state !is BluetoothConnectionState.Connected
        ) {
            return@withContext false
        }

        if (targetAddress != null && !targetAddress.equals(state.address, ignoreCase = true)) {
            return@withContext false
        }

        return@withContext try {
            val payload = JSONObject().apply {
                put("v", SahilBluetoothProtocol.PROTOCOL_VERSION)
                put("type", "TEXT")
                put("packetId", packetId)
                put("body", body)
                put("timestampMillis", timestampMillis)
            }
            writer.write(payload.toString())
            writer.newLine()
            writer.flush()
            true
        } catch (_: IOException) {
            closeSocketQuietly()
            _connectionState.value = BluetoothConnectionState.Offline
            false
        }
    }

    override fun stopTransport() {
        serverJob?.cancel()
        readerJob?.cancel()
        runCatching { serverSocket?.close() }
        serverSocket = null
        closeSocketQuietly()
        refreshRadioAndPermissions()
    }

    private fun closeSocketQuietly() {
        runCatching { activeWriter?.close() }
        runCatching { activeSocket?.close() }
        activeWriter = null
        activeSocket = null
    }
}
