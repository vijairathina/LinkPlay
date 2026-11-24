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
    private val thumbnailCache = android.util.LruCache<Long, ByteArray>(50)

    private fun getVideoThumbnailBytes(videoId: Long): ByteArray? {
        thumbnailCache.get(videoId)?.let { return it }
        return try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, videoId)
                val bitmap = contentResolver.loadThumbnail(contentUri, android.util.Size(320, 240), null)
                val stream = java.io.ByteArrayOutputStream()
                bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 75, stream)
                val bytes = stream.toByteArray()
                thumbnailCache.put(videoId, bytes)
                bytes
            } else {
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Thumbnail generation failed for video $videoId: ${e.message}")
            null
        }
    }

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
                    // REQUIRED by Android Auto to enable Grid View
                    putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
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
                    try {
                        applicationContext.grantUriPermission(
                            browser.packageName,
                            contentUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "grantUriPermission failed: ${e.message}")
                    }

                    val itemExtras = Bundle().apply {
                        putInt("android.media.browse.CONTENT_STYLE_PLAYABLE_HINT", 2) // Grid card with thumbnail
                    }

                    val thumbBytes = getVideoThumbnailBytes(v.id)
                    val metaBuilder = MediaMetadata.Builder()
                        .setTitle(v.title)
                        .setSubtitle(v.durationFormatted)
                        .setArtist("LinkPlay Video")
                        .setArtworkUri(contentUri)
                        .setIsPlayable(true)
                        .setIsBrowsable(false)
                        .setExtras(itemExtras)

                    if (thumbBytes != null) {
                        metaBuilder.setArtworkData(thumbBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    }

                    MediaItem.Builder()
                        .setMediaId(v.id.toString())
                        .setUri(contentUri)
                        .setMediaMetadata(metaBuilder.build())
                        .build()
                }
                return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(mediaItems), params))
            }

            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: MutableList<MediaItem>
            ): ListenableFuture<MutableList<MediaItem>> {
                val videos = LocalMediaScanner.scanVideos(applicationContext)
                val playableItems = mediaItems.map { item ->
                    val idLong = item.mediaId.toLongOrNull()
                    val video = videos.find { it.id == idLong }
                    val uri = if (idLong != null) {
                        ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, idLong)
                    } else {
                        item.requestMetadata.mediaUri ?: Uri.EMPTY
                    }
                    val title = video?.title ?: item.mediaMetadata.title?.toString() ?: "Video $idLong"
                    val thumbBytes = if (idLong != null) getVideoThumbnailBytes(idLong) else null

                    val metaBuilder = MediaMetadata.Builder()
                        .setTitle(title)
                        .setSubtitle(video?.durationFormatted ?: "")
                        .setArtist("LinkPlay Video")
                        .setArtworkUri(uri)
                        .setIsPlayable(true)

                    if (thumbBytes != null) {
                        metaBuilder.setArtworkData(thumbBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    }

                    item.buildUpon()
                        .setUri(uri)
                        .setMediaMetadata(metaBuilder.build())
                        .build()
                }.toMutableList()

                player?.let { p ->
                    p.setMediaItems(playableItems)
                    p.prepare()
                    p.playWhenReady = true
                    p.play()
                    Log.i(TAG, "Started playback of ${playableItems.size} items in car audio")
                }
                return Futures.immediateFuture(playableItems)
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
