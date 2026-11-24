package com.tvfilehub.auto.car

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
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
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.tvfilehub.auto.service.CarMediaLibraryService
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.StorageSource

@OptIn(UnstableApi::class)
class CarVideoPlayerScreen(
    carContext: CarContext,
    private val initialItem: DownloadItem,
    private val playlist: List<DownloadItem>
) : Screen(carContext) {

    private val TAG = "CarVideoPlayerScreen"
    private var currentIndex = playlist.indexOfFirst { it.id == initialItem.id || it.name == initialItem.name }.coerceAtLeast(0)
    private var mediaController: MediaController? = null
    private var currentSurface: Surface? = null
    private var currentSurfaceWidth = 1280
    private var currentSurfaceHeight = 720
    private var isScaleToFit = true // true = FIT (Letterbox), false = FILL (Zoom & Crop)
    private var pendingSeekPositionMs: Long? = null
    private val screenOpenedAtMs = System.currentTimeMillis()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val timeTickerRunnable = object : Runnable {
        override fun run() {
            val p = activePlayer()
            if (p != null && p.isPlaying) {
                pendingSeekPositionMs = null
                invalidate()
            }
            mainHandler.postDelayed(this, 1000)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            val p = activePlayer()
            if (playbackState == Player.STATE_READY && p?.playWhenReady == true) {
                p.play()
            }
            invalidate()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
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
            pendingSeekPositionMs = null
            invalidate()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val p = activePlayer()
            val idx = p?.currentMediaItemIndex ?: currentIndex
            if (idx in playlist.indices) {
                currentIndex = idx
            }
            pendingSeekPositionMs = null
            invalidate()
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            Log.i(TAG, "Video size: ${videoSize.width}x${videoSize.height}, rotation=${videoSize.unappliedRotationDegrees}")
            applyVideoScalingMode()
        }

        override fun onTracksChanged(tracks: Tracks) {
            invalidate()
        }

        override fun onRenderedFirstFrame() {
            Log.d(TAG, "Car head unit rendered first video frame!")
        }
    }

    private val surfaceCallback = object : SurfaceCallback {
        override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
            val surface: Surface? = surfaceContainer.surface
            if (surfaceContainer.width > 0) currentSurfaceWidth = surfaceContainer.width
            if (surfaceContainer.height > 0) currentSurfaceHeight = surfaceContainer.height
            Log.i(TAG, "onSurfaceAvailable: ${currentSurfaceWidth}x${currentSurfaceHeight}, surface=$surface")

            if (surface == null || !surface.isValid) return

            mainHandler.post {
                currentSurface = surface
                CarMediaLibraryService.activePlayer?.let { p ->
                    p.setVideoSurface(surface)
                    applyVideoScalingMode()
                    p.play()
                }
                invalidate()
            }
        }

        override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
            Log.i(TAG, "onSurfaceDestroyed - detaching surface synchronously")
            // Synchronous detach prevents OpenGL/MediaCodec ANR when Assistant overlays or screen closes
            try {
                CarMediaLibraryService.activePlayer?.pause()
                CarMediaLibraryService.activePlayer?.setVideoSurface(null)
            } catch (e: Exception) {
                Log.e(TAG, "Error detaching surface: ${e.message}")
            }
            currentSurface = null
        }

        @RequiresCarApi(5)
        override fun onClick(x: Float, y: Float) {
            // Ignore residual touch/click events right after opening from the video list
            if (System.currentTimeMillis() - screenOpenedAtMs < 1000L) {
                return
            }

            val width = currentSurfaceWidth.takeIf { it > 0 } ?: 1280
            if (y < 130f) {
                if (x < width * 0.25f) {
                    handleBackNavigation()
                }
                return
            }

            val normX = (x / width).coerceIn(0f, 1f)
            when {
                normX < 0.35f -> seekRelative(-10000L)
                normX in 0.35f..0.65f -> togglePlayPause()
                normX in 0.65f..0.82f -> seekRelative(10000L)
                else -> { /* Floating MapActionStrip zone (> 82%), let buttons handle clicks */ }
            }
        }
    }

    init {
        CarMediaLibraryService.ensureStarted(carContext)

        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(surfaceCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Error registering surface callback: ${e.message}", e)
        }

        mainHandler.postDelayed(timeTickerRunnable, 1000)

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                currentSurface?.let { surf ->
                    if (surf.isValid) {
                        CarMediaLibraryService.activePlayer?.setVideoSurface(surf)
                        applyVideoScalingMode()
                    }
                }
                invalidate()
            }

            override fun onStop(owner: LifecycleOwner) {
                try {
                    activePlayer()?.pause()
                } catch (_: Exception) {}
            }

            override fun onDestroy(owner: LifecycleOwner) {
                mainHandler.removeCallbacks(timeTickerRunnable)
                try {
                    carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
                    CarMediaLibraryService.activePlayer?.setVideoSurface(null)
                    currentSurface = null
                    mediaController?.removeListener(playerListener)
                    CarMediaLibraryService.activePlayer?.removeListener(playerListener)
                } catch (_: Exception) {}
            }
        })

        // Connect MediaController to CarMediaLibraryService
        try {
            val token = SessionToken(carContext, ComponentName(carContext, CarMediaLibraryService::class.java))
            val controllerFuture = MediaController.Builder(carContext, token).buildAsync()
            controllerFuture.addListener({
                try {
                    val controller = controllerFuture.get()
                    mediaController = controller
                    controller.addListener(playerListener)
                    currentSurface?.let { surf ->
                        CarMediaLibraryService.activePlayer?.setVideoSurface(surf)
                    }
                    loadPlaylist()
                } catch (_: Exception) {
                    loadPlaylistDirect()
                }
            }, ContextCompat.getMainExecutor(carContext))
        } catch (_: Exception) {
            loadPlaylistDirect()
        }
    }

    private fun activePlayer(): Player? = mediaController ?: CarMediaLibraryService.activePlayer

    private fun buildMediaItems(): List<MediaItem> {
        val items = if (playlist.isNotEmpty()) playlist else listOf(initialItem)
        return items.map { item ->
            val playUri = item.effectivePlayUrl
            val uri = if (playUri.startsWith("file://") || playUri.startsWith("http://") || playUri.startsWith("content://")) {
                Uri.parse(playUri.replace(" ", "%20"))
            } else {
                Uri.parse("file://${playUri.replace(" ", "%20")}")
            }
            val artist = if (item.storageSource == StorageSource.SERVER) "LinkPlay Server" else "Local Storage"
            MediaItem.Builder()
                .setMediaId(item.id.ifBlank { uri.toString() })
                .setUri(uri)
                .setRequestMetadata(
                    MediaItem.RequestMetadata.Builder()
                        .setMediaUri(uri)
                        .build()
                )
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(item.cleanTitle.ifBlank { item.name })
                        .setArtist(artist)
                        .setSubtitle(item.sizeFormatted)
                        .setIsPlayable(true)
                        .setIsBrowsable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
                        .build()
                )
                .build()
        }
    }

    private fun loadPlaylist() {
        currentSurface?.let { surf ->
            CarMediaLibraryService.activePlayer?.setVideoSurface(surf)
        }
        val mediaItems = buildMediaItems()
        val safeIdx = currentIndex.coerceIn(0, mediaItems.size - 1)
        pendingSeekPositionMs = null

        CarMediaLibraryService.activePlayer?.setSeekParameters(SeekParameters.CLOSEST_SYNC)

        mediaController?.let { controller ->
            controller.repeatMode = Player.REPEAT_MODE_ALL
            controller.setMediaItems(mediaItems, safeIdx, 0L)
            controller.prepare()
            controller.play()
        } ?: loadPlaylistDirect()

        applyVideoScalingMode()
        invalidate()
    }

    private fun loadPlaylistDirect() {
        CarMediaLibraryService.activePlayer?.let { player ->
            currentSurface?.let { surf ->
                player.setVideoSurface(surf)
            }
            player.removeListener(playerListener)
            player.addListener(playerListener)
            player.setSeekParameters(SeekParameters.CLOSEST_SYNC)
            player.repeatMode = Player.REPEAT_MODE_ALL

            val mediaItems = buildMediaItems()
            val safeIdx = currentIndex.coerceIn(0, mediaItems.size - 1)
            pendingSeekPositionMs = null

            player.setMediaItems(mediaItems, safeIdx, 0L)
            player.prepare()
            player.play()
            applyVideoScalingMode()
            invalidate()
        }
    }

    private fun applyVideoScalingMode() {
        val mode = if (isScaleToFit) {
            C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        } else {
            C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
        }
        (CarMediaLibraryService.activePlayer as? ExoPlayer)?.videoScalingMode = mode
    }

    private fun togglePlayPause() {
        val p = activePlayer() ?: return
        if (p.isPlaying) p.pause() else p.play()
        invalidate()
    }

    private fun seekRelative(offsetMs: Long) {
        val p = activePlayer() ?: return
        val current = pendingSeekPositionMs ?: p.currentPosition
        val duration = if (p.duration > 0) p.duration else Long.MAX_VALUE
        val target = (current + offsetMs).coerceIn(0L, duration)
        pendingSeekPositionMs = target
        p.seekTo(target)

        val sign = if (offsetMs > 0) "+${offsetMs / 1000}s" else "${offsetMs / 1000}s"
        try {
            CarToast.makeText(carContext, "Seek $sign (${formatTime(target)})", CarToast.LENGTH_SHORT).show()
        } catch (_: Exception) {}

        invalidate()
        mainHandler.postDelayed({ invalidate() }, 200)
        mainHandler.postDelayed({ invalidate() }, 500)
    }

    private fun toggleAspectRatio() {
        isScaleToFit = !isScaleToFit
        applyVideoScalingMode()
        activePlayer()?.let { p ->
            p.seekTo(p.currentPosition)
        }
        val modeText = if (isScaleToFit) "Fit Screen (Letterbox)" else "Fill Screen (Zoom)"
        try {
            CarToast.makeText(carContext, "Aspect: $modeText", CarToast.LENGTH_SHORT).show()
        } catch (_: Exception) {}
        invalidate()
    }

    private fun playNext() {
        val p = activePlayer() ?: return
        if (p.hasNextMediaItem()) {
            p.seekToNextMediaItem()
            val idx = p.currentMediaItemIndex
            val title = playlist.getOrNull(idx)?.cleanTitle ?: "Next Video"
            try {
                CarToast.makeText(carContext, "Next: $title", CarToast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
        }
        invalidate()
    }

    private fun playPrevious() {
        val p = activePlayer() ?: return
        if (p.hasPreviousMediaItem()) {
            p.seekToPreviousMediaItem()
            val idx = p.currentMediaItemIndex
            val title = playlist.getOrNull(idx)?.cleanTitle ?: "Previous Video"
            try {
                CarToast.makeText(carContext, "Previous: $title", CarToast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
        }
        invalidate()
    }

    private fun handleBackNavigation() {
        try {
            activePlayer()?.pause()
        } catch (_: Exception) {}
        if (screenManager.stackSize > 1) {
            screenManager.popToRoot()
        } else {
            screenManager.pop()
        }
    }

    private fun getAvailableAudioTracks(): List<AudioTrackOption> {
        val list = mutableListOf<AudioTrackOption>()
        val tracks = activePlayer()?.currentTracks ?: return emptyList()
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
                    list.add(
                        AudioTrackOption(
                            id = "track_${trackIdx++}",
                            name = label,
                            languageCode = lang,
                            isSelected = group.isTrackSelected(i)
                        )
                    )
                }
            }
        }
        return list
    }

    private fun selectAudioTrack(track: AudioTrackOption) {
        val p = activePlayer() ?: return
        p.trackSelectionParameters = p.trackSelectionParameters
            .buildUpon()
            .setPreferredAudioLanguage(track.languageCode)
            .build()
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
        val p = activePlayer()
        val currentPosStr = formatTime(pendingSeekPositionMs ?: p?.currentPosition ?: 0L)
        val durationStr = formatTime(p?.duration ?: 0L)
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
                onReturnToPlaylist = { handleBackNavigation() }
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
            canvas.drawRoundRect(RectF(13f, 12f, 20f, 36f), 3f, 3f, paint)
            canvas.drawRoundRect(RectF(28f, 12f, 35f, 36f), 3f, 3f, paint)
        } else {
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
        canvas.drawRoundRect(RectF(6f, 10f, 42f, 38f), 5f, 5f, strokePaint)

        if (fit) {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            canvas.drawRect(8f, 12f, 40f, 17f, fillPaint)
            canvas.drawRect(8f, 31f, 40f, 36f, fillPaint)
        } else {
            val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                strokeWidth = 2.5f
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawLine(15f, 21f, 15f, 17f, arrowPaint)
            canvas.drawLine(15f, 17f, 19f, 17f, arrowPaint)
            canvas.drawLine(33f, 27f, 33f, 31f, arrowPaint)
            canvas.drawLine(33f, 31f, 29f, 31f, arrowPaint)
        }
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
        }
        canvas.drawLine(13f, 13f, 13f, 35f, paint)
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
        }
        canvas.drawLine(35f, 13f, 35f, 35f, paint)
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
        canvas.drawLine(14f, 14f, 24f, 24f, paint)
        canvas.drawLine(24f, 24f, 14f, 34f, paint)
        canvas.drawLine(28f, 14f, 38f, 24f, paint)
        canvas.drawLine(38f, 24f, 28f, 34f, paint)
        return IconCompat.createWithBitmap(bitmap)
    }

    override fun onGetTemplate(): Template {
        val p = activePlayer()
        val isCurrentlyPlaying = p?.isPlaying == true
        val currentPos = pendingSeekPositionMs ?: p?.currentPosition ?: 0L
        val duration = p?.duration?.takeIf { it > 0 } ?: 0L
        val timeTitle = if (duration > 0) {
            "${formatTime(currentPos)} / ${formatTime(duration)}"
        } else {
            formatTime(currentPos)
        }

        // Top ActionStrip: 4 actions, 1 title (timeTitle)
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createBackIcon()).build())
                    .setOnClickListener { handleBackNavigation() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createPlayPauseIcon(isCurrentlyPlaying)).build())
                    .setOnClickListener { togglePlayPause() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createAspectIcon(isScaleToFit)).build())
                    .setOnClickListener { toggleAspectRatio() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle(timeTitle)
                    .setOnClickListener { openPlayerMenu() }
                    .build()
            )
            .build()

        // Floating MapActionStrip: Previous, Rewind 10s, Fast Forward 10s, Next
        val mapActionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createPreviousIcon()).build())
                    .setOnClickListener { playPrevious() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createRewind10Icon()).build())
                    .setOnClickListener { seekRelative(-10000L) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createForward10Icon()).build())
                    .setOnClickListener { seekRelative(10000L) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(createNextIcon()).build())
                    .setOnClickListener { playNext() }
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
