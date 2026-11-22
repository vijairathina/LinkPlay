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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.tvfilehub.tv.ui.theme.TvBackground
import com.tvfilehub.tv.ui.theme.TvFocusBorder
import com.tvfilehub.tv.ui.theme.TvPrimary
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

    private val isOsdVisible = mutableStateOf(true)
    private val seekFeedbackText = mutableStateOf<String?>(null)
    private val seekPreviewState = mutableStateOf<SeekPreviewData?>(null)
    private val aspectFeedbackText = mutableStateOf<String?>(null)
    private val isAudioDialogVisible = mutableStateOf(false)

    private var osdHideJob: Job? = null
    private var feedbackHideJob: Job? = null

    @OptIn(UnstableApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        streamUrl = intent.getStringExtra(EXTRA_STREAM_URL) ?: ""
        videoTitle = intent.getStringExtra(EXTRA_TITLE) ?: "TV Video Stream"
        initialSeekMs = intent.getLongExtra(EXTRA_START_POS, 0L)
        playlistUrls = intent.getStringArrayListExtra(EXTRA_PLAYLIST_URLS) ?: arrayListOf()
        playlistTitles = intent.getStringArrayListExtra(EXTRA_PLAYLIST_TITLES) ?: arrayListOf()
        currentPlaylistIndex = intent.getIntExtra(EXTRA_PLAYLIST_INDEX, 0)

        playbackManager = MediaPlaybackManager(this)

        if (streamUrl.isNotBlank()) {
            playbackManager.playMedia(streamUrl, videoTitle, initialSeekMs)
        }

        // Asynchronously populate playlist from available movies if not explicitly provided
        lifecycleScope.launch {
            try {
                if (playlistUrls.isEmpty()) {
                    TvApp.instance.mediaRepository.getAvailableMovies().collect { result ->
                        if (result is com.tvfilehub.core.common.AppResult.Success) {
                            val movies = result.data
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
            val osdShow by remember { isOsdVisible }
            val seekText by remember { seekFeedbackText }
            val seekPreview by remember { seekPreviewState }
            val aspectText by remember { aspectFeedbackText }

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

                // 10-Foot TV OSD Overlay
                AnimatedVisibility(
                    visible = osdShow,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.fillMaxSize()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f))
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
                                // Audio Language Track Button (Focusable & Clickable)
                                var isAudioBtnFocused by remember { mutableStateOf(false) }
                                val audioTrackCount = playbackState.audioTrackInfos.size
                                val audioTrackLabel = playbackState.selectedAudioTrack ?: if (audioTrackCount > 0) "Audio Track" else "Stereo"
                                Surface(
                                    modifier = Modifier
                                        .onFocusChanged { isAudioBtnFocused = it.isFocused }
                                        .focusable()
                                        .clickable { isAudioDialogVisible.value = true },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isAudioBtnFocused) TvPrimary else TvPrimary.copy(alpha = 0.18f),
                                    border = BorderStroke(
                                        width = if (isAudioBtnFocused) 2.dp else 1.dp,
                                        color = if (isAudioBtnFocused) Color.White else TvPrimary.copy(alpha = 0.5f)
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
                                            tint = if (isAudioBtnFocused) TvBackground else TvPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "🌐 Audio: $audioTrackLabel",
                                            color = if (isAudioBtnFocused) TvBackground else TvPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                // Aspect Ratio Button
                                var isAspectBtnFocused by remember { mutableStateOf(false) }
                                Surface(
                                    modifier = Modifier
                                        .onFocusChanged { isAspectBtnFocused = it.isFocused }
                                        .focusable()
                                        .clickable {
                                            playbackManager.cycleAspectRatio()
                                            aspectFeedbackText.value = playbackManager.aspectRatioMode.value.label
                                            scheduleFeedbackAutoHide()
                                        },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (isAspectBtnFocused) TvPrimary else Color.White.copy(alpha = 0.08f),
                                    border = BorderStroke(
                                        width = if (isAspectBtnFocused) 2.dp else 1.dp,
                                        color = if (isAspectBtnFocused) Color.White else Color.White.copy(alpha = 0.2f)
                                    )
                                ) {
                                    Text(
                                        text = "📺 ${aspectMode.label}",
                                        color = if (isAspectBtnFocused) TvBackground else Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }

                                // Exit Hint
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color.White.copy(alpha = 0.06f),
                                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.15f))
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

                        // Center Play Controls: Previous, Play/Pause, Next
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (playbackState.isBuffering) {
                                CircularProgressIndicator(color = TvPrimary, strokeWidth = 4.dp)
                            } else {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = { playPreviousVideo() },
                                        modifier = Modifier.size(56.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.SkipPrevious,
                                            contentDescription = "Previous Video",
                                            tint = Color.White.copy(alpha = 0.9f),
                                            modifier = Modifier.size(44.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = { playbackManager.togglePlayPause() },
                                        modifier = Modifier.size(80.dp)
                                    ) {
                                        Icon(
                                            if (playbackState.isPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                                            contentDescription = "Play/Pause",
                                            tint = TvPrimary,
                                            modifier = Modifier.size(72.dp)
                                        )
                                    }

                                    IconButton(
                                        onClick = { playNextVideo() },
                                        modifier = Modifier.size(56.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.SkipNext,
                                            contentDescription = "Next Video",
                                            tint = Color.White.copy(alpha = 0.9f),
                                            modifier = Modifier.size(44.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Bottom Scrubber Bar
                        Column(modifier = Modifier.fillMaxWidth()) {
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
        if (playlistUrls.isNotEmpty() && currentPlaylistIndex + 1 < playlistUrls.size) {
            currentPlaylistIndex++
            val nextUrl = playlistUrls[currentPlaylistIndex]
            val nextTitle = playlistTitles.getOrNull(currentPlaylistIndex) ?: "Next Video"
            streamUrl = nextUrl
            videoTitle = nextTitle
            playbackManager.playMedia(nextUrl, nextTitle, 0L)
            showSeekFeedback("⏭ $nextTitle")
        } else {
            showSeekFeedback("End of Playlist")
        }
    }

    private fun playPreviousVideo() {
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
        resetOsdVisibility()

        if (isAudioDialogVisible.value) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                isAudioDialogVisible.value = false
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_L -> {
                isAudioDialogVisible.value = true
                resetOsdVisibility()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                performSeekStep(-10000L)
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                performSeekStep(10000L)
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

    private fun performSeekStep(stepDeltaMs: Long) {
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
        resetOsdVisibility()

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
        val curSec = playbackManager.playbackState.value.currentPositionMs / 1000
        val durSec = playbackManager.playbackState.value.durationMs / 1000
        if (streamUrl.isNotBlank() && curSec > 5) {
            lifecycleScope.launch {
                TvApp.instance.mediaRepository.saveResumePoint(
                    key = streamUrl,
                    title = videoTitle,
                    streamUrl = streamUrl,
                    positionSec = curSec,
                    durationSec = durSec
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
                                    .focusable()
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
                            .focusable()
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
