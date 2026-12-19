package com.sahil.offlinemessenger.ui.screens

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sahil.offlinemessenger.bluetooth.BluetoothConnectionState
import com.sahil.offlinemessenger.bluetooth.BluetoothPermissionHelper
import com.sahil.offlinemessenger.bluetooth.DiscoveredBluetoothPeer
import com.sahil.offlinemessenger.bluetooth.PeerBondStatus
import com.sahil.offlinemessenger.bluetooth.SahilBluetoothProtocol
import com.sahil.offlinemessenger.data.local.FamilyMemberSummary
import com.sahil.offlinemessenger.ui.theme.ConnectedTealInk
import com.sahil.offlinemessenger.ui.theme.HairlineSlate
import com.sahil.offlinemessenger.ui.theme.OfflineAmberBg
import com.sahil.offlinemessenger.ui.theme.OfflineAmberInk
import com.sahil.offlinemessenger.ui.theme.PureWhite
import com.sahil.offlinemessenger.ui.theme.SahilIceBlue
import com.sahil.offlinemessenger.ui.theme.SahilRoyalBlue
import com.sahil.offlinemessenger.ui.theme.SlateInk
import com.sahil.offlinemessenger.ui.theme.SlateMuted
import com.sahil.offlinemessenger.ui.theme.SoftCanvas

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BluetoothArchitectureScreen(
    bluetoothState: BluetoothConnectionState,
    pairedPeers: List<DiscoveredBluetoothPeer>,
    nearbyPeers: List<DiscoveredBluetoothPeer>,
    isDiscovering: Boolean,
    isListening: Boolean,
    isDiscoverable: Boolean,
    localDeviceName: String,
    missingPermissions: List<String>,
    statusNotice: String?,
    familySummaries: List<FamilyMemberSummary>,
    onBack: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onStartListening: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onPairWithDevice: (address: String) -> Unit,
    onDismissNotice: () -> Unit,
    onDisconnectPeer: () -> Unit,
    onStopTransport: () -> Unit,
    onConnectPeerToMember: (memberId: Long, address: String) -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshPermissions()
    }

    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshPermissions()
    }

    val discoverableLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshPermissions()
    }

    var selectedMemberId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(familySummaries) {
        if (selectedMemberId == null || familySummaries.none { it.member.id == selectedMemberId }) {
            selectedMemberId = familySummaries.firstOrNull()?.member?.id
        }
    }

    val openSystemBluetoothSettings: () -> Unit = {
        runCatching {
            val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    val requestEnableBluetooth: () -> Unit = {
        runCatching {
            enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }.onFailure {
            openSystemBluetoothSettings()
        }
    }

    val requestMakeDiscoverable: () -> Unit = {
        runCatching {
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                putExtra(
                    BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION,
                    SahilBluetoothProtocol.DISCOVERABLE_DURATION_SECONDS
                )
            }
            discoverableLauncher.launch(intent)
        }.onFailure {
            openSystemBluetoothSettings()
        }
    }

    Scaffold(
        containerColor = SoftCanvas,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SahilRoyalBlue,
                    titleContentColor = PureWhite,
                    navigationIconContentColor = PureWhite
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Bluetooth Nearby Settings",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "RFCOMM Discovery, Listening & Peer Linking",
                            style = MaterialTheme.typography.labelMedium,
                            color = PureWhite.copy(alpha = 0.85f)
                        )
                    }
                }
            )
        },
        bottomBar = bottomBar
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = PureWhite),
                    border = BorderStroke(1.dp, HairlineSlate),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Transport Status",
                            style = MaterialTheme.typography.titleMedium,
                            color = SlateInk
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val statusLabel = when (bluetoothState) {
                            is BluetoothConnectionState.Offline ->
                                "Offline · Local Device Only (Not Listening)"
                            is BluetoothConnectionState.AdapterUnavailable ->
                                "No Bluetooth hardware detected on this device"
                            is BluetoothConnectionState.BluetoothDisabled ->
                                "Bluetooth is turned OFF — tap Turn On Bluetooth"
                            is BluetoothConnectionState.PermissionRequired ->
                                "Bluetooth permission required — tap Grant Permissions"
                            is BluetoothConnectionState.ListeningForFamilyPeers ->
                                "Listening for incoming RFCOMM connections (Ready to receive)"
                            is BluetoothConnectionState.Connecting ->
                                "Connecting RFCOMM to ${bluetoothState.peerName} (${bluetoothState.address})..."
                            is BluetoothConnectionState.Reconnecting ->
                                "Reconnecting to ${bluetoothState.peerName} (Attempt ${bluetoothState.attempt}/${bluetoothState.maxAttempts}): ${bluetoothState.reason}"
                            is BluetoothConnectionState.Connected ->
                                "Connected to ${bluetoothState.peerName} (${bluetoothState.address}) · Live RFCOMM Messaging"
                            is BluetoothConnectionState.Error ->
                                "Error: ${bluetoothState.message}"
                        }
                        val statusColor = when (bluetoothState) {
                            is BluetoothConnectionState.Connected -> ConnectedTealInk
                            is BluetoothConnectionState.Error,
                            is BluetoothConnectionState.PermissionRequired,
                            is BluetoothConnectionState.BluetoothDisabled,
                            is BluetoothConnectionState.AdapterUnavailable,
                            is BluetoothConnectionState.Reconnecting -> OfflineAmberInk
                            else -> SahilRoyalBlue
                        }
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = statusColor
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "This Phone: $localDeviceName" + if (isDiscoverable) " · Visible to nearby phones" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateInk
                        )
                        Text(
                            text = "Service UUID: ${SahilBluetoothProtocol.SERVICE_UUID}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateMuted
                        )
                        if (missingPermissions.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Missing permissions: ${missingPermissions.joinToString { it.substringAfterLast('.') }}",
                                style = MaterialTheme.typography.labelMedium,
                                color = OfflineAmberInk
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    permissionLauncher.launch(
                                        BluetoothPermissionHelper.currentRequiredPermissions()
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = SahilRoyalBlue)
                            ) {
                                Text("Grant Permissions")
                            }

                            if (bluetoothState is BluetoothConnectionState.BluetoothDisabled) {
                                Button(
                                    onClick = requestEnableBluetooth,
                                    colors = ButtonDefaults.buttonColors(containerColor = SahilRoyalBlue)
                                ) {
                                    Text("Turn On Bluetooth")
                                }
                            }

                            OutlinedButton(onClick = onStartListening) {
                                Text(if (isListening) "Listening Active" else "Start Listening")
                            }

                            if (isDiscovering) {
                                OutlinedButton(onClick = onStopDiscovery) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = SahilRoyalBlue
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Stop Search")
                                }
                            } else {
                                OutlinedButton(onClick = onStartDiscovery) {
                                    Text("Search Nearby Devices")
                                }
                            }

                            OutlinedButton(onClick = requestMakeDiscoverable) {
                                Text(if (isDiscoverable) "Visible (Active)" else "Make Visible (5m)")
                            }

                            OutlinedButton(onClick = openSystemBluetoothSettings) {
                                Text("Phone BT Settings")
                            }

                            if (bluetoothState is BluetoothConnectionState.Connected ||
                                bluetoothState is BluetoothConnectionState.Connecting ||
                                bluetoothState is BluetoothConnectionState.Reconnecting
                            ) {
                                OutlinedButton(onClick = onDisconnectPeer) {
                                    Text("Disconnect Peer")
                                }
                            }

                            OutlinedButton(onClick = onStopTransport) {
                                Text("Stop")
                            }
                        }
                    }
                }
            }

            if (statusNotice != null) {
                item {
                    Surface(
                        color = OfflineAmberBg,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = statusNotice,
                                color = OfflineAmberInk,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissNotice) {
                                Text("OK", color = OfflineAmberInk)
                            }
                        }
                    }
                }
            }

            if (familySummaries.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = PureWhite),
                        border = BorderStroke(1.dp, HairlineSlate),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "Link Target Family Member",
                                style = MaterialTheme.typography.titleMedium,
                                color = SlateInk
                            )
                            Text(
                                text = "Choose which family chat binds to the phone you connect.",
                                style = MaterialTheme.typography.labelMedium,
                                color = SlateMuted
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                familySummaries.forEach { summary ->
                                    val selected = summary.member.id == selectedMemberId
                                    FilterChip(
                                        selected = selected,
                                        onClick = { selectedMemberId = summary.member.id },
                                        label = { Text(summary.member.displayName) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = SahilIceBlue,
                                            selectedLabelColor = SahilRoyalBlue
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Column {
                    Text(
                        text = "Nearby Discovered Devices (${nearbyPeers.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = SlateInk
                    )
                    Text(
                        text = "On the receiving phone tap Make Visible (5m) and Start Listening, then tap Search Nearby Devices here.",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateMuted
                    )
                }
            }

            if (nearbyPeers.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = PureWhite),
                        border = BorderStroke(1.dp, HairlineSlate),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (isDiscovering) {
                                "Scanning nearby Classic Bluetooth devices..."
                            } else {
                                "No nearby devices scanned yet. Tap Search Nearby Devices to find OPPO A38, Infinix Smart 10 Plus, or another phone in range."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateMuted,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(nearbyPeers, key = { "nearby_${it.address}" }) { peer ->
                    val targetMemberId = selectedMemberId ?: familySummaries.firstOrNull()?.member?.id
                    PeerDeviceRowCard(
                        peer = peer,
                        bluetoothState = bluetoothState,
                        targetMemberId = targetMemberId,
                        onPair = { onPairWithDevice(peer.address) },
                        onConnect = { id -> onConnectPeerToMember(id, peer.address) },
                        onDisconnect = onDisconnectPeer
                    )
                }
            }

            item {
                Column {
                    Text(
                        text = "Paired Bluetooth Devices (${pairedPeers.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = SlateInk
                    )
                    Text(
                        text = "Pairing in Android settings does not open messaging. Tap Connect while Sahil Offline Messenger is open and listening on the other phone.",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateMuted
                    )
                }
            }

            if (pairedPeers.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = PureWhite),
                        border = BorderStroke(1.dp, HairlineSlate),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No paired devices found yet. Use Search Nearby Devices above to discover & connect directly, or pair once in Phone BT Settings.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateMuted,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(pairedPeers, key = { "paired_${it.address}" }) { peer ->
                    val targetMemberId = selectedMemberId ?: familySummaries.firstOrNull()?.member?.id
                    PeerDeviceRowCard(
                        peer = peer,
                        bluetoothState = bluetoothState,
                        targetMemberId = targetMemberId,
                        onPair = { onPairWithDevice(peer.address) },
                        onConnect = { id -> onConnectPeerToMember(id, peer.address) },
                        onDisconnect = onDisconnectPeer
                    )
                }
            }
        }
    }
}

@Composable
private fun PeerDeviceRowCard(
    peer: DiscoveredBluetoothPeer,
    bluetoothState: BluetoothConnectionState,
    targetMemberId: Long?,
    onPair: () -> Unit,
    onConnect: (Long) -> Unit,
    onDisconnect: () -> Unit
) {
    val isPeerActivelyConnected =
        bluetoothState is BluetoothConnectionState.Connected &&
            bluetoothState.address.equals(peer.address, ignoreCase = true)

    val subtitle = buildString {
        append(peer.address)
        when {
            isPeerActivelyConnected -> append(" · RFCOMM connected")
            peer.bondStatus == PeerBondStatus.BONDING -> append(" · Pairing...")
            peer.isPaired -> append(" · Paired only (Not connected)")
            else -> append(" · Nearby (Unpaired)")
        }
        if (peer.rssi != null) {
            append(" · ${peer.rssi} dBm")
        }
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = PureWhite),
        border = BorderStroke(1.dp, HairlineSlate),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = SlateInk
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isPeerActivelyConnected) ConnectedTealInk else SlateMuted
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (isPeerActivelyConnected) {
                    OutlinedButton(
                        onClick = onDisconnect,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("Disconnect")
                    }
                } else {
                    if (!peer.isPaired && peer.bondStatus != PeerBondStatus.BONDING) {
                        OutlinedButton(
                            onClick = onPair,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text("Pair")
                        }
                    }
                    if (targetMemberId != null) {
                        Button(
                            onClick = { onConnect(targetMemberId) },
                            colors = ButtonDefaults.buttonColors(containerColor = SahilRoyalBlue),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Connect")
                        }
                    }
                }
            }
        }
    }
}
