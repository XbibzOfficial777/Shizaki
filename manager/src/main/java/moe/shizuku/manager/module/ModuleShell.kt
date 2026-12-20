package moe.shizuku.manager.module

import android.content.Context
import java.io.File

/**
 * The shell module scripts run in: BusyBox ash, standalone, like AxManager and Magisk.
 *
 * This is not a preference. Modules written for that format use ash's bash-compatible
 * syntax - `function name() { ... }` is the one Stellar Tweaks' installer opens with -
 * and Android's system `sh` (mksh) rejects it with `syntax error: unexpected '('`
 * before any of the script runs. AxManager's answer, documented on axmanager.app and
 * visible in its source, is to ship Magisk's BusyBox binary and run every plugin
 * script in its ash with standalone mode on, so applets resolve inside BusyBox rather
 * than through PATH. Shizaki ships the same binary (Magisk v31.1, BusyBox 1.36.1.1,
 * GPL-2.0 - see THIRD_PARTY_NOTICES.md) as `libbusybox.so` per ABI, the way AxManager
 * carries it in its server's jniLibs, and wraps compat-format commands in it here.
 *
 * The path is learned from a [Context] (the extracted native library directory) and
 * remembered, because command lines are built in places that have a module but no
 * context. Until it is learned - or on a device whose ABI has no bundled binary -
 * commands run unwrapped in the system shell, exactly as before.
 */
object ModuleShell {

    @Volatile
    var busyboxPath: String? = null
        private set

    /** Learns where the bundled BusyBox lives. Called wherever a context is at hand. */
    fun learn(context: Context) {
        val candidate = File(context.applicationInfo.nativeLibraryDir, "libbusybox.so")
        if (candidate.isFile) busyboxPath = candidate.absolutePath
    }

    /**
     * [command] as BusyBox ash runs it, or unchanged when no BusyBox is known.
     *
     * The whole line is quoted into `ash -c`, environment prefix and all, so what the
     * approval dialog showed is byte for byte what ash parses. `ASH_STANDALONE=1` is
     * set on the outer line as well as inside the compat environment: standalone mode
     * is read when ash starts, and the outer shell is what starts it.
     */
    fun wrap(command: String, path: String? = busyboxPath): String =
        if (path == null) command
        else "ASH_STANDALONE=1 ${shellQuote(path)} ash -c ${shellQuote(command)}"

    /**
     * Puts the BusyBox binary itself at `$AXERONBIN/busybox`, where AxManager keeps it
     * and where scripts look for it, with its applets installed beside it.
     *
     * The copy is made by the app (the bin folder is module storage the app owns); the
     * applet links are made by BusyBox's own `--install -s`, run as shell by the caller
     * through [appletInstallCommand], because link creation in shared storage is the
     * shell's to do. Best-effort throughout: a script that never looks for
     * `$AXERONBIN/busybox` must not fail because the copy did.
     */
    fun installInto(bin: File) {
        val source = busyboxPath?.let { File(it) } ?: return
        runCatching {
            bin.mkdirs()
            val target = File(bin, "busybox")
            if (!target.isFile || target.length() != source.length()) {
                source.copyTo(target, overwrite = true)
            }
            target.setExecutable(true, false)
        }
    }

    /** The shell line that links BusyBox's applets into [bin], AxManager's rebuilt bin. */
    fun appletInstallCommand(bin: File): String? =
        busyboxPath?.let { path ->
            "${shellQuote(path)} --install -s ${shellQuote(bin.absolutePath)} 2>/dev/null; true"
        }
}
