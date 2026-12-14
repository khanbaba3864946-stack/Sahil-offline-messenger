package com.sahil.offlinemessenger.data.local

import androidx.room.TypeConverter

class Converters {
    @TypeConverter
    fun fromDeliveryStatus(status: DeliveryStatus): String = status.name

    @TypeConverter
    fun toDeliveryStatus(value: String): DeliveryStatus =
        runCatching { DeliveryStatus.valueOf(value) }
            .getOrDefault(DeliveryStatus.QUEUED_LOCAL_UNDELIVERED)
}
