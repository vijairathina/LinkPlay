package com.linkplay.auto.server

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import com.linkplay.auto.model.LocalMediaScanner
import com.linkplay.auto.model.LocalVideoItem
import java.io.*
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class LocalMediaServer(private val context: Context, var port: Int = 8899) {

    private val TAG = "LocalMediaServer"
    private var serverSocket: ServerSocket? = null
    private val threadPool = Executors.newCachedThreadPool()
    @Volatile
    private var isRunning = false

    var companionServerAddress: String = "http://192.168.0.14:8080"
    var videoList: List<LocalVideoItem> = emptyList()

    val baseUrl: String
        get() = "http://127.0.0.1:$port"

    val playerUrl: String
        get() = "$baseUrl/car_player.html"

    fun start() {
        if (isRunning) return
        isRunning = true

        try {
            serverSocket = ServerSocket(port)
        } catch (e: Exception) {
            Log.w(TAG, "Port $port busy, acquiring random available port...")
            serverSocket = ServerSocket(0)
            port = serverSocket!!.localPort
        }

        Log.i(TAG, "LocalMediaServer started at http://127.0.0.1:$port")

        threadPool.execute {
            refreshVideos()
            while (isRunning && serverSocket != null && !serverSocket!!.isClosed) {
                try {
                    val clientSocket = serverSocket!!.accept()
                    threadPool.execute { handleClient(clientSocket) }
                } catch (e: Exception) {
                    if (!isRunning) break
                }
            }
        }
    }

    fun refreshVideos(): List<LocalVideoItem> {
        videoList = LocalMediaScanner.scanVideos(context)
        return videoList
    }

    fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 30000
            val input = socket.getInputStream()
            val reader = BufferedReader(InputStreamReader(input))
            val firstLine = reader.readLine() ?: run { socket.close(); return }

            val parts = firstLine.split(" ")
            if (parts.size < 2) { socket.close(); return }
            val method = parts[0]
            val pathWithQuery = parts[1]
            val path = pathWithQuery.substringBefore("?")

            val headers = mutableMapOf<String, String>()
            var line: String? = reader.readLine()
            while (!line.isNullOrEmpty()) {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val key = line.substring(0, idx).trim().lowercase()
                    val value = line.substring(idx + 1).trim()
                    headers[key] = value
                }
                line = reader.readLine()
            }

            val output = socket.getOutputStream()

            when {
                path == "/" || path == "/car_player.html" || path == "/index.html" -> {
                    serveAsset("web/car_player.html", "text/html; charset=UTF-8", output)
                }
                path == "/api/videos" -> {
                    serveVideosJson(output)
                }
                path == "/api/settings" -> {
                    serveSettingsJson(output)
                }
                path.startsWith("/video/") -> {
                    val idStr = path.removePrefix("/video/")
                    val id = idStr.toLongOrNull()
                    if (id != null) {
                        serveVideoFile(id, headers, output)
                    } else {
                        sendResponse(output, 404, "Not Found", "Invalid video ID")
                    }
                }
                else -> {
                    sendResponse(output, 404, "Not Found", "Path not found")
                }
            }

            output.flush()
        } catch (e: Exception) {
            // Socket errors like broken pipe are normal when video player seeks/pauses
        } finally {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun serveAsset(assetPath: String, contentType: String, output: OutputStream) {
        try {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            val header = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: $contentType\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Access-Control-Allow-Origin: *\r\n" +
                    "Connection: close\r\n\r\n"
            output.write(header.toByteArray())
            output.write(bytes)
        } catch (e: Exception) {
            sendResponse(output, 500, "Internal Server Error", "Error reading asset: ${e.message}")
        }
    }

    private fun serveVideosJson(output: OutputStream) {
        val jsonBuilder = StringBuilder("[")
        videoList.forEachIndexed { index, v ->
            if (index > 0) jsonBuilder.append(",")
            jsonBuilder.append("{")
                .append("\"id\":").append(v.id).append(",")
                .append("\"title\":\"").append(escapeJson(v.title)).append("\",")
                .append("\"duration\":").append(v.duration).append(",")
                .append("\"durationFormatted\":\"").append(v.durationFormatted).append("\",")
                .append("\"size\":").append(v.size).append(",")
                .append("\"mimeType\":\"").append(escapeJson(v.mimeType)).append("\",")
                .append("\"url\":\"/video/").append(v.id).append("\"")
                .append("}")
        }
        jsonBuilder.append("]")

        val data = jsonBuilder.toString().toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json; charset=UTF-8\r\n" +
                "Content-Length: ${data.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Connection: close\r\n\r\n"
        output.write(header.toByteArray())
        output.write(data)
    }

    private fun serveSettingsJson(output: OutputStream) {
        val json = "{\"companionServer\":\"${escapeJson(companionServerAddress)}\",\"localCount\":${videoList.size}}"
        val data = json.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
                "Content-Type: application/json; charset=UTF-8\r\n" +
                "Content-Length: ${data.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Connection: close\r\n\r\n"
        output.write(header.toByteArray())
        output.write(data)
    }

    private fun serveVideoFile(id: Long, headers: Map<String, String>, output: OutputStream) {
        val item = videoList.find { it.id == id }
        val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)

        var fileLength: Long = item?.size ?: 0L
        if (fileLength <= 0 && item != null && item.path.isNotEmpty()) {
            val f = File(item.path)
            if (f.exists()) fileLength = f.length()
        }

        if (fileLength <= 0) {
            try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    fileLength = pfd.statSize
                }
            } catch (_: Exception) {}
        }

        if (fileLength <= 0) {
            sendResponse(output, 404, "Not Found", "Video file not found or inaccessible")
            return
        }

        val mimeType = item?.mimeType?.takeIf { it.isNotEmpty() } ?: "video/mp4"

        // Handle HTTP Range Request
        val rangeHeader = headers["range"]
        var start: Long = 0
        var end: Long = fileLength - 1

        val isRange = if (!rangeHeader.isNullOrEmpty() && rangeHeader.startsWith("bytes=")) {
            val rangeVal = rangeHeader.removePrefix("bytes=").trim()
            val dashIdx = rangeVal.indexOf('-')
            if (dashIdx >= 0) {
                val startPart = rangeVal.substring(0, dashIdx).trim()
                val endPart = rangeVal.substring(dashIdx + 1).trim()
                if (startPart.isNotEmpty()) start = startPart.toLongOrNull() ?: 0
                if (endPart.isNotEmpty()) end = endPart.toLongOrNull() ?: (fileLength - 1)
            }
            if (end >= fileLength) end = fileLength - 1
            if (start > end) start = end
            true
        } else false

        val contentLength = end - start + 1

        val responseHeader = if (isRange) {
            "HTTP/1.1 206 Partial Content\r\n" +
                    "Content-Type: $mimeType\r\n" +
                    "Accept-Ranges: bytes\r\n" +
                    "Content-Range: bytes $start-$end/$fileLength\r\n" +
                    "Content-Length: $contentLength\r\n" +
                    "Access-Control-Allow-Origin: *\r\n" +
                    "Connection: close\r\n\r\n"
        } else {
            "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: $mimeType\r\n" +
                    "Accept-Ranges: bytes\r\n" +
                    "Content-Length: $fileLength\r\n" +
                    "Access-Control-Allow-Origin: *\r\n" +
                    "Connection: close\r\n\r\n"
        }

        output.write(responseHeader.toByteArray())

        // Stream video content
        val inputStream: InputStream = try {
            if (item != null && item.path.isNotEmpty() && File(item.path).canRead()) {
                val fis = FileInputStream(File(item.path))
                if (start > 0) fis.skip(start)
                fis
            } else {
                val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open URI")
                if (start > 0) stream.skip(start)
                stream
            }
        } catch (e: Exception) {
            return
        }

        inputStream.use { stream ->
            val buffer = ByteArray(64 * 1024)
            var bytesRemaining = contentLength
            while (bytesRemaining > 0 && isRunning) {
                val toRead = if (bytesRemaining > buffer.size) buffer.size else bytesRemaining.toInt()
                val read = stream.read(buffer, 0, toRead)
                if (read <= 0) break
                output.write(buffer, 0, read)
                bytesRemaining -= read
            }
            output.flush()
        }
    }

    private fun sendResponse(output: OutputStream, status: Int, message: String, body: String) {
        val data = body.toByteArray(Charsets.UTF_8)
        val header = "HTTP/1.1 $status $message\r\n" +
                "Content-Type: text/plain; charset=UTF-8\r\n" +
                "Content-Length: ${data.size}\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Connection: close\r\n\r\n"
        output.write(header.toByteArray())
        output.write(data)
    }

    private fun escapeJson(str: String): String {
        return str.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
    }
}
