package com.tvfilehub.tv.lite.ui.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.AppResult
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.TorrentEpisode
import com.tvfilehub.tv.lite.TvLiteApp
import com.tvfilehub.tv.lite.ui.components.TvLiteFocusableCard
import com.tvfilehub.tv.lite.ui.components.TvLitePosterArtwork
import com.tvfilehub.tv.lite.ui.components.TvLiteSortPill
import com.tvfilehub.tv.lite.ui.dialogs.TvLiteEpisodeSelectionDialog
import com.tvfilehub.tv.lite.ui.dialogs.TvLiteUrlStreamDialog
import com.tvfilehub.tv.lite.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun TvLitePlayerScreen(
    availableMovies: List<DownloadItem>,
    currentlyDownloading: List<DownloadItem>,
    onPlayMovie: (streamUrl: String, title: String) -> Unit,
    onPlayEpisode: (item: DownloadItem, ep: TorrentEpisode) -> Unit,
    onStreamUrl: (url: String, isMagnet: Boolean) -> Unit,
    onPrioritize: (String) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRefresh: () -> Unit
) {
    var selectedSubTab by remember { mutableIntStateOf(0) } // 0 = Available, 1 = Active Downloads
    var sortOrder by remember { mutableStateOf("recent") }
    var showUrlDialog by remember { mutableStateOf(false) }

    var episodeDialogParent by remember { mutableStateOf<DownloadItem?>(null) }
    var episodeList by remember { mutableStateOf<List<TorrentEpisode>>(emptyList()) }
    var isLoadingEpisodes by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val firstDownloadFocus = remember { FocusRequester() }

    fun openEpisodes(item: DownloadItem) {
        episodeDialogParent = item
        if (item.episodes.isNotEmpty()) {
            episodeList = item.episodes
            isLoadingEpisodes = false
        } else {
            isLoadingEpisodes = true
            scope.launch {
                val res = TvLiteApp.instance.torrentRepository.getTorrentFiles(item.name)
                if (res is AppResult.Success) {
                    episodeList = res.data.episodes
                }
                isLoadingEpisodes = false
            }
        }
    }

    val displayMovies = remember(availableMovies, sortOrder) {
        if (sortOrder == "az") availableMovies.sortedBy { it.cleanTitle.lowercase() } else availableMovies
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Sub-header & actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TvLiteSortPill(
                    label = "🎬 Server Library (${availableMovies.size})",
                    isSelected = selectedSubTab == 0,
                    onClick = { selectedSubTab = 0 }
                )
                TvLiteSortPill(
                    label = "⚡ Active Downloads (${currentlyDownloading.size})",
                    isSelected = selectedSubTab == 1,
                    modifier = if (currentlyDownloading.isNotEmpty()) Modifier.focusProperties { down = firstDownloadFocus } else Modifier,
                    onClick = { selectedSubTab = 1 }
                )
                if (selectedSubTab == 0) {
                    TvLiteSortPill(
                        label = if (sortOrder == "recent") "Sort: Recent" else "Sort: A-Z",
                        isSelected = false,
                        onClick = { sortOrder = if (sortOrder == "recent") "az" else "recent" }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                var urlFocused by remember { mutableStateOf(false) }
                Surface(
                    modifier = Modifier
                        .onFocusChanged { urlFocused = it.isFocused }
                        .clickable { showUrlDialog = true },
                    shape = RoundedCornerShape(10.dp),
                    color = if (urlFocused) TvPrimary else TvPrimary.copy(alpha = 0.2f),
                    border = BorderStroke(if (urlFocused) 2.dp else 1.dp, TvPrimary)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, tint = if (urlFocused) Color.Black else TvPrimary, modifier = Modifier.size(18.dp))
                        Text("Stream URL / Magnet", color = if (urlFocused) Color.Black else Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }

                var refFocused by remember { mutableStateOf(false) }
                Surface(
                    modifier = Modifier
                        .onFocusChanged { refFocused = it.isFocused }
                        .clickable(onClick = onRefresh),
                    shape = RoundedCornerShape(10.dp),
                    color = if (refFocused) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f),
                    border = BorderStroke(if (refFocused) 2.dp else 1.dp, if (refFocused) TvPrimary else Color.White.copy(alpha = 0.18f))
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color.White, modifier = Modifier.padding(8.dp).size(20.dp))
                }
            }
        }

        if (selectedSubTab == 0) {
            if (displayMovies.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No videos found on server.", color = TvTextMuted, fontSize = 16.sp)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 230.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(displayMovies, key = { it.id }) { movie ->
                        TvLiteFocusableCard(
                            modifier = Modifier.fillMaxWidth().height(186.dp),
                            onClick = {
                                if (movie.hasMultipleEpisodes || movie.episodes.isNotEmpty() || movie.totalEpisodes > 1) {
                                    openEpisodes(movie)
                                } else {
                                    val url = movie.effectivePlayUrl
                                    if (url.isNotBlank()) onPlayMovie(url, movie.cleanTitle)
                                }
                            }
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Box(modifier = Modifier.fillMaxWidth().height(114.dp)) {
                                    TvLitePosterArtwork(title = movie.cleanTitle, modifier = Modifier.fillMaxSize())
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (movie.isDownloading) TvPrimary else TvAccentGreen,
                                        modifier = Modifier.padding(8.dp).align(Alignment.TopStart)
                                    ) {
                                        Text(
                                            text = if (movie.isDownloading) "${movie.progress.toInt()}%" else "SERVER",
                                            color = Color.Black,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Column(
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = movie.cleanTitle,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = movie.sizeFormatted.ifBlank { movie.status },
                                        color = TvTextMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            if (currentlyDownloading.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No active downloads on server.", color = TvTextMuted, fontSize = 16.sp)
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(currentlyDownloading.size, key = { currentlyDownloading[it].id }) { idx ->
                        val item = currentlyDownloading[idx]
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = TvSurfaceCard,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.cleanTitle,
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                                    )
                                    Text(
                                        text = "${item.progress}% • ${item.speed}",
                                        color = TvPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                LinearProgressIndicator(
                                    progress = { (item.progress.toFloat().coerceIn(0f, 100f) / 100f).coerceAtLeast(0.02f) },
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                    color = TvPrimary,
                                    trackColor = Color.Black.copy(alpha = 0.5f)
                                )

                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    var playFocused by remember { mutableStateOf(false) }
                                    Surface(
                                        modifier = Modifier
                                            .then(if (idx == 0) Modifier.focusRequester(firstDownloadFocus) else Modifier)
                                            .onFocusChanged { playFocused = it.isFocused }
                                            .clickable {
                                                if (item.hasMultipleEpisodes || item.episodes.isNotEmpty() || item.totalEpisodes > 1) {
                                                    openEpisodes(item)
                                                } else {
                                                    onPrioritize(item.name)
                                                    val url = item.effectivePlayUrl
                                                    if (url.isNotBlank()) onPlayMovie(url, item.cleanTitle)
                                                }
                                            },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (playFocused) TvPrimary else TvPrimary.copy(alpha = 0.85f),
                                        border = BorderStroke(if (playFocused) 2.5.dp else 1.dp, Color.White)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                            Text(
                                                text = if (item.totalEpisodes > 1 || item.episodes.isNotEmpty()) "Episodes" else "Stream",
                                                color = Color.Black,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp
                                            )
                                        }
                                    }

                                    var pauseFocused by remember { mutableStateOf(false) }
                                    Surface(
                                        modifier = Modifier
                                            .onFocusChanged { pauseFocused = it.isFocused }
                                            .clickable {
                                                if (item.isPaused) onResume(item.name) else onPause(item.name)
                                            },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (pauseFocused) TvAccentAmber else TvAccentAmber.copy(alpha = 0.22f),
                                        border = BorderStroke(if (pauseFocused) 2.dp else 1.dp, TvAccentAmber)
                                    ) {
                                        Text(
                                            text = if (item.isPaused) "Resume" else "Pause",
                                            color = if (pauseFocused) Color.Black else TvAccentAmber,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                        )
                                    }

                                    var cancelFocused by remember { mutableStateOf(false) }
                                    Surface(
                                        modifier = Modifier
                                            .onFocusChanged { cancelFocused = it.isFocused }
                                            .clickable { onCancel(item.name) },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (cancelFocused) TvAccentRed else TvAccentRed.copy(alpha = 0.2f),
                                        border = BorderStroke(if (cancelFocused) 2.dp else 1.dp, TvAccentRed)
                                    ) {
                                        Text(
                                            text = "Cancel",
                                            color = if (cancelFocused) Color.White else TvAccentRed,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showUrlDialog) {
        TvLiteUrlStreamDialog(
            onStreamUrl = { url, isMagnet ->
                showUrlDialog = false
                onStreamUrl(url, isMagnet)
            },
            onDismiss = { showUrlDialog = false }
        )
    }

    episodeDialogParent?.let { parent ->
        TvLiteEpisodeSelectionDialog(
            parentItem = parent,
            episodes = episodeList,
            isLoading = isLoadingEpisodes,
            onSelectEpisode = { ep ->
                episodeDialogParent = null
                onPlayEpisode(parent, ep)
            },
            onDismiss = { episodeDialogParent = null }
        )
    }
}
