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

class DynamicHostInterceptor : Interceptor {
    @Volatile
    private var host: String = Constants.DEFAULT_SERVER_HOST
    @Volatile
    private var port: Int = Constants.DEFAULT_HTTP_PORT

    fun setServerEndpoint(newHost: String, newPort: Int = Constants.DEFAULT_HTTP_PORT) {
        if (newHost.isNotBlank()) {
            var h = newHost.trim()
            if (h.equals("newtechnify", ignoreCase = true) || h.equals("newtechnify.local", ignoreCase = true)) {
                h = Constants.DEFAULT_SERVER_HOST
            }
            this.host = h
            this.port = newPort
        }
    }

    fun getServerHost(): String = host
    fun getServerPort(): Int = port

    override fun intercept(chain: Interceptor.Chain): Response {
        var request = chain.request()
        val currentUrl = request.url
        val effectiveHost = if (host.equals("newtechnify", ignoreCase = true) || host.equals("newtechnify.local", ignoreCase = true)) {
            Constants.DEFAULT_SERVER_HOST
        } else {
            host
        }
        val targetPort = if (currentUrl.port == Constants.DEFAULT_TORRENT_STREAM_PORT) {
            Constants.DEFAULT_TORRENT_STREAM_PORT
        } else if (currentUrl.port != 80 && currentUrl.port != 443 && currentUrl.port > 0 && currentUrl.port != Constants.DEFAULT_HTTP_PORT) {
            currentUrl.port
        } else {
            port
        }
        val newUrl = currentUrl.newBuilder()
            .scheme("http")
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
            if (hostname.equals("newtechnify", ignoreCase = true) || hostname.equals("newtechnify.local", ignoreCase = true)) {
                try {
                    return listOf(java.net.InetAddress.getByName(Constants.DEFAULT_SERVER_HOST))
                } catch (_: Exception) {}
            }
            return try {
                okhttp3.Dns.SYSTEM.lookup(hostname)
            } catch (e: java.net.UnknownHostException) {
                if (hostname.contains("newtechnify", ignoreCase = true)) {
                    listOf(java.net.InetAddress.getByName(Constants.DEFAULT_SERVER_HOST))
                } else throw e
            }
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
        return "http://${hostInterceptor.getServerHost()}:${hostInterceptor.getServerPort()}"
    }

    val currentBaseUrl: String get() = getBaseUrl()

    fun getTorrentStreamBaseUrl(): String {
        return "http://${hostInterceptor.getServerHost()}:${Constants.DEFAULT_TORRENT_STREAM_PORT}"
    }

    fun getWebSocketUrl(): String {
        return "ws://${hostInterceptor.getServerHost()}:${hostInterceptor.getServerPort()}${Constants.WS_PATH}"
    }
}
