package com.sahil.offlinemessenger.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BluetoothDisabled
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sahil.offlinemessenger.bluetooth.BluetoothConnectionState
import com.sahil.offlinemessenger.data.local.FamilyMemberSummary
import com.sahil.offlinemessenger.ui.theme.ConnectedTealBg
import com.sahil.offlinemessenger.ui.theme.ConnectedTealInk
import com.sahil.offlinemessenger.ui.theme.HairlineSlate
import com.sahil.offlinemessenger.ui.theme.OfflineAmberBg
import com.sahil.offlinemessenger.ui.theme.OfflineAmberInk
import com.sahil.offlinemessenger.ui.theme.PureWhite
import com.sahil.offlinemessenger.ui.theme.SahilDeepBlue
import com.sahil.offlinemessenger.ui.theme.SahilIceBlue
import com.sahil.offlinemessenger.ui.theme.SahilRoyalBlue
import com.sahil.offlinemessenger.ui.theme.SlateInk
import com.sahil.offlinemessenger.ui.theme.SlateMuted
import com.sahil.offlinemessenger.ui.theme.SoftCanvas
import com.sahil.offlinemessenger.ui.viewmodel.HomeUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    onOpenChat: (Long) -> Unit,
    onOpenBluetoothArchitecture: () -> Unit,
    onAddMember: (name: String, relation: String) -> Unit,
    onRemoveMember: (Long) -> Unit,
    onDismissFeedback: () -> Unit
) {
    var showAddDialog by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = SoftCanvas,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SahilRoyalBlue,
                    titleContentColor = PureWhite,
                    actionIconContentColor = PureWhite
                ),
                title = {
                    Column {
                        Text(
                            text = "Sahil Offline Messenger",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Local Family Messaging · No Cloud",
                            style = MaterialTheme.typography.labelMedium,
                            color = PureWhite.copy(alpha = 0.84f)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenBluetoothArchitecture) {
                        Icon(
                            imageVector = Icons.Outlined.Bluetooth,
                            contentDescription = "Bluetooth Architecture"
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            if (state.canAddMoreMembers) {
                FloatingActionButton(
                    onClick = { showAddDialog = true },
                    containerColor = SahilRoyalBlue,
                    contentColor = PureWhite
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "Add family member"
                    )
                }
            }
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
                OfflineConnectionCard(
                    bluetoothState = state.bluetoothState,
                    queuedUndeliveredCount = state.totalQueuedUndelivered,
                    onOpenBluetooth = onOpenBluetoothArchitecture
                )
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Family Members (${state.familySummaries.size}/5)",
                        style = MaterialTheme.typography.titleMedium,
                        color = SlateInk
                    )
                    Text(
                        text = "2–5 local users",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateMuted
                    )
                }
            }

            if (state.feedbackMessage != null) {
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
                                text = state.feedbackMessage,
                                color = OfflineAmberInk,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onDismissFeedback) {
                                Text("OK", color = OfflineAmberInk)
                            }
                        }
                    }
                }
            }

            items(state.familySummaries, key = { it.member.id }) { summary ->
                FamilyMemberRowCard(
                    summary = summary,
                    canRemove = state.canRemoveMembers,
                    onClick = { onOpenChat(summary.member.id) },
                    onRemove = { onRemoveMember(summary.member.id) }
                )
            }
        }
    }

    if (showAddDialog) {
        AddFamilyMemberDialog(
            onDismiss = { showAddDialog = false },
            onConfirm = { name, relation ->
                onAddMember(name, relation)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun OfflineConnectionCard(
    bluetoothState: BluetoothConnectionState,
    queuedUndeliveredCount: Int,
    onOpenBluetooth: () -> Unit
) {
    val isConnected = bluetoothState is BluetoothConnectionState.Connected
    val badgeBg = if (isConnected) ConnectedTealBg else OfflineAmberBg
    val badgeInk = if (isConnected) ConnectedTealInk else OfflineAmberInk
    val statusHeadline = when (bluetoothState) {
        is BluetoothConnectionState.Connected -> "Bluetooth Linked · ${bluetoothState.peerName}"
        is BluetoothConnectionState.ListeningForFamilyPeers -> "Offline · Listening via RFCOMM"
        is BluetoothConnectionState.Connecting -> "Connecting to ${bluetoothState.peerName}..."
        is BluetoothConnectionState.Reconnecting ->
            "Reconnecting to ${bluetoothState.peerName} (${bluetoothState.attempt}/${bluetoothState.maxAttempts})..."
        is BluetoothConnectionState.PermissionRequired -> "Offline · Bluetooth permission needed"
        is BluetoothConnectionState.AdapterUnavailableOrDisabled -> "Offline · Bluetooth radio off"
        is BluetoothConnectionState.Error -> "Offline · ${bluetoothState.message}"
        is BluetoothConnectionState.Offline -> "Offline · Local Device Only"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = PureWhite),
        border = BorderStroke(1.dp, HairlineSlate),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(badgeBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isConnected) Icons.Outlined.Bluetooth else Icons.Outlined.WifiOff,
                        contentDescription = null,
                        tint = badgeInk,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = statusHeadline,
                        style = MaterialTheme.typography.titleMedium,
                        color = SlateInk
                    )
                    Text(
                        text = if (isConnected) {
                            "Direct nearby Bluetooth RFCOMM session active."
                        } else {
                            "No server or cloud. Sent messages are saved locally as Not Delivered until a Bluetooth link opens."
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Schedule,
                        contentDescription = null,
                        tint = SlateMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "$queuedUndeliveredCount queued locally",
                        style = MaterialTheme.typography.labelMedium,
                        color = SlateMuted
                    )
                }
                OutlinedButton(
                    onClick = onOpenBluetooth,
                    border = BorderStroke(1.dp, SahilRoyalBlue.copy(alpha = 0.35f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.BluetoothDisabled,
                        contentDescription = null,
                        tint = SahilRoyalBlue,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Bluetooth Link",
                        style = MaterialTheme.typography.labelMedium,
                        color = SahilRoyalBlue
                    )
                }
            }
        }
    }
}

@Composable
private fun FamilyMemberRowCard(
    summary: FamilyMemberSummary,
    canRemove: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit
) {
    val member = summary.member
    val timeLabel = summary.lastMessageTimestampMillis?.let {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(it))
    } ?: ""

    Card(
        colors = CardDefaults.cardColors(containerColor = PureWhite),
        border = BorderStroke(1.dp, HairlineSlate),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(SahilIceBlue),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = member.displayName.take(1).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    color = SahilDeepBlue,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${member.displayName} · ${member.relationLabel}",
                        style = MaterialTheme.typography.titleMedium,
                        color = SlateInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (timeLabel.isNotEmpty()) {
                        Text(
                            text = timeLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = SlateMuted
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = summary.lastMessageBody ?: "No local messages yet. Tap to write a note.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SlateMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (summary.queuedUndeliveredCount > 0) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${summary.queuedUndeliveredCount} saved locally · Not delivered",
                        style = MaterialTheme.typography.labelMedium,
                        color = OfflineAmberInk
                    )
                }
            }

            if (canRemove) {
                IconButton(onClick = onRemove) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Remove ${member.displayName}",
                        tint = SlateMuted
                    )
                }
            } else {
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = SlateMuted
                )
            }
        }
    }
}

@Composable
private fun AddFamilyMemberDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, relation: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var relation by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PureWhite,
        title = { Text("Add Family Member", color = SlateInk) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Store up to 5 local family profiles on this device.",
                    style = MaterialTheme.typography.labelMedium,
                    color = SlateMuted
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = relation,
                    onValueChange = { relation = it },
                    label = { Text("Relation (e.g. Aunt, Cousin)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, relation) },
                enabled = name.trim().isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = SahilRoyalBlue)
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
