package com.sahil.offlinemessenger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sahil.offlinemessenger.ui.navigation.SahilNavGraph
import com.sahil.offlinemessenger.ui.theme.SahilOfflineMessengerTheme
import com.sahil.offlinemessenger.ui.viewmodel.MessengerViewModel

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: AppContainer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        appContainer = AppContainer.getInstance(applicationContext)

        setContent {
            SahilOfflineMessengerTheme {
                val viewModel: MessengerViewModel = viewModel(
                    factory = MessengerViewModel.Factory(
                        repository = appContainer.repository,
                        bluetoothTransport = appContainer.bluetoothTransport
                    )
                )
                SahilNavGraph(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::appContainer.isInitialized) {
            appContainer.bluetoothTransport.refreshRadioAndPermissions()
        }
    }
}
