package com.linkplay.auto.model

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import android.util.Log

object LocalMediaScanner {
    private const val TAG = "LocalMediaScanner"

    fun scanVideos(context: Context): List<LocalVideoItem> {
        val videos = mutableListOf<LocalVideoItem>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.MIME_TYPE
        )

        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        try {
            val cursor = context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )

            cursor?.use {
                val idCol = it.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val titleCol = it.getColumnIndexOrThrow(MediaStore.Video.Media.TITLE)
                val dataCol = it.getColumnIndex(MediaStore.Video.Media.DATA)
                val sizeCol = it.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val durationCol = it.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val mimeCol = it.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)

                while (it.moveToNext()) {
                    val id = it.getLong(idCol)
                    val title = it.getString(titleCol) ?: "Video $id"
                    val path = if (dataCol >= 0) it.getString(dataCol) ?: "" else ""
                    val size = it.getLong(sizeCol)
                    val duration = it.getLong(durationCol)
                    val mime = it.getString(mimeCol) ?: "video/mp4"

                    videos.add(LocalVideoItem(id, title, path, size, duration, mime))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to scan local videos: ${e.message}", e)
        }

        return videos
    }
}
