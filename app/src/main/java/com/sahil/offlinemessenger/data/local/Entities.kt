package com.sahil.offlinemessenger.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class DeliveryStatus(val displayLabel: String) {
    /**
     * Message is persisted on this phone only. No active peer connection exists,
     * so the app honestly reports it has NOT been delivered.
     */
    QUEUED_LOCAL_UNDELIVERED("Saved locally · Not delivered"),

    /**
     * Bytes were written to an open Bluetooth RFCOMM socket, awaiting peer ACK frame.
     */
    SENT_AWAITING_PEER_ACK("Sent to Bluetooth · Awaiting peer ACK"),

    /**
     * Peer confirmed receipt over an active nearby Bluetooth link.
     */
    DELIVERED_VIA_BLUETOOTH("Delivered via Bluetooth"),

    /**
     * Message arrived from a connected nearby family device.
     */
    RECEIVED_VIA_BLUETOOTH("Received via Bluetooth")
}

@Entity(tableName = "family_members")
data class FamilyMemberEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val displayName: String,
    val relationLabel: String,
    val bluetoothAddress: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = FamilyMemberEntity::class,
            parentColumns = ["id"],
            childColumns = ["memberId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("memberId"), Index("timestampMillis")]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val memberId: Long,
    val packetId: String,
    val body: String,
    val isFromLocalUser: Boolean,
    val timestampMillis: Long,
    val deliveryStatus: DeliveryStatus
)

data class FamilyMemberSummary(
    val member: FamilyMemberEntity,
    val lastMessageBody: String?,
    val lastMessageTimestampMillis: Long?,
    val lastDeliveryStatus: DeliveryStatus?,
    val queuedUndeliveredCount: Int
)
