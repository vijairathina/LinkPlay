package com.tvfilehub.auto.car

import android.content.ComponentName
import android.net.Uri
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.tvfilehub.auto.R
import com.tvfilehub.auto.service.CarMediaLibraryService
import com.tvfilehub.core.models.DownloadItem

@OptIn(UnstableApi::class)
class CarVideoPlayerScreen(
    carContext: CarContext,
    private val initialItem: DownloadItem,
    private val playlist: List<DownloadItem>
) : Screen(carContext) {

    private val TAG = "CarVideoPlayerScreen"
    private var currentIndex = playlist.indexOfFirst { it.name == initialItem.name }.coerceAtLeast(0)
    private var isPlaying = true
    private var mediaController: MediaController? = null
    private var currentSurface: Surface? = null

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
            invalidate()
        }

        override fun onRenderedFirstFrame() {
            Log.d(TAG, "Car head unit rendered first video frame!")
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem?.let { item ->
                val id = item.mediaId
                val found = playlist.indexOfFirst { it.effectivePlayUrl == id || it.name == id }
                if (found >= 0) {
                    currentIndex = found
                    invalidate()
                }
            }
        }
    }

    private val surfaceCallback = object : SurfaceCallback {
        override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
            val surface: Surface? = surfaceContainer.surface
            Log.d(TAG, "onSurfaceAvailable: surface=$surface, size=${surfaceContainer.width}x${surfaceContainer.height}")
            if (surface != null) {
                currentSurface = surface
                CarMediaLibraryService.activePlayer?.let { p ->
                    p.setVideoSurface(surface)
                    Log.d(TAG, "Bound surface to activePlayer")
                }
            }
        }

        override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
            Log.d(TAG, "onSurfaceDestroyed")
            currentSurface = null
            CarMediaLibraryService.activePlayer?.setVideoSurface(null)
        }
    }

    init {
        // 1. Ensure the underlying CarMediaLibraryService is active
        CarMediaLibraryService.ensureStarted(carContext)

        // 2. Register surface callback to capture car head unit surface for ExoPlayer video rendering
        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(surfaceCallback)
        } catch (e: Exception) {
            Log.e(TAG, "Error registering surface callback: ${e.message}", e)
        }

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                try {
                    carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
                    currentSurface = null
                    CarMediaLibraryService.activePlayer?.setVideoSurface(null)
                    mediaController?.removeListener(playerListener)
                } catch (_: Exception) {}
            }
        })

        // 3. Connect MediaController to CarMediaLibraryService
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
                    playCurrentItem()
                } catch (_: Exception) {
                    playCurrentItemDirect()
                }
            }, ContextCompat.getMainExecutor(carContext))
        } catch (_: Exception) {
            playCurrentItemDirect()
        }
    }

    private fun playCurrentItem() {
        currentSurface?.let { surf ->
            CarMediaLibraryService.activePlayer?.setVideoSurface(surf)
        }
        val item = currentItem()
        val playUri = item.effectivePlayUrl
        val uri = if (playUri.startsWith("file://") || playUri.startsWith("http://") || playUri.startsWith("content://")) {
            Uri.parse(playUri.replace(" ", "%20"))
        } else {
            Uri.parse("file://${playUri.replace(" ", "%20")}")
        }

        val mediaItem = MediaItem.Builder()
            .setMediaId(uri.toString())
            .setUri(uri)
            .setRequestMetadata(
                MediaItem.RequestMetadata.Builder()
                    .setMediaUri(uri)
                    .build()
            )
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(item.cleanTitle)
                    .setArtist("LinkPlay Video")
                    .setSubtitle(item.sizeFormatted)
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
                    .build()
            )
            .build()

        mediaController?.let { controller ->
            controller.setMediaItem(mediaItem)
            controller.prepare()
            controller.play()
        } ?: playCurrentItemDirect()
    }

    private fun playCurrentItemDirect() {
        CarMediaLibraryService.activePlayer?.let { player ->
            currentSurface?.let { surf ->
                player.setVideoSurface(surf)
            }
            player.removeListener(playerListener)
            player.addListener(playerListener)
            val item = currentItem()
            val playUri = item.effectivePlayUrl
            val uri = if (playUri.startsWith("file://") || playUri.startsWith("http://") || playUri.startsWith("content://")) {
                Uri.parse(playUri.replace(" ", "%20"))
            } else {
                Uri.parse("file://${playUri.replace(" ", "%20")}")
            }
            val mediaItem = MediaItem.Builder()
                .setMediaId(uri.toString())
                .setUri(uri)
                .build()
            player.setMediaItem(mediaItem)
            player.prepare()
            player.playWhenReady = true
        }
    }

    private fun currentItem(): DownloadItem {
        return if (playlist.isNotEmpty() && currentIndex in playlist.indices) {
            playlist[currentIndex]
        } else {
            initialItem
        }
    }

    private fun togglePlayPause() {
        mediaController?.let {
            if (it.isPlaying) it.pause() else it.play()
        } ?: run {
            CarMediaLibraryService.activePlayer?.let {
                if (it.isPlaying) it.pause() else it.play()
            }
        }
        isPlaying = !isPlaying
        invalidate()
    }

    private fun playNext() {
        if (playlist.isNotEmpty()) {
            currentIndex = (currentIndex + 1) % playlist.size
            playCurrentItem()
            invalidate()
        }
    }

    private fun playPrevious() {
        if (playlist.isNotEmpty()) {
            currentIndex = if (currentIndex - 1 < 0) playlist.size - 1 else currentIndex - 1
            playCurrentItem()
            invalidate()
        }
    }

    override fun onGetTemplate(): Template {
        val actionStripBuilder = ActionStrip.Builder()

        // 1. Previous Video Button (Icon)
        actionStripBuilder.addAction(
            Action.Builder()
                .setIcon(
                    CarIcon.Builder(
                        IconCompat.createWithResource(carContext, R.drawable.ic_skip_prev_car)
                    ).build()
                )
                .setOnClickListener {
                    playPrevious()
                }
                .build()
        )

        // 2. Play / Pause Toggle Button (Icon)
        val playPauseRes = if (isPlaying) R.drawable.ic_pause_car else R.drawable.ic_play_car
        actionStripBuilder.addAction(
            Action.Builder()
                .setIcon(
                    CarIcon.Builder(
                        IconCompat.createWithResource(carContext, playPauseRes)
                    ).build()
                )
                .setOnClickListener {
                    togglePlayPause()
                }
                .build()
        )

        // 3. Next Video Button (Icon)
        actionStripBuilder.addAction(
            Action.Builder()
                .setIcon(
                    CarIcon.Builder(
                        IconCompat.createWithResource(carContext, R.drawable.ic_skip_next_car)
                    ).build()
                )
                .setOnClickListener {
                    playNext()
                }
                .build()
        )

        // 4. Back to Video List Button (The single allowed label button on NavigationTemplate)
        actionStripBuilder.addAction(
            Action.Builder()
                .setTitle("Videos")
                .setOnClickListener {
                    screenManager.pop()
                }
                .build()
        )

        // Pure transparent surface template without opaque background color covering video
        return NavigationTemplate.Builder()
            .setActionStrip(actionStripBuilder.build())
            .build()
    }
}
