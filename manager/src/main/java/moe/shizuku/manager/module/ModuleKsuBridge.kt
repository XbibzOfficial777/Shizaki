package moe.shizuku.manager.module

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.Base64
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.widget.Toast
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import moe.shizuku.manager.manage.InstalledPackages

/**
 * The KernelSU/WebUI X shape of a module page's bridge, as pure decisions.
 *
 * Modules written for KernelSU (and the managers that follow it, WebUI X included) talk to a
 * `window.ksu` object instead of `window.Shizuku`, so Shizaki answers to both names. The rules do
 * not change with the name: the same gate decides whether a command may run, the same clock and
 * output cap apply, and every command is still shown for approval unless the module is trusted.
 * What is different is only the shape of the answers, which is the part those pages were written
 * against - so that shape is stated here, away from the WebView, where it can be tested.
 */
object ModuleKsu {

    /** What an options object asked for, once it has been read and bounded. */
    sealed interface Options {
        /** [cwd] inside the module directory, and the extra environment to export. */
        data class Supported(val cwd: File, val env: Map<String, String>) : Options

        /** An option this bridge will not honour, and what to say about it. */
        data class Refused(val reason: String) : Options
    }

    /**
     * Reads the KernelSU options object: `{cwd, env}`, both optional.
     *
     * The Shizuku bridge refuses `cwd` and `env` outright, because there a command runs exactly as
     * written. KernelSU pages ask for them as a matter of course - `cwd` is how they run their own
     * scripts - so here they are honoured inside bounds instead: `cwd` must stay inside the module
     * directory (a page has no business choosing where else a command starts; the command itself
     * can still name any path it likes, which is the user's approval to give), and `env` keys must
     * be plain variable names with values that fit in one quoted assignment. Anything else is
     * refused by name rather than quietly ignored, the same rule as the other bridge.
     */
    fun optionsFrom(optionsJson: String?, moduleDir: File): Options {
        val root = moduleDir.canonicalFile
        val json = optionsJson?.takeIf { it.isNotBlank() }
            ?: return Options.Supported(root, emptyMap())

        val element = runCatching { Json.parseToJsonElement(json) }.getOrNull()
        val obj = element as? JsonObject
            ?: return Options.Refused("The options are not a JSON object this bridge can read.")

        val unknown = obj.keys.firstOrNull { it != "cwd" && it != "env" }
        if (unknown != null) {
            return Options.Refused("This bridge does not support the $unknown option.")
        }

        var cwd = root
        val cwdValue = obj["cwd"]
        if (cwdValue != null) {
            val raw = (cwdValue as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?: return Options.Refused("The cwd option must be a string path.")
            if (raw.isNotBlank()) {
                val named = File(raw)
                val resolved = (if (named.isAbsolute) named else File(root, raw)).canonicalFile
                if (resolved != root && !resolved.path.startsWith(root.path + File.separator)) {
                    return Options.Refused("The cwd option must stay inside the module directory.")
                }
                cwd = resolved
            }
        }

        val env = linkedMapOf<String, String>()
        val envValue = obj["env"]
        if (envValue != null) {
            val envObj = envValue as? JsonObject
                ?: return Options.Refused("The env option must be an object of name/value pairs.")
            for ((key, value) in envObj) {
                if (!ENV_NAME.matches(key)) {
                    return Options.Refused("The env option name \"$key\" is not a variable name.")
                }
                val text = (value as? JsonPrimitive)?.contentOrNull
                    ?: return Options.Refused("The env option value for \"$key\" must be a string.")
                if (text.contains('\u0000')) {
                    return Options.Refused("The env option value for \"$key\" holds a NUL byte.")
                }
                env[key] = text
            }
        }

        return Options.Supported(cwd, env)
    }

    private val ENV_NAME = Regex("^[A-Za-z_][A-Za-z0-9_]*$")

    /**
     * The command line a KernelSU page's command runs as.
     *
     * The working directory and environment are written into the command itself rather than passed
     * beside it, for the same reason a module script's are: Shizuku's process creation takes one
     * command line, and the approval dialog shows that line - so what the user approves is the
     * whole of what runs, `cd` and exports included. `MODDIR` is always set, which is what
     * KernelSU pages use to find their own files.
     */
    fun commandLine(command: String, options: Options.Supported, module: AdbModule): ModuleCommandLine {
        val prefix = buildString {
            append("cd ").append(shellQuote(options.cwd.absolutePath)).append(" && ")
            append("export MODDIR=").append(shellQuote(module.directory.canonicalFile.absolutePath))
            val compat = moduleCompatEnv(module).trim()
            if (compat.isNotEmpty()) append(' ').append(compat)
            options.env.forEach { (key, value) ->
                append(' ').append(key).append('=').append(shellQuote(value))
            }
        }
        return ModuleCommandLine(
            full = "$prefix; $command",
            shown = command,
            detail = prefix,
        )
    }

    /**
     * The arguments of a `spawn`, read from the JSON array string the format passes.
     *
     * Null when it is not an array of strings: a spawn whose arguments cannot be read is refused
     * rather than run with whatever could be salvaged from it.
     */
    fun argsFrom(argsJson: String?): List<String>? {
        val json = argsJson?.takeIf { it.isNotBlank() } ?: return emptyList()
        val array = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonArray
            ?: return null
        return array.map { element ->
            (element as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return null
        }
    }

    /** A spawn's command line: the command, then each argument quoted as one word. */
    fun spawnCommandLine(command: String, args: List<String>): String =
        if (args.isEmpty()) command
        else command + args.joinToString(separator = " ", prefix = " ") { shellQuote(it) }

    /**
     * Whether [name] may be called back into the page.
     *
     * The callback is reached by evaluating `window["name"](...)`, so the name has to be a plain
     * identifier - the shape the `kernelsu` helper generates. Anything else is not a callback this
     * bridge will evaluate, whatever the page intended by it.
     */
    fun isCallbackName(name: String?): Boolean =
        name != null && CALLBACK_NAME.matches(name)

    private val CALLBACK_NAME = Regex("^[A-Za-z_$][A-Za-z0-9_$]*$")

    /** What the synchronous `ksu.exec` answers: stdout, then stderr after a newline when there is any. */
    fun syncOutput(result: ModuleActionResult): String =
        if (result.stderr.isEmpty()) result.stdout
        else result.stdout + "\n" + result.stderr

    /** The JavaScript that delivers an async `exec` result: `window[name](errno, stdout, stderr)`. */
    fun execCallbackJs(name: String, result: ModuleActionResult): String =
        "window[${jsString(name)}](${result.exitCode}, ${jsString(result.stdout)}, ${jsString(result.stderr)})"

    /** The JavaScript that delivers one streamed chunk to a spawn's emitter object. */
    fun spawnDataJs(name: String, stream: String, chunk: String): String =
        "window[${jsString(name)}].$stream.emit('data', ${jsString(chunk)})"

    /**
     * The JavaScript that ends a spawn: an `error` event first when it failed, then `exit`, which
     * is the order the format's pages are written against - `exit` is where they drop the object.
     */
    fun spawnEndJs(name: String, result: ModuleActionResult): String = buildString {
        if (result.exitCode != 0) {
            append("window[").append(jsString(name)).append("].emit('error', {")
            append("exitCode: ").append(result.exitCode)
            append(", message: ").append(jsString(result.stderr))
            append("});")
        }
        append("window[").append(jsString(name)).append("].emit('exit', ")
        append(result.exitCode).append(')')
    }

    /** [value] as a JavaScript string literal, through JSON, which is a subset of it. */
    fun jsString(value: String): String = JsonPrimitive(value).toString()

    /**
     * What `ksu.moduleInfo()` answers: the module's own fields and where it lives.
     *
     * Both spellings of the directory are there - `moduleDir` is what the current documentation
     * names, `modDir` what older pages read - because a page that cannot find its own folder
     * cannot run its own scripts, and that failure looks like the module being broken.
     */
    fun moduleInfoJson(module: AdbModule): String = buildJsonObject {
        put("id", module.id)
        put("name", module.name)
        put("version", module.prop.version)
        put("versionCode", module.prop.versionCode)
        put("author", module.prop.author)
        put("description", module.prop.description)
        put("enabled", module.enabled)
        put("moduleDir", module.directory.absolutePath)
        put("modDir", module.directory.absolutePath)
        put("webRoot", module.webRoot?.absolutePath.orEmpty())
    }.toString()

    /** What the synchronous `Axeron.exec` answers: the result as a JSON string. */
    fun axeronExecJson(result: ModuleActionResult): String = buildJsonObject {
        put("errno", result.exitCode)
        put("stdout", result.stdout)
        put("stderr", result.stderr)
    }.toString()

    /** One installed package, in the shape `ksu.getPackagesInfo` answers with. */
    data class PackageEntry(
        val packageName: String,
        val versionName: String?,
        val versionCode: Long,
        val appLabel: String,
        val isSystem: Boolean,
        val uid: Int,
    )

    /** `ksu.listPackages(type)`: the names, as a JSON array string. */
    fun packageNamesJson(entries: List<PackageEntry>): String =
        buildJsonArray { entries.forEach { add(JsonPrimitive(it.packageName)) } }.toString()

    /**
     * `ksu.getPackagesInfo(packages)`: one object per package asked about, in the order asked,
     * with an `error` object for a package that is not there - a page reading the answer by index
     * must not have the list shift under it because one name was wrong.
     */
    fun packagesInfoJson(requested: List<String>, found: Map<String, PackageEntry>): String =
        buildJsonArray {
            requested.forEach { name ->
                val entry = found[name]
                add(
                    if (entry == null) {
                        buildJsonObject {
                            put("packageName", name)
                            put("error", "Package not found")
                        }
                    } else {
                        buildJsonObject {
                            put("packageName", entry.packageName)
                            put("versionName", entry.versionName)
                            put("versionCode", entry.versionCode)
                            put("appLabel", entry.appLabel)
                            put("isSystem", entry.isSystem)
                            put("uid", entry.uid)
                        }
                    }
                )
            }
        }.toString()
}

/**
 * The `window.ksu` object a KernelSU-style module page talks to.
 *
 * It is the same bridge as [ModuleJsBridge] wearing the other format's clothes: every command
 * goes through the same gate ([ModuleWebUi.canUseShellBridge]), the same approval, the same clock
 * and output cap. A KernelSU module does not declare `usesShellBridge` in its `module.prop` - the
 * format has no such key - so in practice the way in is the same one the gate already provides:
 * the user marks the module trusted, with Full access on. Nothing here loosens that.
 *
 * The methods that are not commands - toast, full screen, insets, exit, module info - are not
 * gated, for the same reason `openSettings` is not: they run nothing. The package list is gated,
 * because what is installed on the phone is the user's business until they have said this module
 * may act.
 */
class ModuleKsuBridge(
    private val module: AdbModule,
    private val context: Context,
    private val evaluateJs: (String) -> Unit,
    private val onFullScreen: (Boolean) -> Unit,
    private val onInsets: (Boolean) -> Unit,
    private val onExit: () -> Unit,
    private val runCommand: suspend (ModuleCommandLine, Int) -> ModuleActionResult,
    private val runStreaming: suspend (
        ModuleCommandLine,
        Int,
        (String) -> Unit,
        (String) -> Unit,
    ) -> ModuleActionResult,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    private fun gateOpen(): Boolean =
        ModuleWebUi.canUseShellBridge(
            module,
            ModuleSettings.getAccessMode(),
            ModuleSettings.isTrusted(module.id)
        )

    private fun refused(): ModuleActionResult =
        ModuleActionResult(-1, "", "This module has no shell bridge.")

    /**
     * Runs [command] and waits, answering stdout (and stderr after a newline) as the format's
     * synchronous `exec` does. The page is blocked meanwhile, which is what it asked for.
     */
    @JavascriptInterface
    fun exec(command: String): String {
        if (!gateOpen()) return ModuleKsu.syncOutput(refused())
        val options = ModuleKsu.Options.Supported(module.directory.canonicalFile, emptyMap())
        val line = ModuleKsu.commandLine(command, options, module)
        return ModuleKsu.syncOutput(
            runBlocking { runCommand(line, ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS) }
        )
    }

    /** The asynchronous `exec` with no options: the answer arrives at `window[callbackName]`. */
    @JavascriptInterface
    fun exec(command: String, callbackName: String) {
        exec(command, null, callbackName)
    }

    /**
     * The asynchronous `exec`: returns at once, runs in the background, and calls
     * `window[callbackName](errno, stdout, stderr)` when it ends - refused options and a closed
     * gate included, so a page waiting on the callback is never left waiting.
     */
    @JavascriptInterface
    fun exec(command: String, optionsJson: String?, callbackName: String) {
        if (!ModuleKsu.isCallbackName(callbackName)) return
        scope.launch {
            val result = when (val options = ModuleKsu.optionsFrom(optionsJson, module.directory)) {
                is ModuleKsu.Options.Refused -> ModuleActionResult(-1, "", options.reason)
                is ModuleKsu.Options.Supported ->
                    if (!gateOpen()) {
                        refused()
                    } else {
                        runCommand(
                            ModuleKsu.commandLine(command, options, module),
                            ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS
                        )
                    }
            }
            evaluateJs(ModuleKsu.execCallbackJs(callbackName, result))
        }
    }

    /**
     * Starts [command] with [argsJson] appended and streams its output to the emitter object at
     * `window[callbackName]`: `stdout`/`stderr` `data` chunks as they arrive, then `error` when
     * it failed and `exit` last. The same clock and per-stream cap as every other run apply, so a
     * spawn is a command with a live feed, not a daemon.
     */
    @JavascriptInterface
    fun spawn(command: String, argsJson: String?, optionsJson: String?, callbackName: String) {
        if (!ModuleKsu.isCallbackName(callbackName)) return
        scope.launch {
            val args = ModuleKsu.argsFrom(argsJson)
            val options = ModuleKsu.optionsFrom(optionsJson, module.directory)
            val result = when {
                args == null ->
                    ModuleActionResult(-1, "", "The spawn arguments are not a JSON array of strings.")
                options is ModuleKsu.Options.Refused ->
                    ModuleActionResult(-1, "", options.reason)
                !gateOpen() -> refused()
                else -> runStreaming(
                    ModuleKsu.commandLine(
                        ModuleKsu.spawnCommandLine(command, args),
                        options as ModuleKsu.Options.Supported,
                        module
                    ),
                    ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS,
                    { chunk -> evaluateJs(ModuleKsu.spawnDataJs(callbackName, "stdout", chunk)) },
                    { chunk -> evaluateJs(ModuleKsu.spawnDataJs(callbackName, "stderr", chunk)) }
                )
            }
            evaluateJs(ModuleKsu.spawnEndJs(callbackName, result))
        }
    }

    @JavascriptInterface
    fun toast(message: String) {
        main.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    @JavascriptInterface
    fun fullScreen(enable: Boolean) {
        main.post { onFullScreen(enable) }
    }

    @JavascriptInterface
    fun enableInsets(enable: Boolean) {
        main.post { onInsets(enable) }
    }

    /** The `kernelsu` helper's name for [enableInsets]. */
    @JavascriptInterface
    fun enableEdgeToEdge(enable: Boolean) = enableInsets(enable)

    @JavascriptInterface
    fun exit() {
        main.post(onExit)
    }

    @JavascriptInterface
    fun moduleInfo(): String = ModuleKsu.moduleInfoJson(module)

    /**
     * The installed packages of [type] - `"user"`, `"system"`, anything else for all - as a JSON
     * array of names, for the main user. An empty array when the gate is closed.
     */
    @JavascriptInterface
    fun listPackages(type: String?): String {
        if (!gateOpen()) return "[]"
        return ModuleKsu.packageNamesJson(packages(type))
    }

    @JavascriptInterface
    fun listAllPackages(): String = listPackages("all")

    @JavascriptInterface
    fun listUserPackages(): String = listPackages("user")

    @JavascriptInterface
    fun listSystemPackages(): String = listPackages("system")

    /**
     * What is known about the packages named in [packagesJson], a JSON array of names, in the
     * order asked. An empty array when the gate is closed or the names cannot be read.
     */
    @JavascriptInterface
    fun getPackagesInfo(packagesJson: String?): String {
        if (!gateOpen()) return "[]"
        val requested = ModuleKsu.argsFrom(packagesJson) ?: return "[]"
        val found = packages("all").associateBy { it.packageName }
        return ModuleKsu.packagesInfoJson(requested, found)
    }

    /**
     * `ksu.getPackagesIcons(packages, size)`: one object per package asked about, with its
     * launcher icon as a PNG data URI. Stellar's app list asks for this and falls back to
     * `ksu://icon/<pkg>` images when it is missing; both are served now.
     */
    @JavascriptInterface
    fun getPackagesIcons(packagesJson: String?, size: Int): String {
        if (!gateOpen()) return "[]"
        val requested = ModuleKsu.argsFrom(packagesJson) ?: return "[]"
        val pm = context.packageManager
        val px = size.coerceIn(16, 256)
        return buildJsonArray {
            for (name in requested) {
                val icon = runCatching {
                    val drawable = pm.getApplicationIcon(name)
                    val bitmap = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
                    drawable.setBounds(0, 0, px, px)
                    drawable.draw(Canvas(bitmap))
                    val out = java.io.ByteArrayOutputStream()
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    "data:image/png;base64," +
                        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                }.getOrNull()
                add(buildJsonObject {
                    put("packageName", name)
                    if (icon != null) put("icon", icon)
                })
            }
        }.toString()
    }

    /**
     * The main user's packages, asked of the shell the way every other list in this app is - the
     * app's own package manager cannot see half of what is installed.
     */
    private fun packages(type: String?): List<ModuleKsu.PackageEntry> {
        val pm = context.packageManager
        return InstalledPackages.all(context, 0)
            .filter { (it.applicationInfo?.uid ?: -1) / 100_000 == 0 }
            .distinctBy { it.packageName }
            .mapNotNull { info ->
                val app = info.applicationInfo ?: return@mapNotNull null
                val isSystem = app.flags and ApplicationInfo.FLAG_SYSTEM != 0
                when (type) {
                    "user" -> if (isSystem) return@mapNotNull null
                    "system" -> if (!isSystem) return@mapNotNull null
                }
                ModuleKsu.PackageEntry(
                    packageName = info.packageName,
                    versionName = info.versionName,
                    versionCode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        info.longVersionCode
                    } else {
                        @Suppress("DEPRECATION") info.versionCode.toLong()
                    },
                    appLabel = runCatching { app.loadLabel(pm).toString() }
                        .getOrDefault(info.packageName),
                    isSystem = isSystem,
                    uid = app.uid
                )
            }
            .sortedBy { it.packageName }
    }
}

/**
 * The `window.Axeron` object an AxManager plugin's page talks to.
 *
 * AxManager adds this beside `window.ksu`: a synchronous `exec` answering a JSON string, the
 * asynchronous callback form, and `toast`. It is the same bridge underneath - same gate, same
 * approval, same clock and cap, same bounded options - wearing AxManager's shape, so a plugin
 * page written against it runs here unchanged.
 */
class ModuleAxeronBridge(
    private val module: AdbModule,
    private val context: Context,
    private val evaluateJs: (String) -> Unit,
    private val runCommand: suspend (ModuleCommandLine, Int) -> ModuleActionResult,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    private fun gateOpen(): Boolean =
        ModuleWebUi.canUseShellBridge(
            module,
            ModuleSettings.getAccessMode(),
            ModuleSettings.isTrusted(module.id)
        )

    private fun refused(): ModuleActionResult =
        ModuleActionResult(-1, "", "This module has no shell bridge.")

    private fun resolve(command: String, optionsJson: String?): Pair<ModuleCommandLine?, ModuleActionResult?> =
        when (val options = ModuleKsu.optionsFrom(optionsJson, module.directory)) {
            is ModuleKsu.Options.Refused -> null to ModuleActionResult(-1, "", options.reason)
            is ModuleKsu.Options.Supported ->
                if (!gateOpen()) null to refused()
                else ModuleKsu.commandLine(command, options, module) to null
        }

    /** Runs [command] and waits, answering `{"errno":…,"stdout":…,"stderr":…}` as a JSON string. */
    @JavascriptInterface
    fun exec(command: String, optionsJson: String?): String {
        val (line, failure) = resolve(command, optionsJson)
        val result = failure ?: runBlocking {
            runCommand(line!!, ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS)
        }
        return ModuleKsu.axeronExecJson(result)
    }

    /** The asynchronous form with no options. */
    @JavascriptInterface
    fun exec(command: String, callbackName: String) {
        exec(command, null, callbackName)
    }

    /**
     * Returns at once and calls `window[callbackName](errno, stdout, stderr)` when the command
     * ends - refused options and a closed gate included, so the page is never left waiting.
     */
    @JavascriptInterface
    fun exec(command: String, optionsJson: String?, callbackName: String) {
        if (!ModuleKsu.isCallbackName(callbackName)) return
        scope.launch {
            val (line, failure) = resolve(command, optionsJson)
            val result = failure ?: runCommand(line!!, ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS)
            evaluateJs(ModuleKsu.execCallbackJs(callbackName, result))
        }
    }

    @JavascriptInterface
    fun toast(message: String) {
        main.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }
}
