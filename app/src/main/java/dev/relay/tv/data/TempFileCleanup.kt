package dev.relay.tv.data

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * Measures on-device storage breakdown and safely sweeps temporary/staging files
 * without ever touching persisted user data, library snapshots, or active downloads.
 */
object TempFileCleanup {

    data class StorageBreakdown(
        val apkBytes: Long,
        val appApkBytes: Long,
        val artworkBytes: Long,
        val metadataBytes: Long,
        val catalogBytes: Long,
        val guideBytes: Long,
        val timeshiftBytes: Long,
        val tempBytes: Long,
        val downloadBytes: Long,
        val cacheBudgetBytes: Long,
        val ramUsedMb: Long,
        val ramTotalMb: Long,
    )

    fun measure(context: Context, downloadBytes: Long, cacheBudgetBytes: Long): StorageBreakdown {
        val cacheDir = context.cacheDir
        val filesDir = context.filesDir

        val apkBytes = dirBytes(File(cacheDir, "updates"))
        val appApkBytes = runCatching { File(context.applicationInfo.sourceDir).length() }.getOrDefault(0L)
        val artworkBytes = dirBytes(File(cacheDir, "images"))
        val metadataBytes = dirBytes(File(cacheDir, "tmdb")) + dirBytes(File(cacheDir, "lists"))

        val catalogDir = File(filesDir, "catalog")
        val catalogStagingFiles = File(catalogDir, "staging")
        val catalogStagingCache = File(cacheDir, "catalog/staging")
        val catalogStagingBytes = dirBytes(catalogStagingFiles) + dirBytes(catalogStagingCache)
        val catalogTmpBytes = tmpBytes(catalogDir)
        val catalogBytes = (dirBytes(catalogDir) - dirBytes(catalogStagingFiles) - catalogTmpBytes).coerceAtLeast(0L)

        val guideBytes = File(filesDir, "xmltv.json").let { if (it.isFile) it.length() else 0L }
        val timeshiftBytes = dirBytes(File(cacheDir, "timeshift"))

        val subsBytes = dirBytes(File(cacheDir, "subs"))
        val shareBytes = dirBytes(File(cacheDir, "share"))
        val deletedDirsBytes = filesDir.listFiles()?.sumOf { f ->
            if (f.isDirectory && (f.name.startsWith("catalog_del_") || f.name.startsWith("learned_del_") || f.name.startsWith("meta_del_"))) {
                dirBytes(f)
            } else {
                0L
            }
        } ?: 0L
        val otherTmpBytes = tmpBytesExcluding(cacheDir, setOf("updates", "images", "timeshift", "subs", "share", "catalog")) +
            tmpBytesExcluding(filesDir, setOf("catalog", "sync-backups", "shared_prefs", "logs"))
        val tempBytes = catalogStagingBytes + catalogTmpBytes + subsBytes + shareBytes + deletedDirsBytes + otherTmpBytes

        val (ramUsedMb, ramTotalMb) = readRamMb(context)

        return StorageBreakdown(
            apkBytes = apkBytes,
            appApkBytes = appApkBytes,
            artworkBytes = artworkBytes,
            metadataBytes = metadataBytes,
            catalogBytes = catalogBytes,
            guideBytes = guideBytes,
            timeshiftBytes = timeshiftBytes,
            tempBytes = tempBytes,
            downloadBytes = downloadBytes,
            cacheBudgetBytes = cacheBudgetBytes,
            ramUsedMb = ramUsedMb,
            ramTotalMb = ramTotalMb,
        )
    }

    fun clean(
        cacheDir: File,
        filesDir: File,
        catalogLoading: Boolean = false,
        updaterBusy: Boolean = false,
        activeTimeshiftDir: File? = null,
        clearLogsShare: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        var freed = 0L

        if (!updaterBusy) {
            freed += deleteTree(File(cacheDir, "updates"))
        }

        if (!catalogLoading) {
            freed += deleteTree(File(cacheDir, "catalog/staging"))
            freed += deleteTree(File(filesDir, "catalog/staging"))
            filesDir.listFiles()?.forEach { f ->
                if (f.isDirectory && (f.name.startsWith("catalog_del_") || f.name.startsWith("learned_del_") || f.name.startsWith("meta_del_"))) {
                    freed += deleteTree(f)
                }
            }
        }

        val tsRoot = File(cacheDir, "timeshift")
        val activeCanonical = runCatching { activeTimeshiftDir?.canonicalPath }.getOrNull()
        tsRoot.listFiles()?.forEach { child ->
            val childCanonical = runCatching { child.canonicalPath }.getOrNull()
            if (activeCanonical == null || childCanonical != activeCanonical) {
                freed += deleteTree(child)
            }
        }

        val subsDir = File(cacheDir, "subs")
        subsDir.listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".tmp") || nowMs - f.lastModified() > SUBS_TTL_MS)) {
                val len = f.length()
                if (f.delete()) freed += len
            }
        }

        val shareDir = File(cacheDir, "share")
        if (clearLogsShare) {
            freed += deleteTree(shareDir)
        } else {
            shareDir.listFiles()?.forEach { f ->
                if (f.isFile && nowMs - f.lastModified() > SHARE_TTL_MS) {
                    val len = f.length()
                    if (f.delete()) freed += len
                }
            }
        }

        freed += sweepTmpFiles(cacheDir, catalogLoading = false)
        freed += sweepTmpFiles(filesDir, catalogLoading = catalogLoading)

        return freed
    }

    private fun sweepTmpFiles(root: File, catalogLoading: Boolean): Long {
        if (!root.exists()) return 0L
        var freed = 0L
        root.listFiles()?.forEach { f ->
            if (isProtected(f)) return@forEach
            if (f.isDirectory) {
                if (catalogLoading && f.name == "catalog") return@forEach
                freed += sweepTmpFiles(f, catalogLoading)
            } else if (f.isFile && f.name.endsWith(".tmp")) {
                val len = f.length()
                if (f.delete()) freed += len
            }
        }
        return freed
    }

    private fun isProtected(f: File): Boolean {
        val name = f.name
        if (name in PROTECTED_NAMES || name == "watchnext") return true
        if (name.endsWith(".tmp") && (name.contains(".json.") || name.endsWith(".json.gz.tmp") ||
                name == "library.snap.tmp" || name == "crash.tmp")) return true
        if (name.endsWith(".part") || name.endsWith(".json.gz")) return true
        if (name.startsWith("learned_") && name.endsWith(".json")) return true
        return false
    }

    private fun deleteTree(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) {
            if (isProtected(f)) return 0L
            val len = f.length()
            return if (f.delete()) len else 0L
        }
        var freed = 0L
        f.listFiles()?.forEach { child -> freed += deleteTree(child) }
        if (!isProtected(f)) f.delete()
        return freed
    }

    private fun dirBytes(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirBytes(it) } ?: 0L
    }

    private fun tmpBytes(f: File): Long {
        if (!f.exists()) return 0L
        if (isProtected(f)) return 0L
        if (f.isFile) return if (f.name.endsWith(".tmp")) f.length() else 0L
        return f.listFiles()?.sumOf { tmpBytes(it) } ?: 0L
    }

    private fun tmpBytesExcluding(root: File, excludedTopDirs: Set<String>): Long {
        if (!root.isDirectory) return 0L
        return root.listFiles()?.sumOf { child ->
            if (child.isDirectory && child.name in excludedTopDirs) 0L else tmpBytes(child)
        } ?: 0L
    }

    private fun readRamMb(context: Context): Pair<Long, Long> {
        return try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                val total = mi.totalMem / 1_048_576L
                val used = ((mi.totalMem - mi.availMem).coerceAtLeast(0L)) / 1_048_576L
                used to total
            } else {
                fallbackRamMb()
            }
        } catch (_: Exception) {
            fallbackRamMb()
        }
    }

    private fun fallbackRamMb(): Pair<Long, Long> {
        val rt = Runtime.getRuntime()
        val total = rt.totalMemory() / 1_048_576L
        val used = ((rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L)) / 1_048_576L
        return used to total
    }

    private const val SUBS_TTL_MS = 24L * 3_600_000L
    private const val SHARE_TTL_MS = 3_600_000L
    private val PROTECTED_NAMES = setOf(
        "downloads.json",
        "shared_prefs",
        "library.snap",
        "xmltv.json",
        "ratings.json",
        "sync-state.json",
        "sync-backups",
    )
}
