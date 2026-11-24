package com.linkplay.auto.service

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.linkplay.auto.MainActivity
import com.linkplay.auto.car.LinkPlayAutoSessionService
import com.linkplay.auto.model.LocalMediaScanner

@OptIn(UnstableApi::class)
class LinkPlayMediaService : MediaLibraryService() {

    private val TAG = "LinkPlayMediaService"
    private var player: ExoPlayer? = null
    private var session: MediaLibrarySession? = null

    companion object {
        const val ROOT_ID = "linkplay_auto_root"
        var activePlayer: ExoPlayer? = null

        fun ensureStarted(context: Context) {
            val intent = Intent(context, LinkPlayMediaService::class.java)
            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.w("LinkPlayMediaService", "ensureStarted: ${e.message}")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        // Ensure local streaming server is running
        LinkPlayAutoSessionService.ensureServerStarted(applicationContext)

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .setUsage(C.USAGE_MEDIA)
            .build()

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        player?.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Log.e(TAG, "ExoPlayer playback error: ${error.message}", error)
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                Log.d(TAG, "Playback state changed: $playbackState, isPlaying=${player?.isPlaying}")
            }
        })

        activePlayer = player

        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val callback = object : MediaLibrarySession.Callback {
            override fun onGetLibraryRoot(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                params: LibraryParams?
            ): ListenableFuture<LibraryResult<MediaItem>> {
                val extras = Bundle().apply {
                    putBoolean("android.media.browse.SEARCH_SUPPORTED", true)
                    // 2 = CONTENT_STYLE_GRID_ITEM_HINT_VALUE (show grid cards with video thumbnails)
                    putInt("android.media.browse.CONTENT_STYLE_BROWSABLE_HINT", 2)
                    putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2)
                }

                val rootItem = MediaItem.Builder()
                    .setMediaId(ROOT_ID)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle("LinkPlay Videos")
                            .setIsBrowsable(true)
                            .setIsPlayable(false)
                            .setExtras(extras)
                            .build()
                    )
                    .build()
                return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
            }

            override fun onGetChildren(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                page: Int,
                pageSize: Int,
                params: LibraryParams?
            ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
                val videos = LocalMediaScanner.scanVideos(applicationContext)
                val mediaItems = videos.map { v ->
                    val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v.id)
                    val itemExtras = Bundle().apply {
                        putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2) // Grid with thumbnail
                    }

                    MediaItem.Builder()
                        .setMediaId(v.id.toString())
                        .setUri(contentUri)
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(v.title)
                                .setSubtitle(v.durationFormatted)
                                .setArtworkUri(contentUri)
                                .setIsPlayable(true)
                                .setIsBrowsable(false)
                                .setExtras(itemExtras)
                                .build()
                        )
                        .build()
                }
                return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(mediaItems), params))
            }

            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: MutableList<MediaItem>
            ): ListenableFuture<MutableList<MediaItem>> {
                player?.let { p ->
                    val playableItems = mediaItems.map { item ->
                        val idLong = item.mediaId.toLongOrNull()
                        val uri = if (idLong != null) {
                            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, idLong)
                        } else {
                            item.requestMetadata.mediaUri ?: Uri.EMPTY
                        }
                        item.buildUpon().setUri(uri).build()
                    }
                    p.setMediaItems(playableItems)
                    p.prepare()
                    p.playWhenReady = true
                    p.play()
                    Log.i(TAG, "Started playback of ${playableItems.size} items in car audio")
                }
                return Futures.immediateFuture(mediaItems)
            }
        }

        session = MediaLibrarySession.Builder(this, player!!, callback)
            .setSessionActivity(sessionActivityPendingIntent)
            .setId("LinkPlayAutoMediaSession")
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return session
    }

    override fun onDestroy() {
        session?.release()
        session = null
        player?.release()
        player = null
        activePlayer = null
        super.onDestroy()
    }
}
