package com.linkplay.auto.car

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.car.app.AppManager
import androidx.car.app.CarContext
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
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.linkplay.auto.model.LocalMediaScanner
import com.linkplay.auto.model.LocalVideoItem

@OptIn(UnstableApi::class)
class CarVideoPlayerScreen(
    carContext: CarContext,
    private var currentVideoIndex: Int = 0
) : Screen(carContext), SurfaceCallback {

    private val TAG = "CarVideoPlayerScreen"
    private var exoPlayer: ExoPlayer? = null
    private var isPlaying = true
    private var currentSurface: Surface? = null
    private var videoList: List<LocalVideoItem> = emptyList()
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        // Load local videos from device
        videoList = LocalMediaScanner.scanVideos(carContext)
        Log.i(TAG, "CarVideoPlayerScreen initialized, found ${videoList.size} videos")

        initPlayer()

        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
            Log.i(TAG, "Registered SurfaceCallback with AppManager")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register SurfaceCallback: ${e.message}", e)
        }

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                Log.i(TAG, "Screen onDestroy - releasing player and surface")
                exoPlayer?.release()
                exoPlayer = null
                currentSurface = null
            }
        })
    }

    private fun initPlayer() {
        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA)
            .build()

        exoPlayer = ExoPlayer.Builder(carContext)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                repeatMode = Player.REPEAT_MODE_ALL
                addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        Log.d(TAG, "Playback state: $playbackState, isPlaying=$isPlaying")
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        Log.e(TAG, "ExoPlayer error: ${error.message}", error)
                    }
                })
            }

        loadCurrentVideo()
    }

    private fun loadCurrentVideo() {
        if (videoList.isEmpty()) {
            videoList = LocalMediaScanner.scanVideos(carContext)
        }
        if (videoList.isEmpty()) {
            Log.w(TAG, "No videos to play")
            return
        }
        val safeIndex = currentVideoIndex.coerceIn(0, videoList.size - 1)
        val video = videoList[safeIndex]
        Log.i(TAG, "Loading video index $safeIndex: '${video.title}' (${video.contentUri})")

        val mediaItem = MediaItem.fromUri(video.contentUri)
        exoPlayer?.apply {
            setMediaItem(mediaItem)
            prepare()
            playWhenReady = true
        }
        isPlaying = true

        currentSurface?.let {
            exoPlayer?.setVideoSurface(it)
        }

        invalidate()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface
        val width = surfaceContainer.width
        val height = surfaceContainer.height
        val dpi = surfaceContainer.dpi
        Log.i(TAG, "onSurfaceAvailable: ${width}x${height} @ ${dpi}dpi, surface=$surface")

        if (surface == null || !surface.isValid) {
            Log.w(TAG, "onSurfaceAvailable received null or invalid surface")
            return
        }

        mainHandler.post {
            currentSurface = surface
            exoPlayer?.setVideoSurface(surface)
            exoPlayer?.play()
            Log.i(TAG, "Surface attached to ExoPlayer, playback resumed")
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        Log.i(TAG, "onSurfaceDestroyed")
        mainHandler.post {
            exoPlayer?.setVideoSurface(null)
            currentSurface = null
        }
    }

    @RequiresCarApi(5)
    override fun onClick(x: Float, y: Float) {
        Log.d(TAG, "Surface clicked at ($x, $y)")
        togglePlayPause()
    }

    private fun togglePlayPause() {
        isPlaying = !isPlaying
        if (isPlaying) {
            exoPlayer?.play()
        } else {
            exoPlayer?.pause()
        }
        invalidate()
    }

    private fun playNext() {
        if (videoList.isNotEmpty()) {
            currentVideoIndex = (currentVideoIndex + 1) % videoList.size
            loadCurrentVideo()
        }
    }

    private fun playPrevious() {
        if (videoList.isNotEmpty()) {
            currentVideoIndex = if (currentVideoIndex > 0) currentVideoIndex - 1 else videoList.size - 1
            loadCurrentVideo()
        }
    }

    fun playIndex(index: Int) {
        if (index in videoList.indices) {
            currentVideoIndex = index
            loadCurrentVideo()
        }
    }

    override fun onGetTemplate(): Template {
        val playPauseIcon = if (isPlaying) {
            IconCompat.createWithResource(carContext, android.R.drawable.ic_media_pause)
        } else {
            IconCompat.createWithResource(carContext, android.R.drawable.ic_media_play)
        }

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_media_previous)).build())
                    .setOnClickListener {
                        playPrevious()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(playPauseIcon).build())
                    .setOnClickListener {
                        togglePlayPause()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, android.R.drawable.ic_media_next)).build())
                    .setOnClickListener {
                        playNext()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setTitle("Videos")
                    .setOnClickListener {
                        if (videoList.isEmpty()) {
                            videoList = LocalMediaScanner.scanVideos(carContext)
                        }
                        screenManager.push(
                            CarVideoListScreen(carContext, videoList, currentVideoIndex) { selectedIndex ->
                                playIndex(selectedIndex)
                            }
                        )
                    }
                    .build()
            )
            .build()

        val mapActionStrip = ActionStrip.Builder()
            .addAction(Action.PAN)
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .setMapActionStrip(mapActionStrip)
            .setPanModeListener { }
            .build()
    }
}
