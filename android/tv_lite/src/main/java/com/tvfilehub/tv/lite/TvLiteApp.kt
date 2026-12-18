package com.tvfilehub.tv.lite

import android.app.Application
import android.content.Context
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.database.AppDatabase
import com.tvfilehub.core.network.ApiClient
import com.tvfilehub.core.repository.MediaRepository
import com.tvfilehub.core.repository.MediaRepositoryImpl
import com.tvfilehub.core.repository.TorrentRepository
import com.tvfilehub.core.repository.TorrentRepositoryImpl
import com.tvfilehub.core.services.ServerHealthTracker

/**
 * Lightweight server-only Android TV Application.
 * Excludes Tailscale, local torrent engine, File Manager, and File Receiver.
 */
class TvLiteApp : Application() {

    lateinit var database: AppDatabase
        private set

    lateinit var mediaRepository: MediaRepository
        private set

    lateinit var torrentRepository: TorrentRepository
        private set

    lateinit var serverHealthTracker: ServerHealthTracker
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this

        serverHealthTracker = ServerHealthTracker()
        val prefs = getSharedPreferences("tvfilehub_tv_lite_prefs", Context.MODE_PRIVATE)
        val savedServerIp = prefs.getString(Constants.PREF_KEY_SERVER_IP, Constants.DEFAULT_SERVER_HOST)
            ?: Constants.DEFAULT_SERVER_HOST
        ApiClient.updateServerAddress(savedServerIp)

        // Server-only mode: never force offline mode
        serverHealthTracker.setManualOffline(false)
        serverHealthTracker.startMonitoring { ApiClient.getBaseUrl() }

        database = AppDatabase.getInstance(this)
        mediaRepository = MediaRepositoryImpl(ApiClient.serverApi, database.mediaDao(), this, serverHealthTracker)
        torrentRepository = TorrentRepositoryImpl(ApiClient.serverApi, this, serverHealthTracker)
    }

    companion object {
        lateinit var instance: TvLiteApp
            private set
    }
}
