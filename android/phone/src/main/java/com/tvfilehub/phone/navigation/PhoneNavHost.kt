package com.tvfilehub.phone.navigation

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.network.ApiClient
import com.tvfilehub.phone.PhoneApp
import com.tvfilehub.phone.tailscale.TailscaleProvider
import kotlinx.coroutines.delay
import com.tvfilehub.phone.ui.home.HomeScreen
import com.tvfilehub.phone.ui.home.HomeViewModel
import com.tvfilehub.phone.ui.manager.StorageExplorerScreen
import com.tvfilehub.phone.ui.manager.StorageExplorerViewModel
import com.tvfilehub.phone.ui.player.MobilePlayerActivity
import com.tvfilehub.phone.ui.player.VideoPlayerScreen
import com.tvfilehub.phone.ui.player.VideoPlayerViewModel
import com.tvfilehub.phone.ui.settings.SettingsScreen
import com.tvfilehub.phone.ui.theme.DarkSurface
import com.tvfilehub.phone.ui.theme.PrimaryCyan
import com.tvfilehub.phone.ui.theme.TextSecondary
import com.tvfilehub.phone.ui.transfer.FileTransferScreen
import com.tvfilehub.phone.ui.transfer.FileTransferViewModel

@Composable
fun PhoneNavHost(
    requestedScreen: MutableState<Screen?>? = null
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("tvfilehub_prefs", Context.MODE_PRIVATE) }
    var currentScreen by remember { mutableStateOf<Screen>(Screen.Home) }
    var useTailscaleVpn by remember {
        mutableStateOf(prefs.getBoolean("pref_use_tailscale_vpn", true))
    }
    var showTailscaleDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(250)
        TailscaleProvider.init(context)
    }

    DisposableEffect(Unit) {
        onDispose {
            TailscaleProvider.stop(context)
        }
    }

    val tailscaleStatus by TailscaleProvider.status.collectAsState()
    LaunchedEffect(useTailscaleVpn, tailscaleStatus.state, tailscaleStatus.localHttpPort) {
        if (TailscaleProvider.isAvailable) {
            val localHost = prefs.getString(Constants.PREF_KEY_SERVER_IP, Constants.DEFAULT_SERVER_HOST)
                ?: Constants.DEFAULT_SERVER_HOST
            if (useTailscaleVpn && tailscaleStatus.state == "Connected" && tailscaleStatus.localHttpPort > 0) {
                ApiClient.updateServerAddress("127.0.0.1:${tailscaleStatus.localHttpPort}")
            } else {
                ApiClient.updateServerAddress(localHost)
            }
            PhoneApp.instance.fileTransferRepository.connectWebSocket()
        }
    }

    LaunchedEffect(requestedScreen?.value) {
        requestedScreen?.value?.let {
            currentScreen = it
            requestedScreen.value = null
        }
    }

    val homeViewModel = remember {
        HomeViewModel(PhoneApp.instance.mediaRepository, PhoneApp.instance.torrentRepository)
    }
    val playerViewModel = remember {
        VideoPlayerViewModel(PhoneApp.instance.torrentRepository)
    }
    val transferViewModel = remember {
        FileTransferViewModel(PhoneApp.instance.fileTransferRepository)
    }
    val storageViewModel = remember {
        StorageExplorerViewModel(PhoneApp.instance.mediaRepository)
    }

    val playMediaLauncher = { streamUrl: String, title: String, startPosSec: Long ->
        val resolvedUrl = if (TailscaleProvider.isAvailable && useTailscaleVpn) {
            TailscaleProvider.rewriteStreamUrl(streamUrl)
        } else {
            streamUrl
        }
        val intent = Intent(context, MobilePlayerActivity::class.java).apply {
            putExtra(MobilePlayerActivity.EXTRA_STREAM_URL, resolvedUrl)
            putExtra(MobilePlayerActivity.EXTRA_TITLE, title)
            putExtra(MobilePlayerActivity.EXTRA_START_POS, startPosSec * 1000)
        }
        context.startActivity(intent)
    }

    Scaffold(
        bottomBar = {
            NavigationBar(
                containerColor = DarkSurface
            ) {
                val screens = listOf(
                    Screen.Home,
                    Screen.Player,
                    Screen.Transfer,
                    Screen.Files,
                    Screen.Settings
                )
                screens.forEach { screen ->
                    NavigationBarItem(
                        icon = { Icon(screen.icon, contentDescription = screen.title) },
                        label = { Text(screen.title) },
                        selected = currentScreen == screen,
                        onClick = { currentScreen = screen },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = PrimaryCyan,
                            selectedTextColor = PrimaryCyan,
                            unselectedIconColor = TextSecondary,
                            unselectedTextColor = TextSecondary,
                            indicatorColor = PrimaryCyan.copy(alpha = 0.15f)
                        )
                    )
                }
            }
        }
    ) { innerPadding ->
        Surface(modifier = Modifier.padding(innerPadding)) {
            when (currentScreen) {
                Screen.Home -> HomeScreen(
                    viewModel = homeViewModel,
                    onNavigateToPlayer = { currentScreen = Screen.Player },
                    onNavigateToTransfer = { currentScreen = Screen.Transfer },
                    onNavigateToFiles = { currentScreen = Screen.Files },
                    onPlayMedia = { url, title, pos -> playMediaLauncher(url, title, pos) },
                    onOpenTailscaleDialog = { showTailscaleDialog = true }
                )
                Screen.Player -> VideoPlayerScreen(
                    viewModel = playerViewModel,
                    onPlayMovie = { url, title -> playMediaLauncher(url, title, 0L) }
                )
                Screen.Transfer -> FileTransferScreen(
                    viewModel = transferViewModel
                )
                Screen.Files -> StorageExplorerScreen(
                    viewModel = storageViewModel,
                    onPlayMedia = { url, title -> playMediaLauncher(url, title, 0L) }
                )
                Screen.Settings -> SettingsScreen(
                    useTailscaleVpn = useTailscaleVpn,
                    onUseTailscaleVpnChange = { useVpn ->
                        useTailscaleVpn = useVpn
                        prefs.edit().putBoolean("pref_use_tailscale_vpn", useVpn).apply()
                    },
                    onOpenTailscaleDialog = { showTailscaleDialog = true }
                )
            }
        }
    }

    if (showTailscaleDialog && TailscaleProvider.isAvailable) {
        TailscaleProvider.TailscaleDialog(
            onDismiss = { showTailscaleDialog = false }
        )
    }
}
