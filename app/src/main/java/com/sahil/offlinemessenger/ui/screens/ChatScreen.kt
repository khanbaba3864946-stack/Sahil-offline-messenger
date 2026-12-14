package com.sahil.offlinemessenger.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.sahil.offlinemessenger.bluetooth.BluetoothConnectionState
import com.sahil.offlinemessenger.data.local.ChatMessageEntity
import com.sahil.offlinemessenger.data.local.DeliveryStatus
import com.sahil.offlinemessenger.ui.theme.HairlineSlate
import com.sahil.offlinemessenger.ui.theme.OfflineAmberBg
import com.sahil.offlinemessenger.ui.theme.OfflineAmberInk
import com.sahil.offlinemessenger.ui.theme.PureWhite
import com.sahil.offlinemessenger.ui.theme.SahilIceBlue
import com.sahil.offlinemessenger.ui.theme.SahilIceBorder
import com.sahil.offlinemessenger.ui.theme.SahilRoyalBlue
import com.sahil.offlinemessenger.ui.theme.SlateInk
import com.sahil.offlinemessenger.ui.theme.SlateMuted
import com.sahil.offlinemessenger.ui.theme.SoftCanvas
import com.sahil.offlinemessenger.ui.viewmodel.ChatUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    onBack: () -> Unit,
    onOpenBluetooth: () -> Unit,
    onLinkActivePeer: (address: String) -> Unit,
    onSendMessage: (String) -> Unit
) {
    var draft by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    val submitDraft: () -> Unit = {
        val trimmed = draft.trim()
        if (trimmed.isNotEmpty()) {
            onSendMessage(trimmed)
            draft = ""
        }
    }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    val btState = state.bluetoothState
    val topBarSubtitle = when {
        state.isLinkedToActiveBluetoothPeer && btState is BluetoothConnectionState.Connected ->
            "Connected via Bluetooth (${btState.peerName}) · Offline Link"
        btState is BluetoothConnectionState.Connecting ->
            "Connecting RFCOMM to ${btState.peerName}..."
        btState is BluetoothConnectionState.Reconnecting ->
            "Reconnecting RFCOMM (${btState.attempt}/${btState.maxAttempts})..."
        btState is BluetoothConnectionState.ListeningForFamilyPeers ->
            "Listening RFCOMM · Saved locally until peer connects"
        else ->
            "Offline · Local storage only"
    }

    Scaffold(
        containerColor = SoftCanvas,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SahilRoyalBlue,
                    titleContentColor = PureWhite,
                    navigationIconContentColor = PureWhite,
                    actionIconContentColor = PureWhite
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back to family list"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = state.member?.displayName ?: "Family Chat",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = topBarSubtitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = PureWhite.copy(alpha = 0.85f)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenBluetooth) {
                        Icon(
                            imageVector = Icons.Outlined.Bluetooth,
                            contentDescription = "Bluetooth connection status"
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                color = PureWhite,
                tonalElevation = 0.dp,
                border = BorderStroke(1.dp, HairlineSlate)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = {
                            Text(
                                text = if (state.isLinkedToActiveBluetoothPeer) {
                                    "Message over Bluetooth..."
                                } else {
                                    "Write offline note (saved locally)..."
                                }
                            )
                        },
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitDraft() }),
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = SahilRoyalBlue,
                            unfocusedBorderColor = HairlineSlate,
                            focusedContainerColor = SoftCanvas,
                            unfocusedContainerColor = SoftCanvas
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = submitDraft,
                        enabled = draft.trim().isNotEmpty(),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (draft.trim().isNotEmpty()) SahilRoyalBlue else HairlineSlate
                            )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "Send message",
                            tint = PureWhite
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!state.isLinkedToActiveBluetoothPeer) {
                Surface(
                    color = OfflineAmberBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (btState is BluetoothConnectionState.Connected) {
                                Icons.Outlined.Bluetooth
                            } else {
                                Icons.Outlined.WifiOff
                            },
                            contentDescription = null,
                            tint = OfflineAmberInk,
                            modifier = Modifier.size(16.dp)
                        )
                        val bannerText = when (btState) {
                            is BluetoothConnectionState.Connected ->
                                "Bluetooth connected to ${btState.peerName}, but this chat is not linked to that peer yet."
                            is BluetoothConnectionState.Reconnecting ->
                                "Reconnecting to ${btState.peerName} (${btState.attempt}/${btState.maxAttempts}). Messages sent now stay queued locally."
                            else ->
                                "No Bluetooth peer link. Messages sent now stay on this phone and are marked Not Delivered."
                        }
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.labelMedium,
                            color = OfflineAmberInk,
                            modifier = Modifier.weight(1f)
                        )
                        if (btState is BluetoothConnectionState.Connected && btState.address.isNotBlank()) {
                            androidx.compose.material3.TextButton(
                                onClick = { onLinkActivePeer(btState.address) }
                            ) {
                                Text("Link Peer", color = SahilRoyalBlue)
                            }
                        }
                    }
                }
            }

            if (state.messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No local messages with ${state.member?.displayName ?: "this family member"} yet. Type below to send over Bluetooth or queue locally.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SlateMuted
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(state.messages, key = { it.id }) { message ->
                        MessageBubbleRow(message = message)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubbleRow(message: ChatMessageEntity) {
    val isOutgoing = message.isFromLocalUser
    val bubbleShape = if (isOutgoing) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 4.dp, bottomEnd = 18.dp)
    }

    val timeText = remember(message.timestampMillis) {
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(message.timestampMillis))
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isOutgoing) SahilRoyalBlue else PureWhite,
            shape = bubbleShape,
            border = if (isOutgoing) null else BorderStroke(1.dp, SahilIceBorder),
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    text = message.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isOutgoing) PureWhite else SlateInk
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isOutgoing) PureWhite.copy(alpha = 0.78f) else SlateMuted
                    )
                    if (isOutgoing) {
                        val isDelivered =
                            message.deliveryStatus == DeliveryStatus.DELIVERED_VIA_BLUETOOTH
                        Icon(
                            imageVector = if (isDelivered) {
                                Icons.Outlined.DoneAll
                            } else {
                                Icons.Outlined.Schedule
                            },
                            contentDescription = null,
                            tint = if (isDelivered) PureWhite else SahilIceBlue,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = message.deliveryStatus.displayLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isOutgoing) PureWhite.copy(alpha = 0.9f) else SlateMuted
                        )
                    }
                }
            }
        }
    }
}
