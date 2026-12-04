package com.linkplay.auto.model

import android.content.Context
import android.net.Uri
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object OnlineMediaScanner {

    private const val TAG = "OnlineMediaScanner"
    const val DEFAULT_SERVER_URL = "http://192.168.0.14:8080"

    fun getServerUrl(context: Context): String {
        val prefs = context.getSharedPreferences("LinkPlayAutoPrefs", Context.MODE_PRIVATE)
        var url = prefs.getString("companion_server", DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL
        url = url.trim().trimEnd('/')
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://$url"
        }
        return url
    }

    fun fetchServerVideos(context: Context): List<MediaVideoItem> {
        val serverBase = getServerUrl(context)
        val endpoint = "$serverBase/api/downloads"
        val results = mutableListOf<MediaVideoItem>()

        var connection: HttpURLConnection? = null
        try {
            Log.d(TAG, "Fetching online videos from: $endpoint")
            val url = URL(endpoint)
            connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 3000
            connection.readTimeout = 6000
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json")

            if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                val reader = BufferedReader(InputStreamReader(connection.inputStream))
                val jsonStr = reader.use { it.readText() }
                val root = JSONObject(jsonStr)

                val moviesArray = root.optJSONArray("available_movies")
                if (moviesArray != null) {
                    for (i in 0 until moviesArray.length()) {
                        val m = moviesArray.optJSONObject(i) ?: continue
                        val id = m.optString("id", "movie_$i")
                        val cleanTitle = m.optString("clean_title").ifBlank {
                            m.optString("name", "Unknown Movie")
                        }
                        var streamUrl = m.optString("stream_url", "")
                        if (streamUrl.isBlank()) {
                            val name = m.optString("name")
                            if (name.isNotBlank()) {
                                streamUrl = "$serverBase/files/$name"
                            }
                        }

                        if (streamUrl.isNotBlank()) {
                            val durationFormatted = m.optString("duration_formatted", "--:--")
                            val sizeFormatted = m.optString("size_formatted", "")
                            var thumb = m.optString("thumbnail_url", "")
                            if (thumb.isNotBlank() && !thumb.startsWith("http://") && !thumb.startsWith("https://")) {
                                thumb = if (thumb.startsWith("/")) "$serverBase$thumb" else "$serverBase/$thumb"
                            }

                            results.add(
                                MediaVideoItem(
                                    id = id,
                                    title = cleanTitle,
                                    streamUri = Uri.parse(streamUrl),
                                    durationFormatted = durationFormatted,
                                    sizeFormatted = sizeFormatted,
                                    thumbnailUrl = thumb.ifBlank { null },
                                    isOnline = true
                                )
                            )
                        }
                    }
                }
                Log.i(TAG, "Fetched ${results.size} online videos from server")
            } else {
                Log.w(TAG, "Server responded with HTTP code: ${connection.responseCode}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to connect to companion server: ${e.message}")
        } finally {
            connection?.disconnect()
        }

        return results
    }
}
