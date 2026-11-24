package com.linkplay.auto.model

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import java.io.File

data class LocalVideoItem(
    val id: Long,
    val title: String,
    val path: String,
    val size: Long,
    val duration: Long,
    val mimeType: String
) {
    val contentUri: Uri
        get() = if (id > 0) {
            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
        } else if (path.isNotEmpty()) {
            Uri.fromFile(File(path))
        } else {
            ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
        }

    val durationFormatted: String
        get() {
            if (duration <= 0) return "--:--"
            val totalSec = duration / 1000
            val min = totalSec / 60
            val sec = totalSec % 60
            return String.format("%02d:%02d", min, sec)
        }
}
