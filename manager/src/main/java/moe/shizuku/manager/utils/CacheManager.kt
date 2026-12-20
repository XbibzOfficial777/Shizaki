package moe.shizuku.manager.utils

import android.content.Context
import android.webkit.WebView
import moe.shizuku.manager.module.AdbModuleManager
import java.io.File

/**
 * What Shizaki caches, how big it is, and how it is cleared.
 *
 * The caches are: the app cache directory (downloaded update APKs and `.part` files,
 * package-inspect copies, contributor avatars, the patcher working folder, a shared-log
 * copy), the external cache directory, the module WebUI WebView cache, the shared module
 * scratch folder (`adb_modules/cache`, the `TMPDIR` compat modules are given), module
 * logs, the diagnostic log, and the updater's in-memory release list with its ETag.
 *
 * Clearing never touches installed modules, their `.config`, settings, or grants: only
 * the places above, which are all re-created on demand. Sizes are measured from disk so
 * the settings screen shows real numbers before and after, not estimates.
 */
object CacheManager {

    /** One clearable cache and its measured size. */
    data class Entry(val id: String, val bytes: Long)

    /** Files older than this in the app cache are trimmed automatically at start. */
    const val AUTO_TRIM_AGE_MS = 7L * 24 * 60 * 60 * 1000

    /** The app cache is trimmed back under this at start, oldest first. */
    const val AUTO_TRIM_CAP_BYTES = 64L * 1024 * 1024

    fun entries(context: Context): List<Entry> = listOf(
        Entry(ID_APP, directorySize(context.cacheDir)),
        Entry(ID_EXTERNAL, directorySize(context.externalCacheDir)),
        Entry(ID_MODULE_SCRATCH, directorySize(moduleScratchDir(context))),
        Entry(ID_MODULE_LOGS, moduleLogsSize(context)),
        Entry(ID_DIAG_LOG, Diag.fileSize(context)),
    )

    fun totalBytes(context: Context): Long = entries(context).sumOf { it.bytes }

    /**
     * Clears every cache above and returns the measured size afterwards. The WebView
     * cache is cleared through the WebView itself (its files are not ours to delete
     * under it); module WebUI local storage is left alone, because a module may keep
     * its settings there and that is data, not cache.
     */
    fun clearAll(context: Context): Long {
        // An in-flight update download keeps its file; cleanupDownloads already
        // refuses to run then, and the rest of the cache is still clearable.
        UpdateHelper.cleanupDownloads()
        clearDirectory(context.cacheDir)
        clearDirectory(context.externalCacheDir)
        clearDirectory(moduleScratchDir(context))
        clearModuleLogs(context)
        Diag.clear()
        UpdateHelper.clearReleaseCache()
        runCatching { WebView(context).clearCache(true) }
        return totalBytes(context)
    }

    /**
     * The automatic bound: at app start, app-cache files older than [AUTO_TRIM_AGE_MS]
     * go, and if what remains is still over [AUTO_TRIM_CAP_BYTES] the oldest go first
     * until it fits. Downloaded update APKs are not exempt from age, only from being
     * pulled from under an in-flight download, which [UpdateHelper.cleanupDownloads]
     * already guards.
     */
    fun autoTrim(context: Context, now: Long = System.currentTimeMillis()) {
        trimDirectory(context.cacheDir, now)
        runCatching { sweepLeftovers(context, now) }
    }

    /**
     * The leftovers no screen shows: module install staging/trash and kept install zips
     * older than an hour (a live install is minutes old), logcat captures beyond
     * [LOGCAT_CAP_BYTES] total, exported logs beyond the newest [EXPORT_KEEP], and
     * contributor avatars beyond [AVATAR_CAP_BYTES]. All oldest first, all re-creatable.
     */
    internal fun sweepLeftovers(context: Context, now: Long) {
        val root = AdbModuleManager.modulesRoot(context)
        root.listFiles()?.forEach { file ->
            val leftover = file.name == ".installing" ||
                file.name.startsWith(".replaced-") ||
                (file.parentFile == File(root, "cache") && file.name.endsWith("-install.zip"))
            if (leftover && now - file.lastModified() > LEFTOVER_AGE_MS) {
                file.deleteRecursively()
            }
        }
        File(root, "cache").listFiles()
            ?.filter { it.name.endsWith("-install.zip") && now - it.lastModified() > LEFTOVER_AGE_MS }
            ?.forEach { it.delete() }

        val external = context.getExternalFilesDir(null) ?: context.filesDir
        trimToCap(File(external, "logcat"), LOGCAT_CAP_BYTES)
        external.listFiles()
            ?.filter { it.name.startsWith("shizuku-log-") && it.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(EXPORT_KEEP)
            ?.forEach { it.delete() }
        trimToCap(File(context.cacheDir, "contributor-avatars"), AVATAR_CAP_BYTES)
    }

    internal fun trimToCap(directory: File, capBytes: Long) {
        val files = directory.listFiles()?.filter { it.isFile }
            ?.sortedBy { it.lastModified() }?.toMutableList() ?: return
        var total = files.sumOf { it.length() }
        while (total > capBytes && files.isNotEmpty()) {
            val oldest = files.removeAt(0)
            total -= oldest.length()
            oldest.delete()
        }
    }

    internal fun trimDirectory(directory: File, now: Long) {
        runCatching {
            val files = directory.walkTopDown().filter { it.isFile }.toList()
            files.filter { now - it.lastModified() > AUTO_TRIM_AGE_MS }
                .forEach { it.delete() }
            var remaining = files.filter { it.exists() }.sortedBy { it.lastModified() }
            var total = remaining.sumOf { it.length() }
            while (total > AUTO_TRIM_CAP_BYTES && remaining.isNotEmpty()) {
                val oldest = remaining.first()
                total -= oldest.length()
                oldest.delete()
                remaining = remaining.drop(1)
            }
        }
    }

    /** A measured size as a person reads it: B, KB, MB or GB, one decimal. */
    fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 ->
            String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024))
        else -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024))
    }

    internal fun directorySize(directory: File?): Long =
        directory?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    internal fun clearDirectory(directory: File?) {
        directory?.listFiles()?.forEach { it.deleteRecursively() }
    }

    private fun moduleScratchDir(context: Context): File =
        File(AdbModuleManager.modulesRoot(context), "cache")

    private fun moduleLogDirs(context: Context): List<File> =
        AdbModuleManager.modulesRoot(context).listFiles()
            ?.filter { it.isDirectory }
            ?.map { File(it, "logs") }
            .orEmpty()

    private fun moduleLogsSize(context: Context): Long =
        moduleLogDirs(context).sumOf { directorySize(it) }

    private fun clearModuleLogs(context: Context) {
        moduleLogDirs(context).forEach { clearDirectory(it) }
    }

    const val LEFTOVER_AGE_MS = 60L * 60 * 1000
    const val LOGCAT_CAP_BYTES = 100L * 1024 * 1024
    const val AVATAR_CAP_BYTES = 20L * 1024 * 1024
    const val EXPORT_KEEP = 10

    const val ID_APP = "app"
    const val ID_EXTERNAL = "external"
    const val ID_MODULE_SCRATCH = "module-scratch"
    const val ID_MODULE_LOGS = "module-logs"
    const val ID_DIAG_LOG = "diag-log"
}
