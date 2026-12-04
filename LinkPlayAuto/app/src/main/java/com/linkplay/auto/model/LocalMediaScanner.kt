package com.linkplay.auto.model

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File

object LocalMediaScanner {
    private const val TAG = "LocalMediaScanner"

    fun scanVideos(context: Context): List<LocalVideoItem> {
        val videos = mutableListOf<LocalVideoItem>()
        val seenPaths = mutableSetOf<String>()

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

                    if (path.isNotEmpty()) seenPaths.add(path)
                    videos.add(LocalVideoItem(id, title, path, size, duration, mime))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "MediaStore scan error: ${e.message}", e)
        }

        // Direct directory scan fallback for Download, Movies, DCIM
        try {
            val directories = listOf(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
            )

            var fallbackId = -1000L
            val videoExtensions = setOf("mp4", "mkv", "webm", "avi", "3gp", "ts", "mov")

            for (dir in directories) {
                if (dir != null && dir.exists() && dir.isDirectory) {
                    dir.walkTopDown().maxDepth(3).filter { it.isFile && it.extension.lowercase() in videoExtensions }.forEach { file ->
                        val path = file.absolutePath
                        if (!seenPaths.contains(path)) {
                            seenPaths.add(path)
                            val title = file.nameWithoutExtension
                            val size = file.length()
                            videos.add(
                                LocalVideoItem(
                                    id = fallbackId--,
                                    title = title,
                                    path = path,
                                    size = size,
                                    duration = 0L,
                                    mimeType = "video/${file.extension.lowercase()}"
                                )
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Direct directory scan fallback exception: ${e.message}")
        }

        Log.i(TAG, "scanVideos finished: found ${videos.size} videos")
        return videos
    }

    fun scanMediaVideos(context: Context): List<MediaVideoItem> {
        return scanVideos(context).map { MediaVideoItem.fromLocal(it) }
    }
}
