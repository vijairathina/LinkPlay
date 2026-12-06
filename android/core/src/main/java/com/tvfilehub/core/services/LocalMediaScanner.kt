package com.tvfilehub.core.services

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import com.tvfilehub.core.common.ByteFormatter
import com.tvfilehub.core.common.Constants
import com.tvfilehub.core.common.cleanMediaTitle
import com.tvfilehub.core.models.DownloadItem
import com.tvfilehub.core.models.StorageSource
import java.io.File
import java.util.Locale

data class UsbDriveInfo(
    val id: String,
    val label: String,
    val rootPath: String,
    val writableDir: File,
    val freeBytes: Long,
    val totalBytes: Long
) {
    val freeFormatted: String get() = ByteFormatter.format(freeBytes)
    val totalFormatted: String get() = ByteFormatter.format(totalBytes)
}

object LocalMediaScanner {

    private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "avi", "webm", "mov", "ts", "flv", "m4v")

    fun getLocalMoviesDirectory(context: Context): File {
        val moviesDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: File(context.filesDir, "movies")
        val linkPlayDir = File(moviesDir, "LinkPlay")
        if (!linkPlayDir.exists()) {
            linkPlayDir.mkdirs()
        }
        return linkPlayDir
    }

    private fun ensureWritableDir(dir: File?): File? {
        if (dir == null) return null
        return try {
            if (!dir.exists()) dir.mkdirs()
            if (dir.exists() && dir.isDirectory && dir.canWrite()) dir else null
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveVolumeRoot(dir: File): File {
        val path = dir.absolutePath
        val idx = path.indexOf("/Android/data/")
        return if (idx > 0) File(path.substring(0, idx)) else dir
    }

    private fun readSpace(dir: File): Pair<Long, Long> {
        return try {
            val stat = StatFs(dir.absolutePath)
            Pair(stat.availableBytes, stat.totalBytes)
        } catch (_: Exception) {
            Pair(dir.usableSpace, dir.totalSpace)
        }
    }

    /**
     * Enumerates all mounted, writable USB / removable drives on the device.
     */
    fun getAvailableUsbDrives(context: Context): List<UsbDriveInfo> {
        val drives = linkedMapOf<String, UsbDriveInfo>()
        try {
            val volumeLabels = mutableMapOf<String, String>()
            val sm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.getSystemService(StorageManager::class.java)
            } else null

            // 1. StorageManager removable volumes (gives friendly labels and API 30+ root paths)
            if (sm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val allVols = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { sm.storageVolumesIncludingSharedProfiles }.getOrElse { sm.storageVolumes }
                } else {
                    sm.storageVolumes
                }
                Log.d("LocalMediaScanner", "StorageManager volumes count=${allVols.size}")
                allVols.forEach { vol ->
                    val dirPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) vol.directory?.absolutePath else null
                    Log.d(
                        "LocalMediaScanner",
                        "Vol desc=${vol.getDescription(context)} uuid=${vol.uuid} removable=${vol.isRemovable} primary=${vol.isPrimary} state=${vol.state} dir=$dirPath"
                    )
                    if (!vol.isPrimary && (vol.isRemovable || vol.uuid != null) && vol.state == Environment.MEDIA_MOUNTED) {
                        val root = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) vol.directory else null
                        val label = vol.getDescription(context)?.takeIf { it.isNotBlank() }
                            ?: root?.name
                            ?: vol.uuid
                            ?: "USB Drive"
                        val candidateRoots = buildList {
                            if (root != null) add(root)
                            vol.uuid?.let { uuid ->
                                add(File("/storage/$uuid"))
                                add(File("/mnt/media_rw/$uuid"))
                            }
                        }.distinctBy { it.absolutePath }

                        val writable = candidateRoots.firstNotNullOfOrNull { r ->
                            ensureWritableDir(File(r, "Android/data/${context.packageName}/files/LinkPlay"))
                                ?: ensureWritableDir(File(r, "LinkPlay"))
                                ?: ensureWritableDir(r)
                        }
                        val effectiveRoot = root ?: candidateRoots.firstOrNull { it.exists() } ?: File("/storage/${vol.uuid ?: label}")
                        val idKey = vol.uuid ?: effectiveRoot.absolutePath
                        if (writable != null) {
                            val (free, total) = readSpace(writable)
                            drives[effectiveRoot.absolutePath] = UsbDriveInfo(
                                id = idKey,
                                label = label,
                                rootPath = effectiveRoot.absolutePath,
                                writableDir = writable,
                                freeBytes = free,
                                totalBytes = total
                            )
                        } else {
                            // Still surface detected USB volume (e.g. read-only or OS-restricted mountFlags=0)
                            val fallbackDir = File(context.filesDir, "usb_fallback_$idKey").apply { mkdirs() }
                            val spaceTarget = candidateRoots.firstOrNull { it.exists() } ?: fallbackDir
                            val (free, total) = readSpace(spaceTarget)
                            drives[effectiveRoot.absolutePath] = UsbDriveInfo(
                                id = idKey,
                                label = "$label (Read-Only / OS Restricted)",
                                rootPath = effectiveRoot.absolutePath,
                                writableDir = fallbackDir,
                                freeBytes = free,
                                totalBytes = total
                            )
                        }
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching {
                    val volNames = MediaStore.getExternalVolumeNames(context)
                    Log.d("LocalMediaScanner", "MediaStore external volumes=$volNames")
                    volNames.filter { it != MediaStore.VOLUME_EXTERNAL_PRIMARY }.forEach { volName ->
                        val alreadyListed = drives.values.any {
                            it.id.equals(volName, ignoreCase = true) ||
                                it.rootPath.endsWith("/$volName", ignoreCase = true)
                        }
                        if (!alreadyListed) {
                            val storageCandidate = File("/storage/$volName")
                            val mntCandidate = File("/mnt/media_rw/$volName")
                            val writable = ensureWritableDir(File(storageCandidate, "Android/data/${context.packageName}/files/LinkPlay"))
                                ?: ensureWritableDir(File(storageCandidate, "LinkPlay"))
                                ?: ensureWritableDir(File(mntCandidate, "LinkPlay"))
                            val fallbackDir = writable ?: File(context.filesDir, "usb_fallback_$volName").apply { mkdirs() }
                            val label = if (writable != null) "USB ($volName)" else "USB ($volName • OS Restricted)"
                            val (free, total) = readSpace(writable ?: fallbackDir)
                            drives["/storage/$volName"] = UsbDriveInfo(
                                id = volName,
                                label = label,
                                rootPath = "/storage/$volName",
                                writableDir = fallbackDir,
                                freeBytes = free,
                                totalBytes = total
                            )
                        }
                    }
                }
            }

            // 2. ContextCompat.getExternalFilesDirs (secondary indices >= 1 or removable)
            val externalDirs = ContextCompat.getExternalFilesDirs(context, null)
            for (i in externalDirs.indices) {
                val dir = externalDirs[i] ?: continue
                val isRemovable = i > 0 || runCatching { Environment.isExternalStorageRemovable(dir) }.getOrDefault(false)
                if (!isRemovable) continue
                val root = resolveVolumeRoot(dir)
                if (drives.containsKey(root.absolutePath)) continue
                val writable = ensureWritableDir(File(dir, "LinkPlay")) ?: continue
                val label = volumeLabels[root.absolutePath] ?: root.name.ifBlank { "USB Drive" }
                val (free, total) = readSpace(writable)
                drives[root.absolutePath] = UsbDriveInfo(
                    id = root.absolutePath,
                    label = label,
                    rootPath = root.absolutePath,
                    writableDir = writable,
                    freeBytes = free,
                    totalBytes = total
                )
            }

            // 3. Fallback scan of /storage/* mounts
            val storageRoot = File("/storage")
            if (storageRoot.exists() && storageRoot.isDirectory) {
                storageRoot.listFiles()?.forEach { mount ->
                    if (mount.isDirectory && mount.name != "emulated" && mount.name != "self") {
                        if (!drives.containsKey(mount.absolutePath)) {
                            val writable = ensureWritableDir(File(mount, "Android/data/${context.packageName}/files/LinkPlay"))
                                ?: ensureWritableDir(File(mount, "LinkPlay"))
                            if (writable != null) {
                                val (free, total) = readSpace(writable)
                                drives[mount.absolutePath] = UsbDriveInfo(
                                    id = mount.absolutePath,
                                    label = volumeLabels[mount.absolutePath] ?: mount.name,
                                    rootPath = mount.absolutePath,
                                    writableDir = writable,
                                    freeBytes = free,
                                    totalBytes = total
                                )
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return drives.values.toList()
    }

    /**
     * Returns a writable app/LinkPlay directory on an inserted USB/removable drive, or null if none is mounted.
     */
    fun getWritableUsbDirectory(context: Context, preferredRootPath: String? = null): File? {
        val drives = getAvailableUsbDrives(context)
        if (drives.isEmpty()) return null
        if (!preferredRootPath.isNullOrBlank()) {
            val match = drives.firstOrNull {
                it.rootPath == preferredRootPath || it.writableDir.absolutePath == preferredRootPath
            }
            if (match != null) return match.writableDir
        }
        return drives.first().writableDir
    }

    fun getUsbVolumeLabel(context: Context, preferredRootPath: String? = null): String? {
        val drives = getAvailableUsbDrives(context)
        if (drives.isEmpty()) return null
        if (!preferredRootPath.isNullOrBlank()) {
            val match = drives.firstOrNull {
                it.rootPath == preferredRootPath || it.writableDir.absolutePath == preferredRootPath
            }
            if (match != null) return match.label
        }
        return drives.first().label
    }

    fun getActiveTorrentSaveDirectory(
        context: Context,
        storageMode: String,
        preferredRootPath: String? = null
    ): File {
        if (storageMode == Constants.STORAGE_MODE_USB) {
            val usbDir = getWritableUsbDirectory(context, preferredRootPath)
            if (usbDir != null) {
                ensureWritableDir(File(usbDir, "local_torrents"))?.let { return it }
            }
        }
        return File(context.filesDir, "local_torrents").apply { mkdirs() }
    }

    fun getMountedUsbDirectories(context: Context): List<File> {
        val usbDirs = mutableListOf<File>()
        try {
            getWritableUsbDirectory(context)?.let { usbDirs.add(it) }

            val externalDirs = ContextCompat.getExternalFilesDirs(context, null)
            for (i in externalDirs.indices) {
                val dir = externalDirs[i] ?: continue
                val isRemovable = i > 0 || runCatching { Environment.isExternalStorageRemovable(dir) }.getOrDefault(false)
                if (isRemovable) {
                    val usbLinkPlay = File(dir, "LinkPlay")
                    if (!usbLinkPlay.exists()) usbLinkPlay.mkdirs()
                    if (usbLinkPlay.exists()) usbDirs.add(usbLinkPlay)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val sm = context.getSystemService(StorageManager::class.java)
                sm?.storageVolumes?.forEach { vol ->
                    if (vol.isRemovable && vol.state == Environment.MEDIA_MOUNTED) {
                        vol.directory?.let { if (it.canRead()) usbDirs.add(it) }
                    }
                }
            }

            // Also check standard Android TV USB mounts in /storage/
            val storageRoot = File("/storage")
            if (storageRoot.exists() && storageRoot.isDirectory) {
                storageRoot.listFiles()?.forEach { mount ->
                    if (mount.isDirectory && mount.name != "emulated" && mount.name != "self") {
                        if (mount.canRead()) {
                            usbDirs.add(mount)
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return usbDirs.distinctBy { it.absolutePath }
    }

    fun isLocalMediaEnabled(context: Context): Boolean {
        return try {
            val prefs = context.getSharedPreferences("tvfilehub_prefs", Context.MODE_PRIVATE)
            prefs.getBoolean(Constants.PREF_KEY_SHOW_LOCAL_FILES, false) // Default OFF!
        } catch (_: Exception) {
            false
        }
    }

    fun scanAllMedia(context: Context, force: Boolean = false): List<DownloadItem> {
        if (!force && !isLocalMediaEnabled(context)) {
            return emptyList()
        }
        val items = mutableListOf<DownloadItem>()

        // 1. Scan Local App Directory
        val localDir = getLocalMoviesDirectory(context)
        scanDirectory(localDir, StorageSource.LOCAL_STORAGE, items)

        // 2. Scan Standard Public Download Directory (/sdcard/Download)
        try {
            val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (publicDownloads != null && publicDownloads.exists()) {
                scanDirectory(publicDownloads, StorageSource.LOCAL_STORAGE, items)
                val dlLinkPlay = File(publicDownloads, "LinkPlay")
                if (dlLinkPlay.exists()) scanDirectory(dlLinkPlay, StorageSource.LOCAL_STORAGE, items)
            }
        } catch (_: Exception) {}

        // 3. Scan Standard Public Movies Directory (/sdcard/Movies)
        try {
            val publicMovies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            if (publicMovies != null && publicMovies.exists()) {
                scanDirectory(publicMovies, StorageSource.LOCAL_STORAGE, items)
            }
        } catch (_: Exception) {}

        // 4. Scan USB Drives (for Android TV)
        val usbDirs = getMountedUsbDirectories(context)
        for (uDir in usbDirs) {
            scanDirectory(uDir, StorageSource.USB_DRIVE, items)
        }

        // 5. Query Android MediaStore for local videos & audios
        scanMediaStore(context, items)

        return items.distinctBy { it.localFilePath ?: it.streamUrl }.sortedByDescending { it.size }
    }

    private fun scanMediaStore(context: Context, outList: MutableList<DownloadItem>) {
        try {
            val projection = arrayOf(
                android.provider.MediaStore.Video.Media._ID,
                android.provider.MediaStore.Video.Media.DISPLAY_NAME,
                android.provider.MediaStore.Video.Media.SIZE,
                android.provider.MediaStore.Video.Media.DATA
            )
            val cursor = context.contentResolver.query(
                android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                "${android.provider.MediaStore.Video.Media.DATE_ADDED} DESC"
            )
            cursor?.use { c ->
                val idCol = c.getColumnIndex(android.provider.MediaStore.Video.Media._ID)
                val nameCol = c.getColumnIndex(android.provider.MediaStore.Video.Media.DISPLAY_NAME)
                val sizeCol = c.getColumnIndex(android.provider.MediaStore.Video.Media.SIZE)
                val dataCol = c.getColumnIndex(android.provider.MediaStore.Video.Media.DATA)
                while (c.moveToNext()) {
                    val id = if (idCol >= 0) c.getLong(idCol) else continue
                    val name = if (nameCol >= 0) c.getString(nameCol) ?: "Video" else "Video"
                    val size = if (sizeCol >= 0) c.getLong(sizeCol) else 0L
                    val path = if (dataCol >= 0) c.getString(dataCol) ?: "" else ""
                    val contentUri = android.content.ContentUris.withAppendedId(
                        android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id
                    )
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (VIDEO_EXTENSIONS.contains(ext) && size > 512 * 1024) {
                        outList.add(
                            DownloadItem(
                                id = "mediastore_$id",
                                name = name,
                                cleanTitle = name.cleanMediaTitle(),
                                size = size,
                                sizeFormatted = ByteFormatter.format(size),
                                priority = "Local",
                                priorityBadge = "Phone Media",
                                status = "Ready to Play",
                                progress = 100.0,
                                completed = true,
                                streamUrl = if (path.isNotBlank()) "file://$path" else contentUri.toString(),
                                storageSource = StorageSource.LOCAL_STORAGE,
                                localFilePath = path
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {}
    }

    private fun scanDirectory(dir: File, source: StorageSource, outList: MutableList<DownloadItem>) {
        if (!dir.exists() || !dir.isDirectory) return

        try {
            val files = dir.listFiles() ?: return
            for (file in files) {
                if (file.isFile) {
                    val ext = file.extension.lowercase(Locale.ROOT)
                    if (VIDEO_EXTENSIONS.contains(ext)) {
                        val sizeBytes = file.length()
                        val rawName = file.name
                        val clean = rawName.cleanMediaTitle()
                        val item = DownloadItem(
                            id = "local_${file.absolutePath.hashCode()}",
                            name = rawName,
                            cleanTitle = clean,
                            size = sizeBytes,
                            sizeFormatted = ByteFormatter.format(sizeBytes),
                            priority = "Local",
                            priorityBadge = source.label,
                            status = "Ready to Play",
                            progress = 100.0,
                            completed = true,
                            streamUrl = "file://${file.absolutePath}",
                            storageSource = source,
                            localFilePath = file.absolutePath
                        )
                        outList.add(item)
                    }
                } else if (file.isDirectory && !file.name.startsWith(".")) {
                    // One level deeper for folders
                    val subFiles = file.listFiles() ?: emptyArray()
                    for (sub in subFiles) {
                        if (sub.isFile) {
                            val ext = sub.extension.lowercase(Locale.ROOT)
                            if (VIDEO_EXTENSIONS.contains(ext)) {
                                val sizeBytes = sub.length()
                                val rawName = sub.name
                                val clean = rawName.cleanMediaTitle()
                                val item = DownloadItem(
                                    id = "local_${sub.absolutePath.hashCode()}",
                                    name = rawName,
                                    cleanTitle = clean,
                                    size = sizeBytes,
                                    sizeFormatted = ByteFormatter.format(sizeBytes),
                                    priority = "Local",
                                    priorityBadge = source.label,
                                    status = "Ready to Play",
                                    progress = 100.0,
                                    completed = true,
                                    streamUrl = "file://${sub.absolutePath}",
                                    storageSource = source,
                                    localFilePath = sub.absolutePath
                                )
                                outList.add(item)
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}
    }
}
