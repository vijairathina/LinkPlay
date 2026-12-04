package com.linkplay.auto.car

import android.content.ContentUris
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
import android.util.Size
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import com.linkplay.auto.model.LocalMediaScanner
import com.linkplay.auto.model.MediaVideoItem
import com.linkplay.auto.model.OnlineMediaScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class CarVideoListScreen(
    carContext: CarContext,
    private val initialVideos: List<MediaVideoItem>? = null
) : Screen(carContext) {

    private val TAG = "CarVideoListScreen"
    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val thumbnailCache = LruCache<String, Bitmap>(50)
    private val downloadingThumbs = mutableSetOf<String>()

    enum class VideoSource { ONLINE, LOCAL }

    private var currentSource = VideoSource.ONLINE
    private var onlineVideos = mutableListOf<MediaVideoItem>()
    private var localVideos = mutableListOf<MediaVideoItem>()
    private var isSortAz = false
    private var currentPage = 0
    private val pageSize = 9
    private var isLoading = true

    init {
        if (initialVideos != null && initialVideos.isNotEmpty()) {
            if (initialVideos.any { it.isOnline }) {
                onlineVideos.addAll(initialVideos.filter { it.isOnline })
                currentSource = VideoSource.ONLINE
            } else {
                localVideos.addAll(initialVideos)
                currentSource = VideoSource.LOCAL
            }
            isLoading = false
        }
        loadAllMedia()
    }

    private fun loadAllMedia() {
        isLoading = true
        scope.launch {
            try {
                // 1. Scan local videos
                val local = LocalMediaScanner.scanMediaVideos(carContext)
                localVideos.clear()
                localVideos.addAll(local)

                // 2. Fetch online videos from companion server
                val online = OnlineMediaScanner.fetchServerVideos(carContext)
                onlineVideos.clear()
                onlineVideos.addAll(online)

                // If online videos found, default to ONLINE, else LOCAL
                if (onlineVideos.isNotEmpty()) {
                    currentSource = VideoSource.ONLINE
                } else {
                    currentSource = VideoSource.LOCAL
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading media: ${e.message}", e)
            } finally {
                isLoading = false
                withContext(Dispatchers.Main) {
                    invalidate()
                }
            }
        }
    }

    private fun getThumbnail(video: MediaVideoItem): Bitmap? {
        thumbnailCache.get(video.id)?.let { return it }

        if (video.isOnline) {
            val thumbUrl = video.thumbnailUrl ?: return null
            if (!downloadingThumbs.contains(video.id)) {
                downloadingThumbs.add(video.id)
                scope.launch {
                    try {
                        val url = URL(thumbUrl)
                        val conn = url.openConnection() as HttpURLConnection
                        conn.connectTimeout = 3000
                        conn.readTimeout = 5000
                        if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                            val bitmap = BitmapFactory.decodeStream(conn.inputStream)
                            if (bitmap != null) {
                                thumbnailCache.put(video.id, bitmap)
                                withContext(Dispatchers.Main) {
                                    invalidate()
                                }
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        downloadingThumbs.remove(video.id)
                    }
                }
            }
            return null
        } else {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && video.localId > 0) {
                    val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, video.localId)
                    val bitmap = carContext.contentResolver.loadThumbnail(contentUri, Size(128, 128), null)
                    thumbnailCache.put(video.id, bitmap)
                    bitmap
                } else if (video.localPath.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val bitmap = ThumbnailUtils.createVideoThumbnail(File(video.localPath), Size(128, 128), null)
                    if (bitmap != null) thumbnailCache.put(video.id, bitmap)
                    bitmap
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        val rawList = if (currentSource == VideoSource.ONLINE) onlineVideos else localVideos
        val sortedList = if (isSortAz) {
            rawList.sortedBy { it.title.lowercase() }
        } else {
            rawList
        }

        val totalItems = sortedList.size
        val totalPages = if (totalItems > 0) ((totalItems - 1) / pageSize) + 1 else 1
        val safePage = currentPage.coerceIn(0, totalPages - 1)
        val startIndex = safePage * pageSize
        val endIndex = minOf(startIndex + pageSize, totalItems)
        val pagedItems = if (totalItems > 0) sortedList.subList(startIndex, endIndex) else emptyList()

        if (isLoading) {
            listBuilder.setNoItemsMessage("Loading LinkPlay videos...")
        } else {
            // Source Toggle Card at top of list
            val toggleRow = Row.Builder()
                .setTitle(
                    if (currentSource == VideoSource.ONLINE)
                        "▶ Switch to Local Videos (${localVideos.size})"
                    else
                        "▶ Switch to Online Videos (${onlineVideos.size})"
                )
                .addText(
                    if (currentSource == VideoSource.ONLINE)
                        "Viewing LinkPlay Server • Tap for Phone Storage"
                    else
                        "Viewing Phone Storage • Tap for LinkPlay Server"
                )
                .setOnClickListener {
                    currentSource = if (currentSource == VideoSource.ONLINE) VideoSource.LOCAL else VideoSource.ONLINE
                    currentPage = 0
                    invalidate()
                }
                .build()

            listBuilder.addItem(toggleRow)

            if (rawList.isEmpty()) {
                val emptyRow = Row.Builder()
                    .setTitle(if (currentSource == VideoSource.ONLINE) "No online videos found" else "No local videos found")
                    .addText("Check server Wi-Fi or add media to storage")
                    .build()
                listBuilder.addItem(emptyRow)
            } else {
                // Previous Page row if on page > 0
                if (safePage > 0) {
                    listBuilder.addItem(
                        Row.Builder()
                            .setTitle("◀ Prev Page (${safePage}/$totalPages)")
                            .setOnClickListener {
                                currentPage--
                                invalidate()
                            }
                            .build()
                    )
                }

                pagedItems.forEachIndexed { relativeIdx, video ->
                    val absoluteIdx = startIndex + relativeIdx
                    val rowBuilder = Row.Builder()
                        .setTitle(video.title)
                        .addText(
                            "${video.durationFormatted} • ${video.sizeFormatted} • " +
                                    if (video.isOnline) "Server" else "Local"
                        )

                    val bmp = getThumbnail(video)
                    if (bmp != null) {
                        val icon = IconCompat.createWithBitmap(bmp)
                        rowBuilder.setImage(CarIcon.Builder(icon).build(), Row.IMAGE_TYPE_LARGE)
                    }

                    rowBuilder.setOnClickListener {
                        screenManager.push(
                            CarVideoPlayerScreen(
                                carContext,
                                sortedList,
                                absoluteIdx
                            )
                        )
                    }

                    listBuilder.addItem(rowBuilder.build())
                }

                // Next Page row if pages remain and within 12-item limit
                if (safePage < totalPages - 1 && listBuilder.build().items.size < 12) {
                    listBuilder.addItem(
                        Row.Builder()
                            .setTitle("Next Page (${safePage + 2}/$totalPages) ▶")
                            .setOnClickListener {
                                currentPage++
                                invalidate()
                            }
                            .build()
                    )
                }
            }
        }

        // ActionStrip with exactly 1 custom title to comply with ActionsConstraints
        val sortBtnTitle = if (isSortAz) "Sort: A-Z" else "Sort: Recent"
        val refreshIcon = IconCompat.createWithResource(carContext, android.R.drawable.ic_popup_sync)

        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setTitle(sortBtnTitle)
                    .setOnClickListener {
                        isSortAz = !isSortAz
                        currentPage = 0
                        invalidate()
                    }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(CarIcon.Builder(refreshIcon).build())
                    .setOnClickListener {
                        loadAllMedia()
                    }
                    .build()
            )
            .build()

        val headerTitle = if (currentSource == VideoSource.ONLINE) {
            "LinkPlay • Online (${onlineVideos.size})"
        } else {
            "LinkPlay • Local (${localVideos.size})"
        }

        return ListTemplate.Builder()
            .setTitle(headerTitle)
            .setHeaderAction(Action.APP_ICON)
            .setActionStrip(actionStrip)
            .setSingleList(listBuilder.build())
            .build()
    }
}
