package com.tvfilehub.tv.lite.navigation

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import com.tvfilehub.core.common.AppResult
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.database.entities.ResumePointEntity
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.TorrentEpisode
import com.tvfilehub.core.network.ApiClient
import com.tvfilehub.tv.lite.TvLiteApp
import com.tvfilehub.tv.lite.ui.components.TvLiteHeaderBar
import com.tvfilehub.tv.lite.ui.components.TvLiteTab
import com.tvfilehub.tv.lite.ui.dialogs.TvLiteSettingsDialog
import com.tvfilehub.tv.lite.ui.home.TvLiteHomeScreen
import com.tvfilehub.tv.lite.ui.player.TvLitePlaybackActivity
import com.tvfilehub.tv.lite.ui.player.TvLitePlayerScreen
import com.tvfilehub.tv.lite.ui.theme.TvBackground
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun TvLiteNavHost() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("tvfilehub_tv_lite_prefs", Context.MODE_PRIVATE) }

    var selectedTab by remember { mutableStateOf(TvLiteTab.HOME) }
    var showSettings by remember { mutableStateOf(false) }
    var serverIp by remember {
        mutableStateOf(prefs.getString(Constants.PREF_KEY_SERVER_IP, Constants.DEFAULT_SERVER_HOST) ?: Constants.DEFAULT_SERVER_HOST)
    }

    val isServerOnline by TvLiteApp.instance.serverHealthTracker.isServerOnline.collectAsState()
    val continueWatching by TvLiteApp.instance.mediaRepository.getContinueWatching().collectAsState(initial = emptyList())

    var availableMovies by remember { mutableStateOf<List<DownloadItem>>(emptyList()) }
    var currentlyDownloading by remember { mutableStateOf<List<DownloadItem>>(emptyList()) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    val homeTabFocusRequester = remember { FocusRequester() }
    val playerTabFocusRequester = remember { FocusRequester() }

    LaunchedEffect(refreshTrigger, serverIp) {
        while (true) {
            TvLiteApp.instance.torrentRepository.getDownloadsDashboard().collect { res ->
                if (res is AppResult.Success) {
                    availableMovies = res.data.availableMovies
                    currentlyDownloading = res.data.currentlyDownloading
                }
            }
            delay(8000)
        }
    }

    fun launchPlayer(streamUrl: String, title: String, startPosMs: Long = 0L) {
        val intent = Intent(context, TvLitePlaybackActivity::class.java).apply {
            putExtra(TvLitePlaybackActivity.EXTRA_STREAM_URL, streamUrl)
            putExtra(TvLitePlaybackActivity.EXTRA_TITLE, title)
            putExtra(TvLitePlaybackActivity.EXTRA_START_POS, startPosMs)
        }
        context.startActivity(intent)
    }

    fun launchEpisode(parent: DownloadItem, ep: TorrentEpisode) {
        val urls = ArrayList(parent.episodes.map { it.streamUrl.ifBlank { parent.effectivePlayUrl } })
        val titles = ArrayList(parent.episodes.map { it.name })
        val idx = parent.episodes.indexOfFirst { it.index == ep.index }.coerceAtLeast(0)
        val url = ep.streamUrl.ifBlank { parent.effectivePlayUrl }
        scope.launch {
            TvLiteApp.instance.torrentRepository.prioritize(parent.name)
        }
        val intent = Intent(context, TvLitePlaybackActivity::class.java).apply {
            putExtra(TvLitePlaybackActivity.EXTRA_STREAM_URL, url)
            putExtra(TvLitePlaybackActivity.EXTRA_TITLE, ep.name)
            putStringArrayListExtra(TvLitePlaybackActivity.EXTRA_PLAYLIST_URLS, urls)
            putStringArrayListExtra(TvLitePlaybackActivity.EXTRA_PLAYLIST_TITLES, titles)
            putExtra(TvLitePlaybackActivity.EXTRA_PLAYLIST_INDEX, idx)
        }
        context.startActivity(intent)
    }

    Column(modifier = Modifier.fillMaxSize().background(TvBackground)) {
        TvLiteHeaderBar(
            selectedTab = selectedTab,
            isServerOnline = isServerOnline,
            serverHost = serverIp,
            homeTabFocusRequester = homeTabFocusRequester,
            playerTabFocusRequester = playerTabFocusRequester,
            onSelectTab = { selectedTab = it },
            onOpenSettings = { showSettings = true }
        )

        Box(modifier = Modifier.weight(1f)) {
            when (selectedTab) {
                TvLiteTab.HOME -> {
                    TvLiteHomeScreen(
                        continueWatching = continueWatching,
                        recentMedia = availableMovies,
                        isServerOnline = isServerOnline,
                        onPlayMovie = { url, title, pos -> launchPlayer(url, title, pos) },
                        onOpenPlayerHub = { selectedTab = TvLiteTab.PLAYER },
                        onRefresh = { refreshTrigger++ }
                    )
                }
                TvLiteTab.PLAYER -> {
                    TvLitePlayerScreen(
                        availableMovies = availableMovies,
                        currentlyDownloading = currentlyDownloading,
                        onPlayMovie = { url, title -> launchPlayer(url, title) },
                        onPlayEpisode = { parent, ep -> launchEpisode(parent, ep) },
                        onStreamUrl = { url, isMagnet ->
                            if (isMagnet) {
                                scope.launch {
                                    val res = TvLiteApp.instance.torrentRepository.startTorrent(magnet = url)
                                    if (res is AppResult.Success && !res.data.streamUrl.isNullOrBlank()) {
                                        launchPlayer(res.data.streamUrl!!, "Torrent Stream")
                                    } else {
                                        Toast.makeText(context, "Sent magnet to server", Toast.LENGTH_SHORT).show()
                                        refreshTrigger++
                                    }
                                }
                            } else {
                                launchPlayer(url, "Direct Stream")
                            }
                        },
                        onPrioritize = { name -> scope.launch { TvLiteApp.instance.torrentRepository.prioritize(name); refreshTrigger++ } },
                        onPause = { name -> scope.launch { TvLiteApp.instance.torrentRepository.pauseTorrent(name); refreshTrigger++ } },
                        onResume = { name -> scope.launch { TvLiteApp.instance.torrentRepository.resumeTorrent(name); refreshTrigger++ } },
                        onCancel = { name -> scope.launch { TvLiteApp.instance.torrentRepository.deleteFile(name); refreshTrigger++ } },
                        onRefresh = { refreshTrigger++ }
                    )
                }
            }
        }
    }

    if (showSettings) {
        TvLiteSettingsDialog(
            currentServerIp = serverIp,
            onSaveServerIp = { newIp ->
                serverIp = newIp
                prefs.edit().putString(Constants.PREF_KEY_SERVER_IP, newIp).apply()
                ApiClient.updateServerAddress(newIp)
                showSettings = false
                refreshTrigger++
            },
            onDismiss = { showSettings = false }
        )
    }
}
