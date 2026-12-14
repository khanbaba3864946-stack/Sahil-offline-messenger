package com.sahil.offlinemessenger

import android.content.Context
import com.sahil.offlinemessenger.bluetooth.AndroidBluetoothTransport
import com.sahil.offlinemessenger.bluetooth.BluetoothTransport
import com.sahil.offlinemessenger.data.local.AppDatabase
import com.sahil.offlinemessenger.data.repository.OfflineMessengerRepository

class AppContainer(context: Context) {
    private val database: AppDatabase = AppDatabase.getInstance(context)
    val bluetoothTransport: BluetoothTransport = AndroidBluetoothTransport(context)
    val repository: OfflineMessengerRepository = OfflineMessengerRepository(
        dao = database.messengerDao(),
        bluetoothTransport = bluetoothTransport
    )
}
