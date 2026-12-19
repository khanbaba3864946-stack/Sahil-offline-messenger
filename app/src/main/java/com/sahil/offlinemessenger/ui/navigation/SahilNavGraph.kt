package com.sahil.offlinemessenger.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.sahil.offlinemessenger.ui.screens.BluetoothArchitectureScreen
import com.sahil.offlinemessenger.ui.screens.ChatScreen
import com.sahil.offlinemessenger.ui.screens.HomeScreen
import com.sahil.offlinemessenger.ui.theme.PureWhite
import com.sahil.offlinemessenger.ui.theme.SahilIceBlue
import com.sahil.offlinemessenger.ui.theme.SahilRoyalBlue
import com.sahil.offlinemessenger.ui.theme.SlateMuted
import com.sahil.offlinemessenger.ui.viewmodel.MessengerViewModel

object SahilRoutes {
    const val HOME = "home"
    const val CHAT = "chat/{memberId}"
    const val BLUETOOTH = "bluetooth"
    const val INITIAL = HOME

    fun chatRoute(memberId: Long): String = "chat/$memberId"
}

@Composable
fun SahilBottomNavigationBar(
    currentRoute: String,
    onSelectHome: () -> Unit,
    onSelectBluetooth: () -> Unit
) {
    NavigationBar(
        containerColor = PureWhite,
        tonalElevation = 0.dp
    ) {
        NavigationBarItem(
            selected = currentRoute == SahilRoutes.HOME,
            onClick = onSelectHome,
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Forum,
                    contentDescription = "Family Chats"
                )
            },
            label = { Text("Chats") },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = SahilRoyalBlue,
                selectedTextColor = SahilRoyalBlue,
                indicatorColor = SahilIceBlue,
                unselectedIconColor = SlateMuted,
                unselectedTextColor = SlateMuted
            )
        )
        NavigationBarItem(
            selected = currentRoute == SahilRoutes.BLUETOOTH,
            onClick = onSelectBluetooth,
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Bluetooth,
                    contentDescription = "Bluetooth Settings"
                )
            },
            label = { Text("Bluetooth") },
            colors = NavigationBarItemDefaults.colors(
                selectedIconColor = SahilRoyalBlue,
                selectedTextColor = SahilRoyalBlue,
                indicatorColor = SahilIceBlue,
                unselectedIconColor = SlateMuted,
                unselectedTextColor = SlateMuted
            )
        )
    }
}

@Composable
fun SahilNavGraph(viewModel: MessengerViewModel) {
    val navController = rememberNavController()
    val homeState by viewModel.homeUiState.collectAsStateWithLifecycle()
    val chatState by viewModel.chatUiState.collectAsStateWithLifecycle()
    val bluetoothState by viewModel.bluetoothState.collectAsStateWithLifecycle()
    val pairedPeers by viewModel.pairedPeers.collectAsStateWithLifecycle()
    val nearbyPeers by viewModel.nearbyPeers.collectAsStateWithLifecycle()
    val isDiscovering by viewModel.isDiscovering.collectAsStateWithLifecycle()
    val isListening by viewModel.isListening.collectAsStateWithLifecycle()
    val isDiscoverable by viewModel.isDiscoverable.collectAsStateWithLifecycle()
    val localDeviceName by viewModel.localDeviceName.collectAsStateWithLifecycle()
    val missingPermissions by viewModel.missingPermissions.collectAsStateWithLifecycle()
    val statusNotice by viewModel.statusNotice.collectAsStateWithLifecycle()

    val navigateToHomeTab: () -> Unit = {
        navController.navigate(SahilRoutes.HOME) {
            popUpTo(SahilRoutes.HOME) { inclusive = true }
            launchSingleTop = true
        }
    }

    val navigateToBluetoothTab: () -> Unit = {
        viewModel.refreshBluetooth()
        navController.navigate(SahilRoutes.BLUETOOTH) {
            popUpTo(SahilRoutes.HOME) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    NavHost(
        navController = navController,
        startDestination = SahilRoutes.INITIAL
    ) {
        composable(SahilRoutes.HOME) {
            HomeScreen(
                state = homeState,
                onOpenChat = { memberId ->
                    viewModel.selectMemberForChat(memberId)
                    navController.navigate(SahilRoutes.chatRoute(memberId)) {
                        launchSingleTop = true
                    }
                },
                onOpenBluetoothArchitecture = navigateToBluetoothTab,
                onAddMember = viewModel::addFamilyMember,
                onRemoveMember = viewModel::removeFamilyMember,
                onDismissFeedback = viewModel::clearFeedback,
                bottomBar = {
                    SahilBottomNavigationBar(
                        currentRoute = SahilRoutes.HOME,
                        onSelectHome = navigateToHomeTab,
                        onSelectBluetooth = navigateToBluetoothTab
                    )
                }
            )
        }

        composable(
            route = SahilRoutes.CHAT,
            arguments = listOf(navArgument("memberId") { type = NavType.LongType })
        ) { backStackEntry ->
            val memberId = backStackEntry.arguments?.getLong("memberId") ?: return@composable
            LaunchedEffect(memberId) {
                viewModel.selectMemberForChat(memberId)
            }

            val scopedChatState = if (chatState.member?.id == memberId) {
                chatState
            } else {
                chatState.copy(
                    member = homeState.familySummaries.firstOrNull { it.member.id == memberId }?.member,
                    messages = emptyList(),
                    isLinkedToActiveBluetoothPeer = false
                )
            }

            ChatScreen(
                state = scopedChatState,
                onBack = { navController.popBackStack() },
                onOpenBluetooth = navigateToBluetoothTab,
                onLinkActivePeer = { address -> viewModel.linkActivePeerToMember(memberId, address) },
                onSendMessage = { body -> viewModel.sendMessage(memberId, body) }
            )
        }

        composable(SahilRoutes.BLUETOOTH) {
            BluetoothArchitectureScreen(
                bluetoothState = bluetoothState,
                pairedPeers = pairedPeers,
                nearbyPeers = nearbyPeers,
                isDiscovering = isDiscovering,
                isListening = isListening,
                isDiscoverable = isDiscoverable,
                localDeviceName = localDeviceName,
                missingPermissions = missingPermissions,
                statusNotice = statusNotice,
                familySummaries = homeState.familySummaries,
                onBack = navigateToHomeTab,
                onRefreshPermissions = viewModel::refreshBluetooth,
                onStartListening = viewModel::startBluetoothListener,
                onStartDiscovery = viewModel::startNearbyDiscovery,
                onStopDiscovery = viewModel::stopNearbyDiscovery,
                onPairWithDevice = viewModel::pairWithDevice,
                onDismissNotice = viewModel::clearBluetoothNotice,
                onDisconnectPeer = viewModel::disconnectBluetoothPeer,
                onStopTransport = viewModel::stopBluetoothTransport,
                onConnectPeerToMember = viewModel::connectToPairedPeer,
                bottomBar = {
                    SahilBottomNavigationBar(
                        currentRoute = SahilRoutes.BLUETOOTH,
                        onSelectHome = navigateToHomeTab,
                        onSelectBluetooth = navigateToBluetoothTab
                    )
                }
            )
        }
    }
}
