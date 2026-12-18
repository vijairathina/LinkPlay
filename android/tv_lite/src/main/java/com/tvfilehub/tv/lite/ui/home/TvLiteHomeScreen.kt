package com.tvfilehub.tv.lite.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tvfilehub.core.common.formatTime
import com.tvfilehub.core.database.entities.ResumePointEntity
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.tv.lite.ui.components.TvLiteFocusableCard
import com.tvfilehub.tv.lite.ui.components.TvLitePosterArtwork
import com.tvfilehub.tv.lite.ui.theme.*

@Composable
fun TvLiteHomeScreen(
    continueWatching: List<ResumePointEntity>,
    recentMedia: List<DownloadItem>,
    isServerOnline: Boolean,
    onPlayMovie: (streamUrl: String, title: String, startPosMs: Long) -> Unit,
    onOpenPlayerHub: () -> Unit,
    onRefresh: () -> Unit
) {
    val spotlightResume = continueWatching.firstOrNull { it.positionSeconds > 3L }
    val spotlightMovie = recentMedia.firstOrNull()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 36.dp),
        contentPadding = PaddingValues(top = 18.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp)
    ) {
        // 1. Hero Spotlight Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(230.dp)
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF1A1033), Color(0xFF132238), Color(0xFF0B1320))
                        ),
                        shape = RoundedCornerShape(20.dp)
                    )
                    .padding(28.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = TvPrimary.copy(alpha = 0.2f)
                        ) {
                            Text(
                                text = when {
                                    spotlightResume != null -> "★ CONTINUE WATCHING"
                                    spotlightMovie != null -> "★ LATEST ON SERVER"
                                    else -> "★ LINKPLAY LITE"
                                },
                                color = TvPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }

                        Text(
                            text = spotlightResume?.title
                                ?: spotlightMovie?.cleanTitle
                                ?: "Companion Server Ready",
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Text(
                            text = when {
                                spotlightResume != null -> "Resume from ${(spotlightResume.positionSeconds * 1000L).formatTime()}"
                                spotlightMovie != null -> "${spotlightMovie.sizeFormatted} • ${spotlightMovie.status.ifBlank { "Ready to Stream" }}"
                                isServerOnline -> "Connected to Companion Server • Open Video Player to browse"
                                else -> "Waiting for Companion Server connection..."
                            },
                            fontSize = 14.sp,
                            color = TvTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        var playBtnFocused by remember { mutableStateOf(false) }
                        Surface(
                            modifier = Modifier
                                .onFocusChanged { playBtnFocused = it.isFocused }
                                .clickable {
                                    when {
                                        spotlightResume != null -> onPlayMovie(
                                            spotlightResume.streamUrl,
                                            spotlightResume.title,
                                            spotlightResume.positionSeconds * 1000L
                                        )
                                        spotlightMovie != null && spotlightMovie.effectivePlayUrl.isNotBlank() -> onPlayMovie(
                                            spotlightMovie.effectivePlayUrl,
                                            spotlightMovie.cleanTitle,
                                            0L
                                        )
                                        else -> onOpenPlayerHub()
                                    }
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = if (playBtnFocused) TvPrimary else TvPrimary.copy(alpha = 0.88f),
                            border = BorderStroke(if (playBtnFocused) 2.5.dp else 1.dp, Color.White)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                Text(
                                    text = if (spotlightResume != null) "Continue Watch" else if (spotlightMovie != null) "Play Video" else "Video Player",
                                    color = Color.Black,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        }

                        var playerBtnFocused by remember { mutableStateOf(false) }
                        Surface(
                            modifier = Modifier
                                .onFocusChanged { playerBtnFocused = it.isFocused }
                                .clickable(onClick = onOpenPlayerHub),
                            shape = RoundedCornerShape(10.dp),
                            color = if (playerBtnFocused) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f),
                            border = BorderStroke(if (playerBtnFocused) 2.dp else 1.dp, if (playerBtnFocused) TvPrimary else Color.White.copy(alpha = 0.22f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.PlayCircle, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Text("Browse Library", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            }
                        }

                        var refreshFocused by remember { mutableStateOf(false) }
                        Surface(
                            modifier = Modifier
                                .onFocusChanged { refreshFocused = it.isFocused }
                                .clickable(onClick = onRefresh),
                            shape = RoundedCornerShape(10.dp),
                            color = if (refreshFocused) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
                            border = BorderStroke(if (refreshFocused) 2.dp else 1.dp, if (refreshFocused) TvPrimary else Color.White.copy(alpha = 0.18f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh", tint = Color.White, modifier = Modifier.size(18.dp))
                                Text("Refresh", color = Color.White, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        }

        // 2. Continue Watching Row (separate)
        if (continueWatching.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "▶ Continue Watching",
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(continueWatching, key = { it.mediaKey }) { rp ->
                            val pct = if (rp.durationSeconds > 0L) (rp.positionSeconds.toFloat() / rp.durationSeconds.toFloat()).coerceIn(0.03f, 0.98f) else 0.35f
                            TvLiteFocusableCard(
                                modifier = Modifier
                                    .width(240.dp)
                                    .height(164.dp),
                                onClick = { onPlayMovie(rp.streamUrl, rp.title, rp.positionSeconds * 1000L) }
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(modifier = Modifier.fillMaxWidth().height(98.dp)) {
                                        TvLitePosterArtwork(title = rp.title, modifier = Modifier.fillMaxSize())
                                        LinearProgressIndicator(
                                            progress = { pct },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(4.dp)
                                                .align(Alignment.BottomCenter),
                                            color = TvPrimary,
                                            trackColor = Color.Black.copy(alpha = 0.6f)
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = rp.title,
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "Resume • ${(rp.positionSeconds * 1000L).formatTime()}",
                                            color = TvPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 3. Recent Server Media Row (separate)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "🎬 Recent Server Media",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                if (recentMedia.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = TvSurfaceCard,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.1f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (isServerOnline) "No videos on server yet. Open Video Player to stream a URL or magnet." else "Server unreachable. Check Server IP in top bar.",
                            color = TvTextMuted,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(24.dp)
                        )
                    }
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(recentMedia.take(20), key = { it.id }) { movie ->
                            TvLiteFocusableCard(
                                modifier = Modifier
                                    .width(240.dp)
                                    .height(164.dp),
                                onClick = {
                                    val url = movie.effectivePlayUrl
                                    if (url.isNotBlank()) onPlayMovie(url, movie.cleanTitle, 0L)
                                }
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(modifier = Modifier.fillMaxWidth().height(98.dp)) {
                                        TvLitePosterArtwork(title = movie.cleanTitle, modifier = Modifier.fillMaxSize())
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (movie.isDownloading) TvPrimary else TvAccentGreen,
                                            modifier = Modifier.padding(8.dp).align(Alignment.TopStart)
                                        ) {
                                            Text(
                                                text = if (movie.isDownloading) "${movie.progress}%" else "READY",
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
                                            text = movie.sizeFormatted.ifBlank { "Server Stream" },
                                            color = TvTextMuted,
                                            fontSize = 11.sp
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
}
