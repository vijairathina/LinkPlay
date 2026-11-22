package com.tvfilehub.core.network

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import com.tvfilehub.core.common.Constants
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

data class ServerEndpoint(
    val host: String,
    val port: Int = Constants.DEFAULT_HTTP_PORT,
    val scheme: String = "http"
) {
    companion object {
        fun parse(raw: String, defaultPort: Int = Constants.DEFAULT_HTTP_PORT): ServerEndpoint {
            if (raw.isBlank()) {
                return ServerEndpoint(Constants.DEFAULT_SERVER_HOST, defaultPort, "http")
            }
            var s = raw.trim()
            var scheme = "http"
            if (s.startsWith("https://", ignoreCase = true)) {
                scheme = "https"
                s = s.substring(8)
            } else if (s.startsWith("http://", ignoreCase = true)) {
                scheme = "http"
                s = s.substring(7)
            }

            // Remove trailing path or query if present (e.g., /api or /)
            val pathIdx = s.indexOfAny(charArrayOf('/', '?', '#'))
            if (pathIdx != -1) {
                s = s.substring(0, pathIdx)
            }

            // Check for port (host:port)
            var hostPart = s
            var portPart = defaultPort

            if (s.contains(":")) {
                val lastColon = s.lastIndexOf(':')
                val possibleHost = s.substring(0, lastColon).trim().trim('[', ']')
                val possiblePort = s.substring(lastColon + 1).trim()
                val parsedPort = possiblePort.toIntOrNull()
                if (parsedPort != null && parsedPort in 1..65535) {
                    hostPart = possibleHost
                    portPart = parsedPort
                }
            }

            if (hostPart.isBlank()) {
                hostPart = Constants.DEFAULT_SERVER_HOST
            }

            return ServerEndpoint(hostPart, portPart, scheme)
        }
    }
}

class DynamicHostInterceptor : Interceptor {
    @Volatile
    private var host: String = Constants.DEFAULT_SERVER_HOST
    @Volatile
    private var port: Int = Constants.DEFAULT_HTTP_PORT
    @Volatile
    private var scheme: String = "http"

    fun setServerEndpoint(newHost: String, newPort: Int = Constants.DEFAULT_HTTP_PORT) {
        val endpoint = ServerEndpoint.parse(newHost, newPort)
        this.host = endpoint.host
        this.port = endpoint.port
        this.scheme = endpoint.scheme
    }

    fun getServerHost(): String = host
    fun getServerPort(): Int = port
    fun getScheme(): String = scheme

    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        val currentUrl = request.url
        val effectiveHost = host.ifBlank { Constants.DEFAULT_SERVER_HOST }

        val targetPort = if (currentUrl.port == Constants.DEFAULT_TORRENT_STREAM_PORT) {
            Constants.DEFAULT_TORRENT_STREAM_PORT
        } else if (currentUrl.port != 80 && currentUrl.port != 443 && currentUrl.port > 0 && currentUrl.port != Constants.DEFAULT_HTTP_PORT) {
            currentUrl.port
        } else {
            port
        }
        val newUrl = currentUrl.newBuilder()
            .scheme(scheme)
            .host(effectiveHost)
            .port(targetPort)
            .build()
        request = request.newBuilder().url(newUrl).build()
        return chain.proceed(request)
    }
}

object ApiClient {
    val hostInterceptor = DynamicHostInterceptor()

    val moshi: Moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    val fallbackDns = object : okhttp3.Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            // 1. Always attempt standard system DNS first (resolves via Tailscale MagicDNS 100.100.100.100 or local router)
            try {
                val results = okhttp3.Dns.SYSTEM.lookup(hostname)
                if (results.isNotEmpty()) {
                    return results
                }
            } catch (_: Exception) {
                // System DNS failed, attempt fallbacks below
            }

            // 2. Fallback resolution for companion server hostnames
            if (hostname.equals("newtechnify", ignoreCase = true) ||
                hostname.equals("newtechnify.local", ignoreCase = true)) {
                val fallbacks = mutableListOf<java.net.InetAddress>()
                // Tailscale VPN IP
                try {
                    fallbacks.add(java.net.InetAddress.getByName("100.68.187.96"))
                } catch (_: Exception) {}
                // Local LAN IP
                try {
                    fallbacks.add(java.net.InetAddress.getByName(Constants.DEFAULT_SERVER_HOST))
                } catch (_: Exception) {}
                if (fallbacks.isNotEmpty()) {
                    return fallbacks
                }
            }

            throw java.net.UnknownHostException("Unable to resolve host \"$hostname\": No address associated with hostname")
        }
    }

    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dns(fallbackDns)
        .addInterceptor(hostInterceptor)
        .addInterceptor(HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        })
        .connectTimeout(Constants.TIMEOUT_CONNECT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(Constants.TIMEOUT_READ_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(Constants.TIMEOUT_WRITE_SECONDS, TimeUnit.SECONDS)
        .build()

    private val retrofit: Retrofit = Retrofit.Builder()
        .baseUrl("http://${Constants.DEFAULT_SERVER_HOST}:${Constants.DEFAULT_HTTP_PORT}/")
        .client(okHttpClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    val serverApi: ServerApi = retrofit.create(ServerApi::class.java)

    fun updateServerAddress(host: String, port: Int = Constants.DEFAULT_HTTP_PORT) {
        hostInterceptor.setServerEndpoint(host, port)
    }

    fun getBaseUrl(): String {
        return "${hostInterceptor.getScheme()}://${hostInterceptor.getServerHost()}:${hostInterceptor.getServerPort()}"
    }

    val currentBaseUrl: String get() = getBaseUrl()

    fun getTorrentStreamBaseUrl(): String {
        return "${hostInterceptor.getScheme()}://${hostInterceptor.getServerHost()}:${Constants.DEFAULT_TORRENT_STREAM_PORT}"
    }

    fun getWebSocketUrl(): String {
        val wsScheme = if (hostInterceptor.getScheme() == "https") "wss" else "ws"
        return "$wsScheme://${hostInterceptor.getServerHost()}:${hostInterceptor.getServerPort()}${Constants.WS_PATH}"
    }
}
