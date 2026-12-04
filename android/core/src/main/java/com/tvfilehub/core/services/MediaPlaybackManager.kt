package com.tvfilehub.core.services

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.network.ApiClient
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class AudioTrackInfo(
    val groupIndex: Int,
    val trackIndex: Int,
    val language: String,
    val displayName: String,
    val isSelected: Boolean
)

data class PlaybackState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val currentTitle: String = "",
    val mediaUrl: String = "",
    val availableAudioTracks: List<String> = emptyList(),
    val audioTrackInfos: List<AudioTrackInfo> = emptyList(),
    val selectedAudioTrack: String? = null,
    val isError: Boolean = false,
    val errorMessage: String? = null,
    val isWaitingForBuffer: Boolean = false
)

enum class AspectRatioMode(val label: String) {
    FIT("Aspect: Fit (16:9)"),
    ZOOM("Aspect: Zoom (Fill)"),
    STRETCH("Aspect: Stretch"),
    FOUR_THREE("Aspect: 4:3"),
    CINEMASCOPE("Aspect: 21:9")
}

@OptIn(UnstableApi::class)
class MediaPlaybackManager(
    private val context: Context
) {
    private var exoPlayer: ExoPlayer? = null
    private val scope = CoroutineScope(Dispatchers.Main + Job())
    private var progressJob: Job? = null
    private var retryCount: Int = 0
    private val maxRetries: Int = 10

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _aspectRatioMode = MutableStateFlow(AspectRatioMode.FIT)
    val aspectRatioMode: StateFlow<AspectRatioMode> = _aspectRatioMode.asStateFlow()

    fun initializePlayer(): ExoPlayer {
        if (exoPlayer == null) {
            val mediaOkHttpClient = OkHttpClient.Builder()
                .dns(ApiClient.fallbackDns)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build()

            val okHttpDataSourceFactory = OkHttpDataSource.Factory(mediaOkHttpClient)
                .setDefaultRequestProperties(mapOf(
                    "transferMode.dlna.org" to "Streaming",
                    "contentFeatures.dlna.org" to "DLNA.ORG_OP=11;DLNA.ORG_CI=0;DLNA.ORG_FLAGS=01700000000000000000000000000000"
                ))

            val dataSourceFactory = DefaultDataSource.Factory(context, okHttpDataSourceFactory)
            val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

            val audioAttributes = AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .setUsage(C.USAGE_MEDIA)
                .build()

            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 2500,
                    /* maxBufferMs = */ 60000,
                    /* bufferForPlaybackMs = */ 1000,
                    /* bufferForPlaybackAfterRebufferMs = */ 2000
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()

            exoPlayer = ExoPlayer.Builder(context)
                .setMediaSourceFactory(mediaSourceFactory)
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
                .setHandleAudioBecomingNoisy(true)
                .setSeekBackIncrementMs(10000)
                .setSeekForwardIncrementMs(10000)
                .build().apply {
                    addListener(object : Player.Listener {
                        override fun onIsPlayingChanged(isPlaying: Boolean) {
                            _playbackState.value = _playbackState.value.copy(isPlaying = isPlaying)
                            if (isPlaying) startProgressPolling() else stopProgressPolling()
                        }

                        override fun onPlaybackStateChanged(state: Int) {
                            val isBuffering = (state == Player.STATE_BUFFERING)
                            val isEnded = (state == Player.STATE_ENDED)
                            val duration = duration.coerceAtLeast(0L)
                            if (state == Player.STATE_READY) {
                                retryCount = 0
                                _playbackState.value = _playbackState.value.copy(
                                    isBuffering = false,
                                    isWaitingForBuffer = false,
                                    isEnded = false,
                                    isError = false,
                                    errorMessage = null,
                                    durationMs = duration
                                )
                            } else {
                                _playbackState.value = _playbackState.value.copy(
                                    isBuffering = isBuffering,
                                    isEnded = isEnded,
                                    durationMs = duration
                                )
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            val isTorrentStream = _playbackState.value.mediaUrl.contains(":8889")
                            val isDecoderError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
                            val isNetworkError = error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                                error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                            if ((isTorrentStream && retryCount < maxRetries) ||
                                (isNetworkError && retryCount < 4) ||
                                (isDecoderError && retryCount < 2)
                            ) {
                                retryCount++
                                _playbackState.value = _playbackState.value.copy(
                                    isBuffering = true,
                                    isWaitingForBuffer = isTorrentStream,
                                    errorMessage = when {
                                        isTorrentStream -> "Buffering stream... Waiting for peer pieces (Retry $retryCount/$maxRetries)..."
                                        isNetworkError -> "Reconnecting to server (Retry $retryCount/4)..."
                                        else -> "Recovering video decoder (Retry $retryCount/2)..."
                                    }
                                )
                                scope.launch {
                                    val waitMs = when {
                                        isTorrentStream && retryCount <= 2 -> 800L
                                        isTorrentStream -> 2000L
                                        isNetworkError -> 2000L
                                        else -> 800L
                                    }
                                    delay(waitMs)
                                    exoPlayer?.let { p ->
                                        val pos = p.currentPosition.coerceAtLeast(0L)
                                        p.prepare()
                                        if (pos > 0L) p.seekTo(pos)
                                        p.playWhenReady = true
                                    }
                                }
                            } else {
                                _playbackState.value = _playbackState.value.copy(
                                    isBuffering = false,
                                    isWaitingForBuffer = false,
                                    isError = true,
                                    errorMessage = error.localizedMessage ?: "Playback error"
                                )
                            }
                        }

                        override fun onTracksChanged(tracks: Tracks) {
                            updateAudioTracks(tracks)
                        }
                    })
                }
        }
        return exoPlayer!!
    }

    fun updateAudioTracks(tracks: Tracks) {
        val audioTrackNames = mutableListOf<String>()
        val audioTrackInfos = mutableListOf<AudioTrackInfo>()
        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }

        audioGroups.forEachIndexed { groupIdx, group ->
            for (i in 0 until group.length) {
                val format = group.getTrackFormat(i)
                val isSelected = group.isTrackSelected(i)
                val lang = format.language ?: ""
                val displayLang = if (lang.isNotBlank()) {
                    try {
                        val loc = java.util.Locale(lang)
                        loc.getDisplayLanguage(java.util.Locale.ENGLISH).ifBlank { lang }
                    } catch (_: Exception) {
                        lang
                    }
                } else {
                    "Track ${groupIdx + 1}.${i + 1}"
                }
                val label = format.label?.takeIf { it.isNotBlank() } ?: displayLang
                val channels = if (format.channelCount > 0) " (${format.channelCount}ch)" else ""
                val fullDisplayName = "$label$channels"

                audioTrackNames.add(fullDisplayName)
                audioTrackInfos.add(
                    AudioTrackInfo(
                        groupIndex = groupIdx,
                        trackIndex = i,
                        language = lang,
                        displayName = fullDisplayName,
                        isSelected = isSelected
                    )
                )
            }
        }

        val selectedName = audioTrackInfos.firstOrNull { it.isSelected }?.displayName
            ?: audioTrackInfos.firstOrNull()?.displayName

        _playbackState.value = _playbackState.value.copy(
            availableAudioTracks = audioTrackNames,
            audioTrackInfos = audioTrackInfos,
            selectedAudioTrack = selectedName
        )
    }

    fun selectAudioTrack(track: AudioTrackInfo) {
        val player = exoPlayer ?: return
        val tracks = player.currentTracks
        val audioGroups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
        if (track.groupIndex in audioGroups.indices) {
            val group = audioGroups[track.groupIndex]
            val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(track.trackIndex))
            player.trackSelectionParameters = player.trackSelectionParameters
                .buildUpon()
                .setOverrideForType(override)
                .build()
            updateAudioTracks(player.currentTracks)
        }
    }

    fun retry() {
        retryCount = 0
        _playbackState.value = _playbackState.value.copy(
            isBuffering = true,
            isWaitingForBuffer = true,
            isError = false,
            errorMessage = "Retrying video stream..."
        )
        exoPlayer?.prepare()
        exoPlayer?.playWhenReady = true
    }

    fun playMedia(mediaUrl: String, title: String, startPositionMs: Long = 0L) {
        val sanitized = sanitizeMediaUrl(mediaUrl)
        val player = initializePlayer()
        val mediaItem = MediaItem.fromUri(sanitized)
        player.setMediaItem(mediaItem)
        player.prepare()
        if (startPositionMs > 0L) {
            player.seekTo(startPositionMs)
        }
        player.playWhenReady = true
        _playbackState.value = _playbackState.value.copy(
            currentTitle = title,
            mediaUrl = sanitized,
            currentPositionMs = startPositionMs,
            isEnded = false
        )
    }

    private fun sanitizeMediaUrl(rawUrl: String): String {
        var url = rawUrl.trim()
        val currentHost = ApiClient.hostInterceptor.getServerHost().ifBlank { Constants.DEFAULT_SERVER_HOST }
        val knownAliases = listOf("192.168.0.14", "100.68.187.96", "newtechnify", "newtechnify.local", "localhost", "127.0.0.1")
        for (alias in knownAliases) {
            if (!alias.equals(currentHost, ignoreCase = true)) {
                if (url.contains("://$alias:", ignoreCase = true)) {
                    url = url.replace("://$alias:", "://$currentHost:", ignoreCase = true)
                } else if (url.contains("://$alias/", ignoreCase = true)) {
                    url = url.replace("://$alias/", "://$currentHost/", ignoreCase = true)
                }
            }
        }
        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
            url = url.replace(" ", "%20")
        } else if (!url.startsWith("content://", ignoreCase = true) &&
            !url.startsWith("file://", ignoreCase = true)) {
            url = "file://$url"
        }
        return url
    }

    fun togglePlayPause() {
        exoPlayer?.let {
            if (it.isPlaying) it.pause() else it.play()
        }
    }

    fun seekForward(offsetMs: Long = 10000L) {
        exoPlayer?.let {
            val newPos = (it.currentPosition + offsetMs).coerceAtMost(it.duration.coerceAtLeast(0L))
            it.seekTo(newPos)
        }
    }

    fun seekBackward(offsetMs: Long = 10000L) {
        exoPlayer?.let {
            val newPos = (it.currentPosition - offsetMs).coerceAtLeast(0L)
            it.seekTo(newPos)
        }
    }

    fun seekTo(positionMs: Long) {
        exoPlayer?.seekTo(positionMs)
    }

    fun cycleAspectRatio() {
        val modes = AspectRatioMode.values()
        val nextIdx = (_aspectRatioMode.value.ordinal + 1) % modes.size
        _aspectRatioMode.value = modes[nextIdx]
    }

    private fun startProgressPolling() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                exoPlayer?.let {
                    val current = it.currentPosition.coerceAtLeast(0L)
                    val dur = it.duration.coerceAtLeast(0L)
                    _playbackState.value = _playbackState.value.copy(
                        currentPositionMs = current,
                        durationMs = dur
                    )
                }
                delay(1000)
            }
        }
    }

    private fun stopProgressPolling() {
        progressJob?.cancel()
        progressJob = null
    }

    fun release() {
        stopProgressPolling()
        exoPlayer?.release()
        exoPlayer = null
    }
}
