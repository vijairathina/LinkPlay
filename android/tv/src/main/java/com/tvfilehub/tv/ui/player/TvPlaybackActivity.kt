package com.tvfilehub.tv.ui.player

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.tvfilehub.core.common.formatTime
import com.tvfilehub.core.services.AudioTrackInfo
import com.tvfilehub.core.services.MediaPlaybackManager
import com.tvfilehub.tv.TvApp
import com.tvfilehub.tv.torrent.TvLocalTorrentEngine
import com.tvfilehub.tv.ui.components.TvVideoThumbnailCache
import com.tvfilehub.tv.ui.theme.TvBackground
import com.tvfilehub.tv.ui.theme.TvFocusBorder
import com.tvfilehub.tv.ui.theme.TvPrimary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class SeekPreviewData(
    val targetPositionMs: Long,
    val durationMs: Long,
    val deltaMs: Long,
    val isForward: Boolean
)

class TvPlaybackActivity : ComponentActivity() {

    private lateinit var playbackManager: MediaPlaybackManager
    private var streamUrl: String = ""
    private var videoTitle: String = ""
    private var initialSeekMs: Long = 0L

    private var playlistUrls = ArrayList<String>()
    private var playlistTitles = ArrayList<String>()
    private var currentPlaylistIndex: Int = 0

    private val isOsdVisible = mutableStateOf(false)
    private val isSeekBarFocused = mutableStateOf(false)
    private val seekFeedbackText = mutableStateOf<String?>(null)
    private val seekPreviewState = mutableStateOf<SeekPreviewData?>(null)
    private val aspectFeedbackText = mutableStateOf<String?>(null)
    private val isAudioDialogVisible = mutableStateOf(false)

    private var osdHideJob: Job? = null
    private var feedbackHideJob: Job? = null

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TvVideoThumbnailCache.isPaused = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        streamUrl = intent.getStringExtra(EXTRA_STREAM_URL) ?: ""
        videoTitle = intent.getStringExtra(EXTRA_TITLE) ?: "TV Video Stream"
        initialSeekMs = intent.getLongExtra(EXTRA_START_POS, 0L)
        playlistUrls = intent.getStringArrayListExtra(EXTRA_PLAYLIST_URLS) ?: arrayListOf()
        playlistTitles = intent.getStringArrayListExtra(EXTRA_PLAYLIST_TITLES) ?: arrayListOf()
        currentPlaylistIndex = intent.getIntExtra(EXTRA_PLAYLIST_INDEX, 0)

        playbackManager = MediaPlaybackManager(this)
        playbackManager.initializePlayer().addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                android.util.Log.e("TvPlaybackError", "URL=$streamUrl code=${error.errorCodeName} msg=${error.message}", error.cause ?: error)
            }
        })

        val isLocalStreamWaiting = streamUrl.contains("127.0.0.") && !TvLocalTorrentEngine.instance.isStreamHeadReady(streamUrl)
        if (streamUrl.isNotBlank() && !isLocalStreamWaiting) {
            playbackManager.playMedia(streamUrl, videoTitle, initialSeekMs)
            // Record immediately so this video moves to #1 in Recent Videos
            CoroutineScope(Dispatchers.IO).launch {
                TvApp.instance.mediaRepository.saveResumePoint(
                    key = streamUrl,
                    title = videoTitle,
                    streamUrl = streamUrl,
                    positionSec = (initialSeekMs / 1000).coerceAtLeast(0L),
                    durationSec = 0L
                )
            }
        }

        // Asynchronously populate playlist from available movies if not explicitly provided
        lifecycleScope.launch {
            try {
                if (playlistUrls.isEmpty()) {
                    TvApp.instance.mediaRepository.getAvailableMovies().collect { result ->
                        if (result is com.tvfilehub.core.common.AppResult.Success) {
                            val prefs = getSharedPreferences("tvfilehub_tv_prefs", MODE_PRIVATE)
                            val sortOrder = prefs.getString("tv_sort_order", "alpha") ?: "alpha"
                            val movies = if (sortOrder == "recent") {
                                result.data.sortedByDescending { (it.mtime ?: 0L).takeIf { m -> m > 0L } ?: (it.timestamp ?: 0L) }
                            } else {
                                result.data.sortedBy { it.cleanTitle.lowercase() }
                            }
                            if (movies.isNotEmpty() && playlistUrls.isEmpty()) {
                                val urls = ArrayList<String>()
                                val titles = ArrayList<String>()
                                movies.forEach { m ->
                                    val u = m.streamUrl ?: ""
                                    if (u.isNotBlank()) {
                                        urls.add(u)
                                        titles.add(m.cleanTitle)
                                    }
                                }
                                if (urls.isNotEmpty()) {
                                    playlistUrls = urls
                                    playlistTitles = titles
                                    val foundIdx = playlistUrls.indexOfFirst { it == streamUrl || it.contains(streamUrl) }
                                    if (foundIdx >= 0) {
                                        currentPlaylistIndex = foundIdx
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {}
        }

        scheduleOsdAutoHide()

        setContent {
            val playbackState by playbackManager.playbackState.collectAsState()
            val aspectMode by playbackManager.aspectRatioMode.collectAsState()
            var bufferedPct by remember { mutableIntStateOf(0) }
            var downloadSpeedText by remember { mutableStateOf<String?>(null) }
            var isWaitingForTorrentHead by remember {
                mutableStateOf(streamUrl.contains("127.0.0.") && !TvLocalTorrentEngine.instance.isStreamHeadReady(streamUrl))
            }

            LaunchedEffect(streamUrl) {
                if (isWaitingForTorrentHead) {
                    while (!TvLocalTorrentEngine.instance.isStreamHeadReady(streamUrl)) {
                        bufferedPct = TvLocalTorrentEngine.instance.getStreamBufferPercent(streamUrl, 0L, 0L)
                        kotlinx.coroutines.delay(400)
                    }
                    isWaitingForTorrentHead = false
                    playbackManager.playMedia(streamUrl, videoTitle, initialSeekMs)
                }
            }

            LaunchedEffect(playbackState.isBuffering, isWaitingForTorrentHead) {
                while (playbackState.isBuffering && !isWaitingForTorrentHead) {
                    val activeUrl = playbackState.mediaUrl.ifBlank { streamUrl }
                    val exoBuf = playbackManager.initializePlayer().bufferedPercentage.coerceIn(0, 100)
                    val torrentBuf = if (activeUrl.contains("127.0.0.")) {
                        TvLocalTorrentEngine.instance.getStreamBufferPercent(
                            activeUrl,
                            playbackState.currentPositionMs,
                            playbackState.durationMs
                        )
                    } else 0
                    bufferedPct = if (exoBuf > 0) exoBuf else torrentBuf
                    kotlinx.coroutines.delay(250)
                }
            }

            LaunchedEffect(playbackState.mediaUrl) {
                while (true) {
                    val activeUrl = playbackState.mediaUrl.ifBlank { streamUrl }
                    val localStats = TvLocalTorrentEngine.instance.getStatsByStreamUrl(activeUrl)
                    if (localStats != null && localStats.isDownloading) {
                        val pct = String.format("%.1f%%", localStats.progress)
                        downloadSpeedText = "⬇ ${localStats.speed} • $pct (${localStats.peers} peers)"
                    } else if (activeUrl.contains(":8889")) {
                        val res = TvApp.instance.torrentRepository.getTorrentStats()
                        if (res is com.tvfilehub.core.common.AppResult.Success && res.data.progress < 100.0) {
                            val pct = String.format("%.1f%%", res.data.progress)
                            downloadSpeedText = "⬇ ${res.data.speed} • $pct"
                        } else {
                            downloadSpeedText = null
                        }
                    } else {
                        downloadSpeedText = null
                    }
                    kotlinx.coroutines.delay(1000)
                }
            }
            val osdShow by remember { isOsdVisible }
            val seekText by remember { seekFeedbackText }
            val seekPreview by remember { seekPreviewState }
            val aspectText by remember { aspectFeedbackText }

            LaunchedEffect(playbackState.isPlaying) {
                while (playbackState.isPlaying) {
                    kotlinx.coroutines.delay(5000)
                    saveResumePosition()
                }
            }

            LaunchedEffect(playbackState.isEnded) {
                if (playbackState.isEnded) {
                    playNextVideo()
                }
            }

            Box(modifier = Modifier.fillMaxSize().background(TvBackground)) {
                // ExoPlayer Surface
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            player = playbackManager.initializePlayer()
                            useController = false
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Prominent OTT Seek Time HUD Overlay
                seekPreview?.let { preview ->
                    val targetSec = preview.targetPositionMs / 1000
                    val durSec = preview.durationMs / 1000
                    val deltaSec = preview.deltaMs / 1000
                    val deltaFormatted = if (deltaSec > 0) "+${deltaSec}s" else "${deltaSec}s"

                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Surface(
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                            color = Color.Black.copy(alpha = 0.85f),
                            border = androidx.compose.foundation.BorderStroke(2.dp, TvPrimary.copy(alpha = 0.7f)),
                            shadowElevation = 12.dp
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 36.dp, vertical = 22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Icon(
                                        imageVector = if (preview.isForward) Icons.Default.FastForward else Icons.Default.FastRewind,
                                        contentDescription = null,
                                        tint = TvPrimary,
                                        modifier = Modifier.size(40.dp)
                                    )
                                    Text(
                                        text = targetSec.formatTime(),
                                        color = Color.White,
                                        fontSize = 40.sp,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold
                                    )
                                    Surface(
                                        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                                        color = TvPrimary.copy(alpha = 0.25f)
                                    ) {
                                        Text(
                                            text = deltaFormatted,
                                            color = TvPrimary,
                                            fontSize = 20.sp,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = "Seeking to  •  Total Duration: ${durSec.formatTime()}",
                                    color = Color.LightGray,
                                    fontSize = 15.sp
                                )

                                val progress = if (preview.durationMs > 0) {
                                    (preview.targetPositionMs.toFloat() / preview.durationMs.toFloat()).coerceIn(0f, 1f)
                                } else 0f

                                LinearProgressIndicator(
                                    progress = progress,
                                    modifier = Modifier
                                        .width(280.dp)
                                        .height(8.dp),
                                    color = TvPrimary,
                                    trackColor = Color.DarkGray
                                )
                            }
                        }
                    }
                }

                // General Feedback Toast (Next/Prev/Restart)
                if (seekPreview == null) {
                    seekText?.let { txt ->
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = Color.Black.copy(alpha = 0.8f)
                            ) {
                                Text(
                                    text = txt,
                                    color = TvPrimary,
                                    fontSize = 28.sp,
                                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp)
                                )
                            }
                        }
                    }
                }

                // Aspect Feedback Toast
                aspectText?.let { txt ->
                    Box(modifier = Modifier.fillMaxSize().padding(top = 40.dp), contentAlignment = Alignment.TopCenter) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = Color.Black.copy(alpha = 0.8f)
                        ) {
                            Text(
                                text = txt,
                                color = TvPrimary,
                                fontSize = 20.sp,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                            )
                        }
                    }
                }

                // Error Banner when playback fails
                if (playbackState.isError && !playbackState.errorMessage.isNullOrBlank()) {
                    Box(modifier = Modifier.fillMaxSize().padding(bottom = 110.dp), contentAlignment = Alignment.BottomCenter) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xFF7F1D1D).copy(alpha = 0.92f),
                            border = BorderStroke(1.5.dp, Color(0xFFEF4444))
                        ) {
                            Text(
                                text = "⚠ ${playbackState.errorMessage}",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                            )
                        }
                    }
                }

                // 10-Foot TV OSD Overlay
                AnimatedVisibility(
                    visible = osdShow,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    val seekBarFocusRequester = remember { FocusRequester() }
                    val audioBtnFocusRequester = remember { FocusRequester() }
                    val aspectBtnFocusRequester = remember { FocusRequester() }
                    val playBtnFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(osdShow) {
                        if (osdShow) {
                            runCatching { seekBarFocusRequester.requestFocus() }
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.25f))
                            .padding(horizontal = 48.dp, vertical = 32.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Top Bar with Audio Language & Aspect Controls
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 24.dp)) {
                                Text(
                                    text = playbackState.currentTitle,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "ExoPlayer HD • Instant Multi-Audio Stream",
                                    fontSize = 12.sp,
                                    color = Color.LightGray
                                )
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Audio Language Track Button (Transparent Glass)
                                var isAudioBtnFocused by remember { mutableStateOf(false) }
                                val audioTrackCount = playbackState.audioTrackInfos.size
                                val audioTrackLabel = playbackState.selectedAudioTrack ?: if (audioTrackCount > 0) "Audio Track" else "Stereo"
                                Surface(
                                    modifier = Modifier
                                        .focusRequester(audioBtnFocusRequester)
                                        .focusProperties {
                                            right = aspectBtnFocusRequester
                                            down = if (isWaitingForTorrentHead || playbackState.isBuffering) seekBarFocusRequester else playBtnFocusRequester
                                        }
                                        .onFocusChanged { isAudioBtnFocused = it.isFocused }
                                        .clickable { isAudioDialogVisible.value = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isAudioBtnFocused) TvPrimary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f),
                                    border = BorderStroke(
                                        width = if (isAudioBtnFocused) 2.dp else 1.dp,
                                        color = if (isAudioBtnFocused) TvPrimary else Color.White.copy(alpha = 0.22f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Language,
                                            contentDescription = "Audio Language",
                                            tint = if (isAudioBtnFocused) TvPrimary else Color.White,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = if (audioTrackCount > 1) "Audio ($audioTrackCount)" else "Audio",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                // Aspect Ratio Button (Transparent Glass)
                                var isAspectBtnFocused by remember { mutableStateOf(false) }
                                Surface(
                                    modifier = Modifier
                                        .focusRequester(aspectBtnFocusRequester)
                                        .focusProperties {
                                            left = audioBtnFocusRequester
                                            down = if (isWaitingForTorrentHead || playbackState.isBuffering) seekBarFocusRequester else playBtnFocusRequester
                                        }
                                        .onFocusChanged { isAspectBtnFocused = it.isFocused }
                                        .clickable {
                                            playbackManager.cycleAspectRatio()
                                            aspectFeedbackText.value = playbackManager.aspectRatioMode.value.label
                                            scheduleFeedbackAutoHide()
                                        },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isAspectBtnFocused) TvPrimary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f),
                                    border = BorderStroke(
                                        width = if (isAspectBtnFocused) 2.dp else 1.dp,
                                        color = if (isAspectBtnFocused) TvPrimary else Color.White.copy(alpha = 0.22f)
                                    )
                                ) {
                                    Text(
                                        text = "📺 ${aspectMode.label}",
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }

                                // Exit Hint (Transparent Glass)
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color.White.copy(alpha = 0.06f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f))
                                ) {
                                    Text(
                                        text = "[BACK] Exit",
                                        color = Color.LightGray,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }

                        // Center Play Controls: Previous, Play/Pause, Next (Transparent Glass)
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (isWaitingForTorrentHead || playbackState.isBuffering) {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = Color.Black.copy(alpha = 0.55f),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            color = TvPrimary,
                                            strokeWidth = 4.dp,
                                            modifier = Modifier.size(32.dp)
                                        )
                                        Text(
                                            text = "Buffering $bufferedPct%",
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            } else {
                                var isPrevFocused by remember { mutableStateOf(false) }
                                var isPlayFocused by remember { mutableStateOf(false) }
                                var isNextFocused by remember { mutableStateOf(false) }

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .scale(if (isPrevFocused) 1.12f else 1f)
                                            .onFocusChanged { isPrevFocused = it.isFocused }
                                            .clickable {
                                                resetOsdVisibility()
                                                playPreviousVideo()
                                            },
                                        shape = CircleShape,
                                        color = if (isPrevFocused) TvPrimary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.10f),
                                        border = BorderStroke(
                                            width = if (isPrevFocused) 2.dp else 1.dp,
                                            color = if (isPrevFocused) TvPrimary else Color.White.copy(alpha = 0.25f)
                                        )
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.SkipPrevious,
                                                contentDescription = "Previous Video",
                                                tint = if (isPrevFocused) TvPrimary else Color.White,
                                                modifier = Modifier.size(34.dp)
                                            )
                                        }
                                    }

                                    Surface(
                                        modifier = Modifier
                                            .size(82.dp)
                                            .scale(if (isPlayFocused) 1.10f else 1f)
                                            .focusRequester(playBtnFocusRequester)
                                            .focusProperties {
                                                up = audioBtnFocusRequester
                                                down = seekBarFocusRequester
                                            }
                                            .onFocusChanged { isPlayFocused = it.isFocused }
                                            .clickable {
                                                resetOsdVisibility()
                                                playbackManager.togglePlayPause()
                                            },
                                        shape = CircleShape,
                                        color = if (isPlayFocused) TvPrimary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.12f),
                                        border = BorderStroke(
                                            width = if (isPlayFocused) 2.5.dp else 1.dp,
                                            color = if (isPlayFocused) TvPrimary else Color.White.copy(alpha = 0.30f)
                                        )
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                contentDescription = "Play/Pause",
                                                tint = if (isPlayFocused) TvPrimary else Color.White,
                                                modifier = Modifier.size(46.dp)
                                            )
                                        }
                                    }

                                    Surface(
                                        modifier = Modifier
                                            .size(64.dp)
                                            .scale(if (isNextFocused) 1.12f else 1f)
                                            .onFocusChanged { isNextFocused = it.isFocused }
                                            .clickable {
                                                resetOsdVisibility()
                                                playNextVideo()
                                            },
                                        shape = CircleShape,
                                        color = if (isNextFocused) TvPrimary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.10f),
                                        border = BorderStroke(
                                            width = if (isNextFocused) 2.dp else 1.dp,
                                            color = if (isNextFocused) TvPrimary else Color.White.copy(alpha = 0.25f)
                                        )
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                Icons.Default.SkipNext,
                                                contentDescription = "Next Video",
                                                tint = if (isNextFocused) TvPrimary else Color.White,
                                                modifier = Modifier.size(34.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Bottom Timeline (Default OSD focus: Left/Right seeks, OK toggles Play/Pause, Up goes to controls)
                        val seekFocused by remember { isSeekBarFocused }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(seekBarFocusRequester)
                                .focusProperties {
                                    up = if (isWaitingForTorrentHead || playbackState.isBuffering) audioBtnFocusRequester else playBtnFocusRequester
                                }
                                .onFocusChanged { isSeekBarFocused.value = it.isFocused }
                                .clickable {
                                    resetOsdVisibility()
                                    playbackManager.togglePlayPause()
                                }
                                .background(
                                    color = Color.White.copy(alpha = if (seekFocused) 0.12f else 0.05f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .border(
                                    width = if (seekFocused) 1.5.dp else 1.dp,
                                    color = if (seekFocused) TvPrimary else Color.White.copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            val dur = playbackState.durationMs
                            val displayPos = seekPreview?.targetPositionMs ?: playbackState.currentPositionMs
                            val progress = if (dur > 0) (displayPos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f

                            LinearProgressIndicator(
                                progress = progress,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp),
                                color = if (seekPreview != null) TvPrimary else TvFocusBorder,
                                trackColor = Color.DarkGray
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val activeSeek = seekPreview
                                val seekExtra = if (activeSeek != null) {
                                    val dSec = activeSeek.deltaMs / 1000
                                    " (${if (dSec > 0) "+${dSec}s" else "${dSec}s"})"
                                } else ""

                                Text(
                                    text = "${(displayPos / 1000).formatTime()} / ${(dur / 1000).formatTime()}$seekExtra",
                                    color = if (activeSeek != null) TvPrimary else Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = if (activeSeek != null) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal
                                )

                                Text(
                                    text = "◄ / ► Seek 10s • ▲ Audio Language • [OK] Play/Pause • [⏮] / [⏭] Prev/Next • [BACK] Exit",
                                    color = Color.LightGray,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }

                // Top-Right Download Speed Overlay when downloading & playing
                val activeSpeed = downloadSpeedText
                if (activeSpeed != null && !osdShow) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 24.dp, end = 32.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Black.copy(alpha = 0.55f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, TvPrimary.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = activeSpeed,
                            color = TvPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }

                // Standalone Buffering Indicator when OSD is hidden
                if (!osdShow && (isWaitingForTorrentHead || playbackState.isBuffering)) {
                    Surface(
                        modifier = Modifier.align(Alignment.Center),
                        shape = RoundedCornerShape(16.dp),
                        color = Color.Black.copy(alpha = 0.55f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            CircularProgressIndicator(
                                color = TvPrimary,
                                strokeWidth = 4.dp,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = "Buffering $bufferedPct%",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Audio Language Track Selection Dialog Modal
                val showAudioDialog by remember { isAudioDialogVisible }
                if (showAudioDialog) {
                    TvAudioLanguageDialog(
                        tracks = playbackState.audioTrackInfos,
                        selectedTrackName = playbackState.selectedAudioTrack,
                        onSelectTrack = { track ->
                            playbackManager.selectAudioTrack(track)
                            showSeekFeedback("🔊 Audio: ${track.displayName}")
                            isAudioDialogVisible.value = false
                        },
                        onDismiss = { isAudioDialogVisible.value = false }
                    )
                }
            }
        }
    }

    private fun playNextVideo() {
        saveResumePosition()
        if (playlistUrls.isNotEmpty() && currentPlaylistIndex + 1 < playlistUrls.size) {
            currentPlaylistIndex++
            val nextUrl = playlistUrls[currentPlaylistIndex]
            val nextTitle = playlistTitles.getOrNull(currentPlaylistIndex) ?: "Next Video"
            streamUrl = nextUrl
            videoTitle = nextTitle
            playbackManager.playMedia(nextUrl, nextTitle, 0L)
            CoroutineScope(Dispatchers.IO).launch {
                TvApp.instance.mediaRepository.saveResumePoint(
                    key = nextUrl,
                    title = nextTitle,
                    streamUrl = nextUrl,
                    positionSec = 0L,
                    durationSec = 0L
                )
            }
            showSeekFeedback("⏭ $nextTitle")
        } else {
            showSeekFeedback("End of Playlist")
        }
    }

    private fun playPreviousVideo() {
        saveResumePosition()
        val curPos = playbackManager.playbackState.value.currentPositionMs
        if (curPos > 5000L) {
            playbackManager.seekTo(0L)
            showSeekFeedback("Restarting Video")
            return
        }
        if (playlistUrls.isNotEmpty() && currentPlaylistIndex > 0) {
            currentPlaylistIndex--
            val prevUrl = playlistUrls[currentPlaylistIndex]
            val prevTitle = playlistTitles.getOrNull(currentPlaylistIndex) ?: "Previous Video"
            streamUrl = prevUrl
            videoTitle = prevTitle
            playbackManager.playMedia(prevUrl, prevTitle, 0L)
            showSeekFeedback("⏮ $prevTitle")
        } else {
            playbackManager.seekTo(0L)
            showSeekFeedback("Restarting Video")
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val wasOsdVisible = isOsdVisible.value

        if (isAudioDialogVisible.value) {
            resetOsdVisibility()
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                isAudioDialogVisible.value = false
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        // If OSD is visible and user is focused on the Bottom Seek Bar, Left/Right seeks directly
        if (wasOsdVisible && isSeekBarFocused.value &&
            (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            resetOsdVisibility()
            performSeekStep(if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10000L else 10000L, showOsd = true)
            return true
        }

        // When OSD is visible, let D-pad Left/Right/Up/Down/Center navigate and click
        // the focused OSD buttons (defaulting to Play/Pause, then Left=Prev / Right=Next, Down=SeekBar).
        if (wasOsdVisible && keyCode in setOf(
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER
            )
        ) {
            resetOsdVisibility()
            return super.onKeyDown(keyCode, event)
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_L -> {
                isAudioDialogVisible.value = true
                resetOsdVisibility()
                true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                isAudioDialogVisible.value = true
                resetOsdVisibility()
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                resetOsdVisibility()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                performSeekStep(-10000L, showOsd = false)
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                performSeekStep(10000L, showOsd = false)
                true
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD, KeyEvent.KEYCODE_P -> {
                playPreviousVideo()
                true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_STEP_FORWARD, KeyEvent.KEYCODE_N -> {
                playNextVideo()
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                playbackManager.togglePlayPause()
                val nowPlaying = playbackManager.playbackState.value.isPlaying
                showSeekFeedback(if (nowPlaying) "▶ Playing" else "⏸ Paused")
                true
            }
            KeyEvent.KEYCODE_PROG_RED -> {
                playbackManager.cycleAspectRatio()
                aspectFeedbackText.value = playbackManager.aspectRatioMode.value.label
                scheduleFeedbackAutoHide()
                true
            }
            KeyEvent.KEYCODE_BACK -> {
                saveResumePosition()
                finish()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun resetOsdVisibility() {
        isOsdVisible.value = true
        scheduleOsdAutoHide()
    }

    private fun scheduleOsdAutoHide() {
        osdHideJob?.cancel()
        osdHideJob = lifecycleScope.launch {
            delay(5000)
            isOsdVisible.value = false
        }
    }

    private fun performSeekStep(stepDeltaMs: Long, showOsd: Boolean = false) {
        val currentDuration = playbackManager.playbackState.value.durationMs
        val currentPos = playbackManager.playbackState.value.currentPositionMs
        val prevPreview = seekPreviewState.value
        val basePos = prevPreview?.targetPositionMs ?: currentPos
        val accumulated = (prevPreview?.deltaMs ?: 0L) + stepDeltaMs
        val targetPos = (basePos + stepDeltaMs).coerceIn(0L, currentDuration.coerceAtLeast(0L))

        seekPreviewState.value = SeekPreviewData(
            targetPositionMs = targetPos,
            durationMs = currentDuration,
            deltaMs = accumulated,
            isForward = stepDeltaMs > 0L
        )

        playbackManager.seekTo(targetPos)
        if (showOsd) {
            resetOsdVisibility()
        } else {
            osdHideJob?.cancel()
            isOsdVisible.value = false
        }

        feedbackHideJob?.cancel()
        feedbackHideJob = lifecycleScope.launch {
            delay(1500)
            seekPreviewState.value = null
            seekFeedbackText.value = null
            aspectFeedbackText.value = null
        }
    }

    private fun showSeekFeedback(text: String) {
        seekFeedbackText.value = text
        scheduleFeedbackAutoHide()
    }

    private fun scheduleFeedbackAutoHide() {
        feedbackHideJob?.cancel()
        feedbackHideJob = lifecycleScope.launch {
            delay(1500)
            seekFeedbackText.value = null
            seekPreviewState.value = null
            aspectFeedbackText.value = null
        }
    }

    private fun saveResumePosition() {
        val url = streamUrl
        val title = videoTitle
        val curSec = playbackManager.playbackState.value.currentPositionMs / 1000
        val durSec = playbackManager.playbackState.value.durationMs / 1000
        if (url.isNotBlank()) {
            CoroutineScope(Dispatchers.IO).launch {
                TvApp.instance.mediaRepository.saveResumePoint(
                    key = url,
                    title = title,
                    streamUrl = url,
                    positionSec = curSec.coerceAtLeast(0L),
                    durationSec = durSec.coerceAtLeast(0L)
                )
            }
        }
    }

    override fun onPause() {
        super.onPause()
        saveResumePosition()
    }

    override fun onDestroy() {
        super.onDestroy()
        TvVideoThumbnailCache.isPaused = false
        playbackManager.release()
    }

    companion object {
        const val EXTRA_STREAM_URL = "extra_stream_url"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_START_POS = "extra_start_pos"
        const val EXTRA_PLAYLIST_URLS = "extra_playlist_urls"
        const val EXTRA_PLAYLIST_TITLES = "extra_playlist_titles"
        const val EXTRA_PLAYLIST_INDEX = "extra_playlist_index"
    }
}

/**
 * 10-Foot D-Pad Focusable Audio Language & Track Selection Dialog.
 */
@Composable
fun TvAudioLanguageDialog(
    tracks: List<AudioTrackInfo>,
    selectedTrackName: String?,
    onSelectTrack: (AudioTrackInfo) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.82f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier
                .width(520.dp)
                .wrapContentHeight()
                .clickable(enabled = false) {}, // prevent click-through
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF131722),
            border = BorderStroke(1.5.dp, TvPrimary.copy(alpha = 0.6f)),
            shadowElevation = 24.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = TvPrimary.copy(alpha = 0.2f),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = null,
                                tint = TvPrimary,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "Audio Language & Tracks",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                        Text(
                            text = "Select preferred audio track for playback",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.LightGray
                        )
                    }
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.12f))

                if (tracks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Default Stereo Track (Single Audio Stream)",
                            color = Color.LightGray,
                            fontSize = 15.sp
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 300.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(tracks) { track ->
                            val isSelected = track.isSelected || track.displayName == selectedTrackName
                            var isFocused by remember { mutableStateOf(false) }

                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { isFocused = it.isFocused }
                                    .clickable { onSelectTrack(track) },
                                shape = RoundedCornerShape(10.dp),
                                color = when {
                                    isFocused -> TvPrimary
                                    isSelected -> TvPrimary.copy(alpha = 0.18f)
                                    else -> Color.White.copy(alpha = 0.05f)
                                },
                                border = BorderStroke(
                                    width = if (isFocused) 2.dp else if (isSelected) 1.5.dp else 1.dp,
                                    color = when {
                                        isFocused -> Color.White
                                        isSelected -> TvPrimary
                                        else -> Color.White.copy(alpha = 0.12f)
                                    }
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.VolumeUp,
                                            contentDescription = null,
                                            tint = if (isFocused) TvBackground else if (isSelected) TvPrimary else Color.LightGray,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text(
                                            text = track.displayName,
                                            fontSize = 15.sp,
                                            fontWeight = if (isFocused || isSelected) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isFocused) TvBackground else Color.White
                                        )
                                    }

                                    if (isSelected) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = if (isFocused) TvBackground.copy(alpha = 0.2f) else TvPrimary.copy(alpha = 0.25f)
                                        ) {
                                            Text(
                                                text = "ACTIVE",
                                                color = if (isFocused) TvBackground else TvPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Close Button
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    var isCloseFocused by remember { mutableStateOf(false) }
                    Surface(
                        modifier = Modifier
                            .onFocusChanged { isCloseFocused = it.isFocused }
                            .clickable(onClick = onDismiss),
                        shape = RoundedCornerShape(8.dp),
                        color = if (isCloseFocused) TvPrimary else Color.White.copy(alpha = 0.08f),
                        border = BorderStroke(
                            width = if (isCloseFocused) 2.dp else 1.dp,
                            color = if (isCloseFocused) Color.White else Color.White.copy(alpha = 0.2f)
                        )
                    ) {
                        Text(
                            text = "Close [BACK]",
                            color = if (isCloseFocused) TvBackground else Color.LightGray,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }
}
