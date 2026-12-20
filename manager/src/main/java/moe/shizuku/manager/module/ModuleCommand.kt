package moe.shizuku.manager.module

import java.io.File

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
): String {
    val directory = module.directory.absolutePath

    return buildString {
        append("cd ").append(shellQuote(directory)).append(" && ")
        append("MODDIR=").append(shellQuote(directory)).append(' ')
        append("ASH_STANDALONE=1 ")
        append("SHIZUKU_MODULE_ID=").append(shellQuote(module.id)).append(' ')
        append("SHIZUKU_MODULE_MODE=").append(shellQuote(mode.value)).append(' ')
        append("SHIZUKU_MODULE_TRUSTED=").append(if (trusted) "1" else "0").append(' ')
        append("SHIZUKU_MODULE_BACKGROUND=").append(if (background) "1" else "0").append(' ')
        append(moduleCompatEnv(module))
        append("sh ").append(shellQuote(script.absolutePath))
    }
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
 * The compatibility environment a module's scripts and page commands run with.
 *
 * An AxManager plugin's scripts read `AXERON_PLUGIN`, `AXERONDIR` and friends and expect their
 * own `system/bin` at the front of PATH. Those names are answered here, pointing at Shizaki's
 * real module storage - the module's own directory and the folder modules live in - not at a
 * pretend `/data/adb/axeron`: a script that writes under `AXERONDIR` writes somewhere real, and
 * one that checks where it is sees the truth. `AXERONVER` is 0 rather than a borrowed version
 * number, because this is Shizaki answering to those names, not AxManager.
 *
 * Every module gets `MODDIR` and the PATH entry when it ships `system/bin`; the Axeron names are
 * only set for a module that declared `axeronPlugin`, so an ordinary module's environment does
 * not claim a format it never asked for.
 */
fun moduleCompatEnv(module: AdbModule): String = buildString {
    val directory = module.directory.absolutePath
    module.systemBinDir?.let { bin ->
        append("PATH=").append(shellQuote(bin.absolutePath)).append(":\$PATH ")
    }
    if (module.isAxManagerPlugin) {
        val root = module.directory.parentFile?.absolutePath ?: directory
        append("AXERON=1 ")
        append("AXERONVER=0 ")
        append("AXERON_PLUGIN=").append(shellQuote(module.id)).append(' ')
        append("AXERONDIR=").append(shellQuote(root)).append(' ')
        append("AXERONBIN=").append(shellQuote(module.systemBinDir?.absolutePath ?: directory)).append(' ')
        append("AXERONXBIN=").append(shellQuote(module.systemBinDir?.absolutePath ?: directory)).append(' ')
        append("TMPDIR=").append(shellQuote(directory)).append(' ')
    }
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
