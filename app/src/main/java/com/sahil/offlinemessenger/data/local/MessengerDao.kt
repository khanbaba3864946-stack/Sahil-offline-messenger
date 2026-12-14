package com.sahil.offlinemessenger.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MessengerDao {

    @Query("SELECT * FROM family_members ORDER BY createdAtMillis ASC")
    fun observeFamilyMembers(): Flow<List<FamilyMemberEntity>>

    @Query("SELECT * FROM family_members ORDER BY createdAtMillis ASC")
    suspend fun getFamilyMembersOnce(): List<FamilyMemberEntity>

    @Query("SELECT COUNT(*) FROM family_members")
    suspend fun getFamilyMemberCount(): Int

    @Query("SELECT * FROM family_members WHERE id = :memberId LIMIT 1")
    fun observeMember(memberId: Long): Flow<FamilyMemberEntity?>

    @Query("SELECT * FROM family_members WHERE id = :memberId LIMIT 1")
    suspend fun getMemberById(memberId: Long): FamilyMemberEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMember(member: FamilyMemberEntity): Long

    @Query("DELETE FROM family_members WHERE id = :memberId")
    suspend fun deleteMemberById(memberId: Long)

    @Query("UPDATE family_members SET bluetoothAddress = :address WHERE id = :memberId")
    suspend fun updateBluetoothAddress(memberId: Long, address: String?)

    @Query("SELECT * FROM chat_messages WHERE memberId = :memberId ORDER BY timestampMillis ASC, id ASC")
    fun observeMessagesForMember(memberId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages ORDER BY timestampMillis DESC, id DESC")
    fun observeAllMessages(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE memberId = :memberId AND deliveryStatus = 'QUEUED_LOCAL_UNDELIVERED' ORDER BY timestampMillis ASC")
    suspend fun getQueuedMessagesForMember(memberId: Long): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long

    @Query("SELECT * FROM chat_messages WHERE packetId = :packetId LIMIT 1")
    suspend fun getMessageByPacketId(packetId: String): ChatMessageEntity?

    @Query("UPDATE chat_messages SET deliveryStatus = :newStatus WHERE packetId = :packetId")
    suspend fun updateDeliveryStatusByPacketId(packetId: String, newStatus: DeliveryStatus)

    @Query("DELETE FROM chat_messages WHERE memberId = :memberId")
    suspend fun clearConversation(memberId: Long)
}
