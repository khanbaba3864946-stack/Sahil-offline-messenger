package com.sahil.offlinemessenger.ui.screens

import android.Manifest
import android.os.Build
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sahil.offlinemessenger.bluetooth.BluetoothConnectionState
import com.sahil.offlinemessenger.bluetooth.DiscoveredBluetoothPeer
import com.sahil.offlinemessenger.bluetooth.SahilBluetoothProtocol
import com.sahil.offlinemessenger.data.local.FamilyMemberSummary
import com.sahil.offlinemessenger.ui.theme.ConnectedTealInk
import com.sahil.offlinemessenger.ui.theme.HairlineSlate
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
    familySummaries: List<FamilyMemberSummary>,
    onBack: () -> Unit,
    onRefreshPermissions: () -> Unit,
    onStartListening: () -> Unit,
    onDisconnectPeer: () -> Unit,
    onStopTransport: () -> Unit,
    onConnectPeerToMember: (memberId: Long, address: String) -> Unit,
    bottomBar: @Composable () -> Unit = {}
) {
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshPermissions()
    }

    var selectedMemberId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(familySummaries) {
        if (selectedMemberId == null || familySummaries.none { it.member.id == selectedMemberId }) {
            selectedMemberId = familySummaries.firstOrNull()?.member?.id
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
                            text = "RFCOMM Diagnostics & Peer Linking",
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
                            is BluetoothConnectionState.AdapterUnavailableOrDisabled ->
                                "Bluetooth radio unavailable or turned off"
                            is BluetoothConnectionState.PermissionRequired ->
                                "Bluetooth permission required — tap Grant & Refresh"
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
                            is BluetoothConnectionState.AdapterUnavailableOrDisabled,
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
                            text = "Service UUID: ${SahilBluetoothProtocol.SERVICE_UUID}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateMuted
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        arrayOf(
                                            Manifest.permission.BLUETOOTH_SCAN,
                                            Manifest.permission.BLUETOOTH_CONNECT,
                                            Manifest.permission.BLUETOOTH_ADVERTISE
                                        )
                                    } else {
                                        arrayOf(
                                            Manifest.permission.BLUETOOTH,
                                            Manifest.permission.BLUETOOTH_ADMIN,
                                            Manifest.permission.ACCESS_FINE_LOCATION
                                        )
                                    }
                                    permissionLauncher.launch(permissions)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = SahilRoyalBlue)
                            ) {
                                Text("Grant & Refresh")
                            }
                            OutlinedButton(onClick = onStartListening) {
                                Text("Listen RFCOMM")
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
                                text = "Choose which family chat binds to the paired phone you connect.",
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
                        text = "Paired Bluetooth Devices (${pairedPeers.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = SlateInk
                    )
                    Text(
                        text = "Pairing in Android settings does not open messaging. Tap Connect while Sahil Offline Messenger is open on the other phone.",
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
                            text = "No paired devices detected or Bluetooth permission/radio is disabled. Messages remain queued safely in local Room storage.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateMuted,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(pairedPeers, key = { it.address }) { peer ->
                    val targetMemberId = selectedMemberId ?: familySummaries.firstOrNull()?.member?.id
                    val isPeerActivelyConnected =
                        bluetoothState is BluetoothConnectionState.Connected &&
                            bluetoothState.address.equals(peer.address, ignoreCase = true)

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
                                    text = if (isPeerActivelyConnected) {
                                        "${peer.address} · RFCOMM connected"
                                    } else {
                                        "${peer.address} · Paired only (Not connected)"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isPeerActivelyConnected) ConnectedTealInk else SlateMuted
                                )
                            }
                            if (isPeerActivelyConnected) {
                                OutlinedButton(onClick = onDisconnectPeer) {
                                    Text("Disconnect")
                                }
                            } else if (targetMemberId != null) {
                                Button(
                                    onClick = { onConnectPeerToMember(targetMemberId, peer.address) },
                                    colors = ButtonDefaults.buttonColors(containerColor = SahilRoyalBlue)
                                ) {
                                    Text("Connect")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
