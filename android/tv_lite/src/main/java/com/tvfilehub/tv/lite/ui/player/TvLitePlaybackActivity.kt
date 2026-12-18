package com.tvfilehub.tv.lite.ui.player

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
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.tvfilehub.core.common.formatTime
import com.tvfilehub.core.services.AspectRatioMode
import com.tvfilehub.core.services.AudioTrackInfo
import com.tvfilehub.core.services.MediaPlaybackManager
import com.tvfilehub.tv.lite.TvLiteApp
import com.tvfilehub.tv.lite.ui.theme.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class TvLitePlaybackActivity : ComponentActivity() {

    private lateinit var playbackManager: MediaPlaybackManager
    private var streamUrl: String = ""
    private var videoTitle: String = "Video"
    private var startPosMs: Long = 0L

    private var playlistUrls: ArrayList<String> = arrayListOf()
    private var playlistTitles: ArrayList<String> = arrayListOf()
    private var currentPlaylistIndex: Int = 0

    private val isControlsVisible = mutableStateOf(true)
    private val isAudioDialogVisible = mutableStateOf(false)
    private val seekFeedbackText = mutableStateOf<String?>(null)
    private val isSeekBarFocused = mutableStateOf(false)

    private var osdHideJob: Job? = null
    private var feedbackHideJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        streamUrl = intent.getStringExtra(EXTRA_STREAM_URL).orEmpty()
        videoTitle = intent.getStringExtra(EXTRA_TITLE) ?: "Video Stream"
        startPosMs = intent.getLongExtra(EXTRA_START_POS, 0L)
        playlistUrls = intent.getStringArrayListExtra(EXTRA_PLAYLIST_URLS) ?: arrayListOf()
        playlistTitles = intent.getStringArrayListExtra(EXTRA_PLAYLIST_TITLES) ?: arrayListOf()
        currentPlaylistIndex = intent.getIntExtra(EXTRA_PLAYLIST_INDEX, 0)

        playbackManager = MediaPlaybackManager(this)
        if (streamUrl.isNotBlank()) {
            playbackManager.playMedia(streamUrl, videoTitle, startPosMs)
        }
        resetOsdVisibility()

        setContent {
            TVFileHubTvLiteTheme {
                val playbackState by playbackManager.playbackState.collectAsState()
                val aspectMode by playbackManager.aspectRatioMode.collectAsState()
                val osdShow by remember { isControlsVisible }
                val fbText by remember { seekFeedbackText }
                val showAudioDialog by remember { isAudioDialogVisible }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .clickable { resetOsdVisibility() }
                ) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                player = playbackManager.initializePlayer()
                            }
                        },
                        update = { view ->
                            view.resizeMode = when (aspectMode) {
                                AspectRatioMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                                AspectRatioMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                                AspectRatioMode.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                AspectRatioMode.FOUR_THREE, AspectRatioMode.CINEMASCOPE -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (playbackState.isBuffering) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.Black.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, TvPrimary.copy(alpha = 0.4f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CircularProgressIndicator(color = TvPrimary, modifier = Modifier.size(28.dp))
                                    Text(
                                        text = playbackState.errorMessage ?: "Buffering...",
                                        color = Color.White,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                        }
                    }

                    fbText?.let { txt ->
                        Box(
                            modifier = Modifier.fillMaxSize().padding(top = 48.dp),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.Black.copy(alpha = 0.78f),
                                border = BorderStroke(1.5.dp, TvPrimary)
                            ) {
                                Text(
                                    text = txt,
                                    color = TvPrimary,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }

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
                                .background(Color.Black.copy(alpha = 0.35f))
                                .padding(horizontal = 44.dp, vertical = 32.dp),
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Top Bar
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 20.dp)) {
                                    Text(
                                        text = playbackState.currentTitle,
                                        fontSize = 22.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "LinkPlay Lite • Server Stream",
                                        fontSize = 12.sp,
                                        color = Color.LightGray
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    var isAudioFocused by remember { mutableStateOf(false) }
                                    val audioCount = playbackState.audioTrackInfos.size
                                    val audioLabel = when {
                                        audioCount > 1 -> "${playbackState.selectedAudioTrack ?: "Language"} ($audioCount)"
                                        audioCount == 1 -> playbackState.selectedAudioTrack ?: "Audio (1)"
                                        else -> "Language"
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .focusRequester(audioBtnFocusRequester)
                                            .focusProperties {
                                                right = aspectBtnFocusRequester
                                                down = playBtnFocusRequester
                                            }
                                            .onFocusChanged { isAudioFocused = it.isFocused }
                                            .clickable { isAudioDialogVisible.value = true },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isAudioFocused) TvPrimary else TvPrimary.copy(alpha = 0.22f),
                                        border = BorderStroke(if (isAudioFocused) 2.5.dp else 1.5.dp, if (isAudioFocused) Color.White else TvPrimary)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(Icons.Default.Language, contentDescription = "Audio Language", tint = if (isAudioFocused) Color.Black else TvPrimary, modifier = Modifier.size(18.dp))
                                            Text(
                                                text = audioLabel,
                                                color = if (isAudioFocused) Color.Black else Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }

                                    var isAspectFocused by remember { mutableStateOf(false) }
                                    Surface(
                                        modifier = Modifier
                                            .focusRequester(aspectBtnFocusRequester)
                                            .focusProperties {
                                                left = audioBtnFocusRequester
                                                down = playBtnFocusRequester
                                            }
                                            .onFocusChanged { isAspectFocused = it.isFocused }
                                            .clickable {
                                                playbackManager.cycleAspectRatio()
                                                showFeedback(playbackManager.aspectRatioMode.value.label)
                                            },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isAspectFocused) TvPrimary.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.1f),
                                        border = BorderStroke(if (isAspectFocused) 2.dp else 1.dp, if (isAspectFocused) TvPrimary else Color.White.copy(alpha = 0.22f))
                                    ) {
                                        Text(
                                            text = "📺 ${aspectMode.label}",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }

                            // Center Play/Pause
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                var prevFocused by remember { mutableStateOf(false) }
                                Surface(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .scale(if (prevFocused) 1.1f else 1f)
                                        .onFocusChanged { prevFocused = it.isFocused }
                                        .clickable { playPreviousVideo() },
                                    shape = CircleShape,
                                    color = if (prevFocused) TvPrimary.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.12f),
                                    border = BorderStroke(if (prevFocused) 2.dp else 1.dp, if (prevFocused) TvPrimary else Color.White.copy(alpha = 0.25f))
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.SkipPrevious, contentDescription = "Previous", tint = Color.White, modifier = Modifier.size(30.dp))
                                    }
                                }

                                Spacer(modifier = Modifier.width(28.dp))

                                var playFocused by remember { mutableStateOf(false) }
                                Surface(
                                    modifier = Modifier
                                        .size(78.dp)
                                        .scale(if (playFocused) 1.1f else 1f)
                                        .focusRequester(playBtnFocusRequester)
                                        .focusProperties {
                                            up = audioBtnFocusRequester
                                            down = seekBarFocusRequester
                                        }
                                        .onFocusChanged { playFocused = it.isFocused }
                                        .clickable {
                                            resetOsdVisibility()
                                            playbackManager.togglePlayPause()
                                        },
                                    shape = CircleShape,
                                    color = if (playFocused) TvPrimary.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.14f),
                                    border = BorderStroke(if (playFocused) 2.5.dp else 1.dp, if (playFocused) TvPrimary else Color.White.copy(alpha = 0.3f))
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            if (playbackState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                            contentDescription = "Play/Pause",
                                            tint = if (playFocused) TvPrimary else Color.White,
                                            modifier = Modifier.size(42.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(28.dp))

                                var nextFocused by remember { mutableStateOf(false) }
                                Surface(
                                    modifier = Modifier
                                        .size(58.dp)
                                        .scale(if (nextFocused) 1.1f else 1f)
                                        .onFocusChanged { nextFocused = it.isFocused }
                                        .clickable { playNextVideo() },
                                    shape = CircleShape,
                                    color = if (nextFocused) TvPrimary.copy(alpha = 0.3f) else Color.White.copy(alpha = 0.12f),
                                    border = BorderStroke(if (nextFocused) 2.dp else 1.dp, if (nextFocused) TvPrimary else Color.White.copy(alpha = 0.25f))
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Default.SkipNext, contentDescription = "Next", tint = Color.White, modifier = Modifier.size(30.dp))
                                    }
                                }
                            }

                            // Bottom SeekBar
                            val seekFocused by remember { isSeekBarFocused }
                            val progress = if (playbackState.durationMs > 0L) {
                                (playbackState.currentPositionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
                            } else 0f

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(seekBarFocusRequester)
                                    .focusProperties { up = playBtnFocusRequester }
                                    .onFocusChanged { isSeekBarFocused.value = it.isFocused }
                                    .clickable {
                                        resetOsdVisibility()
                                        playbackManager.togglePlayPause()
                                    }
                                    .background(Color.White.copy(alpha = if (seekFocused) 0.14f else 0.06f), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                    color = TvPrimary,
                                    trackColor = Color.DarkGray
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(playbackState.currentPositionMs.formatTime(), color = Color.White, fontSize = 13.sp)
                                    Text("◄/► Seek 10s • ▲ Audio Language • [OK] Play/Pause", color = TvTextMuted, fontSize = 12.sp)
                                    Text(playbackState.durationMs.formatTime(), color = Color.White, fontSize = 13.sp)
                                }
                            }
                        }
                    }

                    if (showAudioDialog) {
                        TvLiteAudioDialog(
                            tracks = playbackState.audioTrackInfos,
                            selectedTrackName = playbackState.selectedAudioTrack,
                            onSelectTrack = { track ->
                                playbackManager.selectAudioTrack(track)
                                showFeedback("🔊 ${track.displayName}")
                                isAudioDialogVisible.value = false
                            },
                            onDismiss = { isAudioDialogVisible.value = false }
                        )
                    }
                }
            }
        }
    }

    private fun resetOsdVisibility() {
        isControlsVisible.value = true
        osdHideJob?.cancel()
        osdHideJob = CoroutineScope(Dispatchers.Main).launch {
            delay(4500)
            if (!isAudioDialogVisible.value) isControlsVisible.value = false
        }
    }

    private fun showFeedback(msg: String) {
        seekFeedbackText.value = msg
        feedbackHideJob?.cancel()
        feedbackHideJob = CoroutineScope(Dispatchers.Main).launch {
            delay(1800)
            seekFeedbackText.value = null
        }
    }

    private fun performSeekStep(deltaMs: Long) {
        val cur = playbackManager.playbackState.value.currentPositionMs
        val dur = playbackManager.playbackState.value.durationMs
        val target = (cur + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
        playbackManager.seekTo(target)
        showFeedback("${if (deltaMs > 0) "⏩" else "⏪"} ${target.formatTime()}")
    }

    private fun playNextVideo() {
        saveResumePosition()
        if (playlistUrls.isNotEmpty() && currentPlaylistIndex + 1 < playlistUrls.size) {
            currentPlaylistIndex++
            streamUrl = playlistUrls[currentPlaylistIndex]
            videoTitle = playlistTitles.getOrNull(currentPlaylistIndex) ?: "Next Video"
            playbackManager.playMedia(streamUrl, videoTitle, 0L)
            showFeedback("⏭ $videoTitle")
        }
    }

    private fun playPreviousVideo() {
        saveResumePosition()
        if (playlistUrls.isNotEmpty() && currentPlaylistIndex > 0) {
            currentPlaylistIndex--
            streamUrl = playlistUrls[currentPlaylistIndex]
            videoTitle = playlistTitles.getOrNull(currentPlaylistIndex) ?: "Previous Video"
            playbackManager.playMedia(streamUrl, videoTitle, 0L)
            showFeedback("⏮ $videoTitle")
        }
    }

    private fun saveResumePosition() {
        val posSec = playbackManager.playbackState.value.currentPositionMs / 1000L
        val durSec = playbackManager.playbackState.value.durationMs / 1000L
        if (streamUrl.isNotBlank() && posSec >= 3L) {
            CoroutineScope(Dispatchers.IO).launch {
                TvLiteApp.instance.mediaRepository.saveResumePoint(
                    key = streamUrl,
                    title = videoTitle,
                    streamUrl = streamUrl,
                    positionSec = posSec,
                    durationSec = durSec
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isAudioDialogVisible.value) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                isAudioDialogVisible.value = false
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        val wasOsdVisible = isControlsVisible.value
        if (wasOsdVisible && isSeekBarFocused.value) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                resetOsdVisibility()
                performSeekStep(if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) -10000L else 10000L)
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                isAudioDialogVisible.value = true
                resetOsdVisibility()
                return true
            }
        }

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
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_L -> {
                isAudioDialogVisible.value = true
                resetOsdVisibility()
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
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
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                playbackManager.togglePlayPause()
                showFeedback(if (playbackManager.playbackState.value.isPlaying) "▶ Playing" else "⏸ Paused")
                true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (wasOsdVisible) {
                    isControlsVisible.value = false
                    true
                } else {
                    saveResumePosition()
                    finish()
                    true
                }
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onPause() {
        super.onPause()
        saveResumePosition()
    }

    override fun onDestroy() {
        saveResumePosition()
        playbackManager.release()
        super.onDestroy()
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

@Composable
private fun TvLiteAudioDialog(
    tracks: List<AudioTrackInfo>,
    selectedTrackName: String?,
    onSelectTrack: (AudioTrackInfo) -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.8f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.width(480.dp).clickable(enabled = false) {},
            shape = RoundedCornerShape(18.dp),
            color = TvSurface,
            border = BorderStroke(1.5.dp, TvPrimary.copy(alpha = 0.6f))
        ) {
            Column(modifier = Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Audio Language", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                if (tracks.isEmpty()) {
                    Text("Default Stereo Track (Single Audio Stream)", color = TvTextMuted, fontSize = 14.sp)
                } else {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.heightIn(max = 280.dp)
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
                                    isFocused -> TvPrimary.copy(alpha = 0.28f)
                                    isSelected -> TvPrimary.copy(alpha = 0.14f)
                                    else -> Color.White.copy(alpha = 0.06f)
                                },
                                border = BorderStroke(
                                    width = if (isFocused) 2.dp else 1.dp,
                                    color = if (isFocused || isSelected) TvPrimary else Color.White.copy(alpha = 0.14f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(track.displayName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    if (isSelected) Text("✓", color = TvPrimary, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
