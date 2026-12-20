package moe.shizuku.manager.module

import android.os.Build
import java.io.File

/**
 * A command line as it runs, and as the approval dialog shows it.
 *
 * [full] is the whole line handed to the shell, compatibility environment and all.
 * [shown] is the part the module actually asked for - its script, its page's command -
 * and [detail] is the environment wrapped around it. The dialog leads with [shown] and
 * folds [detail] behind an expander: nothing is hidden from the person approving, but
 * a row of `AXERONDIR=...` assignments is no longer the first thing they have to read.
 */
data class ModuleCommandLine(
    val full: String,
    val shown: String,
    val detail: String? = null,
)

/** How much a module is allowed to do, as the user set it. */
enum class ModuleAccessMode(val value: String) {
    /** Actions only: services are refused, whatever else is switched on. */
    SAFE("safe"),

    /** Services too, once the user also allows background actions. */
    FULL("full");

    companion object {
        fun fromValue(value: String?): ModuleAccessMode =
            entries.firstOrNull { it.value == value } ?: SAFE
    }
}

/** A single quote for the shell, so a path or a value with a space in it survives intact. */
fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

/**
 * The command a module's script is run as.
 *
 * The contract is the ADB module format's, and it is written into this one string rather than passed
 * as a process environment because Shizuku's process creation takes a single command line: a script
 * that sets its own environment is the same thing, and `MODDIR` is what tells a module where it
 * lives, so that none of them have to guess at a path.
 *
 * `ASH_STANDALONE` is the one that is not obvious: modules are written for Magisk's environment,
 * where `/system/bin/sh` is busybox ash, and a module that says `ash -c` or uses a busybox builtin
 * wants that shell to be standalone rather than to look for its own files somewhere it will not
 * find them.
 */
fun moduleScriptCommand(
    module: AdbModule,
    script: File,
    mode: ModuleAccessMode,
    trusted: Boolean,
    background: Boolean,
): ModuleCommandLine {
    val directory = module.directory.absolutePath
    val shown = "sh ${script.name}"
    val prefix = buildString {
        append("cd ").append(shellQuote(directory)).append(" && ")
        append("MODDIR=").append(shellQuote(directory)).append(' ')
        append("ASH_STANDALONE=1 ")
        append("SHIZUKU_MODULE_ID=").append(shellQuote(module.id)).append(' ')
        append("SHIZUKU_MODULE_MODE=").append(shellQuote(mode.value)).append(' ')
        append("SHIZUKU_MODULE_TRUSTED=").append(if (trusted) "1" else "0").append(' ')
        append("SHIZUKU_MODULE_BACKGROUND=").append(if (background) "1" else "0").append(' ')
        append(moduleCompatEnv(module))
    }
    return ModuleCommandLine(
        full = prefix + "sh " + shellQuote(script.absolutePath),
        shown = shown,
        detail = prefix.trim(),
    )
}

/**
 * The limits a module script is run under.
 *
 * A script that never ends would hold a Shizuku process for as long as the phone is on, and one
 * that prints forever would fill the manager's memory with a log nobody can read, so both ends are
 * capped. The exit code is not invented here: `124` is what `timeout` returns, and modules in this
 * format already read it as "you ran out of time".
 */
object ModuleRunLimits {
    const val SCRIPT_TIMEOUT_SECONDS = 120
    const val TIMEOUT_EXIT_CODE = 124
    const val MAX_OUTPUT_BYTES = 64 * 1024

    /**
     * What a page may ask for with `timeoutSeconds`, and the range the format clamps it to.
     *
     * A page is the one place a module can ask for a shorter or longer clock than a script gets,
     * so the range is the format's rather than this app's: less than a second is not a command and
     * ten minutes is the longest anything is meant to take.
     */
    const val MIN_WEB_UI_TIMEOUT_SECONDS = 1
    const val MAX_WEB_UI_TIMEOUT_SECONDS = 600
}

/**
 * The AxManager server version this compatibility layer answers as.
 *
 * `axeronPlugin` in a module's `module.prop` is compared against `AXERONVER`, and
 * installers refuse to run when the server looks older than the module targets - with
 * `AXERONVER=0` every such check failed and customize scripts reported "No environment
 * detected". 30000 is the level whose documented environment (plugin lifecycle, WebUI
 * `ksu`/`Axeron` objects, installer variables) Shizaki actually implements, so it is
 * the honest number to answer with. It claims a compatibility level, not root: scripts
 * still run as shell, and one that demands uid 0 or `/data/adb` fails as itself.
 */
const val AXERON_COMPAT_VERSION = 30000

/** The `ARCH` name installer scripts expect, from the device's preferred ABI. */
fun installerArch(supportedAbis: List<String>): String = when (supportedAbis.firstOrNull()) {
    "arm64-v8a" -> "arm64"
    "armeabi-v7a", "armeabi" -> "arm"
    "x86_64" -> "x64"
    "x86" -> "x86"
    else -> supportedAbis.firstOrNull() ?: "arm64"
}

/**
 * Whether a module is written for the Magisk/KernelSU/AxManager format, as opposed to
 * only this app's own: it declared `axeronPlugin`, or it ships one of that format's
 * lifecycle files. Stellar Tweaks ships `customize.sh` without declaring
 * `axeronPlugin`, and its installer detects its environment from these variables - it
 * got none of them and aborted with "No environment detected".
 */
val AdbModule.usesCompatEnv: Boolean
    get() = isAxManagerPlugin || customizeScript != null || postFsDataScript != null ||
        uninstallScript != null || systemPropFile != null || actionScript != null || hasWebUi

/**
 * The compatibility environment a module's scripts and page commands run with.
 *
 * The names and values are AxManager's documented ones: `AXERON=true` (not `1` -
 * installers test for the word), `AXERONVER` the compatibility level above,
 * `AXERON_PLUGIN` the module id, and the folder names pointing at Shizaki's real
 * module storage - the folder modules live in, its `bin`, `xbin` and `cache` - not at
 * a pretend `/data/adb/axeron`: a script that writes under `AXERONDIR` or `TMPDIR`
 * writes somewhere real, and one that checks where it is sees the truth. The folders
 * are created here so the paths are never dangling. `BOOTMODE`, `ARCH`, `IS64BIT` and
 * `API` are the installer variables, set for every script so detection code finds the
 * same environment wherever it runs. `SHIZAKI=true` is the honest extra marker for a
 * script that wants to know exactly whose compatibility layer this is.
 *
 * Every module gets the PATH entry when it ships `system/bin`; the Axeron names are
 * only set for a module written for that format (see [usesCompatEnv]), so an ordinary
 * module's environment does not claim a format it never asked for.
 */
fun moduleCompatEnv(
    module: AdbModule,
    arch: String = installerArch(Build.SUPPORTED_ABIS?.toList().orEmpty()),
    apiLevel: Int = Build.VERSION.SDK_INT,
): String = buildString {
    module.systemBinDir?.let { bin ->
        append("PATH=").append(shellQuote(bin.absolutePath)).append(":\$PATH ")
    }
    if (module.usesCompatEnv) {
        val root = module.directory.parentFile ?: module.directory
        val bin = File(root, "bin").apply { mkdirs() }
        val xbin = module.systemBinDir ?: File(root, "xbin").apply { mkdirs() }
        val cache = File(root, "cache").apply { mkdirs() }
        writeWebUiHelper(bin)
        ModuleShell.installInto(bin)
        // AxManager puts $AXERONXBIN:$AXERONBIN at the front of PATH; the helper below lives
        // in AXERONBIN, so a script can open its own WebUI by name.
        append("PATH=").append(shellQuote(xbin.absolutePath)).append(':')
            .append(shellQuote(bin.absolutePath)).append(":\$PATH ")
        append("HOSTNAME=axeron ")
        append("AXERON=true ")
        append("AXERONVER=").append(AXERON_COMPAT_VERSION).append(' ')
        append("SHIZAKI=true ")
        // The honest "a WebUI host is here" marker: Shizaki really does host module WebUIs
        // (window.ksu/Axeron bridges, webroot serving), so a script that checks for a host
        // instead of one named standalone app finds one. It does not claim any other app
        // is installed.
        append("SHIZAKI_WEBUI=true ")
        append("AXERON_PLUGIN=").append(shellQuote(module.id)).append(' ')
        append("AXERONDIR=").append(shellQuote(root.absolutePath)).append(' ')
        append("AXERONBIN=").append(shellQuote(bin.absolutePath)).append(' ')
        append("AXERONXBIN=").append(shellQuote(xbin.absolutePath)).append(' ')
        append("TMPDIR=").append(shellQuote(cache.absolutePath)).append(' ')
        append("BOOTMODE=true ")
        append("ARCH=").append(shellQuote(arch)).append(' ')
        append("IS64BIT=").append(if (arch == "arm64" || arch == "x64") "true" else "false").append(' ')
        append("API=").append(apiLevel).append(' ')
    }
}

/**
 * The `shizaki-webui` helper in AXERONBIN, rebuilt whenever a compat environment is built.
 *
 * AxManager's bin folder holds its tools; Shizaki's holds this one: a script opens its own
 * WebUI with `shizaki-webui` (or `shizaki-webui <id>` for another module), which starts
 * [ModuleWebUiActivity] the way AxManager's activity is started - by component, ACTION_VIEW,
 * data `axwebui:<id>`, extra `id`. The id defaults to `AXERON_PLUGIN`, which every module
 * process already carries.
 */
fun writeWebUiHelper(bin: File) {
    runCatching {
        val helper = File(bin, "shizaki-webui")
        val text = """
            #!/system/bin/sh
            # Open a module WebUI in Shizaki. Usage: shizaki-webui [module-id]
            id="${'$'}{1:-${'$'}AXERON_PLUGIN}"
            [ -n "${'$'}id" ] || { echo "usage: shizaki-webui [module-id]" >&2; exit 1; }
            exec am start -a android.intent.action.VIEW \
              -n moe.shizuku.privileged.api/moe.shizuku.manager.module.ModuleWebUiActivity \
              -d "axwebui:${'$'}id" --es id "${'$'}id"
        """.trimIndent() + "\n"
        if (!helper.isFile || helper.readText() != text) {
            helper.writeText(text)
        }
        helper.setExecutable(true, false)
    }
}

/**
 * The command an installer's `customize.sh` runs as.
 *
 * In the Magisk/KernelSU/AxManager format the installer sources `customize.sh` with
 * variables (`MODPATH`, `ZIPFILE`, `BOOTMODE`, `ARCH`, `IS64BIT`, `API`, the Axeron
 * names) and functions (`ui_print`, `abort`, `set_perm`, `set_perm_recursive`) already
 * defined. Running the file bare with `sh` gave it none of that, so environment
 * detection failed before any real work. This defines the documented functions -
 * `set_perm` is chown best-effort, chmod always, chcon only when a context is given,
 * exactly as documented - then sources the script in the module directory with the
 * full environment. [zipFile] is the real zip the module was installed from, kept
 * until the lifecycle finishes, so a script that extracts from `$ZIPFILE` itself
 * (the `SKIPUNZIP=1` shape) still can; the files are already extracted either way.
 */
fun moduleCustomizeCommand(
    module: AdbModule,
    script: File,
    zipFile: File?,
    arch: String = installerArch(Build.SUPPORTED_ABIS?.toList().orEmpty()),
    apiLevel: Int = Build.VERSION.SDK_INT,
): ModuleCommandLine {
    val directory = module.directory.absolutePath
    // Exported, not bare assignments: `VAR=value ui_print() { ...; }` is a parse error in
    // ash, because an assignment prefix is only legal before a command and a function
    // definition is not one. That is exactly how Stellar Tweaks' customize.sh died on a
    // real phone (exit 2, syntax error: unexpected "(") even though the script itself is
    // plain POSIX. `export VAR=value ...; ui_print() { ...; }` is the legal shape, and
    // the sourced script still sees every variable.
    val prefix = buildString {
        append("cd ").append(shellQuote(directory)).append(" && export ")
        append("MODDIR=").append(shellQuote(directory)).append(' ')
        append("MODPATH=").append(shellQuote(directory)).append(' ')
        if (zipFile != null) append("ZIPFILE=").append(shellQuote(zipFile.absolutePath)).append(' ')
        append("ASH_STANDALONE=1 ")
        append(moduleCompatEnv(module, arch, apiLevel))
        append("; ")
    }
    val functions = listOf(
        "ui_print() { echo \"\$1\"; }",
        "abort() { echo \"\$1\"; exit 1; }",
        "set_perm() { chown \"\$2:\$3\" \"\$1\" 2>/dev/null; chmod \"\$4\" \"\$1\" || return 1; " +
            "[ -n \"\$5\" ] && chcon \"\$5\" \"\$1\" 2>/dev/null; return 0; }",
        "set_perm_recursive() { find \"\$1\" -type d -exec chmod \"\$4\" {} + 2>/dev/null; " +
            "find \"\$1\" -type f -exec chmod \"\$5\" {} + 2>/dev/null; " +
            "chown -R \"\$2:\$3\" \"\$1\" 2>/dev/null; return 0; }",
    ).joinToString(separator = "; ")
    return ModuleCommandLine(
        full = prefix + functions + "; . " + shellQuote(script.absolutePath),
        shown = "customize.sh",
        detail = prefix.trim(),
    )
}

/**
 * The properties a `system.prop` asks for, in file order.
 *
 * Blank lines and `#` comments are not properties; a line without `=` is not one either. Values
 * are read literally, the same way `module.prop` is.
 */
fun parseSystemProps(text: String): List<Pair<String, String>> =
    text.lineSequence().mapNotNull { raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) return@mapNotNull null
        val separator = line.indexOf('=')
        if (separator <= 0) return@mapNotNull null
        val key = line.substring(0, separator).trim()
        if (!PROPERTY_NAME.matches(key)) return@mapNotNull null
        key to line.substring(separator + 1).trim()
    }.toList()

private val PROPERTY_NAME = Regex("^[A-Za-z0-9._-]+$")

/**
 * The command that applies [props] and reports each one as it actually landed.
 *
 * `setprop` as shell (uid 2000) can write some properties and is refused others by SELinux, and
 * it does not say which. So each property is set and then read back with `getprop`, and the line
 * printed is the read-back verdict - `applied` only when the value on the device is the value
 * asked for, `not applied` with what the device holds instead. Nothing is reported as done that
 * was not verified.
 */
fun systemPropCommand(props: List<Pair<String, String>>): String =
    props.joinToString(separator = "\n") { (key, value) ->
        buildString {
            append("setprop ").append(shellQuote(key)).append(' ').append(shellQuote(value))
            append(" 2>/dev/null; ")
            append("actual=\"$(getprop ").append(shellQuote(key)).append(")\"; ")
            append("if [ \"\$actual\" = ").append(shellQuote(value)).append(" ]; then ")
            append("echo ").append(shellQuote("$key=$value applied")).append("; ")
            append("else echo ").append(shellQuote("$key not applied (device holds: "))
            append("\"\$actual)\"; fi")
        }
    }

/**
 * The AxManager plugin folder modules hardcode, and the link that bridges it.
 *
 * AxManager keeps plugins in `/data/user_de/0/com.android.shell/axeron/plugins/<id>`, and
 * modules written for it hardcode that path: Stellar Tweaks' WebUI reads its `module.prop`,
 * changelog and config from there, and its customize.sh deletes `.config` under there.
 * Shizaki keeps modules in its own storage, so those reads found nothing - the WebUI Home
 * page stayed empty. The bridge is a symlink at the hardcoded path pointing at the real
 * module directory, created as shell (the folder is shell's own data) before customize and
 * before ignite. An existing real directory is only replaced when it holds nothing but a
 * `.config` folder, whose contents are moved into the module first, so a config created
 * before the bridge existed is not lost; anything else is left alone rather than deleted.
 */
fun axeronPluginLinkCommand(module: AdbModule): String {
    val link = "/data/user_de/0/com.android.shell/axeron/plugins/${module.id}"
    val target = shellQuote(module.directory.absolutePath)
    return buildString {
        append("link=").append(shellQuote(link)).append("; ")
        append("mkdir -p \"\${link%/*}\" 2>/dev/null; ")
        append("if [ -L \"\$link\" ]; then ")
        append("[ \"\$(readlink \"\$link\")\" = ").append(target).append(" ] || ")
        append("{ rm -f \"\$link\"; ln -s ").append(target).append(" \"\$link\"; }; ")
        append("elif [ -d \"\$link\" ]; then ")
        append("if [ -d \"\$link/.config\" ] && [ \"\$(ls -A \"\$link\")\" = \".config\" ]; then ")
        append("mkdir -p ").append(shellQuote(File(module.directory, ".config").absolutePath)).append("; ")
        append("cp -a \"\$link/.config/.\" ")
        append(shellQuote(File(module.directory, ".config").absolutePath)).append("/ 2>/dev/null; ")
        append("rm -rf \"\$link\"; ln -s ").append(target).append(" \"\$link\"; fi; ")
        append("elif [ ! -e \"\$link\" ]; then ln -s ").append(target).append(" \"\$link\"; fi; ")
        // Pages write config.json into .config without creating it first (Stellar does).
        append("mkdir -p ").append(shellQuote(File(module.directory, ".config").absolutePath)).append(" 2>/dev/null; ")
        // The hardcoded AxManager bin path in module PATH prefixes points at the real bin.
        val root = module.directory.parentFile ?: module.directory
        append("binlink='/data/user_de/0/com.android.shell/axeron/bin'; ")
        append("if [ ! -e \"\$binlink\" ]; then ln -s ")
        append(shellQuote(File(root, "bin").absolutePath)).append(" \"\$binlink\" 2>/dev/null; fi; true")
    }
}

/**
 * The command that stops everything a module started, daemon included.
 *
 * A daemon started from service.sh by name (`stellar-daemon start`) carries neither the
 * module directory nor its own path in its command line, so `pkill -f <module dir>` never
 * matched it - switching Stellar off left its daemon and tweaks running, and the pattern
 * could match the shell running the pkill itself. What every module process does carry is
 * the environment Shizaki started it with, `AXERON_PLUGIN=<id>` included, inherited by
 * daemons and WebUI commands alike. So the kill scans each process environ under /proc for that exact
 * entry, plus exact-name kills for binaries in the module's `system/bin` (the way
 * Stellar's own uninstall.sh stops its daemon), always excluding this shell and its
 * parent.
 */
fun moduleExtinguishCommand(module: AdbModule): String {
    val marker = shellQuote("AXERON_PLUGIN=${module.id}")
    val binNames = module.systemBinDir
        ?.listFiles()
        ?.filter { it.isFile }
        ?.map { it.name }
        .orEmpty()
    return buildString {
        append("self=\$\$; parent=\$PPID; ")
        append("for d in /proc/[0-9]*; do pid=\${d#/proc/}; ")
        append("if [ \"\$pid\" != \"\$self\" ] && [ \"\$pid\" != \"\$parent\" ]; then ")
        append("tr '\\0' '\\n' 2>/dev/null < \"\$d/environ\" | grep -qx ").append(marker)
        append(" && kill \"\$pid\" 2>/dev/null; fi; done; ")
        for (name in binNames) {
            append("pkill -x ").append(shellQuote(name)).append(" 2>/dev/null; ")
        }
        append("true")
    }
}
