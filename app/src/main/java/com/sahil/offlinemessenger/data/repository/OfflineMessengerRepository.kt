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
import java.util.UUID

sealed interface MemberMutationResult {
    data object Success : MemberMutationResult
    data class Rejected(val reason: String) : MemberMutationResult
}

/**
 * Pure domain rules for Sahil Offline Messenger:
 * - Family group strictly holds between 2 and 5 users.
 * - Offline messages are never marked delivered without a real connected link.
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
}

class OfflineMessengerRepository(
    private val dao: MessengerDao,
    private val bluetoothTransport: BluetoothTransport
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        // Persist real incoming Bluetooth packets to local SQLite Room storage
        scope.launch {
            bluetoothTransport.incomingPackets.collect { packet ->
                val members = dao.getFamilyMembersOnce()
                val matchedMember = members.firstOrNull {
                    it.bluetoothAddress.equals(packet.senderAddress, ignoreCase = true)
                } ?: members.firstOrNull {
                    it.displayName.equals(packet.senderName, ignoreCase = true)
                }

                if (matchedMember != null) {
                    dao.insertMessage(
                        ChatMessageEntity(
                            memberId = matchedMember.id,
                            packetId = packet.packetId,
                            body = packet.body,
                            isFromLocalUser = false,
                            timestampMillis = packet.timestampMillis,
                            deliveryStatus = DeliveryStatus.RECEIVED_VIA_BLUETOOTH
                        )
                    )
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
