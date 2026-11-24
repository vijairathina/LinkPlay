package com.linkplay.auto.car

import android.content.ContentUris
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import com.linkplay.auto.model.LocalVideoItem
import java.io.File

class CarVideoListScreen(
    carContext: CarContext,
    private val videos: List<LocalVideoItem>,
    private val currentIndex: Int,
    private val onVideoSelected: (Int) -> Unit
) : Screen(carContext) {

    private val thumbnailCache = android.util.LruCache<Long, Bitmap>(30)

    private fun getVideoThumbnail(video: LocalVideoItem): Bitmap? {
        thumbnailCache.get(video.id)?.let { return it }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && video.id > 0) {
                val contentUri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, video.id)
                val bitmap = carContext.contentResolver.loadThumbnail(contentUri, Size(128, 128), null)
                thumbnailCache.put(video.id, bitmap)
                bitmap
            } else if (video.path.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val bitmap = ThumbnailUtils.createVideoThumbnail(File(video.path), Size(128, 128), null)
                if (bitmap != null) thumbnailCache.put(video.id, bitmap)
                bitmap
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun onGetTemplate(): Template {
        val listBuilder = ItemList.Builder()

        if (videos.isEmpty()) {
            listBuilder.setNoItemsMessage("No videos found on device")
        } else {
            // Android Auto limit is 12 items per list page
            videos.take(12).forEachIndexed { index, video ->
                val rowBuilder = Row.Builder()
                    .setTitle(if (index == currentIndex) "▶ ${video.title}" else video.title)
                    .addText("Duration: ${video.durationFormatted}")

                val bmp = getVideoThumbnail(video)
                if (bmp != null) {
                    val iconCompat = IconCompat.createWithBitmap(bmp)
                    rowBuilder.setImage(CarIcon.Builder(iconCompat).build(), Row.IMAGE_TYPE_LARGE)
                }

                rowBuilder.setOnClickListener {
                    onVideoSelected(index)
                    screenManager.pop()
                }

                listBuilder.addItem(rowBuilder.build())
            }
        }

        return ListTemplate.Builder()
            .setTitle("Video Playlist")
            .setHeaderAction(Action.BACK)
            .setSingleList(listBuilder.build())
            .build()
    }
}
