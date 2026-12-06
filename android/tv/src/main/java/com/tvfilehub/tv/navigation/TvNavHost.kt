package com.tvfilehub.tv.navigation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tvfilehub.core.common.AppResult
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.common.NetworkUtils
import com.tvfilehub.core.database.entities.ResumePointEntity
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.FileNode
import com.tvfilehub.core.models.OperatingMode
import com.tvfilehub.core.models.StorageSource
import com.tvfilehub.core.network.ApiClient
import com.tvfilehub.core.network.WebSocketEvent
import com.tvfilehub.core.services.LocalMediaScanner
import java.io.File
import com.tvfilehub.tv.TvApp
import com.tvfilehub.tv.receiver.TvEmbeddedReceiverServer
import com.tvfilehub.tv.tailscale.TailscaleProvider
import com.tvfilehub.tv.torrent.TvLocalTorrentEngine
import com.tvfilehub.tv.ui.components.TvHeaderBar
import com.tvfilehub.tv.ui.dialogs.TvAdBlockGuideDialog
import com.tvfilehub.tv.ui.dialogs.TvSettingsDialog
import com.tvfilehub.tv.ui.dialogs.TvUrlStreamDialog
import com.tvfilehub.tv.ui.home.TvHomeScreen
import com.tvfilehub.tv.ui.manager.TvFileManagerScreen
import com.tvfilehub.tv.ui.player.TvPlaybackActivity
import com.tvfilehub.tv.ui.player.TvPlayerHubScreen
import com.tvfilehub.tv.ui.receiver.TvReceiverScreen
import com.tvfilehub.tv.ui.theme.TvBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TvNavHost() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("tvfilehub_tv_prefs", Context.MODE_PRIVATE) }

    val operatingMode by TvApp.instance.serverHealthTracker.operatingMode.collectAsState()
    val manualOffline by TvApp.instance.serverHealthTracker.manualOfflineMode.collectAsState()
    val isOfflineMode = operatingMode != OperatingMode.ONLINE_BRIDGE
    val localIp = remember { NetworkUtils.getLocalIpAddress() }

    val homeTabFocusRequester = remember { FocusRequester() }
    val heroButtonFocusRequester = remember { FocusRequester() }

    var currentDestination by remember { mutableStateOf(TvDestination.Home) }
    var availableMovies by remember { mutableStateOf<List<DownloadItem>>(emptyList()) }
    var downloadingMovies by remember { mutableStateOf<List<DownloadItem>>(emptyList()) }
    var localBtDownloads by remember { mutableStateOf<List<DownloadItem>>(emptyList()) }
    var continueWatching by remember { mutableStateOf<List<ResumePointEntity>>(emptyList()) }
    var storageFiles by remember { mutableStateOf<List<FileNode>>(emptyList()) }
    var receivedHistory by remember { mutableStateOf<List<String>>(emptyList()) }
    var queuedFileNames by remember {
        mutableStateOf(prefs.getStringSet("pref_offline_queued_files", emptySet())?.toSet() ?: emptySet())
    }
    var autoAddToQueue by remember {
        mutableStateOf(prefs.getBoolean("pref_auto_add_received_queue", false))
    }
    val currentAutoAdd by rememberUpdatedState(autoAddToQueue)
    val currentIsOffline by rememberUpdatedState(isOfflineMode)

    var serverIp by remember {
        mutableStateOf(prefs.getString(Constants.PREF_KEY_SERVER_IP, Constants.DEFAULT_SERVER_HOST) ?: Constants.DEFAULT_SERVER_HOST)
    }
    var useTailscaleVpn by remember {
        mutableStateOf(prefs.getBoolean("pref_use_tailscale_vpn", true))
    }
    var selectedUsbPath by remember {
        mutableStateOf(prefs.getString("pref_selected_usb_path", null))
    }
    val isLiteTailscale = TailscaleProvider.isAvailable
    var storageMode by remember {
        if (isLiteTailscale) {
            mutableStateOf(Constants.STORAGE_MODE_SERVER)
        } else {
            val saved = prefs.getString(Constants.PREF_KEY_STORAGE_MODE, null)
            val hasUsb = LocalMediaScanner.getWritableUsbDirectory(context) != null
            val initial = when {
                saved != null -> saved
                hasUsb -> Constants.STORAGE_MODE_USB
                else -> Constants.STORAGE_MODE_SERVER
            }
            mutableStateOf(initial)
        }
    }
    var usbMountVersion by remember { mutableIntStateOf(0) }
    val availableUsbDrives = remember(usbMountVersion, isLiteTailscale) {
        if (isLiteTailscale) emptyList() else LocalMediaScanner.getAvailableUsbDrives(context)
    }
    val activeUsbDrive = remember(availableUsbDrives, selectedUsbPath) {
        availableUsbDrives.firstOrNull {
            it.rootPath == selectedUsbPath || it.writableDir.absolutePath == selectedUsbPath
        } ?: availableUsbDrives.firstOrNull()
    }
    val writableUsbDir = activeUsbDrive?.writableDir
    val isUsingUsb = !isLiteTailscale && storageMode == Constants.STORAGE_MODE_USB && writableUsbDir != null
    val effectiveTargetDir = remember(isUsingUsb, writableUsbDir) {
        if (isUsingUsb) writableUsbDir!! else LocalMediaScanner.getLocalMoviesDirectory(context)
    }
    val localTorrentSaveDir = remember(storageMode, activeUsbDrive) {
        LocalMediaScanner.getActiveTorrentSaveDirectory(context, storageMode, activeUsbDrive?.rootPath)
    }
    val usbLabel = activeUsbDrive?.label

    val tvReceiverServer = remember {
        TvEmbeddedReceiverServer(context).apply {
            targetDirectory = effectiveTargetDir
        }
    }
    val localTorrentEngine = remember { TvLocalTorrentEngine.instance }
    val syncedOfflineFiles = remember { mutableStateListOf<String>() }

    val refreshDashboard = {
        scope.launch {
            val activeStorageSource = if (isUsingUsb) StorageSource.USB_DRIVE else StorageSource.LOCAL_STORAGE
            localBtDownloads = localTorrentEngine.getActiveDownloads(activeStorageSource)

            val localScanDirs = when (storageMode) {
                Constants.STORAGE_MODE_SERVER -> emptyList()
                Constants.STORAGE_MODE_USB -> buildList {
                    add(effectiveTargetDir)
                    add(localTorrentSaveDir)
                    addAll(LocalMediaScanner.getMountedUsbDirectories(context))
                }.distinctBy { it.absolutePath }
                else -> listOf(
                    effectiveTargetDir,
                    localTorrentSaveDir,
                    LocalMediaScanner.getLocalMoviesDirectory(context)
                ).distinctBy { it.absolutePath }
            }

            val localDirFiles = localScanDirs.flatMap { dir ->
                val direct = dir.listFiles()?.toList() ?: emptyList()
                val nested = direct.filter { it.isDirectory }.flatMap { sub ->
                    sub.listFiles()?.toList() ?: emptyList()
                }
                (direct + nested)
            }
                .filter { it.isFile && !it.name.startsWith(".") }
                .distinctBy { it.absolutePath }
                .map { f ->
                    FileNode(
                        name = f.name,
                        path = Uri.fromFile(f).toString(),
                        isDirectory = false,
                        size = f.length(),
                        sizeFormatted = if (f.length() >= 1024 * 1024) "${f.length() / (1024 * 1024)} MB" else "${f.length() / 1024} KB",
                        extension = f.extension,
                        lastModified = f.lastModified()
                    )
                }

            TvApp.instance.torrentRepository.getDownloadsDashboard().collect { res ->
                if (res is AppResult.Success) {
                    val completedLocalBt = localBtDownloads.filter { it.completed && !it.localFilePath.isNullOrBlank() }
                    val newAvailable = (completedLocalBt + res.data.availableMovies).distinctBy { it.name }
                    if (availableMovies != newAvailable) availableMovies = newAvailable
                    if (downloadingMovies != res.data.currentlyDownloading) downloadingMovies = res.data.currentlyDownloading

                    val serverNodes = res.data.availableMovies.map { m ->
                        FileNode(
                            name = m.name,
                            path = m.effectivePlayUrl,
                            isDirectory = false,
                            size = m.size,
                            sizeFormatted = m.sizeFormatted,
                            extension = m.name.substringAfterLast('.', ""),
                            lastModified = m.mtime ?: 0L
                        )
                    }
                    val newStorage = when (storageMode) {
                        Constants.STORAGE_MODE_SERVER -> serverNodes.distinctBy { it.name }
                        Constants.STORAGE_MODE_LOCAL -> localDirFiles.distinctBy { it.name }
                        else -> (localDirFiles + serverNodes).distinctBy { it.name }
                    }
                    if (storageFiles != newStorage) storageFiles = newStorage

                    if (res.data.systemStatus.mode != "offline") {
                        val activeNames = (res.data.availableMovies.map { it.name } + res.data.currentlyDownloading.map { it.name }).toSet()
                        queuedFileNames
                            .filter { it !in activeNames && it !in syncedOfflineFiles }
                            .forEach { pendingName ->
                                val pendingFile = File(tvReceiverServer.targetDirectory, pendingName)
                                if (pendingFile.exists()) {
                                    syncedOfflineFiles.add(pendingName)
                                    launch {
                                        TvApp.instance.fileTransferRepository.uploadFile(pendingFile).collect { }
                                        TvApp.instance.torrentRepository.startTorrent(file = pendingName, downloadOnly = true)
                                    }
                                }
                            }
                    }
                }
            }
        }
    }

    val deleteMediaEverywhere: (String, String?) -> Unit = { fileName, filePath ->
        localTorrentEngine.deleteTorrent(fileName, deleteFiles = true)
        val updatedQueue = queuedFileNames - fileName
        queuedFileNames = updatedQueue
        prefs.edit().putStringSet("pref_offline_queued_files", updatedQueue).apply()
        receivedHistory = receivedHistory.filterNot { it == fileName }

        scope.launch {
            val (localDeleted, localFailed) = withContext(Dispatchers.IO) {
                var deletedAny = false
                var failedAny = false

                fun tryDeleteTarget(target: File) {
                    if (!target.exists()) return
                    val ok = if (target.isDirectory) target.deleteRecursively() else target.delete()
                    if (!target.exists() || ok) {
                        deletedAny = true
                    } else {
                        // Try MediaStore deletion as fallback for scoped/external volumes
                        val msDeleted = runCatching {
                            @Suppress("DEPRECATION")
                            context.contentResolver.delete(
                                android.provider.MediaStore.Files.getContentUri("external"),
                                "${android.provider.MediaStore.MediaColumns.DATA}=?",
                                arrayOf(target.absolutePath)
                            ) > 0
                        }.getOrDefault(false)
                        if (msDeleted || !target.exists()) {
                            deletedAny = true
                        } else {
                            failedAny = true
                        }
                    }
                }

                // 1. Delete exact path if provided (file:// or content://)
                if (!filePath.isNullOrBlank()) {
                    if (filePath.startsWith("file://")) {
                        Uri.parse(filePath).path?.let { p -> tryDeleteTarget(File(p)) }
                    } else if (filePath.startsWith("content://")) {
                        val msOk = runCatching {
                            context.contentResolver.delete(Uri.parse(filePath), null, null) > 0
                        }.getOrDefault(false)
                        if (msOk) deletedAny = true else failedAny = true
                    }
                }

                // 2. Search all local & USB storage directories for matching file or torrent folder
                val baseTitle = fileName.substringBeforeLast('.')
                val searchDirs = buildList {
                    add(tvReceiverServer.targetDirectory)
                    add(effectiveTargetDir)
                    add(localTorrentSaveDir)
                    add(File(context.filesDir, "local_torrents"))
                    add(LocalMediaScanner.getLocalMoviesDirectory(context))
                    addAll(LocalMediaScanner.getMountedUsbDirectories(context))
                }.distinctBy { it.absolutePath }

                searchDirs.forEach { dir ->
                    if (!dir.exists() || !dir.isDirectory) return@forEach
                    tryDeleteTarget(File(dir, fileName))
                    if (baseTitle.isNotBlank() && baseTitle != fileName) {
                        tryDeleteTarget(File(dir, baseTitle))
                    }
                    dir.listFiles()?.forEach { child ->
                        if (child.isDirectory) {
                            tryDeleteTarget(File(child, fileName))
                        }
                    }
                }

                Pair(deletedAny, failedAny)
            }

            var serverDeleted = false
            if (!currentIsOffline) {
                val res = TvApp.instance.torrentRepository.deleteFile(fileName)
                serverDeleted = res is AppResult.Success
            }

            // Immediately remove from in-memory UI lists if deleted (or not failed locally)
            if (!localFailed) {
                storageFiles = storageFiles.filterNot {
                    it.name == fileName || (filePath != null && it.path == filePath)
                }
                availableMovies = availableMovies.filterNot { it.name == fileName }
            }
            refreshDashboard()

            val msg = when {
                localFailed && !localDeleted -> "⚠ Could not delete from drive (read-only / permission denied): $fileName"
                localDeleted || serverDeleted -> "🗑 Deleted: $fileName"
                currentIsOffline -> "⚠ File not found on drive: $fileName"
                else -> "⚠ Could not delete: $fileName"
            }
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val playMedia = { streamUrl: String, title: String, startPosSec: Long ->
        val resolvedUrl = if (isLiteTailscale && useTailscaleVpn) {
            TailscaleProvider.rewriteStreamUrl(streamUrl)
        } else {
            streamUrl
        }
        val effectiveStartSec = if (startPosSec > 0L) {
            startPosSec
        } else {
            val saved = continueWatching.find {
                it.streamUrl == resolvedUrl || it.streamUrl == streamUrl || it.title.equals(title, ignoreCase = true)
            }
            if (saved != null && saved.positionSeconds > 5L) saved.positionSeconds else 0L
        }
        val intent = Intent(context, TvPlaybackActivity::class.java).apply {
            putExtra(TvPlaybackActivity.EXTRA_STREAM_URL, resolvedUrl)
            putExtra(TvPlaybackActivity.EXTRA_TITLE, title)
            putExtra(TvPlaybackActivity.EXTRA_START_POS, effectiveStartSec * 1000)
        }
        context.startActivity(intent)
    }

    val queueReceivedFile: (String, Boolean) -> Unit = { fileName, autoTriggered ->
        if (autoTriggered && fileName in queuedFileNames) {
            // Already queued; skip duplicate auto-queue & toast
        } else {
        val lower = fileName.lowercase()
        val isVideo = lower.endsWith(".mp4") || lower.endsWith(".mkv") ||
            lower.endsWith(".avi") || lower.endsWith(".mov") ||
            lower.endsWith(".webm") || lower.endsWith(".m4v") || lower.endsWith(".ts")
        val localFile = File(tvReceiverServer.targetDirectory, fileName)

        if (!autoTriggered && isVideo && localFile.exists()) {
            playMedia(Uri.fromFile(localFile).toString(), fileName, 0L)
            Toast.makeText(context, "▶ Playing: $fileName", Toast.LENGTH_SHORT).show()
        } else {
            val updatedQueue = queuedFileNames + fileName
            queuedFileNames = updatedQueue
            prefs.edit().putStringSet("pref_offline_queued_files", updatedQueue).apply()

            if (currentIsOffline) {
                scope.launch {
                    val started = localTorrentEngine.startTorrentFile(localFile, localTorrentSaveDir)
                    if (started) {
                        Toast.makeText(context, "⬇ Downloading locally on TV: $fileName", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "⬇ Queued locally: $fileName", Toast.LENGTH_SHORT).show()
                    }
                    refreshDashboard()
                }
            } else {
                scope.launch {
                    var uploaded = false
                    if (localFile.exists()) {
                        TvApp.instance.fileTransferRepository.uploadFile(localFile).collect { res ->
                            if (res is AppResult.Success) uploaded = true
                        }
                    }
                    if (uploaded || !currentIsOffline) {
                        TvApp.instance.torrentRepository.startTorrent(file = fileName, downloadOnly = true)
                        refreshDashboard()
                    }
                }
                Toast.makeText(context, "⬇ Added to download queue: $fileName", Toast.LENGTH_SHORT).show()
            }
        }
    }
    }

    tvReceiverServer.onFileReceived = { receivedFile ->
        scope.launch(Dispatchers.Main) {
            receivedHistory = (listOf(receivedFile.name) + receivedHistory).distinct()
            Toast.makeText(context, "📥 Received: ${receivedFile.name}", Toast.LENGTH_LONG).show()
            if (currentAutoAdd) {
                queueReceivedFile(receivedFile.name, true)
            }
            refreshDashboard()
        }
    }

    // Configure and start embedded server when receiver screen, storage mode, or USB mount changes
    LaunchedEffect(isOfflineMode, currentDestination, effectiveTargetDir) {
        withContext(Dispatchers.IO) {
            tvReceiverServer.targetDirectory = effectiveTargetDir
            tvReceiverServer.start()
            if (tvReceiverServer.activePort > 0) {
                TailscaleProvider.startReceiverProxy(tvReceiverServer.activePort)
            }
        }
    }

    LaunchedEffect(storageMode, activeUsbDrive?.rootPath) {
        refreshDashboard()
    }

    DisposableEffect(Unit) {
        val usbReceiver = if (!isLiteTailscale) {
            object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    val action = intent?.action ?: return
                    usbMountVersion++
                    if (action == Intent.ACTION_MEDIA_MOUNTED && storageMode == Constants.STORAGE_MODE_USB) {
                        Toast.makeText(context, "💾 USB Drive detected — using USB storage", Toast.LENGTH_SHORT).show()
                    } else if (action == Intent.ACTION_MEDIA_UNMOUNTED || action == Intent.ACTION_MEDIA_EJECT || action == Intent.ACTION_MEDIA_REMOVED) {
                        Toast.makeText(context, "⏏ USB Drive disconnected", Toast.LENGTH_SHORT).show()
                    }
                    refreshDashboard()
                }
            }.also { receiver ->
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_MEDIA_MOUNTED)
                    addAction(Intent.ACTION_MEDIA_UNMOUNTED)
                    addAction(Intent.ACTION_MEDIA_EJECT)
                    addAction(Intent.ACTION_MEDIA_REMOVED)
                    addDataScheme("file")
                }
                context.registerReceiver(receiver, filter)
            }
        } else null
        onDispose {
            usbReceiver?.let { runCatching { context.unregisterReceiver(it) } }
            TailscaleProvider.stop(context)
            tvReceiverServer.stop()
            localTorrentEngine.stopSession()
        }
    }

    var showUrlDialog by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showAdBlockDialog by remember { mutableStateOf(false) }
    var showTailscaleDialog by remember { mutableStateOf(false) }

    // Polling and Database Observers
    val tailscaleStatus by TailscaleProvider.status.collectAsState()
    LaunchedEffect(useTailscaleVpn, tailscaleStatus.state, tailscaleStatus.localHttpPort, serverIp) {
        if (isLiteTailscale) {
            if (useTailscaleVpn && tailscaleStatus.state == "Connected" && tailscaleStatus.localHttpPort > 0) {
                ApiClient.updateServerAddress("127.0.0.1:${tailscaleStatus.localHttpPort}")
                TvApp.instance.fileTransferRepository.connectWebSocket()
                refreshDashboard()
            } else {
                ApiClient.updateServerAddress(serverIp)
                TvApp.instance.fileTransferRepository.connectWebSocket()
                refreshDashboard()
            }
        }
    }

    LaunchedEffect(Unit) {
        if (isLiteTailscale) {
            TvApp.instance.serverHealthTracker.setManualOffline(false)
        }
        delay(250)
        TailscaleProvider.init(context)
        if (currentIsOffline) {
            queuedFileNames.forEach { name ->
                val f = File(tvReceiverServer.targetDirectory, name)
                if (f.exists() && name.lowercase().endsWith(".torrent")) {
                    localTorrentEngine.startTorrentFile(f, localTorrentSaveDir)
                }
            }
        }
        refreshDashboard()
        TvApp.instance.fileTransferRepository.connectWebSocket()

        // Observe Continue Watching
        launch {
            TvApp.instance.mediaRepository.getContinueWatching().collect { list ->
                continueWatching = list
            }
        }

        // Observe WebSocket incoming files
        launch {
            TvApp.instance.fileTransferRepository.webSocketEvents.collect { event ->
                if (event is WebSocketEvent.FileUploadComplete) {
                    receivedHistory = (listOf(event.filename) + receivedHistory).distinct()
                    if (currentAutoAdd) {
                        queueReceivedFile(event.filename, true)
                    }
                    refreshDashboard()
                }
            }
        }

        // Periodic 3s poll
        launch {
            while (isActive) {
                delay(3000)
                if (!isLiteTailscale) {
                    val nowHasUsb = LocalMediaScanner.getWritableUsbDirectory(context) != null
                    if (nowHasUsb != (writableUsbDir != null)) {
                        usbMountVersion++
                    }
                }
                refreshDashboard()
            }
        }
    }

    val offlineQueuedItems = remember(queuedFileNames, downloadingMovies, localBtDownloads, availableMovies, isOfflineMode, isUsingUsb) {
        val activeNames = (downloadingMovies.map { it.name } + localBtDownloads.map { it.name } + availableMovies.map { it.name }).toSet()
        queuedFileNames.filter { it !in activeNames }.map { name ->
            DownloadItem(
                id = "offline_queue_$name",
                name = name,
                cleanTitle = name.substringBeforeLast('.'),
                status = if (isOfflineMode) "Queued (Offline)" else "Queued",
                progress = 0.0,
                isDownloading = true,
                storageSource = if (isUsingUsb) StorageSource.USB_DRIVE else StorageSource.LOCAL_STORAGE
            )
        }
    }
    val mergedDownloadingMovies = remember(downloadingMovies, localBtDownloads, offlineQueuedItems) {
        (downloadingMovies + localBtDownloads + offlineQueuedItems).distinctBy { it.name }
    }

    Box(modifier = Modifier.fillMaxSize().background(TvBackground)) {
        Column(modifier = Modifier.fillMaxSize()) {
            TvHeaderBar(
                currentDestination = currentDestination,
                onSelectDestination = { currentDestination = it },
                isServerOnline = !isOfflineMode,
                homeTabFocusRequester = homeTabFocusRequester,
                heroFocusRequester = if (currentDestination == TvDestination.Home) heroButtonFocusRequester else null,
                onOpenTailscaleDialog = { showTailscaleDialog = true },
                onOpenSettings = { showSettingsDialog = true }
            )

            Box(modifier = Modifier.weight(1f)) {
                when (currentDestination) {
                    TvDestination.Home -> TvHomeScreen(
                        featuredMovie = availableMovies.firstOrNull(),
                        continueWatching = continueWatching,
                        availableMovies = availableMovies,
                        serverIp = serverIp,
                        onNavigate = { currentDestination = it },
                        onPlayMedia = { url, title, pos -> playMedia(url, title, pos) },
                        heroFocusRequester = heroButtonFocusRequester,
                        homeTabFocusRequester = homeTabFocusRequester
                    )

                    TvDestination.Player -> TvPlayerHubScreen(
                        availableMovies = availableMovies,
                        currentlyDownloading = mergedDownloadingMovies,
                        onPlayMovie = { url, title -> playMedia(url, title, 0L) },
                        onPlayEpisode = { item, ep ->
                            if (item.id.startsWith("local_bt_")) {
                                val localUri = localTorrentEngine.getLocalPlayableUri(item.name, ep.index)
                                if (localUri != null) {
                                    playMedia(localUri, ep.name.ifBlank { item.cleanTitle }, 0L)
                                } else {
                                    Toast.makeText(context, "Preparing local stream...", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                val rawUrl = ep.streamUrl.takeIf { it.isNotBlank() }
                                    ?: "http://$serverIp:${Constants.DEFAULT_TORRENT_STREAM_PORT}/${ep.index}"
                                val epTitle = ep.name.ifBlank { "${item.cleanTitle} - Episode ${ep.index + 1}" }
                                playMedia(rawUrl, epTitle, 0L)
                                scope.launch {
                                    TvApp.instance.torrentRepository.startTorrent(
                                        file = item.name,
                                        fileIdx = ep.index,
                                        episode = ep.name
                                    )
                                    refreshDashboard()
                                }
                            }
                        },
                        onPrioritize = { fileName ->
                            val dlItem = mergedDownloadingMovies.find { it.name == fileName }
                            val localFile = File(tvReceiverServer.targetDirectory, fileName)
                            val lower = fileName.lowercase()
                            val isVideo = lower.endsWith(".mp4") || lower.endsWith(".mkv") ||
                                lower.endsWith(".avi") || lower.endsWith(".mov") ||
                                lower.endsWith(".webm") || lower.endsWith(".m4v") || lower.endsWith(".ts")

                            if (dlItem?.id?.startsWith("local_bt_") == true) {
                                val localUri = localTorrentEngine.getLocalPlayableUri(fileName)
                                if (localUri != null) {
                                    playMedia(localUri, dlItem.cleanTitle, 0L)
                                } else {
                                    Toast.makeText(context, "Downloading first pieces locally... try again in a few seconds", Toast.LENGTH_SHORT).show()
                                }
                            } else if (dlItem?.id?.startsWith("offline_queue_") == true) {
                                if (isVideo && localFile.exists()) {
                                    playMedia(Uri.fromFile(localFile).toString(), dlItem.cleanTitle, 0L)
                                } else if (currentIsOffline && localFile.exists()) {
                                    scope.launch {
                                        val started = localTorrentEngine.startTorrentFile(localFile, localTorrentSaveDir)
                                        if (started) {
                                            val localUri = localTorrentEngine.getLocalPlayableUri(fileName)
                                            refreshDashboard()
                                            if (localUri != null) {
                                                playMedia(localUri, dlItem.cleanTitle, 0L)
                                            } else {
                                                Toast.makeText(context, "⬇ Started local TV download: $fileName", Toast.LENGTH_SHORT).show()
                                            }
                                        } else {
                                            Toast.makeText(context, "Could not start local torrent: $fileName", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                } else {
                                    scope.launch {
                                        if (localFile.exists()) {
                                            TvApp.instance.fileTransferRepository.uploadFile(localFile).collect { }
                                        }
                                        val startRes = TvApp.instance.torrentRepository.startTorrent(file = fileName, downloadOnly = false)
                                        if (startRes is AppResult.Success) {
                                            refreshDashboard()
                                            playMedia("http://$serverIp:${Constants.DEFAULT_TORRENT_STREAM_PORT}/0", dlItem.cleanTitle, 0L)
                                        } else {
                                            Toast.makeText(context, "Server unreachable — connect Companion Server to download/play .torrent", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                            } else {
                                val rawUrl = dlItem?.streamUrl?.takeIf { it.isNotBlank() }
                                    ?: "http://$serverIp:${Constants.DEFAULT_TORRENT_STREAM_PORT}/0"
                                val playUrl = if (rawUrl.endsWith(":8889") || rawUrl.endsWith(":8889/")) {
                                    rawUrl.trimEnd('/') + "/0"
                                } else {
                                    rawUrl
                                }
                                playMedia(playUrl, dlItem?.cleanTitle ?: fileName, 0L)
                                scope.launch {
                                    TvApp.instance.torrentRepository.prioritize(fileName)
                                    refreshDashboard()
                                }
                            }
                        },
                        onCancel = { fileName ->
                            localTorrentEngine.cancelTorrent(fileName)
                            val updatedQueue = queuedFileNames - fileName
                            queuedFileNames = updatedQueue
                            prefs.edit().putStringSet("pref_offline_queued_files", updatedQueue).apply()
                            if (!currentIsOffline) {
                                scope.launch {
                                    TvApp.instance.torrentRepository.stopTorrent()
                                    refreshDashboard()
                                }
                            } else {
                                refreshDashboard()
                            }
                            Toast.makeText(context, "⏹ Cancelled: $fileName", Toast.LENGTH_SHORT).show()
                        },
                        onSetLowPriority = { fileName ->
                            scope.launch {
                                TvApp.instance.torrentRepository.setLowPriority(fileName)
                                refreshDashboard()
                            }
                        },
                        onSetNormalPriority = { fileName ->
                            scope.launch {
                                TvApp.instance.torrentRepository.setNormalPriority(fileName)
                                refreshDashboard()
                            }
                        },
                        onDelete = { fileName ->
                            deleteMediaEverywhere(fileName, null)
                        },
                        onRefresh = { refreshDashboard() },
                        onOpenUrlDialog = { showUrlDialog = true },
                        onOpenStorageDialog = { currentDestination = TvDestination.FileManager },
                        onOpenSettingsDialog = { showSettingsDialog = true }
                    )

                    TvDestination.Receiver -> {
                        val receiverServerHost = if (isLiteTailscale && useTailscaleVpn) {
                            tailscaleStatus.remoteHost.ifBlank { TailscaleProvider.getSavedRemoteHost(context) }
                        } else {
                            serverIp
                        }
                        val receiverLocalIp = if (isLiteTailscale && useTailscaleVpn && tailscaleStatus.selfIp.isNotBlank()) {
                            tailscaleStatus.selfIp
                        } else {
                            localIp
                        }
                        TvReceiverScreen(
                            serverIp = receiverServerHost,
                            localIp = receiverLocalIp,
                            receiverPort = tvReceiverServer.activePort,
                            isOfflineMode = isOfflineMode,
                            storageTarget = when {
                                isLiteTailscale && useTailscaleVpn -> "Tailscale VPN ($receiverServerHost)"
                                isLiteTailscale -> "Local Server ($serverIp)"
                                isUsingUsb -> if (!usbLabel.isNullOrBlank()) "USB Drive ($usbLabel)" else "USB Drive"
                                storageMode == Constants.STORAGE_MODE_USB -> "TV Flash (No USB)"
                                storageMode == Constants.STORAGE_MODE_LOCAL -> "TV Flash"
                                else -> "Companion Server"
                            },
                        isUsbSelected = storageMode == Constants.STORAGE_MODE_USB,
                        availableUsbDrives = availableUsbDrives,
                        selectedUsbPath = activeUsbDrive?.rootPath,
                        onSelectUsbDrive = { drive ->
                            storageMode = Constants.STORAGE_MODE_USB
                            selectedUsbPath = drive.rootPath
                            prefs.edit()
                                .putString(Constants.PREF_KEY_STORAGE_MODE, Constants.STORAGE_MODE_USB)
                                .putString("pref_selected_usb_path", drive.rootPath)
                                .apply()
                            Toast.makeText(context, "💾 Selected USB: ${drive.label}", Toast.LENGTH_SHORT).show()
                        },
                        receivedFiles = receivedHistory,
                        queuedFiles = queuedFileNames,
                        onClearHistory = { receivedHistory = emptyList() },
                        onToggleStorageTarget = {
                            val nextMode = if (storageMode == Constants.STORAGE_MODE_USB) Constants.STORAGE_MODE_LOCAL else Constants.STORAGE_MODE_USB
                            storageMode = nextMode
                            prefs.edit().putString(Constants.PREF_KEY_STORAGE_MODE, nextMode).apply()
                            usbMountVersion++
                        },
                        onSelectReceivedFile = { fileName ->
                            queueReceivedFile(fileName, false)
                        },
                        onOpenSettings = { showSettingsDialog = true }
                        )
                    }

                    TvDestination.FileManager -> TvFileManagerScreen(
                        files = storageFiles,
                        onPlayMedia = { url, title -> playMedia(url, title, 0L) },
                        onDeleteFile = { fileNode ->
                            deleteMediaEverywhere(fileNode.name, fileNode.path)
                        },
                        onRefresh = {
                            usbMountVersion++
                            refreshDashboard()
                        },
                        storageSummary = when (storageMode) {
                            Constants.STORAGE_MODE_SERVER -> "Target: Companion Server ($serverIp) • /downloads"
                            Constants.STORAGE_MODE_USB -> if (isUsingUsb) {
                                "Target: USB Drive (${usbLabel ?: "USB"}) • ${effectiveTargetDir.absolutePath}"
                            } else {
                                "Target: TV Flash (No USB) • ${effectiveTargetDir.absolutePath}"
                            }
                            else -> "Target: TV Flash • ${effectiveTargetDir.absolutePath}"
                        }
                    )
                }
            }
        }

        // Dialogs
        if (showUrlDialog) {
            TvUrlStreamDialog(
                onDismiss = { showUrlDialog = false },
                onSubmit = { url ->
                    scope.launch {
                        if (url.startsWith("magnet:", ignoreCase = true)) {
                            TvApp.instance.torrentRepository.startTorrent(magnet = url)
                        } else {
                            TvApp.instance.torrentRepository.startTorrent(file = url)
                        }
                        refreshDashboard()
                    }
                    showUrlDialog = false
                }
            )
        }

        if (showSettingsDialog) {
            TvSettingsDialog(
                currentServerIp = serverIp,
                currentStorageMode = storageMode,
                currentManualOffline = manualOffline,
                currentAutoAddToQueue = autoAddToQueue,
                currentUseTailscaleVpn = useTailscaleVpn,
                availableUsbDrives = availableUsbDrives,
                currentSelectedUsbPath = activeUsbDrive?.rootPath ?: selectedUsbPath,
                onSaveServerIp = { newIp ->
                    serverIp = newIp
                    prefs.edit().putString(Constants.PREF_KEY_SERVER_IP, newIp).apply()
                    if (!isLiteTailscale || !useTailscaleVpn) {
                        ApiClient.updateServerAddress(newIp)
                    }
                },
                onSaveStorageMode = { newMode ->
                    storageMode = newMode
                    prefs.edit().putString(Constants.PREF_KEY_STORAGE_MODE, newMode).apply()
                },
                onSaveSelectedUsbPath = { newPath ->
                    selectedUsbPath = newPath
                    prefs.edit().putString("pref_selected_usb_path", newPath).apply()
                },
                onSaveManualOffline = { enabled ->
                    prefs.edit().putBoolean("pref_manual_offline_mode", enabled).apply()
                    TvApp.instance.serverHealthTracker.setManualOffline(enabled)
                    refreshDashboard()
                },
                onSaveAutoAddToQueue = { enabled ->
                    autoAddToQueue = enabled
                    prefs.edit().putBoolean("pref_auto_add_received_queue", enabled).apply()
                },
                onSaveUseTailscaleVpn = { useVpn ->
                    useTailscaleVpn = useVpn
                    prefs.edit().putBoolean("pref_use_tailscale_vpn", useVpn).apply()
                },
                onOpenTailscaleDialog = { showTailscaleDialog = true },
                onDismiss = { showSettingsDialog = false }
            )
        }

        if (showAdBlockDialog) {
            TvAdBlockGuideDialog(
                onDismiss = { showAdBlockDialog = false }
            )
        }

        if (showTailscaleDialog && TailscaleProvider.isAvailable) {
            TailscaleProvider.TailscaleDialog(
                currentServerIp = serverIp,
                onApplyServerAddress = { newAddr ->
                    serverIp = newAddr
                    prefs.edit().putString(Constants.PREF_KEY_SERVER_IP, newAddr).apply()
                    ApiClient.updateServerAddress(newAddr)
                    refreshDashboard()
                },
                onDismiss = { showTailscaleDialog = false }
            )
        }
    }
}
