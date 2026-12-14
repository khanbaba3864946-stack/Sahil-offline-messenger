package com.sahil.offlinemessenger.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Real Android Bluetooth Classic (RFCOMM) offline transport implementation.
 * - Both phones automatically run an RFCOMM listener when permissions & radio are ready.
 * - Outbound client connections cancel discovery, enforce a connect timeout, and refresh SDP UUIDs on retry.
 * - Socket writes are serialized via Mutex so ACK/PING/TEXT frames never corrupt JSON lines.
 * - Unexpected socket drops automatically restart the listener and schedule bounded reconnection.
 */
class AndroidBluetoothTransport(
    context: Context
) : BluetoothTransport {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val writeMutex = Mutex()
    private val lifecycleLock = Any()

    private val _connectionState =
        MutableStateFlow<BluetoothConnectionState>(BluetoothConnectionState.Offline)
    override val connectionState: StateFlow<BluetoothConnectionState> =
        _connectionState.asStateFlow()

    private val _pairedFamilyPeers =
        MutableStateFlow<List<DiscoveredBluetoothPeer>>(emptyList())
    override val pairedFamilyPeers: StateFlow<List<DiscoveredBluetoothPeer>> =
        _pairedFamilyPeers.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<IncomingBluetoothPacket>(extraBufferCapacity = 64)
    override val incomingPackets: Flow<IncomingBluetoothPacket> = _incomingPackets.asSharedFlow()

    private val _deliveryAcks = MutableSharedFlow<OutgoingAckEvent>(extraBufferCapacity = 64)
    override val deliveryAcks: Flow<OutgoingAckEvent> = _deliveryAcks.asSharedFlow()

    private var serverJob: Job? = null
    private var connectJob: Job? = null
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null

    @Volatile
    private var serverSocket: BluetoothServerSocket? = null

    @Volatile
    private var activeSocket: BluetoothSocket? = null

    @Volatile
    private var activeWriter: BufferedWriter? = null

    @Volatile
    private var negotiatedPeerName: String? = null

    @Volatile
    private var reconnectTargetAddress: String? = null

    @Volatile
    private var reconnectTargetName: String? = null

    @Volatile
    private var manualDisconnectRequested = false

    private val bluetoothReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                        manualDisconnectRequested = true
                        reconnectTargetAddress = null
                        teardownAllJobsAndSockets()
                        _pairedFamilyPeers.value = emptyList()
                        _connectionState.value = BluetoothConnectionState.AdapterUnavailableOrDisabled
                    } else if (state == BluetoothAdapter.STATE_ON) {
                        refreshRadioAndPermissions()
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val currentAddress = activeSocket?.remoteDevice?.address
                    if (device != null &&
                        currentAddress != null &&
                        device.address.equals(currentAddress, ignoreCase = true)
                    ) {
                        // Force reader unblock immediately when physical ACL drops
                        runCatching { activeSocket?.close() }
                    }
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    refreshBondedDevicesOnly()
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(bluetoothReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(bluetoothReceiver, filter)
        }
        refreshRadioAndPermissions()
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.BLUETOOTH_SCAN
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.BLUETOOTH_ADMIN
                ) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshBondedDevicesOnly() {
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled || !hasBluetoothPermissions()) {
            _pairedFamilyPeers.value = emptyList()
            return
        }
        runCatching {
            adapter.bondedDevices.orEmpty()
                .map { device ->
                    DiscoveredBluetoothPeer(
                        name = device.name?.takeIf { it.isNotBlank() } ?: "Paired Device",
                        address = device.address,
                        isPaired = true
                    )
                }
                .sortedBy { it.name.lowercase() }
        }.onSuccess { peers ->
            _pairedFamilyPeers.value = peers
        }.onFailure {
            _pairedFamilyPeers.value = emptyList()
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

        refreshBondedDevicesOnly()

        if (activeSocket?.isConnected == true) {
            val remote = activeSocket?.remoteDevice
            _connectionState.value = BluetoothConnectionState.Connected(
                peerName = negotiatedPeerName ?: remote?.name ?: "Family Peer",
                address = remote?.address.orEmpty()
            )
            return
        }

        val currentState = _connectionState.value
        if (currentState is BluetoothConnectionState.Connecting ||
            currentState is BluetoothConnectionState.Reconnecting
        ) {
            return
        }

        // Automatically ensure RFCOMM listener is active so both phones can receive anytime
        if (serverJob?.isActive != true) {
            startListeningServer()
        } else {
            _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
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

        synchronized(lifecycleLock) {
            if (activeSocket?.isConnected == true) {
                return
            }
            if (serverJob?.isActive == true) {
                if (_connectionState.value !is BluetoothConnectionState.Connecting &&
                    _connectionState.value !is BluetoothConnectionState.Reconnecting
                ) {
                    _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
                }
                return
            }
        }

        if (_connectionState.value !is BluetoothConnectionState.Connecting &&
            _connectionState.value !is BluetoothConnectionState.Reconnecting
        ) {
            _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
        }

        serverJob = scope.launch {
            while (isActive && activeSocket?.isConnected != true) {
                var listener: BluetoothServerSocket? = null
                try {
                    if (!adapter.isEnabled || !hasBluetoothPermissions()) {
                        break
                    }
                    listener = adapter.listenUsingRfcommWithServiceRecord(
                        SahilBluetoothProtocol.SERVICE_NAME,
                        SahilBluetoothProtocol.SERVICE_UUID
                    )
                    serverSocket = listener

                    if (_connectionState.value !is BluetoothConnectionState.Connecting &&
                        _connectionState.value !is BluetoothConnectionState.Reconnecting &&
                        activeSocket?.isConnected != true
                    ) {
                        _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
                    }

                    val accepted = listener.accept()
                    runCatching { listener.close() }
                    serverSocket = null

                    if (accepted != null) {
                        // Cancel pending outbound connect/reconnect because incoming RFCOMM succeeded
                        connectJob?.cancel()
                        reconnectJob?.cancel()
                        manualDisconnectRequested = false
                        attachConnectedSocket(accepted, allowAutoReconnectOnDrop = false)
                        break
                    }
                } catch (_: SecurityException) {
                    runCatching { listener?.close() }
                    serverSocket = null
                    _connectionState.value = BluetoothConnectionState.PermissionRequired
                    break
                } catch (_: IOException) {
                    runCatching { listener?.close() }
                    serverSocket = null
                    if (!isActive || activeSocket?.isConnected == true) {
                        break
                    }
                    delay(1_000L)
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

        manualDisconnectRequested = false
        reconnectJob?.cancel()
        connectJob?.cancel()

        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            _connectionState.value = BluetoothConnectionState.Error("Invalid Bluetooth MAC address: $address")
            return
        }

        val peerName = device.name?.takeIf { it.isNotBlank() } ?: "Family Device"
        reconnectTargetAddress = address
        reconnectTargetName = peerName

        // Close any stale connected socket before opening the new outbound socket
        closeActiveSessionOnly()

        connectJob = scope.launch {
            _connectionState.value = BluetoothConnectionState.Connecting(peerName, address)
            val result = dialPeerWithRetries(adapter, device)
            result.onSuccess { connectedSocket ->
                // Pause server socket while active session is open
                stopListenerOnly()
                attachConnectedSocket(connectedSocket, allowAutoReconnectOnDrop = true)
            }.onFailure { err ->
                if (!isActive || manualDisconnectRequested || activeSocket?.isConnected == true) {
                    return@onFailure
                }
                val reason = ReconnectBackoffPolicy.describeSocketFailure(err.message)
                // Keep listener open so remote phone can also initiate connection back
                startListeningServer()
                scheduleAutoReconnect(device, peerName, reason)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun dialPeerWithRetries(
        adapter: BluetoothAdapter,
        device: BluetoothDevice
    ): Result<BluetoothSocket> {
        var lastError: IOException? = null

        for (attempt in 1..2) {
            var socket: BluetoothSocket? = null
            try {
                if (adapter.isDiscovering) {
                    adapter.cancelDiscovery()
                }
                // Brief radio settle window avoids Android "read ret: -1" when discovery was active
                delay(150L)

                if (attempt == 2) {
                    runCatching { device.fetchUuidsWithSdp() }
                    delay(900L)
                }

                socket = device.createRfcommSocketToServiceRecord(SahilBluetoothProtocol.SERVICE_UUID)
                val targetSocket = socket
                withTimeout(SahilBluetoothProtocol.CONNECT_TIMEOUT_MS) {
                    targetSocket.connect()
                }
                return Result.success(targetSocket)
            } catch (e: IOException) {
                lastError = e
                runCatching { socket?.close() }
            } catch (t: Throwable) {
                runCatching { socket?.close() }
                lastError = IOException(t.message ?: "Bluetooth RFCOMM connect timed out", t)
            }
        }

        return Result.failure(lastError ?: IOException("Unable to open Bluetooth RFCOMM socket"))
    }

    @SuppressLint("MissingPermission")
    private fun scheduleAutoReconnect(
        device: BluetoothDevice,
        peerName: String,
        initialReason: String
    ) {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            var lastReason = initialReason
            val maxAttempts = SahilBluetoothProtocol.MAX_AUTO_RECONNECT_ATTEMPTS

            for (attempt in 1..maxAttempts) {
                if (!isActive || manualDisconnectRequested || activeSocket?.isConnected == true) {
                    return@launch
                }
                val adapter = bluetoothAdapter
                if (adapter == null || !adapter.isEnabled) {
                    _connectionState.value = BluetoothConnectionState.AdapterUnavailableOrDisabled
                    return@launch
                }
                if (!hasBluetoothPermissions()) {
                    _connectionState.value = BluetoothConnectionState.PermissionRequired
                    return@launch
                }

                _connectionState.value = BluetoothConnectionState.Reconnecting(
                    peerName = peerName,
                    address = device.address,
                    attempt = attempt,
                    maxAttempts = maxAttempts,
                    reason = lastReason
                )

                delay(ReconnectBackoffPolicy.delayMillisForAttempt(attempt))

                if (!isActive || manualDisconnectRequested || activeSocket?.isConnected == true) {
                    return@launch
                }

                _connectionState.value = BluetoothConnectionState.Connecting(peerName, device.address)
                val result = dialPeerWithRetries(adapter, device)
                if (result.isSuccess) {
                    stopListenerOnly()
                    attachConnectedSocket(result.getOrThrow(), allowAutoReconnectOnDrop = true)
                    return@launch
                }
                lastReason = ReconnectBackoffPolicy.describeSocketFailure(result.exceptionOrNull()?.message)
                startListeningServer()
            }

            if (isActive && !manualDisconnectRequested && activeSocket?.isConnected != true) {
                _connectionState.value = BluetoothConnectionState.Error(lastReason)
                startListeningServer()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun attachConnectedSocket(
        socket: BluetoothSocket,
        allowAutoReconnectOnDrop: Boolean
    ) {
        closeActiveSessionOnly()
        activeSocket = socket
        activeWriter = BufferedWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8))

        val remoteDevice = socket.remoteDevice
        val remoteAddress = remoteDevice?.address.orEmpty()
        val initialRemoteName = remoteDevice?.name?.takeIf { it.isNotBlank() } ?: "Family Peer"
        negotiatedPeerName = initialRemoteName

        if (allowAutoReconnectOnDrop && remoteAddress.isNotBlank()) {
            reconnectTargetAddress = remoteAddress
            reconnectTargetName = initialRemoteName
        }

        _connectionState.value = BluetoothConnectionState.Connected(initialRemoteName, remoteAddress)

        val localAdapterName = runCatching { bluetoothAdapter?.name }.getOrNull().orEmpty()
        if (localAdapterName.isNotBlank()) {
            scope.launch {
                writeFrameSafely(SahilBluetoothCodec.encodeHello(localAdapterName))
            }
        }

        heartbeatJob = scope.launch {
            while (isActive && activeSocket === socket && socket.isConnected) {
                delay(SahilBluetoothProtocol.HEARTBEAT_INTERVAL_MS)
                if (activeSocket !== socket || !socket.isConnected) break
                val alive = writeFrameSafely(SahilBluetoothCodec.encodePing())
                if (!alive) {
                    runCatching { socket.close() }
                    break
                }
            }
        }

        readerJob = scope.launch {
            val reader = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
            var dropMessage: String? = null
            try {
                while (isActive && socket.isConnected) {
                    val line = reader.readLine() ?: break
                    handleIncomingFrame(line, remoteAddress)
                }
            } catch (e: IOException) {
                dropMessage = ReconnectBackoffPolicy.describeSocketFailure(e.message)
            } finally {
                if (activeSocket === socket) {
                    heartbeatJob?.cancel()
                    closeActiveSessionOnly()
                    negotiatedPeerName = null

                    val canReconnect = !manualDisconnectRequested &&
                        allowAutoReconnectOnDrop &&
                        remoteDevice != null &&
                        bluetoothAdapter?.isEnabled == true &&
                        hasBluetoothPermissions()

                    startListeningServer()
                    if (canReconnect && remoteDevice != null) {
                        scheduleAutoReconnect(
                            device = remoteDevice,
                            peerName = initialRemoteName,
                            initialReason = dropMessage ?: "Peer link closed; attempting reconnection..."
                        )
                    } else if (!manualDisconnectRequested && dropMessage != null) {
                        _connectionState.value = BluetoothConnectionState.Error(dropMessage)
                    } else {
                        refreshRadioAndPermissions()
                    }
                }
            }
        }
    }

    private suspend fun handleIncomingFrame(
        rawJson: String,
        remoteAddress: String
    ) {
        when (val frame = SahilBluetoothCodec.decode(rawJson)) {
            is BluetoothFrame.Hello -> {
                negotiatedPeerName = frame.senderName
                val current = _connectionState.value
                if (current is BluetoothConnectionState.Connected &&
                    current.address.equals(remoteAddress, ignoreCase = true)
                ) {
                    _connectionState.value = current.copy(peerName = frame.senderName)
                }
            }
            is BluetoothFrame.Text -> {
                val effectiveSenderName = frame.senderName ?: negotiatedPeerName ?: "Family Peer"
                _incomingPackets.emit(
                    IncomingBluetoothPacket(
                        packetId = frame.packetId,
                        senderAddress = remoteAddress,
                        senderName = effectiveSenderName,
                        body = frame.body,
                        timestampMillis = frame.timestampMillis
                    )
                )
                writeFrameSafely(SahilBluetoothCodec.encodeAck(frame.packetId))
            }
            is BluetoothFrame.Ack -> {
                _deliveryAcks.emit(OutgoingAckEvent(frame.packetId, remoteAddress))
            }
            BluetoothFrame.Ping -> {
                writeFrameSafely(SahilBluetoothCodec.encodePong())
            }
            BluetoothFrame.Pong, null -> Unit
        }
    }

    private suspend fun writeFrameSafely(encodedJson: String): Boolean = writeMutex.withLock {
        val socket = activeSocket
        val writer = activeWriter
        if (socket == null || !socket.isConnected || writer == null) {
            return@withLock false
        }
        return@withLock try {
            writer.write(encodedJson)
            writer.newLine()
            writer.flush()
            true
        } catch (_: IOException) {
            false
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun sendPacket(
        packetId: String,
        targetAddress: String?,
        body: String,
        timestampMillis: Long
    ): Boolean = withContext(Dispatchers.IO) {
        val socket = activeSocket
        val state = _connectionState.value

        if (socket == null || !socket.isConnected || state !is BluetoothConnectionState.Connected) {
            return@withContext false
        }

        if (targetAddress != null && !targetAddress.equals(state.address, ignoreCase = true)) {
            return@withContext false
        }

        val localName = runCatching { bluetoothAdapter?.name }.getOrNull()
        val encoded = SahilBluetoothCodec.encodeText(
            packetId = packetId,
            body = body,
            timestampMillis = timestampMillis,
            senderName = localName
        )

        val flushed = writeFrameSafely(encoded)
        if (!flushed) {
            runCatching { socket.close() }
        }
        flushed
    }

    override fun disconnectActivePeer() {
        manualDisconnectRequested = true
        reconnectTargetAddress = null
        reconnectTargetName = null
        connectJob?.cancel()
        reconnectJob?.cancel()
        closeActiveSessionOnly()
        negotiatedPeerName = null
        startListeningServer()
    }

    override fun stopTransport() {
        manualDisconnectRequested = true
        reconnectTargetAddress = null
        reconnectTargetName = null
        teardownAllJobsAndSockets()
        negotiatedPeerName = null

        val adapter = bluetoothAdapter
        _connectionState.value = when {
            adapter == null || !adapter.isEnabled -> BluetoothConnectionState.AdapterUnavailableOrDisabled
            !hasBluetoothPermissions() -> BluetoothConnectionState.PermissionRequired
            else -> BluetoothConnectionState.Offline
        }
    }

    private fun stopListenerOnly() {
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun closeActiveSessionOnly() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        readerJob?.cancel()
        readerJob = null
        runCatching { activeWriter?.close() }
        runCatching { activeSocket?.close() }
        activeWriter = null
        activeSocket = null
    }

    private fun teardownAllJobsAndSockets() {
        connectJob?.cancel()
        connectJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        stopListenerOnly()
        closeActiveSessionOnly()
    }
}
