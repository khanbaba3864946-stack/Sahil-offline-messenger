package com.sahil.offlinemessenger.data.repository

import com.sahil.offlinemessenger.bluetooth.BluetoothConnectionState
import com.sahil.offlinemessenger.bluetooth.BluetoothTransport
import com.sahil.offlinemessenger.data.local.ChatMessageEntity
import com.sahil.offlinemessenger.data.local.DeliveryStatus
import com.sahil.offlinemessenger.data.local.FamilyMemberEntity
import com.sahil.offlinemessenger.data.local.FamilyMemberSummary
import com.sahil.offlinemessenger.data.local.MessengerDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

sealed interface MemberMutationResult {
    data object Success : MemberMutationResult
    data class Rejected(val reason: String) : MemberMutationResult
}

sealed interface IncomingMemberResolution {
    data class UseExisting(val member: FamilyMemberEntity, val needsAddressBind: Boolean) : IncomingMemberResolution
    data class CreatePeerMember(val displayName: String, val address: String) : IncomingMemberResolution
    data object NoMembersAvailable : IncomingMemberResolution
}

/**
 * Pure domain rules for Sahil Offline Messenger:
 * - Family group strictly holds between 2 and 5 users.
 * - Offline messages are never marked delivered without a real connected link.
 * - Incoming Bluetooth packets resolve cleanly on receiving phones even before manual MAC linking.
 */
object FamilyMessengerRules {
    const val MIN_FAMILY_MEMBERS = 2
    const val MAX_FAMILY_MEMBERS = 5

    fun canAddMember(currentCount: Int, rawName: String, existingNames: List<String>): MemberMutationResult {
        val trimmed = rawName.trim()
        if (trimmed.isEmpty()) {
            return MemberMutationResult.Rejected("Enter a family member name.")
        }
        if (currentCount >= MAX_FAMILY_MEMBERS) {
            return MemberMutationResult.Rejected("Family list supports up to $MAX_FAMILY_MEMBERS members.")
        }
        if (existingNames.any { it.trim().equals(trimmed, ignoreCase = true) }) {
            return MemberMutationResult.Rejected("$trimmed is already in your family list.")
        }
        return MemberMutationResult.Success
    }

    fun canRemoveMember(currentCount: Int): MemberMutationResult {
        if (currentCount <= MIN_FAMILY_MEMBERS) {
            return MemberMutationResult.Rejected("Keep at least $MIN_FAMILY_MEMBERS family members.")
        }
        return MemberMutationResult.Success
    }

    fun initialDeliveryStatusForSend(
        transportConnectedToTarget: Boolean,
        bytesFlushedOverSocket: Boolean
    ): DeliveryStatus {
        return if (transportConnectedToTarget && bytesFlushedOverSocket) {
            DeliveryStatus.SENT_AWAITING_PEER_ACK
        } else {
            DeliveryStatus.QUEUED_LOCAL_UNDELIVERED
        }
    }

    fun resolveIncomingPeerMember(
        members: List<FamilyMemberEntity>,
        senderAddress: String,
        senderName: String,
        selectedMemberId: Long?
    ): IncomingMemberResolution {
        val alreadyLinked = members.firstOrNull {
            !it.bluetoothAddress.isNullOrBlank() &&
                it.bluetoothAddress.equals(senderAddress, ignoreCase = true)
        }
        if (alreadyLinked != null) {
            return IncomingMemberResolution.UseExisting(alreadyLinked, needsAddressBind = false)
        }

        val activeUnlinked = selectedMemberId?.let { id ->
            members.firstOrNull { it.id == id && it.bluetoothAddress.isNullOrBlank() }
        }
        if (activeUnlinked != null) {
            return IncomingMemberResolution.UseExisting(activeUnlinked, needsAddressBind = true)
        }

        val nameMatched = members.firstOrNull {
            it.bluetoothAddress.isNullOrBlank() &&
                it.displayName.equals(senderName.trim(), ignoreCase = true)
        }
        if (nameMatched != null) {
            return IncomingMemberResolution.UseExisting(nameMatched, needsAddressBind = true)
        }

        if (members.size < MAX_FAMILY_MEMBERS) {
            val safeName = senderName.trim().ifEmpty { "Family Peer" }.take(24)
            return IncomingMemberResolution.CreatePeerMember(
                displayName = safeName,
                address = senderAddress
            )
        }

        val fallback = members.firstOrNull { it.bluetoothAddress.isNullOrBlank() } ?: members.firstOrNull()
        return if (fallback != null) {
            IncomingMemberResolution.UseExisting(fallback, needsAddressBind = true)
        } else {
            IncomingMemberResolution.NoMembersAvailable
        }
    }
}

class OfflineMessengerRepository(
    private val dao: MessengerDao,
    private val bluetoothTransport: BluetoothTransport
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seedMutex = Mutex()

    @Volatile
    private var activeChatMemberId: Long? = null

    init {
        scope.launch {
            ensureInitialFamilySeeded()
        }

        // Persist real incoming Bluetooth packets to local SQLite Room storage
        scope.launch {
            bluetoothTransport.incomingPackets.collect { packet ->
                if (dao.getMessageByPacketId(packet.packetId) != null) {
                    return@collect
                }
                val members = dao.getFamilyMembersOnce()
                val targetMemberId = when (
                    val resolution = FamilyMessengerRules.resolveIncomingPeerMember(
                        members = members,
                        senderAddress = packet.senderAddress,
                        senderName = packet.senderName,
                        selectedMemberId = activeChatMemberId
                    )
                ) {
                    is IncomingMemberResolution.UseExisting -> {
                        if (resolution.needsAddressBind && packet.senderAddress.isNotBlank()) {
                            dao.updateBluetoothAddress(resolution.member.id, packet.senderAddress)
                        }
                        resolution.member.id
                    }
                    is IncomingMemberResolution.CreatePeerMember -> {
                        val uniqueName = if (members.any {
                                it.displayName.equals(resolution.displayName, ignoreCase = true)
                            }
                        ) {
                            "${resolution.displayName} (${resolution.address.takeLast(5)})"
                        } else {
                            resolution.displayName
                        }
                        dao.insertMember(
                            FamilyMemberEntity(
                                displayName = uniqueName,
                                relationLabel = "Bluetooth Peer",
                                bluetoothAddress = resolution.address
                            )
                        )
                    }
                    IncomingMemberResolution.NoMembersAvailable -> null
                }

                if (targetMemberId != null) {
                    dao.insertMessage(
                        ChatMessageEntity(
                            memberId = targetMemberId,
                            packetId = packet.packetId,
                            body = packet.body,
                            isFromLocalUser = false,
                            timestampMillis = packet.timestampMillis,
                            deliveryStatus = DeliveryStatus.RECEIVED_VIA_BLUETOOTH
                        )
                    )
                    // Flush any queued outgoing messages waiting for this peer now that the link is verified
                    flushQueuedMessagesIfConnected(targetMemberId)
                }
            }
        }

        // Only mark a queued/sent message delivered when peer sends an explicit ACK frame
        scope.launch {
            bluetoothTransport.deliveryAcks.collect { ack ->
                dao.updateDeliveryStatusByPacketId(
                    packetId = ack.packetId,
                    newStatus = DeliveryStatus.DELIVERED_VIA_BLUETOOTH
                )
            }
        }

        // Automatically flush locally queued messages whenever a live RFCOMM link opens or HELLO identifies peer
        scope.launch {
            bluetoothTransport.peerConnectedEvents.collect { event ->
                if (event.address.isBlank()) return@collect
                val linkedMembers = dao.getFamilyMembersOnce().filter {
                    it.bluetoothAddress != null &&
                        it.bluetoothAddress.equals(event.address, ignoreCase = true)
                }
                linkedMembers.forEach { member ->
                    flushQueuedMessagesIfConnected(member.id)
                }
            }
        }

        // Also flush when state transitions directly to Connected
        scope.launch {
            bluetoothTransport.connectionState.collect { state ->
                if (state is BluetoothConnectionState.Connected && state.address.isNotBlank()) {
                    val linkedMembers = dao.getFamilyMembersOnce().filter {
                        it.bluetoothAddress != null &&
                            it.bluetoothAddress.equals(state.address, ignoreCase = true)
                    }
                    linkedMembers.forEach { member ->
                        flushQueuedMessagesIfConnected(member.id)
                    }
                }
            }
        }
    }

    private suspend fun ensureInitialFamilySeeded() = seedMutex.withLock {
        if (dao.getFamilyMemberCount() > 0) return@withLock
        val now = System.currentTimeMillis()
        val ammaId = dao.insertMember(
            FamilyMemberEntity(
                displayName = "Amma",
                relationLabel = "Mother",
                createdAtMillis = now - 4_000L
            )
        )
        val papaId = dao.insertMember(
            FamilyMemberEntity(
                displayName = "Papa",
                relationLabel = "Father",
                createdAtMillis = now - 3_000L
            )
        )
        val zaraId = dao.insertMember(
            FamilyMemberEntity(
                displayName = "Zara",
                relationLabel = "Sister",
                createdAtMillis = now - 2_000L
            )
        )
        val aaravId = dao.insertMember(
            FamilyMemberEntity(
                displayName = "Aarav",
                relationLabel = "Brother",
                createdAtMillis = now - 1_000L
            )
        )

        dao.insertMessage(
            ChatMessageEntity(
                memberId = ammaId,
                packetId = UUID.randomUUID().toString(),
                body = "Reached home safely. Dinner is ready whenever you get back.",
                isFromLocalUser = false,
                timestampMillis = now - 3_600_000L,
                deliveryStatus = DeliveryStatus.RECEIVED_VIA_BLUETOOTH
            )
        )
        dao.insertMessage(
            ChatMessageEntity(
                memberId = ammaId,
                packetId = UUID.randomUUID().toString(),
                body = "On my way back now, saving this note until we are in range.",
                isFromLocalUser = true,
                timestampMillis = now - 1_800_000L,
                deliveryStatus = DeliveryStatus.QUEUED_LOCAL_UNDELIVERED
            )
        )
        dao.insertMessage(
            ChatMessageEntity(
                memberId = papaId,
                packetId = UUID.randomUUID().toString(),
                body = "Check the inverter battery level before going upstairs.",
                isFromLocalUser = false,
                timestampMillis = now - 7_200_000L,
                deliveryStatus = DeliveryStatus.RECEIVED_VIA_BLUETOOTH
            )
        )
        dao.insertMessage(
            ChatMessageEntity(
                memberId = zaraId,
                packetId = UUID.randomUUID().toString(),
                body = "Keep your Bluetooth on when you walk down the lane!",
                isFromLocalUser = false,
                timestampMillis = now - 5_400_000L,
                deliveryStatus = DeliveryStatus.RECEIVED_VIA_BLUETOOTH
            )
        )
        dao.insertMessage(
            ChatMessageEntity(
                memberId = aaravId,
                packetId = UUID.randomUUID().toString(),
                body = "Let me know when you want to test nearby Bluetooth transfer.",
                isFromLocalUser = true,
                timestampMillis = now - 900_000L,
                deliveryStatus = DeliveryStatus.QUEUED_LOCAL_UNDELIVERED
            )
        )
    }

    fun setActiveChatMember(memberId: Long?) {
        activeChatMemberId = memberId
    }

    fun observeFamilySummaries(): Flow<List<FamilyMemberSummary>> {
        return combine(
            dao.observeFamilyMembers(),
            dao.observeAllMessages()
        ) { members, allMessages ->
            val byMember = allMessages.groupBy { it.memberId }
            members.map { member ->
                val history = byMember[member.id].orEmpty()
                val latest = history.firstOrNull() // observeAllMessages is DESC
                val queuedCount = history.count {
                    it.isFromLocalUser && it.deliveryStatus == DeliveryStatus.QUEUED_LOCAL_UNDELIVERED
                }
                FamilyMemberSummary(
                    member = member,
                    lastMessageBody = latest?.body,
                    lastMessageTimestampMillis = latest?.timestampMillis,
                    lastDeliveryStatus = latest?.deliveryStatus,
                    queuedUndeliveredCount = queuedCount
                )
            }
        }
    }

    fun observeMember(memberId: Long): Flow<FamilyMemberEntity?> = dao.observeMember(memberId)

    fun observeMessages(memberId: Long): Flow<List<ChatMessageEntity>> =
        dao.observeMessagesForMember(memberId)

    suspend fun addFamilyMember(name: String, relation: String): MemberMutationResult {
        val current = dao.getFamilyMembersOnce()
        val validation = FamilyMessengerRules.canAddMember(
            currentCount = current.size,
            rawName = name,
            existingNames = current.map { it.displayName }
        )
        if (validation is MemberMutationResult.Rejected) return validation

        dao.insertMember(
            FamilyMemberEntity(
                displayName = name.trim(),
                relationLabel = relation.trim().ifEmpty { "Family" }
            )
        )
        return MemberMutationResult.Success
    }

    suspend fun removeFamilyMember(memberId: Long): MemberMutationResult {
        val count = dao.getFamilyMemberCount()
        val validation = FamilyMessengerRules.canRemoveMember(count)
        if (validation is MemberMutationResult.Rejected) return validation

        dao.deleteMemberById(memberId)
        return MemberMutationResult.Success
    }

    suspend fun linkBluetoothAddress(memberId: Long, address: String?) {
        dao.updateBluetoothAddress(memberId, address)
    }

    /**
     * Always stores the message locally on the phone first.
     * Never pretends the message was delivered when no active peer connection exists.
     */
    suspend fun sendMessage(memberId: Long, rawBody: String): Boolean {
        val body = rawBody.trim()
        if (body.isEmpty()) return false

        val member = dao.getMemberById(memberId) ?: return false
        val packetId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        val state = bluetoothTransport.connectionState.value
        val isLinkedToThisMember = state is BluetoothConnectionState.Connected &&
            member.bluetoothAddress != null &&
            member.bluetoothAddress.equals(state.address, ignoreCase = true)

        val sentOverRadio = if (isLinkedToThisMember) {
            bluetoothTransport.sendPacket(
                packetId = packetId,
                targetAddress = member.bluetoothAddress,
                body = body,
                timestampMillis = now
            )
        } else {
            false
        }

        val initialStatus = FamilyMessengerRules.initialDeliveryStatusForSend(
            transportConnectedToTarget = isLinkedToThisMember,
            bytesFlushedOverSocket = sentOverRadio
        )

        dao.insertMessage(
            ChatMessageEntity(
                memberId = memberId,
                packetId = packetId,
                body = body,
                isFromLocalUser = true,
                timestampMillis = now,
                deliveryStatus = initialStatus
            )
        )
        return true
    }

    suspend fun flushQueuedMessagesIfConnected(memberId: Long) {
        val member = dao.getMemberById(memberId) ?: return
        val state = bluetoothTransport.connectionState.value
        if (state !is BluetoothConnectionState.Connected) return
        if (member.bluetoothAddress == null ||
            !member.bluetoothAddress.equals(state.address, ignoreCase = true)
        ) {
            return
        }

        val queued = dao.getQueuedMessagesForMember(memberId)
        queued.forEach { msg ->
            val sent = bluetoothTransport.sendPacket(
                packetId = msg.packetId,
                targetAddress = member.bluetoothAddress,
                body = msg.body,
                timestampMillis = msg.timestampMillis
            )
            if (sent) {
                dao.updateDeliveryStatusByPacketId(
                    packetId = msg.packetId,
                    newStatus = DeliveryStatus.SENT_AWAITING_PEER_ACK
                )
            }
        }
    }

    suspend fun clearConversation(memberId: Long) {
        dao.clearConversation(memberId)
    }
}
