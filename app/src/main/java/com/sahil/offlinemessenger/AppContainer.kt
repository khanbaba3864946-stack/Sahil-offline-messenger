package com.sahil.offlinemessenger

import android.content.Context
import com.sahil.offlinemessenger.bluetooth.AndroidBluetoothTransport
import com.sahil.offlinemessenger.bluetooth.BluetoothTransport
import com.sahil.offlinemessenger.data.local.AppDatabase
import com.sahil.offlinemessenger.data.repository.OfflineMessengerRepository

class AppContainer private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val database: AppDatabase = AppDatabase.getInstance(appContext)
    val bluetoothTransport: BluetoothTransport = AndroidBluetoothTransport(appContext)
    val repository: OfflineMessengerRepository = OfflineMessengerRepository(
        dao = database.messengerDao(),
        bluetoothTransport = bluetoothTransport
    )

    companion object {
        @Volatile
        private var INSTANCE: AppContainer? = null

        fun getInstance(context: Context): AppContainer {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppContainer(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
