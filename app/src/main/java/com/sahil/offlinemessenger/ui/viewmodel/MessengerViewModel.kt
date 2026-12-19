package com.sahil.offlinemessenger.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.sahil.offlinemessenger.bluetooth.BluetoothConnectionState
import com.sahil.offlinemessenger.bluetooth.BluetoothTransport
import com.sahil.offlinemessenger.bluetooth.DiscoveredBluetoothPeer
import com.sahil.offlinemessenger.data.local.ChatMessageEntity
import com.sahil.offlinemessenger.data.local.FamilyMemberEntity
import com.sahil.offlinemessenger.data.local.FamilyMemberSummary
import com.sahil.offlinemessenger.data.repository.FamilyMessengerRules
import com.sahil.offlinemessenger.data.repository.MemberMutationResult
import com.sahil.offlinemessenger.data.repository.OfflineMessengerRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HomeUiState(
    val familySummaries: List<FamilyMemberSummary> = emptyList(),
    val bluetoothState: BluetoothConnectionState = BluetoothConnectionState.Offline,
    val totalQueuedUndelivered: Int = 0,
    val canAddMoreMembers: Boolean = true,
    val canRemoveMembers: Boolean = true,
    val feedbackMessage: String? = null
)

data class ChatUiState(
    val member: FamilyMemberEntity? = null,
    val messages: List<ChatMessageEntity> = emptyList(),
    val bluetoothState: BluetoothConnectionState = BluetoothConnectionState.Offline,
    val isLinkedToActiveBluetoothPeer: Boolean = false
)

class MessengerViewModel(
    private val repository: OfflineMessengerRepository,
    private val bluetoothTransport: BluetoothTransport
) : ViewModel() {

    private val _feedbackMessage = MutableStateFlow<String?>(null)
    private val _selectedMemberId = MutableStateFlow<Long?>(null)

    val pairedPeers: StateFlow<List<DiscoveredBluetoothPeer>> =
        bluetoothTransport.pairedFamilyPeers

    val nearbyPeers: StateFlow<List<DiscoveredBluetoothPeer>> =
        bluetoothTransport.nearbyPeers

    val isDiscovering: StateFlow<Boolean> =
        bluetoothTransport.isDiscovering

    val isListening: StateFlow<Boolean> =
        bluetoothTransport.isListening

    val isDiscoverable: StateFlow<Boolean> =
        bluetoothTransport.isDiscoverable

    val localDeviceName: StateFlow<String> =
        bluetoothTransport.localDeviceName

    val missingPermissions: StateFlow<List<String>> =
        bluetoothTransport.missingPermissions

    val statusNotice: StateFlow<String?> =
        bluetoothTransport.statusNotice

    val bluetoothState: StateFlow<BluetoothConnectionState> =
        bluetoothTransport.connectionState

    val homeUiState: StateFlow<HomeUiState> = combine(
        repository.observeFamilySummaries(),
        bluetoothTransport.connectionState,
        _feedbackMessage
    ) { summaries, btState, feedback ->
        HomeUiState(
            familySummaries = summaries,
            bluetoothState = btState,
            totalQueuedUndelivered = summaries.sumOf { it.queuedUndeliveredCount },
            canAddMoreMembers = summaries.size < FamilyMessengerRules.MAX_FAMILY_MEMBERS,
            canRemoveMembers = summaries.size > FamilyMessengerRules.MIN_FAMILY_MEMBERS,
            feedbackMessage = feedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState()
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val chatUiState: StateFlow<ChatUiState> = _selectedMemberId
        .flatMapLatest { memberId ->
            if (memberId == null) {
                flowOf(ChatUiState(bluetoothState = bluetoothTransport.connectionState.value))
            } else {
                combine(
                    repository.observeMember(memberId),
                    repository.observeMessages(memberId),
                    bluetoothTransport.connectionState
                ) { member, messages, btState ->
                    val linked = btState is BluetoothConnectionState.Connected &&
                        member?.bluetoothAddress != null &&
                        member.bluetoothAddress.equals(btState.address, ignoreCase = true)
                    ChatUiState(
                        member = member,
                        messages = messages,
                        bluetoothState = btState,
                        isLinkedToActiveBluetoothPeer = linked
                    )
                }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = ChatUiState()
        )

    fun selectMemberForChat(memberId: Long) {
        _selectedMemberId.value = memberId
        repository.setActiveChatMember(memberId)
    }

    fun addFamilyMember(name: String, relation: String) {
        viewModelScope.launch {
            when (val result = repository.addFamilyMember(name, relation)) {
                is MemberMutationResult.Success -> _feedbackMessage.value = null
                is MemberMutationResult.Rejected -> _feedbackMessage.value = result.reason
            }
        }
    }

    fun removeFamilyMember(memberId: Long) {
        viewModelScope.launch {
            when (val result = repository.removeFamilyMember(memberId)) {
                is MemberMutationResult.Success -> _feedbackMessage.value = null
                is MemberMutationResult.Rejected -> _feedbackMessage.value = result.reason
            }
        }
    }

    fun sendMessage(memberId: Long, text: String) {
        viewModelScope.launch {
            repository.sendMessage(memberId, text)
        }
    }

    fun clearFeedback() {
        _feedbackMessage.value = null
    }

    fun refreshBluetooth() {
        bluetoothTransport.refreshRadioAndPermissions()
    }

    fun startBluetoothListener() {
        bluetoothTransport.startListeningServer()
    }

    fun startNearbyDiscovery() {
        bluetoothTransport.startDiscovery()
    }

    fun stopNearbyDiscovery() {
        bluetoothTransport.stopDiscovery()
    }

    fun pairWithDevice(address: String) {
        bluetoothTransport.pairWithDevice(address)
    }

    fun clearBluetoothNotice() {
        bluetoothTransport.clearStatusNotice()
    }

    fun disconnectBluetoothPeer() {
        bluetoothTransport.disconnectActivePeer()
    }

    fun stopBluetoothTransport() {
        bluetoothTransport.stopTransport()
    }

    fun connectToPairedPeer(memberId: Long, address: String) {
        viewModelScope.launch {
            repository.linkBluetoothAddress(memberId, address)
            bluetoothTransport.connectToPeer(address)
        }
    }

    fun linkActivePeerToMember(memberId: Long, address: String) {
        viewModelScope.launch {
            repository.linkBluetoothAddress(memberId, address)
            repository.flushQueuedMessagesIfConnected(memberId)
        }
    }

    fun flushQueuedForMember(memberId: Long) {
        viewModelScope.launch {
            repository.flushQueuedMessagesIfConnected(memberId)
        }
    }

    class Factory(
        private val repository: OfflineMessengerRepository,
        private val bluetoothTransport: BluetoothTransport
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MessengerViewModel(repository, bluetoothTransport) as T
        }
    }
}
