package com.sahil.offlinemessenger.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sahil.offlinemessenger.ui.screens.BluetoothArchitectureScreen
import com.sahil.offlinemessenger.ui.screens.ChatScreen
import com.sahil.offlinemessenger.ui.screens.HomeScreen
import com.sahil.offlinemessenger.ui.viewmodel.MessengerViewModel

private object Routes {
    const val HOME = "home"
    const val CHAT = "chat/{memberId}"
    const val BLUETOOTH = "bluetooth"

    fun chatRoute(memberId: Long): String = "chat/$memberId"
}

@Composable
fun SahilNavGraph(viewModel: MessengerViewModel) {
    val navController = rememberNavController()
    val homeState by viewModel.homeUiState.collectAsStateWithLifecycle()
    val chatState by viewModel.chatUiState.collectAsStateWithLifecycle()
    val bluetoothState by viewModel.bluetoothState.collectAsStateWithLifecycle()
    val pairedPeers by viewModel.pairedPeers.collectAsStateWithLifecycle()

    NavHost(
        navController = navController,
        startDestination = Routes.HOME
    ) {
        composable(Routes.HOME) {
            HomeScreen(
                state = homeState,
                onOpenChat = { memberId ->
                    viewModel.selectMemberForChat(memberId)
                    navController.navigate(Routes.chatRoute(memberId))
                },
                onOpenBluetoothArchitecture = {
                    navController.navigate(Routes.BLUETOOTH)
                },
                onAddMember = viewModel::addFamilyMember,
                onRemoveMember = viewModel::removeFamilyMember,
                onDismissFeedback = viewModel::clearFeedback
            )
        }

        composable(
            route = Routes.CHAT,
            arguments = listOf(navArgument("memberId") { type = NavType.LongType })
        ) { backStackEntry ->
            val memberId = backStackEntry.arguments?.getLong("memberId") ?: return@composable
            LaunchedEffect(memberId) {
                viewModel.selectMemberForChat(memberId)
            }

            ChatScreen(
                state = chatState,
                onBack = { navController.popBackStack() },
                onOpenBluetooth = { navController.navigate(Routes.BLUETOOTH) },
                onLinkActivePeer = { address -> viewModel.linkActivePeerToMember(memberId, address) },
                onSendMessage = { body -> viewModel.sendMessage(memberId, body) }
            )
        }

        composable(Routes.BLUETOOTH) {
            BluetoothArchitectureScreen(
                bluetoothState = bluetoothState,
                pairedPeers = pairedPeers,
                familySummaries = homeState.familySummaries,
                onBack = { navController.popBackStack() },
                onRefreshPermissions = viewModel::refreshBluetooth,
                onStartListening = viewModel::startBluetoothListener,
                onDisconnectPeer = viewModel::disconnectBluetoothPeer,
                onStopTransport = viewModel::stopBluetoothTransport,
                onConnectPeerToMember = viewModel::connectToPairedPeer
            )
        }
    }
}
