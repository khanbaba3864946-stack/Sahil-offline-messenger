package com.sahil.offlinemessenger.bluetooth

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
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Real Android Bluetooth Classic (RFCOMM) offline transport implementation.
 * - Resolves BluetoothAdapter dynamically and distinguishes missing hardware, missing permissions,
 *   and Bluetooth radio turned off.
 * - Supports in-app Bluetooth Classic nearby discovery (ACTION_FOUND), pairing (createBond),
 *   and dual-mode RFCOMM listening (secure + insecure on the same custom Service UUID) for
 *   maximum reliability across OPPO ColorOS and Infinix XOS devices.
 * - Uses a real socket-closing timeout watchdog so blocking JNI connect() calls never hang.
 * - Serializes UTF-8 newline-delimited JSON frames with Mutex and verifies delivery strictly via ACK.
 */
class AndroidBluetoothTransport(
    context: Context
) : BluetoothTransport {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager: BluetoothManager?
        get() = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val writeMutex = Mutex()
    private val lifecycleLock = Any()
    private val sdpWaiters = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    private val _connectionState =
        MutableStateFlow<BluetoothConnectionState>(BluetoothConnectionState.Offline)
    override val connectionState: StateFlow<BluetoothConnectionState> =
        _connectionState.asStateFlow()

    private val _pairedFamilyPeers =
        MutableStateFlow<List<DiscoveredBluetoothPeer>>(emptyList())
    override val pairedFamilyPeers: StateFlow<List<DiscoveredBluetoothPeer>> =
        _pairedFamilyPeers.asStateFlow()

    private val _nearbyPeers =
        MutableStateFlow<List<DiscoveredBluetoothPeer>>(emptyList())
    override val nearbyPeers: StateFlow<List<DiscoveredBluetoothPeer>> =
        _nearbyPeers.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    override val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    override val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isDiscoverable = MutableStateFlow(false)
    override val isDiscoverable: StateFlow<Boolean> = _isDiscoverable.asStateFlow()

    private val _localDeviceName = MutableStateFlow(Build.MODEL ?: "Android Phone")
    override val localDeviceName: StateFlow<String> = _localDeviceName.asStateFlow()

    private val _missingPermissions = MutableStateFlow<List<String>>(emptyList())
    override val missingPermissions: StateFlow<List<String>> = _missingPermissions.asStateFlow()

    private val _statusNotice = MutableStateFlow<String?>(null)
    override val statusNotice: StateFlow<String?> = _statusNotice.asStateFlow()

    private val _incomingPackets = MutableSharedFlow<IncomingBluetoothPacket>(extraBufferCapacity = 64)
    override val incomingPackets: Flow<IncomingBluetoothPacket> = _incomingPackets.asSharedFlow()

    private val _deliveryAcks = MutableSharedFlow<OutgoingAckEvent>(extraBufferCapacity = 64)
    override val deliveryAcks: Flow<OutgoingAckEvent> = _deliveryAcks.asSharedFlow()

    private val _peerConnectedEvents = MutableSharedFlow<PeerConnectedEvent>(extraBufferCapacity = 16)
    override val peerConnectedEvents: Flow<PeerConnectedEvent> = _peerConnectedEvents.asSharedFlow()

    private var secureServerJob: Job? = null
    private var insecureServerJob: Job? = null
    private var connectJob: Job? = null
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null
    private var reconnectJob: Job? = null

    @Volatile
    private var secureServerSocket: BluetoothServerSocket? = null

    @Volatile
    private var insecureServerSocket: BluetoothServerSocket? = null

    @Volatile
    private var connectingSocket: BluetoothSocket? = null

    @Volatile
    private var activeSocket: BluetoothSocket? = null

    @Volatile
    private var activeInputStream: InputStream? = null

    @Volatile
    private var activeOutputStream: OutputStream? = null

    @Volatile
    private var negotiatedPeerName: String? = null

    @Volatile
    private var lastRemoteActivityMillis: Long = 0L

    @Volatile
    private var manualDisconnectRequested = false

    @Volatile
    private var listenerDesired = true

    private val bluetoothReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    when (state) {
                        BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                            manualDisconnectRequested = true
                            _isDiscovering.value = false
                            _isDiscoverable.value = false
                            teardownAllJobsAndSockets()
                            _pairedFamilyPeers.value = emptyList()
                            _nearbyPeers.value = emptyList()
                            _connectionState.value = BluetoothConnectionState.BluetoothDisabled
                            _statusNotice.value = "Bluetooth turned off. Turn it back on to discover or message nearby phones."
                        }
                        BluetoothAdapter.STATE_ON -> {
                            _statusNotice.value = "Bluetooth is ON."
                            listenerDesired = true
                            refreshRadioAndPermissions()
                        }
                    }
                }
                BluetoothAdapter.ACTION_SCAN_MODE_CHANGED -> {
                    val scanMode = intent.getIntExtra(
                        BluetoothAdapter.EXTRA_SCAN_MODE,
                        BluetoothAdapter.SCAN_MODE_NONE
                    )
                    _isDiscoverable.value =
                        scanMode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE
                }
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> {
                    _isDiscovering.value = true
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    _isDiscovering.value = false
                    if (_nearbyPeers.value.isEmpty() && _connectionState.value !is BluetoothConnectionState.Connected) {
                        _statusNotice.value =
                            "Scan finished with 0 nearby devices. Tap Make Visible (5m) on the other phone, keep Bluetooth ON on both phones, and try again."
                    }
                }
                BluetoothDevice.ACTION_FOUND -> {
                    val device = extractDevice(intent) ?: return
                    val address = device.address ?: return
                    val rawName = runCatching { device.name }.getOrNull()
                        ?: intent.getStringExtra(BluetoothDevice.EXTRA_NAME)
                    val rssiShort = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE)
                    val rssi = if (rssiShort != Short.MIN_VALUE) rssiShort.toInt() else null
                    val bondStatus = runCatching { mapBondState(device.bondState) }
                        .getOrDefault(PeerBondStatus.NONE)
                    val peer = DiscoveredBluetoothPeer(
                        name = rawName?.takeIf { it.isNotBlank() } ?: "Nearby Device",
                        address = address,
                        isPaired = bondStatus == PeerBondStatus.BONDED,
                        bondStatus = bondStatus,
                        rssi = rssi
                    )
                    _nearbyPeers.value = BluetoothPeerListReducer.mergeDiscoveredPeer(
                        existing = _nearbyPeers.value,
                        incoming = peer
                    )
                }
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = extractDevice(intent)
                    if (device != null && device.address != null) {
                        val bondState = intent.getIntExtra(
                            BluetoothDevice.EXTRA_BOND_STATE,
                            BluetoothDevice.BOND_NONE
                        )
                        val mapped = mapBondState(bondState)
                        val rawName = runCatching { device.name }.getOrNull()
                        _nearbyPeers.value = BluetoothPeerListReducer.mergeDiscoveredPeer(
                            existing = _nearbyPeers.value,
                            incoming = DiscoveredBluetoothPeer(
                                name = rawName?.takeIf { it.isNotBlank() } ?: "Nearby Device",
                                address = device.address,
                                isPaired = mapped == PeerBondStatus.BONDED,
                                bondStatus = mapped
                            )
                        )
                        when (bondState) {
                            BluetoothDevice.BOND_BONDED -> {
                                _statusNotice.value = "Paired with ${rawName ?: device.address}. Tap Connect to open RFCOMM messaging."
                            }
                            BluetoothDevice.BOND_NONE -> {
                                val prev = intent.getIntExtra(
                                    BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE,
                                    BluetoothDevice.BOND_NONE
                                )
                                if (prev == BluetoothDevice.BOND_BONDING) {
                                    _statusNotice.value = "Pairing with ${rawName ?: device.address} was cancelled or declined."
                                }
                            }
                        }
                    }
                    refreshBondedDevicesOnly()
                }
                BluetoothDevice.ACTION_UUID -> {
                    val device = extractDevice(intent)
                    val addr = device?.address?.uppercase()
                    if (addr != null) {
                        sdpWaiters.remove(addr)?.complete(Unit)
                    }
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = extractDevice(intent)
                    val currentAddress = activeSocket?.remoteDevice?.address
                    if (device != null &&
                        currentAddress != null &&
                        device.address.equals(currentAddress, ignoreCase = true)
                    ) {
                        runCatching { activeSocket?.close() }
                    }
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_SCAN_MODE_CHANGED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_UUID)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(
            appContext,
            bluetoothReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        refreshRadioAndPermissions()
    }

    private fun extractDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    private fun mapBondState(bondState: Int): PeerBondStatus = when (bondState) {
        BluetoothDevice.BOND_BONDED -> PeerBondStatus.BONDED
        BluetoothDevice.BOND_BONDING -> PeerBondStatus.BONDING
        else -> PeerBondStatus.NONE
    }

    private fun getAdapter(): BluetoothAdapter? {
        val fromManager = runCatching { bluetoothManager?.adapter }.getOrNull()
        if (fromManager != null) return fromManager
        return runCatching {
            @Suppress("DEPRECATION")
            BluetoothAdapter.getDefaultAdapter()
        }.getOrNull()
    }

    private fun isPermissionGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasCoreBluetoothPermissions(): Boolean =
        BluetoothPermissionHelper.coreMessagingPermissionsGranted(
            sdkInt = Build.VERSION.SDK_INT,
            isGranted = ::isPermissionGranted
        )

    private fun updateMissingPermissions() {
        _missingPermissions.value = BluetoothPermissionHelper.missingPermissionsForSdk(
            sdkInt = Build.VERSION.SDK_INT,
            isGranted = ::isPermissionGranted
        )
    }

    @SuppressLint("MissingPermission")
    private fun updateLocalDeviceNameAndScanMode(adapter: BluetoothAdapter) {
        val friendly = runCatching { adapter.name }.getOrNull()?.takeIf { it.isNotBlank() }
        if (friendly != null) {
            _localDeviceName.value = friendly
        }
        val mode = runCatching { adapter.scanMode }.getOrNull()
        _isDiscoverable.value = mode == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE
    }

    @SuppressLint("MissingPermission")
    private fun refreshBondedDevicesOnly() {
        val adapter = getAdapter() ?: run {
            _pairedFamilyPeers.value = emptyList()
            return
        }
        val enabled = runCatching { adapter.isEnabled }.getOrDefault(false)
        if (!enabled || !hasCoreBluetoothPermissions()) {
            _pairedFamilyPeers.value = emptyList()
            return
        }
        runCatching {
            adapter.bondedDevices.orEmpty()
                .map { device ->
                    DiscoveredBluetoothPeer(
                        name = device.name?.takeIf { it.isNotBlank() } ?: "Paired Device",
                        address = device.address,
                        isPaired = true,
                        bondStatus = PeerBondStatus.BONDED
                    )
                }
                .sortedBy { it.name.lowercase() }
        }.onSuccess { peers ->
            _pairedFamilyPeers.value = peers
        }.onFailure { err ->
            if (err is SecurityException) {
                _connectionState.value = BluetoothConnectionState.PermissionRequired
            }
            _pairedFamilyPeers.value = emptyList()
        }
    }

    @SuppressLint("MissingPermission")
    override fun refreshRadioAndPermissions() {
        updateMissingPermissions()
        val adapter = getAdapter()
        val hasPermissions = hasCoreBluetoothPermissions()
        val isEnabled = adapter?.let { runCatching { it.isEnabled }.getOrDefault(false) } ?: false

        val baseline = BluetoothPermissionHelper.resolveBaselineState(
            hasAdapter = adapter != null,
            adapterEnabled = isEnabled,
            hasCorePermissions = hasPermissions
        )

        if (baseline != BluetoothConnectionState.Offline) {
            _pairedFamilyPeers.value = emptyList()
            _isListening.value = false
            _isDiscovering.value = false
            _isDiscoverable.value = false
            _connectionState.value = baseline
            return
        }

        val activeAdapter = adapter ?: return
        updateLocalDeviceNameAndScanMode(activeAdapter)
        refreshBondedDevicesOnly()

        if (activeSocket?.isConnected == true) {
            val remote = activeSocket?.remoteDevice
            _connectionState.value = BluetoothConnectionState.Connected(
                peerName = negotiatedPeerName
                    ?: runCatching { remote?.name }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: "Family Peer",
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

        if (listenerDesired && !hasActiveListener()) {
            startListeningServer()
        } else if (hasActiveListener()) {
            _isListening.value = true
            _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
        } else {
            _connectionState.value = BluetoothConnectionState.Offline
        }
    }

    private fun hasActiveListener(): Boolean =
        secureServerJob?.isActive == true || insecureServerJob?.isActive == true

    @SuppressLint("MissingPermission")
    override fun startListeningServer() {
        updateMissingPermissions()
        val adapter = getAdapter()
        if (adapter == null) {
            _isListening.value = false
            _connectionState.value = BluetoothConnectionState.AdapterUnavailable
            return
        }
        if (!hasCoreBluetoothPermissions()) {
            _isListening.value = false
            _connectionState.value = BluetoothConnectionState.PermissionRequired
            return
        }
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
            _isListening.value = false
            _connectionState.value = BluetoothConnectionState.BluetoothDisabled
            return
        }

        listenerDesired = true
        updateLocalDeviceNameAndScanMode(adapter)
        refreshBondedDevicesOnly()

        synchronized(lifecycleLock) {
            if (activeSocket?.isConnected == true) {
                return
            }
            if (hasActiveListener()) {
                _isListening.value = true
                if (_connectionState.value !is BluetoothConnectionState.Connecting &&
                    _connectionState.value !is BluetoothConnectionState.Reconnecting
                ) {
                    _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
                }
                return
            }
        }

        _isListening.value = true
        if (_connectionState.value !is BluetoothConnectionState.Connecting &&
            _connectionState.value !is BluetoothConnectionState.Reconnecting
        ) {
            _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
        }

        // Launch dual secure + insecure RFCOMM listeners with the SAME custom Service UUID
        // so both paired and freshly discovered OPPO A38 / Infinix Smart 10 Plus phones connect reliably.
        insecureServerJob = launchAcceptLoop(adapter = adapter, secure = false)
        secureServerJob = launchAcceptLoop(adapter = adapter, secure = true)
    }

    @SuppressLint("MissingPermission")
    private fun launchAcceptLoop(
        adapter: BluetoothAdapter,
        secure: Boolean
    ): Job = scope.launch {
        while (isActive && listenerDesired && activeSocket?.isConnected != true) {
            var listener: BluetoothServerSocket? = null
            try {
                if (!runCatching { adapter.isEnabled }.getOrDefault(false) || !hasCoreBluetoothPermissions()) {
                    break
                }
                listener = if (secure) {
                    adapter.listenUsingRfcommWithServiceRecord(
                        SahilBluetoothProtocol.SERVICE_NAME,
                        SahilBluetoothProtocol.SERVICE_UUID
                    )
                } else {
                    adapter.listenUsingInsecureRfcommWithServiceRecord(
                        SahilBluetoothProtocol.INSECURE_SERVICE_NAME,
                        SahilBluetoothProtocol.SERVICE_UUID
                    )
                }

                synchronized(lifecycleLock) {
                    if (secure) secureServerSocket = listener else insecureServerSocket = listener
                }

                if (_connectionState.value !is BluetoothConnectionState.Connecting &&
                    _connectionState.value !is BluetoothConnectionState.Reconnecting &&
                    activeSocket?.isConnected != true
                ) {
                    _connectionState.value = BluetoothConnectionState.ListeningForFamilyPeers
                }

                val accepted = listener.accept()
                runCatching { listener.close() }
                synchronized(lifecycleLock) {
                    if (secure) secureServerSocket = null else insecureServerSocket = null
                }

                if (accepted != null) {
                    val wonClaim = synchronized(lifecycleLock) {
                        if (activeSocket?.isConnected == true) {
                            false
                        } else {
                            true
                        }
                    }
                    if (!wonClaim) {
                        runCatching { accepted.close() }
                        break
                    }

                    // Cancel any pending outbound dial/reconnect because the remote peer connected cleanly
                    connectJob?.cancel()
                    reconnectJob?.cancel()
                    runCatching { connectingSocket?.close() }
                    connectingSocket = null
                    stopListenerOnly(winningSecure = secure)
                    manualDisconnectRequested = false
                    _statusNotice.value = null
                    attachConnectedSocket(accepted, allowAutoReconnectOnDrop = false)
                    break
                }
            } catch (_: SecurityException) {
                runCatching { listener?.close() }
                synchronized(lifecycleLock) {
                    if (secure) secureServerSocket = null else insecureServerSocket = null
                }
                _isListening.value = false
                _connectionState.value = BluetoothConnectionState.PermissionRequired
                break
            } catch (_: IOException) {
                runCatching { listener?.close() }
                synchronized(lifecycleLock) {
                    if (secure) secureServerSocket = null else insecureServerSocket = null
                }
                if (!isActive || !listenerDesired || activeSocket?.isConnected == true) {
                    break
                }
                delay(1_200L)
            }
        }
        if (!hasActiveListener()) {
            _isListening.value = false
        }
    }

    @SuppressLint("MissingPermission")
    override fun startDiscovery() {
        updateMissingPermissions()
        val adapter = getAdapter()
        if (adapter == null) {
            _connectionState.value = BluetoothConnectionState.AdapterUnavailable
            return
        }
        if (!hasCoreBluetoothPermissions()) {
            _connectionState.value = BluetoothConnectionState.PermissionRequired
            return
        }
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
            _connectionState.value = BluetoothConnectionState.BluetoothDisabled
            return
        }

        try {
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
            _nearbyPeers.value = emptyList()
            _statusNotice.value = "Searching for nearby Bluetooth phones..."
            val started = adapter.startDiscovery()
            if (started) {
                _isDiscovering.value = true
            } else {
                _isDiscovering.value = false
                _statusNotice.value =
                    "Could not start nearby Bluetooth scan. Keep Bluetooth ON, allow Nearby Devices permission, and on some OPPO/Infinix phones turn on Location temporarily."
            }
        } catch (_: SecurityException) {
            _isDiscovering.value = false
            _connectionState.value = BluetoothConnectionState.PermissionRequired
        }
    }

    @SuppressLint("MissingPermission")
    override fun stopDiscovery() {
        val adapter = getAdapter() ?: return
        if (!hasCoreBluetoothPermissions()) return
        runCatching {
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
        }
        _isDiscovering.value = false
    }

    @SuppressLint("MissingPermission")
    override fun pairWithDevice(address: String) {
        val adapter = getAdapter()
        if (adapter == null) {
            _connectionState.value = BluetoothConnectionState.AdapterUnavailable
            return
        }
        if (!hasCoreBluetoothPermissions()) {
            _connectionState.value = BluetoothConnectionState.PermissionRequired
            return
        }
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
            _connectionState.value = BluetoothConnectionState.BluetoothDisabled
            return
        }

        try {
            if (adapter.isDiscovering) {
                adapter.cancelDiscovery()
            }
            val device = adapter.getRemoteDevice(address)
            if (device.bondState == BluetoothDevice.BOND_BONDED) {
                _statusNotice.value = "${device.name ?: address} is already paired. Tap Connect to start chatting."
                refreshBondedDevicesOnly()
                return
            }
            val initiated = device.createBond()
            if (initiated) {
                _statusNotice.value = "Pairing request sent to ${device.name ?: address}. Accept the prompt on both phones."
            } else {
                _statusNotice.value = "Could not start pairing with ${device.name ?: address}. Try Connect directly or pair in Bluetooth Settings."
            }
        } catch (_: SecurityException) {
            _connectionState.value = BluetoothConnectionState.PermissionRequired
        } catch (e: IllegalArgumentException) {
            _statusNotice.value = "Invalid Bluetooth address: $address"
        }
    }

    override fun clearStatusNotice() {
        _statusNotice.value = null
    }

    @SuppressLint("MissingPermission")
    override fun connectToPeer(address: String) {
        updateMissingPermissions()
        val adapter = getAdapter()
        if (adapter == null) {
            _connectionState.value = BluetoothConnectionState.AdapterUnavailable
            return
        }
        if (!hasCoreBluetoothPermissions()) {
            _connectionState.value = BluetoothConnectionState.PermissionRequired
            return
        }
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
            _connectionState.value = BluetoothConnectionState.BluetoothDisabled
            return
        }

        manualDisconnectRequested = false
        listenerDesired = true
        _statusNotice.value = null
        reconnectJob?.cancel()
        connectJob?.cancel()
        runCatching { connectingSocket?.close() }
        connectingSocket = null

        val device: BluetoothDevice = try {
            adapter.getRemoteDevice(address)
        } catch (_: IllegalArgumentException) {
            _connectionState.value = BluetoothConnectionState.Error("Invalid Bluetooth MAC address: $address")
            return
        }

        val peerName = runCatching { device.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: _nearbyPeers.value.firstOrNull { it.address.equals(address, ignoreCase = true) }?.name
            ?: "Family Device"

        // Close any stale connected socket before opening the new outbound socket
        closeActiveSessionOnly()

        connectJob = scope.launch {
            _connectionState.value = BluetoothConnectionState.Connecting(peerName, address)
            val result = dialPeerWithFallbackPlan(adapter, device)
            result.onSuccess { connectedSocket ->
                stopListenerOnly(winningSecure = null)
                attachConnectedSocket(connectedSocket, allowAutoReconnectOnDrop = true)
            }.onFailure { err ->
                if (!isActive || manualDisconnectRequested || activeSocket?.isConnected == true) {
                    return@onFailure
                }
                val reason = ReconnectBackoffPolicy.describeSocketFailure(err.message)
                startListeningServer()
                scheduleAutoReconnect(device, peerName, reason)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun dialPeerWithFallbackPlan(
        adapter: BluetoothAdapter,
        device: BluetoothDevice
    ): Result<BluetoothSocket> {
        val isBonded = runCatching { device.bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(false)
        val steps = RfcommDialPlan.stepsForBondState(isBonded)
        var lastError: IOException? = null

        for (step in steps) {
            if (manualDisconnectRequested || activeSocket?.isConnected == true) {
                return Result.failure(IOException("Connection cancelled"))
            }

            var socket: BluetoothSocket? = null
            var watchdogJob: Job? = null
            try {
                // Always cancel discovery before dialing; MediaTek/ColorOS/XOS fail RFCOMM otherwise.
                if (runCatching { adapter.isDiscovering }.getOrDefault(false)) {
                    runCatching { adapter.cancelDiscovery() }
                    _isDiscovering.value = false
                }
                delay(SahilBluetoothProtocol.DISCOVERY_SETTLE_DELAY_MS)

                if (step.refreshesSdpFirst) {
                    val key = device.address.uppercase()
                    val waiter = CompletableDeferred<Unit>()
                    sdpWaiters[key] = waiter
                    runCatching { device.fetchUuidsWithSdp() }
                    withTimeoutOrNull(SahilBluetoothProtocol.SDP_FETCH_TIMEOUT_MS) {
                        waiter.await()
                    }
                    sdpWaiters.remove(key)
                }

                socket = if (step.usesInsecureSocket) {
                    device.createInsecureRfcommSocketToServiceRecord(SahilBluetoothProtocol.SERVICE_UUID)
                } else {
                    device.createRfcommSocketToServiceRecord(SahilBluetoothProtocol.SERVICE_UUID)
                }

                val targetSocket = socket
                connectingSocket = targetSocket

                // Hard timeout watchdog: JNI BluetoothSocket.connect() ignores coroutine cancellation,
                // so we explicitly close the socket when the timeout elapses to unblock the thread.
                var timedOut = false
                watchdogJob = scope.launch {
                    delay(SahilBluetoothProtocol.CONNECT_TIMEOUT_MS)
                    if (connectingSocket === targetSocket && !targetSocket.isConnected) {
                        timedOut = true
                        runCatching { targetSocket.close() }
                    }
                }

                withContext(Dispatchers.IO) {
                    targetSocket.connect()
                }

                watchdogJob.cancel()
                connectingSocket = null
                if (timedOut || !targetSocket.isConnected) {
                    runCatching { targetSocket.close() }
                    throw IOException("Bluetooth RFCOMM connect timed out")
                }
                return Result.success(targetSocket)
            } catch (e: SecurityException) {
                watchdogJob?.cancel()
                connectingSocket = null
                runCatching { socket?.close() }
                return Result.failure(IOException("Bluetooth permission missing", e))
            } catch (e: IOException) {
                watchdogJob?.cancel()
                connectingSocket = null
                runCatching { socket?.close() }
                lastError = e
            } catch (t: Throwable) {
                watchdogJob?.cancel()
                connectingSocket = null
                runCatching { socket?.close() }
                lastError = IOException(t.message ?: "Bluetooth RFCOMM connect failed", t)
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
                val adapter = getAdapter()
                if (adapter == null) {
                    _connectionState.value = BluetoothConnectionState.AdapterUnavailable
                    return@launch
                }
                if (!hasCoreBluetoothPermissions()) {
                    _connectionState.value = BluetoothConnectionState.PermissionRequired
                    return@launch
                }
                if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
                    _connectionState.value = BluetoothConnectionState.BluetoothDisabled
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
                val result = dialPeerWithFallbackPlan(adapter, device)
                if (result.isSuccess) {
                    stopListenerOnly(winningSecure = null)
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

        val inputStream: InputStream
        val outputStream: OutputStream
        try {
            inputStream = socket.inputStream
            outputStream = socket.outputStream
        } catch (e: IOException) {
            runCatching { socket.close() }
            _connectionState.value = BluetoothConnectionState.Error(
                ReconnectBackoffPolicy.describeSocketFailure(e.message)
            )
            if (listenerDesired) startListeningServer()
            return
        }

        activeSocket = socket
        activeInputStream = inputStream
        activeOutputStream = outputStream
        lastRemoteActivityMillis = System.currentTimeMillis()
        _isListening.value = false

        val remoteDevice = socket.remoteDevice
        val remoteAddress = remoteDevice?.address.orEmpty()
        val initialRemoteName = runCatching { remoteDevice?.name }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: _nearbyPeers.value.firstOrNull { it.address.equals(remoteAddress, ignoreCase = true) }?.name
            ?: "Family Peer"
        negotiatedPeerName = initialRemoteName

        _connectionState.value = BluetoothConnectionState.Connected(initialRemoteName, remoteAddress)
        _peerConnectedEvents.tryEmit(PeerConnectedEvent(initialRemoteName, remoteAddress))

        val adapter = getAdapter()
        val localName = adapter?.let { runCatching { it.name }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
            ?: _localDeviceName.value
        scope.launch {
            writeFrameSafely(SahilBluetoothCodec.encodeHello(localName))
        }

        heartbeatJob = scope.launch {
            while (isActive && activeSocket === socket && socket.isConnected) {
                delay(SahilBluetoothProtocol.HEARTBEAT_INTERVAL_MS)
                if (activeSocket !== socket || !socket.isConnected) break

                if (ReconnectBackoffPolicy.isLinkStale(
                        lastActivityMillis = lastRemoteActivityMillis,
                        nowMillis = System.currentTimeMillis()
                    )
                ) {
                    runCatching { socket.close() }
                    break
                }

                val alive = writeFrameSafely(SahilBluetoothCodec.encodePing())
                if (!alive) {
                    runCatching { socket.close() }
                    break
                }
            }
        }

        readerJob = scope.launch {
            val reader = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8))
            var dropMessage: String? = null
            try {
                while (isActive && socket.isConnected) {
                    val line = reader.readLine() ?: break
                    lastRemoteActivityMillis = System.currentTimeMillis()
                    handleIncomingFrame(line, remoteAddress)
                }
            } catch (e: IOException) {
                dropMessage = ReconnectBackoffPolicy.describeSocketFailure(e.message)
            } finally {
                if (activeSocket === socket) {
                    heartbeatJob?.cancel()
                    closeActiveSessionOnly()
                    negotiatedPeerName = null

                    val currentAdapter = getAdapter()
                    val canReconnect = !manualDisconnectRequested &&
                        allowAutoReconnectOnDrop &&
                        remoteDevice != null &&
                        currentAdapter?.let { runCatching { it.isEnabled }.getOrDefault(false) } == true &&
                        hasCoreBluetoothPermissions()

                    if (listenerDesired) {
                        startListeningServer()
                    }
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
                _peerConnectedEvents.tryEmit(PeerConnectedEvent(frame.senderName, remoteAddress))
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
        val out = activeOutputStream
        if (socket == null || !socket.isConnected || out == null) {
            return@withLock false
        }
        return@withLock try {
            val payload = (encodedJson + "\n").toByteArray(Charsets.UTF_8)
            out.write(payload)
            out.flush()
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

        val localName = getAdapter()?.let { runCatching { it.name }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
            ?: _localDeviceName.value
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
        connectJob?.cancel()
        reconnectJob?.cancel()
        runCatching { connectingSocket?.close() }
        connectingSocket = null
        closeActiveSessionOnly()
        negotiatedPeerName = null
        _statusNotice.value = "Disconnected from peer. Listening for incoming RFCOMM connections."
        if (listenerDesired) {
            startListeningServer()
        } else {
            refreshRadioAndPermissions()
        }
    }

    override fun stopTransport() {
        manualDisconnectRequested = true
        listenerDesired = false
        stopDiscovery()
        teardownAllJobsAndSockets()
        negotiatedPeerName = null
        _isListening.value = false

        val adapter = getAdapter()
        _connectionState.value = BluetoothPermissionHelper.resolveBaselineState(
            hasAdapter = adapter != null,
            adapterEnabled = adapter?.let { runCatching { it.isEnabled }.getOrDefault(false) } ?: false,
            hasCorePermissions = hasCoreBluetoothPermissions()
        )
    }

    private fun stopListenerOnly(winningSecure: Boolean? = null) {
        if (winningSecure != true) {
            secureServerJob?.cancel()
        }
        if (winningSecure != false) {
            insecureServerJob?.cancel()
        }
        secureServerJob = null
        insecureServerJob = null
        synchronized(lifecycleLock) {
            runCatching { secureServerSocket?.close() }
            runCatching { insecureServerSocket?.close() }
            secureServerSocket = null
            insecureServerSocket = null
        }
        _isListening.value = false
    }

    private fun closeActiveSessionOnly() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        readerJob?.cancel()
        readerJob = null
        runCatching { activeOutputStream?.close() }
        runCatching { activeInputStream?.close() }
        runCatching { activeSocket?.close() }
        activeOutputStream = null
        activeInputStream = null
        activeSocket = null
    }

    private fun teardownAllJobsAndSockets() {
        connectJob?.cancel()
        connectJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        runCatching { connectingSocket?.close() }
        connectingSocket = null
        stopListenerOnly()
        closeActiveSessionOnly()
    }
}
