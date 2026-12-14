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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sahil.offlinemessenger.bluetooth.BluetoothConnectionState
import com.sahil.offlinemessenger.bluetooth.DiscoveredBluetoothPeer
import com.sahil.offlinemessenger.bluetooth.SahilBluetoothProtocol
import com.sahil.offlinemessenger.data.local.FamilyMemberSummary
import com.sahil.offlinemessenger.ui.theme.HairlineSlate
import com.sahil.offlinemessenger.ui.theme.PureWhite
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
    onStopTransport: () -> Unit,
    onConnectPeerToMember: (memberId: Long, address: String) -> Unit
) {
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshPermissions()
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
                            text = "Bluetooth Nearby Architecture",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "RFCOMM Local Transport · Zero Internet",
                            style = MaterialTheme.typography.labelMedium,
                            color = PureWhite.copy(alpha = 0.85f)
                        )
                    }
                }
            )
        }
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
                            is BluetoothConnectionState.Offline -> "Offline · Local Device Only"
                            is BluetoothConnectionState.AdapterUnavailableOrDisabled ->
                                "Bluetooth radio unavailable or turned off"
                            is BluetoothConnectionState.PermissionRequired ->
                                "Bluetooth permission required"
                            is BluetoothConnectionState.ListeningForFamilyPeers ->
                                "Listening for nearby family peers (RFCOMM)"
                            is BluetoothConnectionState.Connecting ->
                                "Connecting to ${bluetoothState.peerName}..."
                            is BluetoothConnectionState.Connected ->
                                "Connected to ${bluetoothState.peerName} (${bluetoothState.address})"
                            is BluetoothConnectionState.Error ->
                                "Error: ${bluetoothState.message}"
                        }
                        Text(
                            text = statusLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = SahilRoyalBlue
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
                                            Manifest.permission.BLUETOOTH_ADMIN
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
                            OutlinedButton(onClick = onStopTransport) {
                                Text("Stop")
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Paired Bluetooth Devices (${pairedPeers.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = SlateInk
                )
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
                    val firstMember = familySummaries.firstOrNull()?.member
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
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = peer.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = SlateInk
                                )
                                Text(
                                    text = peer.address,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = SlateMuted
                                )
                            }
                            if (firstMember != null) {
                                Button(
                                    onClick = { onConnectPeerToMember(firstMember.id, peer.address) },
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
