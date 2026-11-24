package com.tvfilehub.auto.car

import android.content.ContentUris
import android.graphics.Bitmap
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
import com.tvfilehub.core.common.ByteFormatter
import com.tvfilehub.core.common.cleanMediaTitle
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.StorageSource
import com.tvfilehub.core.network.ApiClient
import com.tvfilehub.core.services.LocalMediaScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class CarMediaScreen(carContext: CarContext) : Screen(carContext) {

    private val TAG = "CarMediaScreen"
    private val scope = CoroutineScope(Dispatchers.IO + Job())
    private val thumbnailCache = LruCache<String, Bitmap>(50)
    private val loadingThumbs = mutableSetOf<String>()

    enum class VideoSource { ONLINE, LOCAL }

    private var currentSource = VideoSource.ONLINE
    private var onlineVideos = mutableListOf<DownloadItem>()
    private var localVideos = mutableListOf<DownloadItem>()
    private var isSortAz = false
    private var currentPage = 0
    private val pageSize = 9
    private var isLoading = true

    init {
        loadAllMedia()
    }

    private fun loadAllMedia() {
        isLoading = true
        scope.launch {
            try {
                // 1. Scan local videos via MediaStore + LocalMediaScanner
                val local = scanPhoneVideos()
                localVideos.clear()
                localVideos.addAll(local)

                // 2. Fetch online videos from LinkPlay Server
                try {
                    val res = ApiClient.serverApi.getDownloads()
                    val serverMovies = res.availableMovies.filter { it.effectivePlayUrl.isNotBlank() }
                    onlineVideos.clear()
                    onlineVideos.addAll(serverMovies)
                } catch (e: Exception) {
                    Log.w(TAG, "Server unreachable or offline: ${e.message}")
                }

                currentSource = if (onlineVideos.isNotEmpty()) VideoSource.ONLINE else VideoSource.LOCAL
                currentPage = 0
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

    private fun scanPhoneVideos(): List<DownloadItem> {
        val result = mutableListOf<DownloadItem>()
        val seenPaths = mutableSetOf<String>()

        // Include LocalMediaScanner results if enabled
        try {
            for (item in LocalMediaScanner.scanAllMedia(carContext)) {
                if (item.effectivePlayUrl.isNotBlank() && seenPaths.add(item.effectivePlayUrl)) {
                    result.add(item)
                }
            }
        } catch (_: Exception) {}

        // Also scan Android MediaStore Video library for phone videos
        try {
            val projection = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_MODIFIED,
                MediaStore.Video.Media.DATA
            )
            carContext.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                val dataCol = cursor.getColumnIndex(MediaStore.Video.Media.DATA)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: "Video $id"
                    val size = cursor.getLong(sizeCol)
                    val mtime = cursor.getLong(dateCol)
                    val filePath = if (dataCol >= 0) cursor.getString(dataCol) else null
                    val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString()
                    val playPath = filePath ?: contentUri

                    if (seenPaths.add(playPath)) {
                        result.add(
                            DownloadItem(
                                id = "local_$id",
                                name = name,
                                cleanTitle = name.cleanMediaTitle(),
                                size = size,
                                sizeFormatted = ByteFormatter.format(size),
                                completed = true,
                                mtime = mtime,
                                timestamp = mtime,
                                storageSource = StorageSource.LOCAL_STORAGE,
                                localFilePath = contentUri
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "MediaStore query failed: ${e.message}")
        }

        return result
    }

    private fun getLocalThumbnail(item: DownloadItem): Bitmap? {
        thumbnailCache.get(item.id)?.let { return it }
        if (item.storageSource == StorageSource.SERVER) return null
        if (!loadingThumbs.add(item.id)) return null

        scope.launch {
            try {
                val uriStr = item.localFilePath ?: return@launch
                val bitmap: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uriStr.startsWith("content://")) {
                    carContext.contentResolver.loadThumbnail(android.net.Uri.parse(uriStr), Size(160, 100), null)
                } else {
                    val cleanPath = uriStr.removePrefix("file://")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ThumbnailUtils.createVideoThumbnail(File(cleanPath), Size(160, 100), null)
                    } else {
                        @Suppress("DEPRECATION")
                        ThumbnailUtils.createVideoThumbnail(cleanPath, MediaStore.Images.Thumbnails.MINI_KIND)
                    }
                }
                if (bitmap != null) {
                    thumbnailCache.put(item.id, bitmap)
                    withContext(Dispatchers.Main) {
                        invalidate()
                    }
                }
            } catch (_: Exception) {
            } finally {
                loadingThumbs.remove(item.id)
            }
        }
        return null
    }

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        val activeList = if (currentSource == VideoSource.ONLINE) onlineVideos else localVideos
        val sortedItems = if (isSortAz) {
            activeList.sortedBy { (it.cleanTitle.ifBlank { it.name }).lowercase() }
        } else {
            activeList
        }

        if (isLoading && sortedItems.isEmpty()) {
            listBuilder.addItem(
                Row.Builder()
                    .setTitle("Scanning videos...")
                    .addText("Checking LinkPlay Server and Phone Storage")
                    .build()
            )
        } else {
            // 1. Source Switch Row (Online <-> Local)
            if (currentSource == VideoSource.ONLINE) {
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle("▶ Switch to Local Videos (${localVideos.size})")
                        .addText("Viewing LinkPlay Server • Tap for Phone Storage")
                        .setOnClickListener {
                            currentSource = VideoSource.LOCAL
                            currentPage = 0
                            invalidate()
                        }
                        .build()
                )
            } else {
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle("▶ Switch to Online Videos (${onlineVideos.size})")
                        .addText("Viewing Phone Storage • Tap for LinkPlay Server")
                        .setOnClickListener {
                            currentSource = VideoSource.ONLINE
                            currentPage = 0
                            invalidate()
                        }
                        .build()
                )
            }

            if (sortedItems.isEmpty()) {
                val emptyTitle = if (currentSource == VideoSource.ONLINE) "No Server Videos Found" else "No Local Videos Found"
                val emptySub = if (currentSource == VideoSource.ONLINE) {
                    "Ensure LinkPlay Server is running on your Wi-Fi"
                } else {
                    "Add video files to your phone Movies or Download folder"
                }
                listBuilder.addItem(
                    Row.Builder()
                        .setTitle(emptyTitle)
                        .addText(emptySub)
                        .build()
                )
            } else {
                val totalPages = ((sortedItems.size + pageSize - 1) / pageSize).coerceAtLeast(1)
                val safePage = currentPage.coerceIn(0, totalPages - 1)
                val startIdx = safePage * pageSize
                val endIdx = (startIdx + pageSize).coerceAtMost(sortedItems.size)

                // Previous Page row if not on page 0
                if (safePage > 0) {
                    listBuilder.addItem(
                        Row.Builder()
                            .setTitle("◀ Previous Page ($safePage/$totalPages)")
                            .setOnClickListener {
                                currentPage--
                                invalidate()
                            }
                            .build()
                    )
                }

                // Video rows (up to 12 items total in ListTemplate)
                for (i in startIdx until endIdx) {
                    if (listBuilder.build().items.size >= 11) break
                    val item = sortedItems[i]
                    val title = item.cleanTitle.ifBlank { item.name }
                    val sourceLabel = if (item.storageSource == StorageSource.SERVER) "Server" else "Local"
                    val sub = buildString {
                        if (item.sizeFormatted.isNotBlank()) append("${item.sizeFormatted} • ")
                        append(sourceLabel)
                    }

                    val rowBuilder = Row.Builder()
                        .setTitle(title)
                        .addText(sub)
                        .setOnClickListener {
                            screenManager.push(CarVideoPlayerScreen(carContext, item, sortedItems))
                        }

                    getLocalThumbnail(item)?.let { bmp ->
                        rowBuilder.setImage(CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build())
                    }

                    listBuilder.addItem(rowBuilder.build())
                }

                // Next Page row if pages remain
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
