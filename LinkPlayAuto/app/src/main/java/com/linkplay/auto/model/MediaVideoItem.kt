package com.linkplay.auto.model

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import java.io.File

data class MediaVideoItem(
    val id: String,
    val title: String,
    val streamUri: Uri,
    val durationFormatted: String = "--:--",
    val sizeFormatted: String = "",
    val thumbnailUrl: String? = null,
    val isOnline: Boolean = false,
    val localId: Long = -1L,
    val localPath: String = ""
) {
    companion object {
        fun fromLocal(local: LocalVideoItem): MediaVideoItem {
            return MediaVideoItem(
                id = "local_${local.id}",
                title = local.title,
                streamUri = local.contentUri,
                durationFormatted = local.durationFormatted,
                sizeFormatted = formatFileSize(local.size),
                thumbnailUrl = null,
                isOnline = false,
                localId = local.id,
                localPath = local.path
            )
        }

        fun formatFileSize(bytes: Long): String {
            if (bytes <= 0) return ""
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format("%.2f GB", gb)
                mb >= 1.0 -> String.format("%.1f MB", mb)
                else -> String.format("%.0f KB", kb)
            }
        }
    }
}
