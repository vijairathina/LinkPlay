package com.linkplay.auto.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.annotations.RequiresCarApi
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.session.MediaSession
import com.linkplay.auto.model.LocalMediaScanner
import com.linkplay.auto.model.MediaVideoItem

@OptIn(UnstableApi::class)
class CarVideoPlayerScreen(
    carContext: CarContext,
    private var videoList: List<MediaVideoItem> = emptyList(),
    private var currentVideoIndex: Int = 0
) : Screen(carContext), SurfaceCallback {

    private val TAG = "CarVideoPlayerScreen"
    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var currentSurface: Surface? = null
    private var currentSurfaceWidth = 1280
    private var currentSurfaceHeight = 720
    private var isScaleToFit = true // true = FIT (Original Aspect / Letterbox / Pillarbox), false = FILL (Crop & Zoom)
    private var pendingSeekPositionMs: Long? = null
    private val screenOpenedAtMs = System.currentTimeMillis()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val timeTickerRunnable = object : Runnable {
        override fun run() {
            val player = exoPlayer
            if (player != null && player.isPlaying) {
                pendingSeekPositionMs = null
                invalidate()
            }
            mainHandler.postDelayed(this, 1000)
        }
    }

    init {
        if (videoList.isEmpty()) {
            videoList = LocalMediaScanner.scanMediaVideos(carContext)
        }
        Log.i(TAG, "CarVideoPlayerScreen initialized with ${videoList.size} videos, starting at $currentVideoIndex")

        initPlayer()

        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
            Log.i(TAG, "Registered SurfaceCallback with AppManager")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register SurfaceCallback: ${e.message}", e)
        }

        mainHandler.postDelayed(timeTickerRunnable, 1000)

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                Log.i(TAG, "Screen onResume")
                currentSurface?.let { surface ->
                    if (surface.isValid) {
                        exoPlayer?.setVideoSurface(surface)
                        applyVideoScalingMode()
                    }
                }
                invalidate()
            }

            override fun onStop(owner: LifecycleOwner) {
                Log.i(TAG, "Screen onStop - pausing player")
                try {
                    exoPlayer?.pause()
                } catch (e: Exception) {
                    Log.e(TAG, "Error pausing player onStop: ${e.message}")
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                Log.i(TAG, "Screen onDestroy - releasing player and surface")
                mainHandler.removeCallbacks(timeTickerRunnable)
                try {
                    exoPlayer?.setVideoSurface(null)
                } catch (_: Exception) {}
                currentSurface = null
                mediaSession?.release()
                mediaSession = null
                exoPlayer?.release()
                exoPlayer = null
            }
        })
    }

    private fun initPlayer() {
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val renderersFactory = DefaultRenderersFactory(carContext).apply {
            setEnableDecoderFallback(true)
            setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        }

        exoPlayer = ExoPlayer.Builder(carContext, renderersFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ALL
                // Instant sync seeking for rapid network streams and local files
                setSeekParameters(SeekParameters.CLOSEST_SYNC)

                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        Log.d(TAG, "onPlaybackStateChanged: $playbackState, playWhenReady=${playWhenReady}")
                        if (playbackState == Player.STATE_READY && playWhenReady) {
                            play()
                        }
                        invalidate()
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        Log.d(TAG, "onIsPlayingChanged: $isPlaying")
                        if (isPlaying) {
                            pendingSeekPositionMs = null
                        }
                        invalidate()
                    }

                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,
                        reason: Int
                    ) {
                        Log.d(TAG, "onPositionDiscontinuity: reason=$reason, newPos=${newPosition.positionMs}")
                        pendingSeekPositionMs = null
                        invalidate()
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        val idx = exoPlayer?.currentMediaItemIndex ?: 0
                        currentVideoIndex = idx
                        pendingSeekPositionMs = null
                        Log.i(TAG, "onMediaItemTransition: index=$idx, title=${mediaItem?.mediaMetadata?.title}")
                        invalidate()
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        Log.i(TAG, "Video size: ${videoSize.width}x${videoSize.height}, unappliedRotation=${videoSize.unappliedRotationDegrees}")
                        applyVideoScalingMode()
                    }

                    override fun onTracksChanged(tracks: Tracks) {
                        Log.i(TAG, "Tracks changed, groups count: ${tracks.groups.size}")
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        Log.e(TAG, "ExoPlayer error: ${error.message}", error)
                    }
                })
            }

        // Connect MediaSession so Android Auto Coolwalk displays Split Screen with Map + Timeline
        try {
            mediaSession = MediaSession.Builder(carContext, exoPlayer!!)
                .setId("LinkPlayCarVideoSession")
                .build()
            Log.i(TAG, "MediaSession created successfully for Coolwalk Split Screen")
        } catch (e: Exception) {
            Log.w(TAG, "Could not create MediaSession: ${e.message}")
        }

        loadCurrentVideo()
    }

    private fun loadCurrentVideo() {
        if (videoList.isEmpty()) {
            videoList = LocalMediaScanner.scanMediaVideos(carContext)
        }
        if (videoList.isEmpty()) {
            Log.w(TAG, "No videos to play")
            return
        }
        val safeIndex = currentVideoIndex.coerceIn(0, videoList.size - 1)
        val video = videoList[safeIndex]
        Log.i(TAG, "Loading playlist (${videoList.size} items), starting at $safeIndex: '${video.title}'")

        val mediaItems = videoList.map { item ->
            val metadata = MediaMetadata.Builder()
                .setTitle(item.title)
                .setArtist(if (item.isOnline) "LinkPlay Server" else "Local Storage")
                .setArtworkUri(item.streamUri)
                .build()
            MediaItem.Builder()
                .setMediaId(item.id)
                .setUri(item.streamUri)
                .setMediaMetadata(metadata)
                .build()
        }

        pendingSeekPositionMs = null

        exoPlayer?.apply {
            setMediaItems(mediaItems, safeIndex, 0L)
            prepare()
            play()
        }
        applyVideoScalingMode()

        currentSurface?.let {
            exoPlayer?.setVideoSurface(it)
            applyVideoScalingMode()
            exoPlayer?.play()
        }

        invalidate()
    }

    private fun applyVideoScalingMode() {
        val player = exoPlayer ?: return
        val scalingMode = if (isScaleToFit) {
            C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        } else {
            C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        }
        player.videoScalingMode = scalingMode
        Log.i(TAG, "Applied videoScalingMode=$scalingMode (isScaleToFit=$isScaleToFit)")
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface
        val width = surfaceContainer.width
        val height = surfaceContainer.height
        val dpi = surfaceContainer.dpi
        currentSurfaceWidth = if (width > 0) width else 1280
        currentSurfaceHeight = if (height > 0) height else 720
        Log.i(TAG, "onSurfaceAvailable: ${currentSurfaceWidth}x${currentSurfaceHeight} @ ${dpi}dpi, surface=$surface")

        if (surface == null || !surface.isValid) {
            Log.w(TAG, "onSurfaceAvailable received null or invalid surface")
            return
        }

        mainHandler.post {
            currentSurface = surface
            exoPlayer?.setVideoSurface(surface)
            applyVideoScalingMode()
            exoPlayer?.play()
            Log.i(TAG, "Surface attached to ExoPlayer, playback active")
            invalidate()
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        Log.i(TAG, "onSurfaceDestroyed - detaching surface synchronously")
        // Detach synchronously before host destroys native surface to prevent OpenGL/MediaCodec ANR
        // (e.g., when Google Assistant overlays or car screen switches)
        try {
            exoPlayer?.pause()
            exoPlayer?.setVideoSurface(null)
        } catch (e: Exception) {
            Log.e(TAG, "Error detaching surface in onSurfaceDestroyed: ${e.message}")
        }
        currentSurface = null
    }

    @RequiresCarApi(5)
    override fun onClick(x: Float, y: Float) {
        Log.d(TAG, "Surface clicked at ($x, $y)")
        // Ignore residual touch/click events right after opening from the video list
        if (System.currentTimeMillis() - screenOpenedAtMs < 1000L) {
            Log.d(TAG, "Ignored residual transition click at ($x, $y)")
            return
        }
        val width = currentSurfaceWidth.takeIf { it > 0 } ?: 1280

        // If top bar area is clicked
        if (y < 130f) {
            if (x < width * 0.25f) {
                Log.i(TAG, "Top bar back area clicked -> Navigating to playlist")
                handleBackNavigation()
            }
            return
        }

        val normX = (x / width).coerceIn(0f, 1f)

        when {
            // Left 35% of video: Seek backward 10s
            normX < 0.35f -> {
                seekRelative(-10000L)
            }
            // Right 35% of video (before floating action strip): Seek forward 10s
            normX in 0.65f..0.82f -> {
                seekRelative(10000L)
            }
            // Center 30%: Toggle Play / Pause
            normX in 0.35f..0.65f -> {
                togglePlayPause()
            }
            // Region > 0.82f is the MapActionStrip floating button zone.
            // Ignored here so the floating buttons receive clean, uncorrupted clicks!
            else -> {
                Log.d(TAG, "Ignored surface click in floating button zone ($x, $y)")
            }
        }
    }

    private fun togglePlayPause() {
        val player = exoPlayer ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
        invalidate()
    }

    private fun seekRelative(offsetMs: Long) {
        val player = exoPlayer ?: return
        val current = pendingSeekPositionMs ?: player.currentPosition
        val duration = if (player.duration > 0) player.duration else Long.MAX_VALUE
        val target = (current + offsetMs).coerceIn(0L, duration)
        pendingSeekPositionMs = target
        Log.i(TAG, "Seeking from ${formatTime(current)} to ${formatTime(target)} (offset: $offsetMs ms)")
        player.seekTo(target)

        val sign = if (offsetMs > 0) "+${offsetMs / 1000}s" else "${offsetMs / 1000}s"
        try {
            CarToast.makeText(carContext, "Seek $sign (${formatTime(target)})", CarToast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Log.w(TAG, "CarToast failed: ${e.message}")
        }
        invalidate()
        mainHandler.postDelayed({ invalidate() }, 200)
        mainHandler.postDelayed({ invalidate() }, 500)
    }

    fun toggleAspectRatio() {
        isScaleToFit = !isScaleToFit
        applyVideoScalingMode()
        exoPlayer?.let { player ->
            val pos = player.currentPosition
            player.seekTo(pos)
        }
        val modeText = if (isScaleToFit) "Fit Screen (Letterbox)" else "Fill Screen (Zoom)"
        Log.i(TAG, "Aspect ratio toggled: $modeText")
        try {
            CarToast.makeText(carContext, "Aspect: $modeText", CarToast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Log.w(TAG, "Could not show CarToast: ${e.message}")
        }
        invalidate()
    }

    private fun handleBackNavigation() {
        Log.i(TAG, "Navigating back to video list")
        try {
            exoPlayer?.pause()
        } catch (e: Exception) {
            Log.e(TAG, "Error pausing player on back: ${e.message}")
        }
        if (screenManager.stackSize > 1) {
            screenManager.popToRoot()
        } else {
            screenManager.push(CarVideoListScreen(carContext))
        }
    }

    fun getAvailableAudioTracks(): List<AudioTrackOption> {
        val list = mutableListOf<AudioTrackOption>()
        val tracks = exoPlayer?.currentTracks ?: return emptyList()
        var trackIdx = 0
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_AUDIO) {
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val lang = format.language ?: "und"
                    val label = format.label ?: when (lang.lowercase()) {
                        "tam" -> "Tamil"
                        "tel" -> "Telugu"
                        "hin" -> "Hindi"
                        "mal" -> "Malayalam"
                        "kan" -> "Kannada"
                        "eng" -> "English"
                        else -> "Audio Track ${trackIdx + 1}"
                    }
                    val isSelected = group.isTrackSelected(i)
                    list.add(
                        AudioTrackOption(
                            id = "track_${trackIdx++}",
                            name = label,
                            languageCode = lang,
                            isSelected = isSelected
                        )
                    )
                }
            }
        }
        return list
    }

    fun selectAudioTrack(track: AudioTrackOption) {
        exoPlayer?.trackSelectionParameters = exoPlayer?.trackSelectionParameters
            ?.buildUpon()
            ?.setPreferredAudioLanguage(track.languageCode)
            ?.build() ?: return
        invalidate()
    }

    private fun playNext() {
        val player = exoPlayer ?: return
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            val nextIdx = player.currentMediaItemIndex
            val title = videoList.getOrNull(nextIdx)?.title ?: "Next Video"
            try {
                CarToast.makeText(carContext, "Next: $title", CarToast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
        } else if (videoList.isNotEmpty()) {
            currentVideoIndex = (currentVideoIndex + 1) % videoList.size
            loadCurrentVideo()
        }
        invalidate()
    }

    private fun playPrevious() {
        val player = exoPlayer ?: return
        if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
            val prevIdx = player.currentMediaItemIndex
            val title = videoList.getOrNull(prevIdx)?.title ?: "Previous Video"
            try {
                CarToast.makeText(carContext, "Previous: $title", CarToast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
        } else if (videoList.isNotEmpty()) {
            currentVideoIndex = if (currentVideoIndex > 0) currentVideoIndex - 1 else videoList.size - 1
            loadCurrentVideo()
        }
        invalidate()
    }

    private fun formatTime(millis: Long): String {
        if (millis <= 0) return "00:00"
        val totalSec = millis / 1000
        val hr = totalSec / 3600
        val min = (totalSec % 3600) / 60
        val sec = totalSec % 60
        return if (hr > 0) {
            String.format("%d:%02d:%02d", hr, min, sec)
        } else {
            String.format("%02d:%02d", min, sec)
        }
    }

    private fun openPlayerMenu() {
        val player = exoPlayer
        val currentPosStr = formatTime(pendingSeekPositionMs ?: player?.currentPosition ?: 0L)
        val durationStr = formatTime(player?.duration ?: 0L)
        val aspectModeStr = if (isScaleToFit) "Fit (Letterbox)" else "Fill (Zoom)"
        val tracks = getAvailableAudioTracks()
        val currentLang = tracks.find { it.isSelected }?.name ?: "Default"

        screenManager.push(
            CarPlayerMenuScreen(
                carContext,
                currentPosFormatted = currentPosStr,
                durationFormatted = durationStr,
                currentAspectMode = aspectModeStr,
                currentLanguage = currentLang,
                audioTracks = tracks,
                onAspectToggled = { toggleAspectRatio() },
                onSeek = { offset -> seekRelative(offset) },
                onLanguageSelected = { track -> selectAudioTrack(track) },
                onReturnToPlaylist = {
                    handleBackNavigation()
                }
            )
        )
    }

    private fun createBackIcon(): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 5f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawLine(10f, 24f, 38f, 24f, paint)
        canvas.drawLine(10f, 24f, 22f, 12f, paint)
        canvas.drawLine(10f, 24f, 22f, 36f, paint)
        return IconCompat.createWithBitmap(bitmap)
    }

    private fun createPlayPauseIcon(playing: Boolean): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        if (playing) {
            // Pause: two vertical bars
            val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawRoundRect(RectF(13f, 12f, 20f, 36f), 3f, 3f, barPaint)
            canvas.drawRoundRect(RectF(28f, 12f, 35f, 36f), 3f, 3f, barPaint)
        } else {
            // Play: triangle pointing right
            val path = Path().apply {
                moveTo(15f, 11f)
                lineTo(37f, 24f)
                lineTo(15f, 37f)
                close()
            }
            canvas.drawPath(path, paint)
        }
        return IconCompat.createWithBitmap(bitmap)
    }

    private fun createAspectIcon(fit: Boolean): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3.5f
            style = Paint.Style.STROKE
        }
        // Outer screen frame
        val rect = RectF(6f, 10f, 42f, 38f)
        canvas.drawRoundRect(rect, 5f, 5f, strokePaint)

        if (fit) {
            // Fit mode: Show letterbox bars on top and bottom inside screen
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawRect(8f, 12f, 40f, 17f, fillPaint)
            canvas.drawRect(8f, 31f, 40f, 36f, fillPaint)
        } else {
            // Fill mode: Show zoom/crop corner markers expanding outwards
            val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                strokeWidth = 2.5f
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            // Top-left expand corner
            canvas.drawLine(15f, 21f, 15f, 17f, arrowPaint)
            canvas.drawLine(15f, 17f, 19f, 17f, arrowPaint)
            // Bottom-right expand corner
            canvas.drawLine(33f, 27f, 33f, 31f, arrowPaint)
            canvas.drawLine(33f, 31f, 29f, 31f, arrowPaint)
        }
        return IconCompat.createWithBitmap(bitmap)
    }

    private fun createRewind10Icon(): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3.5f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        // Double left arrows: <<
        canvas.drawLine(20f, 14f, 10f, 24f, paint)
        canvas.drawLine(10f, 24f, 20f, 34f, paint)
        canvas.drawLine(34f, 14f, 24f, 24f, paint)
        canvas.drawLine(24f, 24f, 34f, 34f, paint)
        return IconCompat.createWithBitmap(bitmap)
    }

    private fun createForward10Icon(): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3.5f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        // Double right arrows: >>
        canvas.drawLine(14f, 14f, 24f, 24f, paint)
        canvas.drawLine(24f, 24f, 14f, 34f, paint)
        canvas.drawLine(28f, 14f, 38f, 24f, paint)
        canvas.drawLine(38f, 24f, 28f, 34f, paint)
        return IconCompat.createWithBitmap(bitmap)
    }

    private fun createAudioIcon(): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        // Speaker cone
        val path = Path().apply {
            moveTo(11f, 19f)
            lineTo(17f, 19f)
            lineTo(25f, 13f)
            lineTo(25f, 35f)
            lineTo(17f, 29f)
            lineTo(11f, 29f)
            close()
        }
        canvas.drawPath(path, paint)
        // Sound wave
        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val waveRect = RectF(19f, 16f, 35f, 32f)
        canvas.drawArc(waveRect, -45f, 90f, false, wavePaint)
        val waveRect2 = RectF(22f, 11f, 41f, 37f)
        canvas.drawArc(waveRect2, -45f, 90f, false, wavePaint)
        return IconCompat.createWithBitmap(bitmap)
    }

    private fun createPreviousIcon(): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3.5f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        // Vertical bar |
        canvas.drawLine(13f, 13f, 13f, 35f, paint)
        // Left-pointing triangle <<
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val path = Path().apply {
            moveTo(35f, 12f)
            lineTo(18f, 24f)
            lineTo(35f, 36f)
            close()
        }
        canvas.drawPath(path, fillPaint)
        return IconCompat.createWithBitmap(bitmap)
    }

    private fun createNextIcon(): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3.5f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        // Vertical bar |
        canvas.drawLine(35f, 13f, 35f, 35f, paint)
        // Right-pointing triangle >
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val path = Path().apply {
            moveTo(13f, 12f)
            lineTo(30f, 24f)
            lineTo(13f, 36f)
            close()
        }
        canvas.drawPath(path, fillPaint)
        return IconCompat.createWithBitmap(bitmap)
    }

    private fun createMenuIcon(): IconCompat {
        val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 3.5f
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        canvas.drawLine(12f, 16f, 36f, 16f, paint)
        canvas.drawLine(12f, 24f, 36f, 24f, paint)
        canvas.drawLine(12f, 32f, 36f, 32f, paint)
        return IconCompat.createWithBitmap(bitmap)
    }

    override fun onGetTemplate(): Template {
        val isCurrentlyPlaying = exoPlayer?.isPlaying == true
        val currentPos = pendingSeekPositionMs ?: exoPlayer?.currentPosition ?: 0L
        val duration = exoPlayer?.duration?.takeIf { it > 0 } ?: 0L
        val timeTitle = if (duration > 0) {
            "${formatTime(currentPos)} / ${formatTime(duration)}"
        } else {
            formatTime(currentPos)
        }

        // Top ActionStrip: exactly 4 actions, exactly 1 action with a custom title (timeTitle)
        // 1. Back button -> Return to video list
        // 2. Play/Pause -> Reflects true ExoPlayer playback state & toggles play/pause
        // 3. Aspect Ratio Icon (icon only) -> Toggle Fit/Fill with toast feedback
        // 4. Live Timeline Title -> Open Player Menu
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createBackIcon()).build())
                    .setOnClickListener {
                        Log.i(TAG, "Back button clicked -> Navigating to playlist")
                        handleBackNavigation()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createPlayPauseIcon(isCurrentlyPlaying)).build())
                    .setOnClickListener {
                        togglePlayPause()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createAspectIcon(isScaleToFit)).build())
                    .setOnClickListener {
                        toggleAspectRatio()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(timeTitle)
                    .setOnClickListener {
                        openPlayerMenu()
                    }
                    .build()
            )
            .build()

        // MapActionStrip (Floating side buttons):
        // 1. Previous Video |<<
        // 2. Rewind 10s <<
        // 3. Fast Forward 10s >>
        // 4. Next Video >>|
        // (Audio language & full menu options are opened by tapping the Timeline in the top bar)
        val mapActionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createPreviousIcon()).build())
                    .setOnClickListener {
                        playPrevious()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createRewind10Icon()).build())
                    .setOnClickListener {
                        seekRelative(-10000L)
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createForward10Icon()).build())
                    .setOnClickListener {
                        seekRelative(10000L)
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createNextIcon()).build())
                    .setOnClickListener {
                        playNext()
                    }
                    .build()
            )
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .setMapActionStrip(mapActionStrip)
            .setPanModeListener { }
            .build()
    }
}
