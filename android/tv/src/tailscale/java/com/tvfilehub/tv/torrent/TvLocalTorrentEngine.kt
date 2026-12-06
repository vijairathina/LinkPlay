package com.tvfilehub.tv.torrent

import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.StorageSource
import java.io.File

class TvLocalTorrentEngine {

    fun ensureStarted() {}

    suspend fun startTorrentFile(torrentFile: File, saveDir: File): Boolean = false

    suspend fun startMagnet(magnetUri: String, saveDir: File): String? = null

    fun getLocalPlayableUri(fileName: String, fileIndex: Int = -1): String? = null

    fun isStreamHeadReady(streamUrl: String): Boolean = true

    fun getStreamBufferPercent(streamUrl: String, currentPosMs: Long, durationMs: Long): Int = 100

    fun getStatsByStreamUrl(streamUrl: String): DownloadItem? = null

    fun getActiveDownloads(storageSource: StorageSource = StorageSource.LOCAL_STORAGE): List<DownloadItem> = emptyList()

    fun cancelTorrent(fileName: String) {}

    fun deleteTorrent(fileName: String, deleteFiles: Boolean = true) {}

    fun stopSession() {}

    companion object {
        val instance: TvLocalTorrentEngine by lazy { TvLocalTorrentEngine() }
    }
}
