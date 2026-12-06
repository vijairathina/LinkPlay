package com.tvfilehub.tv.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.AppResult
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.StorageSource
import com.tvfilehub.core.models.TorrentEpisode
import com.tvfilehub.tv.TvApp
import com.tvfilehub.tv.ui.components.TvFocusableCard
import com.tvfilehub.tv.ui.components.TvSortOrder
import com.tvfilehub.tv.ui.components.TvSortPill
import com.tvfilehub.tv.ui.components.TvVideoThumbnail
import com.tvfilehub.tv.ui.theme.*
import kotlinx.coroutines.launch

@Composable
fun TvPlayerHubScreen(
    availableMovies: List<DownloadItem>,
    currentlyDownloading: List<DownloadItem>,
    onPlayMovie: (streamUrl: String, title: String) -> Unit,
    onPlayEpisode: (item: DownloadItem, episode: TorrentEpisode) -> Unit = { _, _ -> },
    onPrioritize: (String) -> Unit,
    onCancel: (String) -> Unit = {},
    onSetLowPriority: (String) -> Unit,
    onSetNormalPriority: (String) -> Unit,
    onDelete: (String) -> Unit,
    onRefresh: () -> Unit,
    onOpenUrlDialog: () -> Unit,
    onOpenStorageDialog: () -> Unit,
    onOpenSettingsDialog: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("tvfilehub_tv_prefs", Context.MODE_PRIVATE) }
    var selectedSubtab by remember { mutableStateOf(0) } // 0: Available, 1: Downloads
    val firstDownloadPlayFocus = remember { FocusRequester() }
    var activeEpisodeItem by remember { mutableStateOf<DownloadItem?>(null) }
    var episodeList by remember { mutableStateOf<List<TorrentEpisode>>(emptyList()) }
    var isLoadingEpisodes by remember { mutableStateOf(false) }

    fun openEpisodes(item: DownloadItem) {
        activeEpisodeItem = item
        if (item.episodes.isNotEmpty()) {
            episodeList = item.episodes
            isLoadingEpisodes = false
        } else {
            episodeList = emptyList()
            isLoadingEpisodes = true
            scope.launch {
                val res = TvApp.instance.torrentRepository.getTorrentFiles(item.name)
                if (res is AppResult.Success) {
                    episodeList = res.data.episodes
                }
                isLoadingEpisodes = false
            }
        }
    }

    val initialSort = remember {
        if (prefs.getString("tv_sort_order", "alpha") == "recent") TvSortOrder.RECENT else TvSortOrder.ALPHA
    }
    var sortOrder by remember { mutableStateOf(initialSort) }

    val displayMovies = remember(availableMovies, sortOrder) {
        when (sortOrder) {
            TvSortOrder.RECENT -> {
                availableMovies.sortedWith(
                    compareByDescending<DownloadItem> { (it.mtime ?: 0L).takeIf { m -> m > 0L } ?: (it.timestamp ?: 0L) }
                )
            }
            TvSortOrder.ALPHA -> {
                availableMovies.sortedBy { it.cleanTitle.lowercase().trim() }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 16.dp)
    ) {
        // Banner Header & Action Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "🎬 Video Player & Downloads",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White
                )
                Text(
                    text = "Synced with Server • Autonomous BitTorrent Streaming Engine",
                    style = MaterialTheme.typography.bodySmall,
                    color = TvPrimary
                )
            }

            // Quick TV Remote Action Buttons
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TvActionButton(label = "🔄 Refresh", onClick = onRefresh)
                if (!com.tvfilehub.tv.tailscale.TailscaleProvider.isAvailable) {
                    TvActionButton(label = "📁 Storage", onClick = onOpenStorageDialog)
                }
                TvActionButton(label = "🔗 URL / Magnet", onClick = onOpenUrlDialog)
                TvActionButton(label = "⚙️ Settings", onClick = onOpenSettingsDialog)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Subtabs: Available Videos vs Active Downloads + Sort Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvSubtabPill(
                    label = "✅ Available Videos (${availableMovies.size})",
                    isSelected = selectedSubtab == 0,
                    onClick = { selectedSubtab = 0 }
                )
                TvSubtabPill(
                    label = "⚡ Active Downloads & Queue (${currentlyDownloading.size})",
                    isSelected = selectedSubtab == 1,
                    modifier = if (currentlyDownloading.isNotEmpty()) {
                        Modifier.focusProperties { down = firstDownloadPlayFocus }
                    } else Modifier,
                    onClick = { selectedSubtab = 1 }
                )
            }

            // Recent & A-Z Sort Options for Available Videos
            if (selectedSubtab == 0 && availableMovies.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Sort:",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.6f)
                    )
                    TvSortPill(
                        label = "⏱ Recent",
                        isSelected = sortOrder == TvSortOrder.RECENT,
                        onClick = {
                            if (sortOrder != TvSortOrder.RECENT) {
                                sortOrder = TvSortOrder.RECENT
                                prefs.edit().putString("tv_sort_order", "recent").apply()
                                Toast.makeText(context, "Sorted by Recent", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                    TvSortPill(
                        label = "🔤 A-Z",
                        isSelected = sortOrder == TvSortOrder.ALPHA,
                        onClick = {
                            if (sortOrder != TvSortOrder.ALPHA) {
                                sortOrder = TvSortOrder.ALPHA
                                prefs.edit().putString("tv_sort_order", "alpha").apply()
                                Toast.makeText(context, "Sorted A to Z", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Content
        if (selectedSubtab == 0) {
            if (displayMovies.isEmpty()) {
                TvEmptyState(
                    icon = Icons.Default.Movie,
                    title = "No Completed Videos",
                    subtitle = "Videos completed on the Server will automatically appear here."
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(displayMovies, key = { it.id }) { movie ->
                        TvAvailableMovieCard(
                            movie = movie,
                            onPlay = {
                                val url = movie.effectivePlayUrl
                                if (url.isNotBlank()) onPlayMovie(url, movie.cleanTitle)
                            }
                        )
                    }
                }
            }
        } else {
            if (currentlyDownloading.isEmpty()) {
                TvEmptyState(
                    icon = Icons.Default.CloudDownload,
                    title = "No Active Downloads",
                    subtitle = "Upload .torrent files or add Magnet links from Phone or URL dialog."
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(currentlyDownloading.size, key = { idx -> currentlyDownloading[idx].id }) { idx ->
                        val item = currentlyDownloading[idx]
                        TvDownloadingItemRow(
                            item = item,
                            playFocusRequester = if (idx == 0) firstDownloadPlayFocus else null,
                            onPrioritize = {
                                if (item.hasMultipleEpisodes || item.episodes.isNotEmpty() || item.totalEpisodes > 1) {
                                    openEpisodes(item)
                                } else {
                                    onPrioritize(item.name)
                                }
                            },
                            onCancel = { onCancel(item.name) },
                            onSetLow = { onSetLowPriority(item.name) },
                            onSetNormal = { onSetNormalPriority(item.name) },
                            onDelete = { onDelete(item.name) }
                        )
                    }
                }
            }
        }

        val epParent = activeEpisodeItem
        if (epParent != null) {
            TvEpisodeSelectionDialog(
                item = epParent,
                episodes = episodeList,
                isLoading = isLoadingEpisodes,
                onSelectEpisode = { ep ->
                    activeEpisodeItem = null
                    onPlayEpisode(epParent, ep)
                },
                onDismiss = { activeEpisodeItem = null }
            )
        }
    }
}

@Composable
fun TvAvailableMovieCard(
    movie: DownloadItem,
    onPlay: () -> Unit
) {
    val (badgeBg, badgeColor, badgeText) = when (movie.storageSource) {
        StorageSource.LOCAL_STORAGE -> Triple(Color(0xFF10B981).copy(alpha = 0.85f), Color.White, "Local")
        StorageSource.USB_DRIVE -> Triple(Color(0xFFF59E0B).copy(alpha = 0.9f), Color.Black, "USB")
        StorageSource.SERVER -> Triple(TvPrimary.copy(alpha = 0.88f), TvBackground, "Server")
    }
    var isFocused by remember { mutableStateOf(false) }
    val thumbSource = movie.effectivePlayUrl

    TvFocusableCard(
        modifier = Modifier
            .fillMaxWidth()
            .height(232.dp)
            .onFocusChanged { isFocused = it.isFocused },
        onClick = onPlay
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 16:9 Thumbnail Area
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(152.dp)
                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
            ) {
                TvVideoThumbnail(
                    mediaSource = thumbSource,
                    contentDescription = movie.cleanTitle,
                    modifier = Modifier.fillMaxSize()
                )

                // Bottom gradient scrim for readability
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.15f),
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.65f)
                                )
                            )
                        )
                )

                // Top badges: Source (left) & Size (right)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(shape = RoundedCornerShape(6.dp), color = badgeBg) {
                        Text(
                            text = badgeText,
                            color = badgeColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    Surface(shape = RoundedCornerShape(6.dp), color = Color.Black.copy(alpha = 0.65f)) {
                        Text(
                            text = movie.sizeFormatted,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                // Centered Play Pill
                Surface(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(46.dp),
                    shape = CircleShape,
                    color = if (isFocused) TvPrimary else Color.Black.copy(alpha = 0.6f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play",
                            tint = if (isFocused) TvBackground else Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            // Title & Status Footer
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = movie.cleanTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isFocused) TvPrimary else Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 18.sp
                )
                Text(
                    text = if (movie.storageSource == StorageSource.SERVER) "Instant Stream • Ready"
                    else "Offline Ready (${movie.storageSource.label})",
                    fontSize = 11.sp,
                    color = TvTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvDownloadingItemRow(
    item: DownloadItem,
    playFocusRequester: FocusRequester? = null,
    onPrioritize: () -> Unit,
    onCancel: () -> Unit = {},
    onSetLow: () -> Unit,
    onSetNormal: () -> Unit,
    onDelete: () -> Unit
) {
    val playFocus = playFocusRequester ?: remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val deleteFocus = remember { FocusRequester() }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = TvCard,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.08f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = item.cleanTitle, style = MaterialTheme.typography.titleSmall, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.width(12.dp))
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (item.priority == "Highest") TvDanger.copy(alpha = 0.25f) else TvSecondary.copy(alpha = 0.25f)
                ) {
                    Text(
                        text = item.priorityBadge.ifBlank { item.priority },
                        color = if (item.priority == "Highest") TvDanger else TvPrimary,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = (item.progress.toFloat() / 100f).coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = TvPrimary,
                trackColor = TvBackground
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val pctText = String.format("%.1f%%", item.progress)
                val statusPrefix = if (item.status.isNotBlank()) "${item.status} • " else ""
                Text(
                    text = "$statusPrefix$pctText • ${item.speed} • ${item.peers} peers",
                    fontSize = 12.sp,
                    color = TvPrimary
                )
                Text(
                    text = if (item.total.isNotBlank()) "${item.downloaded} / ${item.total} • ETA: ${item.timeRemaining}" else item.name,
                    fontSize = 12.sp,
                    color = TvTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 420.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TvActionButton(
                    label = "▶ Play",
                    modifier = Modifier
                        .focusRequester(playFocus)
                        .focusProperties {
                            left = playFocus
                            right = cancelFocus
                        },
                    onClick = onPrioritize
                )
                TvActionButton(
                    label = "⏹ Cancel",
                    modifier = Modifier
                        .focusRequester(cancelFocus)
                        .focusProperties {
                            left = playFocus
                            right = deleteFocus
                        },
                    onClick = onCancel
                )
                TvActionButton(
                    label = "🗑 Delete",
                    modifier = Modifier
                        .focusRequester(deleteFocus)
                        .focusProperties {
                            left = cancelFocus
                            right = deleteFocus
                        },
                    onClick = onDelete
                )
            }
        }
    }
}

@Composable
fun TvSubtabPill(
    label: String,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .background(
                color = when {
                    isFocused -> TvPrimary.copy(alpha = 0.3f)
                    isSelected -> TvSurface
                    else -> Color.Transparent
                },
                shape = RoundedCornerShape(10.dp)
            )
            .border(
                width = if (isFocused) 2.dp else if (isSelected) 1.dp else 0.dp,
                color = if (isFocused) TvFocusBorder else if (isSelected) Color.White.copy(alpha = 0.2f) else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text(text = label, color = if (isFocused || isSelected) TvPrimary else TvTextSecondary, fontSize = 15.sp)
    }
}

@Composable
fun TvActionButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(onClick = onClick)
            .background(
                color = if (isFocused) TvPrimary.copy(alpha = 0.3f) else TvSurface,
                shape = RoundedCornerShape(8.dp)
            )
            .border(
                width = if (isFocused) 2.dp else 1.dp,
                color = if (isFocused) TvFocusBorder else Color.White.copy(alpha = 0.1f),
                shape = RoundedCornerShape(8.dp)
            )
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text = label, color = if (isFocused) TvPrimary else Color.White, fontSize = 13.sp)
    }
}

@Composable
fun TvEmptyState(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    Box(modifier = Modifier.fillMaxSize().padding(48.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = TvTextSecondary, modifier = Modifier.size(64.dp))
            Spacer(modifier = Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White)
            Spacer(modifier = Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = TvTextSecondary)
        }
    }
}

@Composable
fun TvEpisodeSelectionDialog(
    item: DownloadItem,
    episodes: List<TorrentEpisode>,
    isLoading: Boolean,
    onSelectEpisode: (TorrentEpisode) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = TvSurface,
        title = {
            Column {
                Text(
                    text = "Select Episode",
                    color = TvPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = item.cleanTitle,
                    color = Color.White,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp)) {
                when {
                    isLoading -> {
                        Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = TvPrimary)
                        }
                    }
                    episodes.isEmpty() -> {
                        Text(
                            text = "No episodes found for this torrent yet.",
                            color = TvTextSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                    else -> {
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(episodes, key = { it.index }) { ep ->
                                TvFocusableCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = { onSelectEpisode(ep) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayCircle,
                                                contentDescription = null,
                                                tint = TvPrimary,
                                                modifier = Modifier.size(28.dp)
                                            )
                                            Column {
                                                Text(
                                                    text = ep.name.ifBlank { "Episode ${ep.index + 1}" },
                                                    color = Color.White,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = ep.sizeFormatted.ifBlank { ep.sizeStr },
                                                    color = TvTextSecondary,
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (ep.isDownloaded) TvSuccess.copy(alpha = 0.2f) else TvPrimary.copy(alpha = 0.2f)
                                        ) {
                                            Text(
                                                text = if (ep.isDownloaded) "Ready" else "Stream",
                                                color = if (ep.isDownloaded) TvSuccess else TvPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = TvTextSecondary)
            }
        }
    )
}
