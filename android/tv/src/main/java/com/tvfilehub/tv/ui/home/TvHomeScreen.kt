package com.tvfilehub.tv.ui.home

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.formatTime
import com.tvfilehub.core.database.entities.ResumePointEntity
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.tv.navigation.TvDestination
import com.tvfilehub.tv.ui.components.TvFocusableCard
import com.tvfilehub.tv.ui.components.TvSortOrder
import com.tvfilehub.tv.ui.components.TvSortPill
import com.tvfilehub.tv.ui.theme.*
import kotlinx.coroutines.delay

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvHomeScreen(
    featuredMovie: DownloadItem?,
    continueWatching: List<ResumePointEntity>,
    availableMovies: List<DownloadItem> = emptyList(),
    serverIp: String,
    onNavigate: (TvDestination) -> Unit,
    onPlayMedia: (streamUrl: String, title: String, startPosSec: Long) -> Unit,
    heroFocusRequester: FocusRequester? = null,
    homeTabFocusRequester: FocusRequester? = null,
    onOpenAdBlockModal: () -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("tvfilehub_tv_prefs", Context.MODE_PRIVATE) }
    val initialSort = remember {
        if (prefs.getString("tv_sort_order", "recent") == "alpha") TvSortOrder.ALPHA else TvSortOrder.RECENT
    }
    var sortOrder by remember { mutableStateOf(initialSort) }

    val sortedAvailableMovies = remember(availableMovies, sortOrder) {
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

    val spotlightResume = continueWatching.firstOrNull()
    val localHeroFocusRequester = heroFocusRequester ?: remember { FocusRequester() }
    val fromStartFocusRequester = remember { FocusRequester() }
    val sendPhoneFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(150)
        try {
            localHeroFocusRequester.requestFocus()
        } catch (_: Exception) {}
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        // 1. Hero Spotlight Banner (Apple TV / Google TV Style)
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                TvSecondary.copy(alpha = 0.5f),
                                Color(0xFF0F172A),
                                TvBackground.copy(alpha = 0.95f)
                            )
                        )
                    )
                    .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), RoundedCornerShape(16.dp))
                    .padding(28.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Badges Row
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (spotlightResume != null) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFF8B5CF6).copy(alpha = 0.25f)
                                ) {
                                    Text(
                                        text = "★ RESUME WATCHING",
                                        color = Color(0xFFA78BFA),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = TvPrimary.copy(alpha = 0.2f)
                                ) {
                                    Text(
                                        text = "RESUME",
                                        color = TvPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFFF59E0B).copy(alpha = 0.2f)
                                ) {
                                    Text(
                                        text = spotlightResume.positionSeconds.formatTime(),
                                        color = Color(0xFFF59E0B),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = TvPrimary.copy(alpha = 0.25f)
                                ) {
                                    Text(
                                        text = "★ FEATURED STREAM",
                                        color = TvPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color.White.copy(alpha = 0.1f)
                                ) {
                                    Text(
                                        text = "EXOPLAYER 4K",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        // Title & Description
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val title = spotlightResume?.title ?: featuredMovie?.cleanTitle ?: "LinkPlay Video Hub"
                            Text(
                                text = title,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )

                            val subtitle = if (spotlightResume != null) {
                                "Saved Resume Point: ${spotlightResume.positionSeconds.formatTime()} • High-Speed Streaming"
                            } else {
                                "High-Performance Media Hub • Wireless Phone Transfer • Seamless Torrent Streaming"
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = TvTextSecondary
                            )
                        }

                        // Progress Bar for Resume Item
                        if (spotlightResume != null && spotlightResume.durationSeconds > 0) {
                            val progress = (spotlightResume.positionSeconds.toFloat() / spotlightResume.durationSeconds.toFloat()).coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = progress,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = TvPrimary,
                                trackColor = Color.DarkGray
                            )
                        }

                        // D-pad Accessible TV Action Buttons (Focusable, Selectable)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (spotlightResume != null) {
                                // 1. Continue Watch Button
                                TvHeroButton(
                                    modifier = Modifier
                                        .focusRequester(localHeroFocusRequester)
                                        .focusProperties {
                                            if (homeTabFocusRequester != null) up = homeTabFocusRequester
                                            right = fromStartFocusRequester
                                        },
                                    text = "Continue Watch",
                                    icon = Icons.Default.PlayArrow,
                                    isPrimary = true,
                                    onClick = {
                                        onPlayMedia(
                                            spotlightResume.streamUrl,
                                            spotlightResume.title,
                                            spotlightResume.positionSeconds
                                        )
                                    }
                                )

                                // 2. Start from Beginning Button
                                TvHeroButton(
                                    modifier = Modifier
                                        .focusRequester(fromStartFocusRequester)
                                        .focusProperties {
                                            if (homeTabFocusRequester != null) up = homeTabFocusRequester
                                            left = localHeroFocusRequester
                                            right = sendPhoneFocusRequester
                                        },
                                    text = "From Start",
                                    icon = Icons.Default.Replay,
                                    isPrimary = false,
                                    onClick = {
                                        onPlayMedia(spotlightResume.streamUrl, spotlightResume.title, 0L)
                                    }
                                )

                                // 3. Send from Phone Button
                                TvHeroButton(
                                    modifier = Modifier
                                        .focusRequester(sendPhoneFocusRequester)
                                        .focusProperties {
                                            if (homeTabFocusRequester != null) up = homeTabFocusRequester
                                            left = fromStartFocusRequester
                                        },
                                    text = "Send from Phone",
                                    icon = Icons.Default.Send,
                                    isPrimary = false,
                                    onClick = { onNavigate(TvDestination.Receiver) }
                                )
                            } else {
                                // 1. Stream in Video Player
                                TvHeroButton(
                                    modifier = Modifier
                                        .focusRequester(localHeroFocusRequester)
                                        .focusProperties {
                                            if (homeTabFocusRequester != null) up = homeTabFocusRequester
                                            right = sendPhoneFocusRequester
                                        },
                                    text = "Stream in Video Player",
                                    icon = Icons.Default.PlayArrow,
                                    isPrimary = true,
                                    onClick = {
                                        if (featuredMovie != null && featuredMovie.effectivePlayUrl.isNotBlank()) {
                                            onPlayMedia(featuredMovie.effectivePlayUrl, featuredMovie.cleanTitle, 0L)
                                        } else {
                                            onNavigate(TvDestination.Player)
                                        }
                                    }
                                )

                                // 2. Send from Phone
                                TvHeroButton(
                                    modifier = Modifier
                                        .focusRequester(sendPhoneFocusRequester)
                                        .focusProperties {
                                            if (homeTabFocusRequester != null) up = homeTabFocusRequester
                                            left = localHeroFocusRequester
                                        },
                                    text = "Send from Phone",
                                    icon = Icons.Default.Send,
                                    isPrimary = false,
                                    onClick = { onNavigate(TvDestination.Receiver) }
                                )
                            }
                        }
                    }
                }
            }

        // 2. Continue Watching Carousel (Placed right after Spotlight for instant TV remote access)
        if (continueWatching.isNotEmpty()) {
            item {
                Text(
                    text = "🎬 Continue Watching & Recent Videos",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(12.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(continueWatching, key = { it.mediaKey }) { item ->
                        TvFocusableCard(
                            modifier = Modifier.width(320.dp).height(125.dp),
                            onClick = {
                                onPlayMedia(item.streamUrl, item.title, item.positionSeconds)
                            }
                        ) { isFocused ->
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayCircle,
                                        contentDescription = null,
                                        tint = if (isFocused) TvPrimary else Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                val progress = if (item.durationSeconds > 0) {
                                    (item.positionSeconds.toFloat() / item.durationSeconds.toFloat()).coerceIn(0f, 1f)
                                } else 0f
                                LinearProgressIndicator(
                                    progress = progress,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = TvPrimary,
                                    trackColor = TvBackground
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Resumes at ${item.positionSeconds.formatTime()}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TvPrimary
                                    )
                                    Text(
                                        text = item.durationSeconds.formatTime(),
                                        fontSize = 12.sp,
                                        color = TvTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2.1 Available Videos Library Carousel with Recent / A-Z Sort Options
        if (availableMovies.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "📽 Available Videos (${availableMovies.size})",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Sort:",
                            style = MaterialTheme.typography.bodySmall,
                            color = TvTextSecondary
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
                Spacer(modifier = Modifier.height(12.dp))
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(sortedAvailableMovies, key = { it.id }) { movie ->
                        TvFocusableCard(
                            modifier = Modifier.width(320.dp).height(125.dp),
                            onClick = {
                                val url = movie.effectivePlayUrl
                                if (url.isNotBlank()) onPlayMedia(url, movie.cleanTitle, 0L)
                            }
                        ) { isFocused ->
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayCircle,
                                        contentDescription = null,
                                        tint = if (isFocused) TvPrimary else Color.White,
                                        modifier = Modifier.size(26.dp)
                                    )
                                    Text(
                                        text = movie.cleanTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${movie.sizeFormatted} • Ready",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TvPrimary
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = TvPrimary.copy(alpha = 0.2f)
                                    ) {
                                        Text(
                                            text = "PLAY",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TvPrimary,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Quick Launch Row (3 Clean Tiles)
        item {
            Text(
                text = "🚀 Quick Launch",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Video Player Tile
                TvFocusableCard(
                    modifier = Modifier.weight(1f).height(120.dp),
                    onClick = { onNavigate(TvDestination.Player) }
                ) { isFocused ->
                    Column(modifier = Modifier.padding(16.dp)) {
                        Icon(
                            Icons.Default.PlayCircle,
                            contentDescription = null,
                            tint = if (isFocused) Color.White else TvPrimary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Video Player", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        Text("BitTorrent Streaming & Media", fontSize = 12.sp, color = TvTextSecondary)
                    }
                }

                // Wireless Receiver Tile
                TvFocusableCard(
                    modifier = Modifier.weight(1f).height(120.dp),
                    onClick = { onNavigate(TvDestination.Receiver) }
                ) { isFocused ->
                    Column(modifier = Modifier.padding(16.dp)) {
                        Icon(
                            Icons.Default.Send,
                            contentDescription = null,
                            tint = if (isFocused) Color.White else TvSuccess,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Wireless Receiver", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        Text("Send Videos from Phone / PC", fontSize = 12.sp, color = TvTextSecondary)
                    }
                }

                // Storage Explorer Tile
                TvFocusableCard(
                    modifier = Modifier.weight(1f).height(120.dp),
                    onClick = { onNavigate(TvDestination.FileManager) }
                ) { isFocused ->
                    Column(modifier = Modifier.padding(16.dp)) {
                        Icon(
                            Icons.Default.Folder,
                            contentDescription = null,
                            tint = if (isFocused) Color.White else TvWarning,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Storage Explorer", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        Text("Browse USB & Local Storage", fontSize = 12.sp, color = TvTextSecondary)
                    }
                }
            }
        }

        // 4. System & Companion Network Gauges
        item {
            Text(
                text = "📊 TV Hub Status & Storage Health",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Storage Gauge
                Card(
                    modifier = Modifier.weight(1f).height(120.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = TvSurface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Storage, contentDescription = null, tint = TvPrimary, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Active Storage Target", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("USB Drive / Server Storage", fontSize = 13.sp, color = TvPrimary)
                        Text("Target: /LinkPlay/Received/", fontSize = 12.sp, color = TvTextSecondary)
                    }
                }

                // Companion Network Gauge
                Card(
                    modifier = Modifier.weight(1f).height(120.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = TvSurface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Wifi, contentDescription = null, tint = TvSuccess, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Companion Bridge Network", style = MaterialTheme.typography.titleSmall, color = Color.White)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Host: http://$serverIp:8080", fontSize = 13.sp, color = TvSuccess)
                        Text("WebSocket: Connected • Port 8080", fontSize = 12.sp, color = TvTextSecondary)
                    }
                }
            }
        }
    }
}

/**
 * 10-Foot D-Pad Focusable TV Button with high-contrast active states.
 */
@Composable
fun TvHeroButton(
    modifier: Modifier = Modifier,
    text: String,
    icon: ImageVector? = null,
    isPrimary: Boolean = true,
    onClick: () -> Unit
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isFocused) 1.08f else 1.0f,
        animationSpec = tween(durationMillis = 150),
        label = "heroBtnScale"
    )

    val interactionSource = remember { MutableInteractionSource() }

    Surface(
        modifier = modifier
            .scale(scale)
            .onFocusChanged { isFocused = it.isFocused }
            .focusable(interactionSource = interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        shape = RoundedCornerShape(10.dp),
        color = when {
            isFocused -> TvPrimary
            isPrimary -> Color(0xFF003040)
            else -> Color.White.copy(alpha = 0.08f)
        },
        border = BorderStroke(
            width = if (isFocused) 3.dp else 1.5.dp,
            color = when {
                isFocused -> Color.White
                isPrimary -> TvPrimary.copy(alpha = 0.6f)
                else -> Color.White.copy(alpha = 0.25f)
            }
        ),
        shadowElevation = if (isFocused) 12.dp else 0.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = if (isFocused) TvBackground else if (isPrimary) TvPrimary else Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = text,
                color = if (isFocused) TvBackground else if (isPrimary) TvPrimary else Color.White,
                fontWeight = if (isFocused) FontWeight.ExtraBold else FontWeight.SemiBold,
                fontSize = 15.sp
            )
        }
    }
}
