package com.sahil.offlinemessenger.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.UUID

@Database(
    entities = [FamilyMemberEntity::class, ChatMessageEntity::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {

    abstract fun messengerDao(): MessengerDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "sahil_offline_messenger.db"
                )
                    .addCallback(SeedFamilyCallback(context.applicationContext))
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }

    private class SeedFamilyCallback(
        private val appContext: Context
    ) : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            super.onCreate(db)
            CoroutineScope(Dispatchers.IO).launch {
                val database = getInstance(appContext)
                run {
                    val dao = database.messengerDao()
                    if (dao.getFamilyMemberCount() == 0) {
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

                        // Seed initial local-only messages honoring offline truth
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
                }
            }
        }
    }
}
