package com.linkplay.auto.model

data class LocalVideoItem(
    val id: Long,
    val title: String,
    val path: String,
    val size: Long,
    val duration: Long,
    val mimeType: String
) {
    val durationFormatted: String
        get() {
            val totalSec = duration / 1000
            val min = totalSec / 60
            val sec = totalSec % 60
            return String.format("%02d:%02d", min, sec)
        }
}
