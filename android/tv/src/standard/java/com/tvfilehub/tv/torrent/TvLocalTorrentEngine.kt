package com.tvfilehub.tv.torrent

import android.net.Uri
import android.util.Log
import com.tvfilehub.core.common.cleanMediaTitle
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.StorageSource
import com.tvfilehub.core.models.TorrentEpisode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.Priority
import org.libtorrent4j.SessionHandle
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.Sha1Hash
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.settings_pack
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

class TvLocalTorrentEngine {

    private val sessionManager = SessionManager()
    @Volatile
    private var isStarted = false
    private var streamServerSocket: ServerSocket? = null
    @Volatile
    private var streamPort: Int = 0

    private data class LocalTorrentEntry(
        val fileName: String,
        val infoHash: Sha1Hash,
        val saveDir: File
    )

    private val activeEntries = ConcurrentHashMap<String, LocalTorrentEntry>()
    private val entriesByHash = ConcurrentHashMap<String, LocalTorrentEntry>()

    @Synchronized
    fun ensureStarted() {
        if (!isStarted) {
            try {
                val sp = SettingsPack().apply {
                    setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
                    setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
                    setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
                    setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
                    setString(
                        settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
                        "router.bittorrent.com:6881,dht.transmissionbt.com:6881,router.utorrent.com:6881,dht.aelitis.com:6881"
                    )
                    setString(
                        settings_pack.string_types.listen_interfaces.swigValue(),
                        "0.0.0.0:0"
                    )
                    setInteger(settings_pack.int_types.connections_limit.swigValue(), 200)
                }
                sessionManager.start(SessionParams(sp))
                isStarted = true
                startLocalStreamServer()
                Log.d(TAG, "libtorrent4j SessionManager started with DHT/trackers (streamPort=$streamPort)")
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to start libtorrent4j SessionManager", e)
            }
        }
    }

    private fun startLocalStreamServer() {
        if (streamServerSocket != null) return
        try {
            val server = runCatching {
                ServerSocket(18889, 50, InetAddress.getByName("127.0.0.2"))
            }.getOrElse {
                ServerSocket(0, 50, InetAddress.getByName("127.0.0.2"))
            }
            streamServerSocket = server
            streamPort = server.localPort
            thread(isDaemon = true, name = "TvLocalStreamServer") {
                while (!server.isClosed) {
                    try {
                        val client = server.accept()
                        thread(isDaemon = true) { handleStreamClient(client) }
                    } catch (_: Throwable) {
                        if (server.isClosed) break
                    }
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to start local HTTP stream server", e)
        }
    }

    private fun handleStreamClient(socket: Socket) {
        socket.use { client ->
            try {
                val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase()
                val fullPath = parts[1]

                var rangeHeader: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(":").trim()
                    }
                }

                val uri = Uri.parse("http://localhost$fullPath")
                val hashHex = uri.getQueryParameter("hash") ?: return
                val fileIdx = uri.getQueryParameter("idx")?.toIntOrNull() ?: 0
                Log.d(TAG, "Stream $method $fullPath range=$rangeHeader")
                val entry = entriesByHash[hashHex] ?: return
                val handle = sessionManager.find(entry.infoHash) ?: return
                val ti = handle.torrentFile() ?: return
                val files = ti.files()
                if (fileIdx !in 0 until files.numFiles()) return

                val relPath = files.filePath(fileIdx)
                val diskFile = File(entry.saveDir, relPath)
                val fileSize = files.fileSize(fileIdx)
                val fileOffset = files.fileOffset(fileIdx)
                val pieceLength = ti.pieceLength().toLong().coerceAtLeast(16384L)

                var startByte = 0L
                var endByte = (fileSize - 1L).coerceAtLeast(0L)
                var isPartial = false

                if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    isPartial = true
                    val rangeSpec = rangeHeader.removePrefix("bytes=").split("-")
                    startByte = rangeSpec[0].toLongOrNull() ?: 0L
                    if (rangeSpec.size > 1 && rangeSpec[1].isNotBlank()) {
                        endByte = rangeSpec[1].toLongOrNull()?.coerceAtMost(fileSize - 1L) ?: endByte
                    }
                }
                if (startByte > endByte || startByte < 0L) startByte = 0L

                val contentLength = (endByte - startByte + 1L).coerceAtLeast(0L)
                val contentType = if (relPath.lowercase().endsWith(".mp4")) "video/mp4" else "video/x-matroska"

                // Wait for disk file & startPiece BEFORE sending 200/206 headers
                val startPiece = ((fileOffset + startByte) / pieceLength).toInt()
                try {
                    handle.setPieceDeadline(startPiece, 0)
                    if (startPiece + 1 < ti.numPieces()) handle.setPieceDeadline(startPiece + 1, 50)
                    if (startPiece + 2 < ti.numPieces()) handle.setPieceDeadline(startPiece + 2, 100)
                } catch (_: Throwable) {}

                if (method != "HEAD") {
                    var waitMs = 0
                    while ((!diskFile.exists() || !handle.havePiece(startPiece)) && waitMs < 25000 && !client.isClosed) {
                        Thread.sleep(100)
                        waitMs += 100
                    }
                    if (!diskFile.exists() || !handle.havePiece(startPiece)) {
                        Log.w(TAG, "Start piece $startPiece not ready after 25s (peers=${handle.status().numPeers()})")
                        val errResp = "HTTP/1.1 503 Service Unavailable\r\nRetry-After: 1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        client.getOutputStream().write(errResp.toByteArray(Charsets.US_ASCII))
                        client.getOutputStream().flush()
                        return
                    }
                }

                val out = BufferedOutputStream(client.getOutputStream(), 256 * 1024)
                val header = buildString {
                    if (isPartial) {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Range: bytes $startByte-$endByte/$fileSize\r\n")
                    } else {
                        append("HTTP/1.1 200 OK\r\n")
                    }
                    append("Content-Type: $contentType\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Length: $contentLength\r\n")
                    append("Connection: close\r\n\r\n")
                }
                out.write(header.toByteArray(Charsets.US_ASCII))
                out.flush()
                if (method == "HEAD") return

                RandomAccessFile(diskFile, "r").use { raf ->
                    var currentPos = startByte
                    val buffer = ByteArray(256 * 1024)
                    var lastDeadlinePiece = -1
                    while (currentPos <= endByte && !client.isClosed) {
                        val absOffset = fileOffset + currentPos
                        val pieceIdx = (absOffset / pieceLength).toInt()
                        if (pieceIdx != lastDeadlinePiece) {
                            lastDeadlinePiece = pieceIdx
                            try {
                                for (k in 0..7) {
                                    if (pieceIdx + k < ti.numPieces()) {
                                        handle.setPieceDeadline(pieceIdx + k, k * 40)
                                    }
                                }
                            } catch (_: Throwable) {}
                        }

                        var waitedMs = 0
                        while (!handle.havePiece(pieceIdx) && waitedMs < 25000 && !client.isClosed) {
                            Thread.sleep(100)
                            waitedMs += 100
                        }
                        if (!handle.havePiece(pieceIdx)) {
                            Log.w(TAG, "Piece $pieceIdx not ready after 25s (peers=${handle.status().numPeers()})")
                            break
                        }

                        val remainingInPiece = pieceLength - (absOffset % pieceLength)
                        val remainingInRange = endByte - currentPos + 1L
                        val toRead = minOf(buffer.size.toLong(), remainingInPiece, remainingInRange).toInt()
                        if (toRead <= 0) break

                        raf.seek(currentPos)
                        val bytesRead = raf.read(buffer, 0, toRead)
                        if (bytesRead <= 0) {
                            Thread.sleep(50)
                            continue
                        }
                        out.write(buffer, 0, bytesRead)
                        currentPos += bytesRead
                    }
                    out.flush()
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Stream client error: ${e.message}", e)
            }
        }
    }

    suspend fun startTorrentFile(torrentFile: File, saveDir: File): Boolean = withContext(Dispatchers.IO) {
        if (!torrentFile.exists() || torrentFile.length() == 0L) return@withContext false
        ensureStarted()
        if (!isStarted) return@withContext false
        if (!saveDir.exists()) saveDir.mkdirs()

        return@withContext try {
            val ti = TorrentInfo(torrentFile)
            val hash = ti.infoHash()
            val entry = LocalTorrentEntry(
                fileName = torrentFile.name,
                infoHash = hash,
                saveDir = saveDir
            )
            activeEntries[torrentFile.name] = entry
            entriesByHash[hash.toHex()] = entry
            if (sessionManager.find(hash) == null) {
                sessionManager.download(ti, saveDir)
            }
            sessionManager.find(hash)?.let { handle ->
                handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                FALLBACK_TRACKERS.forEach { trackerUrl ->
                    try {
                        handle.addTracker(AnnounceEntry(trackerUrl))
                    } catch (_: Throwable) {}
                }
                handle.resume()
                handle.forceReannounce()
                handle.forceDHTAnnounce()
                prioritizeVideoHeaders(ti, handle)
            }
            Log.d(TAG, "Started local torrent: ${torrentFile.name} (${hash.toHex()})")
            true
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to start local torrent ${torrentFile.name}", e)
            false
        }
    }

    suspend fun startMagnet(magnetUri: String, saveDir: File): String? = withContext(Dispatchers.IO) {
        ensureStarted()
        if (!isStarted) return@withContext null
        if (!saveDir.exists()) saveDir.mkdirs()

        return@withContext try {
            val data = sessionManager.fetchMagnet(magnetUri, 25, saveDir) ?: return@withContext null
            val ti = TorrentInfo.bdecode(data)
            val hash = ti.infoHash()
            val name = ti.name().ifBlank { "magnet_${hash.toHex().take(8)}" }
            val entry = LocalTorrentEntry(
                fileName = name,
                infoHash = hash,
                saveDir = saveDir
            )
            activeEntries[name] = entry
            entriesByHash[hash.toHex()] = entry
            if (sessionManager.find(hash) == null) {
                sessionManager.download(ti, saveDir)
            }
            sessionManager.find(hash)?.let { handle ->
                handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                FALLBACK_TRACKERS.forEach { trackerUrl ->
                    try {
                        handle.addTracker(AnnounceEntry(trackerUrl))
                    } catch (_: Throwable) {}
                }
                handle.resume()
                handle.forceReannounce()
                handle.forceDHTAnnounce()
                prioritizeVideoHeaders(ti, handle)
            }
            name
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to start magnet locally", e)
            null
        }
    }

    fun getActiveDownloads(storageSource: StorageSource): List<DownloadItem> {
        if (!isStarted) return emptyList()
        return activeEntries.values.mapNotNull { entry ->
            val handle = sessionManager.find(entry.infoHash) ?: return@mapNotNull null
            val status = handle.status()
            val ti = handle.torrentFile()

            val totalBytes = status.totalWanted().coerceAtLeast(ti?.totalSize() ?: 0L)
            val doneBytes = status.totalDone()
            val progressPct = (status.progress() * 100.0).coerceIn(0.0, 100.0)
            val dlRate = status.downloadRate().toLong()
            val ulRate = status.uploadRate().toLong()
            val etaSec = if (dlRate > 0 && totalBytes > doneBytes) (totalBytes - doneBytes) / dlRate else 0L

            val episodes = mutableListOf<TorrentEpisode>()
            var primaryVideoPath: String? = null
            var primaryVideoSize = -1L

            if (ti != null) {
                val files = ti.files()
                for (i in 0 until files.numFiles()) {
                    val relPath = files.filePath(i)
                    val fSize = files.fileSize(i)
                    if (isVideoFile(relPath)) {
                        val diskFile = File(entry.saveDir, relPath)
                        val fileUri = Uri.fromFile(diskFile).toString()
                        episodes.add(
                            TorrentEpisode(
                                index = i,
                                name = File(relPath).name,
                                sizeFormatted = formatBytes(fSize),
                                streamUrl = fileUri
                            )
                        )
                        if (fSize > primaryVideoSize) {
                            primaryVideoSize = fSize
                            primaryVideoPath = fileUri
                        }
                    }
                }
            }

            val isDone = status.isFinished || status.isSeeding || progressPct >= 99.9
            DownloadItem(
                id = "local_bt_${entry.infoHash.toHex()}",
                name = entry.fileName,
                cleanTitle = (ti?.name()?.takeIf { it.isNotBlank() } ?: entry.fileName).cleanMediaTitle(),
                size = totalBytes,
                sizeFormatted = formatBytes(totalBytes),
                priority = "Local TV",
                priorityBadge = if (isDone) "Completed" else "Downloading",
                status = when {
                    isDone -> "Completed (TV Local)"
                    status.numPeers() == 0 -> "Finding Peers (Local TV)..."
                    else -> "Downloading (TV Local)"
                },
                progress = progressPct,
                speed = formatSpeed(dlRate),
                uploadSpeed = formatSpeed(ulRate),
                downloaded = formatBytes(doneBytes),
                total = formatBytes(totalBytes),
                peers = status.numPeers(),
                timeRemaining = if (etaSec > 0) formatEta(etaSec) else if (isDone) "Done" else "--",
                completed = isDone,
                isPaused = status.flags().and_(TorrentFlags.PAUSED) == TorrentFlags.PAUSED,
                isDownloading = !isDone,
                totalEpisodes = episodes.size,
                episodes = episodes,
                storageSource = storageSource,
                localFilePath = primaryVideoPath
            )
        }
    }

    fun isStreamHeadReady(streamUrl: String): Boolean {
        if (!isStarted || !streamUrl.contains("/stream?")) return true
        val uri = runCatching { Uri.parse(streamUrl) }.getOrNull() ?: return true
        val hashHex = uri.getQueryParameter("hash") ?: return true
        val fileIdx = uri.getQueryParameter("idx")?.toIntOrNull() ?: 0
        val entry = entriesByHash[hashHex] ?: return false
        val handle = sessionManager.find(entry.infoHash) ?: return false
        val ti = handle.torrentFile() ?: return false
        val files = ti.files()
        if (fileIdx !in 0 until files.numFiles()) return false

        val diskFile = File(entry.saveDir, files.filePath(fileIdx))
        val pieceLen = ti.pieceLength().toLong().coerceAtLeast(16384L)
        val fOff = files.fileOffset(fileIdx)
        val fSize = files.fileSize(fileIdx)
        val firstP = (fOff / pieceLen).toInt()
        val lastP = ((fOff + fSize - 1L) / pieceLen).toInt()

        try {
            handle.filePriority(fileIdx, Priority.TOP_PRIORITY)
            for (p in firstP..(firstP + 3).coerceAtMost(lastP)) {
                if (p in 0 until ti.numPieces()) handle.setPieceDeadline(p, 0)
            }
            for (p in (lastP - 1).coerceAtLeast(firstP)..lastP) {
                if (p in 0 until ti.numPieces()) handle.setPieceDeadline(p, 0)
            }
        } catch (_: Throwable) {}

        return diskFile.exists() && handle.havePiece(firstP) && handle.havePiece(lastP)
    }

    fun getStreamBufferPercent(streamUrl: String, currentPosMs: Long, durationMs: Long): Int {
        if (!isStarted || !streamUrl.contains("/stream?")) return 0
        val uri = runCatching { Uri.parse(streamUrl) }.getOrNull() ?: return 0
        val hashHex = uri.getQueryParameter("hash") ?: return 0
        val fileIdx = uri.getQueryParameter("idx")?.toIntOrNull() ?: 0
        val entry = entriesByHash[hashHex] ?: return 0
        val handle = sessionManager.find(entry.infoHash) ?: return 0
        val ti = handle.torrentFile() ?: return 0
        val files = ti.files()
        if (fileIdx !in 0 until files.numFiles()) return 0

        val pieceLen = ti.pieceLength().toLong().coerceAtLeast(16384L)
        val fOff = files.fileOffset(fileIdx)
        val fSize = files.fileSize(fileIdx)
        val firstP = (fOff / pieceLen).toInt()
        val lastP = ((fOff + fSize - 1L) / pieceLen).toInt()

        val headPieces = listOf(
            firstP,
            (firstP + 1).coerceAtMost(lastP),
            (lastP - 1).coerceAtLeast(firstP),
            lastP
        ).distinct()
        val headReadyCount = headPieces.count { it in 0 until ti.numPieces() && handle.havePiece(it) }
        if (headReadyCount < headPieces.size) {
            return ((headReadyCount * 100) / headPieces.size.coerceAtLeast(1)).coerceIn(0, 99)
        }

        val relByte = if (durationMs > 0 && currentPosMs > 0) {
            ((currentPosMs.toDouble() / durationMs.toDouble()) * fSize).toLong().coerceIn(0L, fSize - 1L)
        } else 0L
        val curP = ((fOff + relByte) / pieceLen).toInt()
        val window = (curP..(curP + 5).coerceAtMost(lastP)).toList()
        val ready = window.count { it in 0 until ti.numPieces() && handle.havePiece(it) }
        return ((ready * 100) / window.size.coerceAtLeast(1)).coerceIn(0, 100)
    }

    fun getStatsByStreamUrl(streamUrl: String): DownloadItem? {
        if (!isStarted || !streamUrl.contains("/stream?")) return null
        val hashHex = runCatching { Uri.parse(streamUrl).getQueryParameter("hash") }.getOrNull() ?: return null
        val entry = entriesByHash[hashHex] ?: return null
        val handle = sessionManager.find(entry.infoHash) ?: return null
        val status = handle.status()
        val ti = handle.torrentFile()
        val totalBytes = status.totalWanted().coerceAtLeast(ti?.totalSize() ?: 0L)
        val doneBytes = status.totalDone()
        val progressPct = (status.progress() * 100.0).coerceIn(0.0, 100.0)
        val dlRate = status.downloadRate().toLong()
        val isDone = status.isFinished || status.isSeeding || progressPct >= 99.9
        return DownloadItem(
            id = "local_bt_${entry.infoHash.toHex()}",
            name = entry.fileName,
            cleanTitle = (ti?.name()?.takeIf { it.isNotBlank() } ?: entry.fileName).cleanMediaTitle(),
            size = totalBytes,
            sizeFormatted = formatBytes(totalBytes),
            progress = progressPct,
            speed = formatSpeed(dlRate),
            downloaded = formatBytes(doneBytes),
            total = formatBytes(totalBytes),
            peers = status.numPeers(),
            completed = isDone,
            isDownloading = !isDone
        )
    }

    private fun prioritizeVideoHeaders(ti: TorrentInfo, handle: TorrentHandle) {
        try {
            val files = ti.files()
            val pieceLen = ti.pieceLength().toLong().coerceAtLeast(16384L)
            val totalPieces = ti.numPieces()
            for (i in 0 until files.numFiles()) {
                if (isVideoFile(files.filePath(i))) {
                    val fOff = files.fileOffset(i)
                    val fSize = files.fileSize(i)
                    val firstP = (fOff / pieceLen).toInt()
                    val lastP = ((fOff + fSize - 1L) / pieceLen).toInt()
                    for (p in firstP..(firstP + 2).coerceAtMost(lastP)) {
                        if (p in 0 until totalPieces) handle.setPieceDeadline(p, 0)
                    }
                    for (p in (lastP - 1).coerceAtLeast(firstP)..lastP) {
                        if (p in 0 until totalPieces) handle.setPieceDeadline(p, 50)
                    }
                }
            }
        } catch (_: Throwable) {}
    }

    fun getLocalPlayableUri(fileName: String, fileIdx: Int? = null): String? {
        if (!isStarted) return null
        val entry = activeEntries[fileName] ?: return null
        val handle = sessionManager.find(entry.infoHash) ?: return null
        handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)

        val ti = handle.torrentFile() ?: return null
        val files = ti.files()

        var targetIdx = fileIdx
        if (targetIdx == null) {
            var bestSize = -1L
            for (i in 0 until files.numFiles()) {
                val relPath = files.filePath(i)
                val fSize = files.fileSize(i)
                if (isVideoFile(relPath) && fSize > bestSize) {
                    bestSize = fSize
                    targetIdx = i
                }
            }
        }

        if (targetIdx != null && targetIdx in 0 until files.numFiles()) {
            try {
                handle.filePriority(targetIdx, Priority.TOP_PRIORITY)
                val pieceLen = ti.pieceLength().toLong().coerceAtLeast(16384L)
                val fOff = files.fileOffset(targetIdx)
                val fSize = files.fileSize(targetIdx)
                val firstPiece = (fOff / pieceLen).toInt()
                val lastPiece = ((fOff + fSize - 1L) / pieceLen).toInt()
                for (p in firstPiece..(firstPiece + 3).coerceAtMost(lastPiece)) {
                    if (p in 0 until ti.numPieces()) handle.setPieceDeadline(p, 0)
                }
                for (p in (lastPiece - 1).coerceAtLeast(firstPiece)..lastPiece) {
                    if (p in 0 until ti.numPieces()) handle.setPieceDeadline(p, 0)
                }
            } catch (_: Throwable) {}

            val status = handle.status()
            val diskFile = File(entry.saveDir, files.filePath(targetIdx))
            if ((status.isFinished || status.isSeeding) && diskFile.exists() && diskFile.length() > 0L) {
                return Uri.fromFile(diskFile).toString()
            }
            if (streamPort > 0) {
                return "http://127.0.0.2:$streamPort/stream?hash=${entry.infoHash.toHex()}&idx=$targetIdx"
            }
        }
        return null
    }

    fun cancelTorrent(fileName: String) {
        val entry = activeEntries.remove(fileName) ?: return
        if (!isStarted) return
        sessionManager.find(entry.infoHash)?.let { handle ->
            try {
                sessionManager.remove(handle)
            } catch (e: Throwable) {
                Log.e(TAG, "Error cancelling torrent $fileName", e)
            }
        }
    }

    fun deleteTorrent(fileName: String, deleteFiles: Boolean = true) {
        val entry = activeEntries.remove(fileName)
        if (isStarted && entry != null) {
            sessionManager.find(entry.infoHash)?.let { handle ->
                try {
                    if (deleteFiles) {
                        sessionManager.remove(handle, SessionHandle.DELETE_FILES)
                    } else {
                        sessionManager.remove(handle)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Error deleting torrent $fileName", e)
                }
            }
        }
    }

    fun stopSession() {
        try {
            streamServerSocket?.close()
            streamServerSocket = null
        } catch (_: Throwable) {}
        if (isStarted) {
            try {
                sessionManager.stop()
                isStarted = false
            } catch (_: Throwable) {}
        }
    }

    private fun isVideoFile(name: String): Boolean {
        val lower = name.lowercase()
        return lower.endsWith(".mp4") || lower.endsWith(".mkv") ||
            lower.endsWith(".avi") || lower.endsWith(".mov") ||
            lower.endsWith(".webm") || lower.endsWith(".m4v") || lower.endsWith(".ts")
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    private fun formatSpeed(bytesPerSec: Long): String = "${formatBytes(bytesPerSec)}/s"

    private fun formatEta(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    companion object {
        private const val TAG = "TvLocalTorrentEngine"
        val instance: TvLocalTorrentEngine by lazy { TvLocalTorrentEngine() }
        private val FALLBACK_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "http://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.openbittorrent.com:6969/announce",
            "udp://open.demonii.com:1337/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://exodus.desync.com:6969/announce",
            "https://tracker.tamersunion.org:443/announce"
        )
    }
}
