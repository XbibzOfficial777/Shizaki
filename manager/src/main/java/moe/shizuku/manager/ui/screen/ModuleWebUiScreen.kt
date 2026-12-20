package moe.shizuku.manager.ui.screen

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.shizuku.manager.R
import moe.shizuku.manager.module.AdbModule
import moe.shizuku.manager.module.AdbModuleManager
import moe.shizuku.manager.module.ModuleCommandLine
import moe.shizuku.manager.module.ModuleCommandRequest
import moe.shizuku.manager.module.ModuleJsBridge
import moe.shizuku.manager.module.ModuleAxeronBridge
import moe.shizuku.manager.module.ModuleKsuBridge
import moe.shizuku.manager.module.ModuleProp
import moe.shizuku.manager.module.ModuleSettings

/**
 * A module's own page, running inside this app.
 *
 * Two things about this WebView are the point of it. It has no internet - a page with a bridge back
 * into Shizuku does not also get a network this app cannot see - and its bridge is the whole of what
 * the page can reach: the information the format says it gets, commands that a person approves
 * unless they have marked that module trusted, and a way to ask for the module settings to be
 * opened - the page a person lands on to be told the access is wrong is the one place a shortcut
 * to the fix belongs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleWebUiScreen(
    module: AdbModule,
    active: Boolean = true,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val webRoot = module.webRoot ?: return

    var pendingCommand by remember { mutableStateOf<ModuleCommandRequest?>(null) }
    var approval by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }

    // What a KernelSU-style page asked of the window around it: fullScreen hides the system bars
    // and this screen's own bar, enableInsets lets the page take the whole screen under them.
    // Both are the page's to ask and the person's to leave - back still leaves, and leaving the
    // screen restores the bars below.
    var fullScreen by remember { mutableStateOf(false) }
    var insets by remember { mutableStateOf(false) }
    val activity = LocalContext.current as? Activity

    androidx.compose.runtime.DisposableEffect(fullScreen, activity) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (fullScreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val w = activity?.window
            if (w != null) {
                WindowCompat.getInsetsController(w, w.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Approvals queue: a page fires commands in parallel, and a single pending slot
    // would be overwritten by the next one, leaving the first promise hanging forever.
    val approvalMutex = remember { Mutex() }
    val approve: suspend (ModuleCommandRequest) -> Boolean = { request ->
        if (ModuleSettings.isTrusted(request.module.id)) {
            true
        } else {
            approvalMutex.withLock {
                val answer = CompletableDeferred<Boolean>()
                approval = answer
                pendingCommand = request
                answer.await()
            }
        }
    }

    // Android's back, and the page's own history first: a page that has gone somewhere inside
    // itself goes back a step, and only when there is nowhere left in it does back leave for the
    // module list - which the module screen's own back handler does. Switched off with the tab.
    BackHandler(enabled = active && canGoBack) { webView?.goBack() }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!fullScreen && !insets) TopAppBar(
            title = { Text(module.name) },
            windowInsets = watchTopAppBarInsets(),
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.a11y_back))
                }
            }
        )

        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            factory = { context ->
                WebView(context).apply {
                    webView = this

                    settings.javaScriptEnabled = true
                    // No file or content access at all: the page is served from a
                    // per-module virtual https origin by shouldInterceptRequest
                    // below, which only ever reads inside the module's web root.
                    // A page therefore cannot walk out of its folder with ../ or
                    // reach the app's private files through a file URL, and its
                    // fetch() of a neighbouring file still works, same-origin.
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    @Suppress("DEPRECATION")
                    settings.setAllowFileAccessFromFileURLs(false)
                    @Suppress("DEPRECATION")
                    settings.setAllowUniversalAccessFromFileURLs(false)

                    // Pages that keep a little state expect to find it where they left it.
                    settings.domStorageEnabled = true

                    // The app is dark and a module's page often is not, and the page that cannot
                    // reach its own stylesheet - the internet is off, which is the point - is
                    // exactly the plainest one. Letting the platform darken a light page keeps it
                    // from glaring when everything around it is dark.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        settings.isAlgorithmicDarkeningAllowed = true
                    }

                    // Where the page is in its own history, read as it goes: it is what decides
                    // whether back steps inside the page or leaves it.
                    val moduleHost = moduleWebUiHost(module.id)
                    val appContext = context.applicationContext
                    webViewClient = object : WebViewClient() {
                        override fun doUpdateVisitedHistory(
                            view: WebView,
                            url: String?,
                            isReload: Boolean,
                        ) {
                            canGoBack = view.canGoBack()
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView,
                            request: WebResourceRequest,
                        ): Boolean {
                            val uri = request.url
                            // Navigation stays on the module's own origin; anything
                            // else (real sites, file:, intent:) is refused.
                            return !(uri.scheme == "https" && uri.host == moduleHost)
                        }

                        override fun shouldInterceptRequest(
                            view: WebView,
                            request: WebResourceRequest,
                        ): WebResourceResponse? {
                            val uri = request.url
                            return when {
                                uri.scheme == "https" && uri.host == moduleHost ->
                                    serveModuleWebFile(appContext, webRoot, uri)
                                // KernelSU pages load app icons as ksu://icon/<pkg>.
                                uri.scheme == "ksu" && uri.host == "icon" ->
                                    servePackageIcon(appContext, uri.pathSegments.firstOrNull())
                                // data:/blob: are the page's own bytes, not a load.
                                uri.scheme == "data" || uri.scheme == "blob" -> null
                                // No internet and no file/content access: every
                                // other load is answered with a refusal here
                                // rather than reaching the network or disk.
                                else -> WebResourceResponse(
                                    "text/plain", "utf-8", 403, "Forbidden",
                                    emptyMap(), ByteArrayInputStream(ByteArray(0))
                                )
                            }
                        }
                    }

                    addJavascriptInterface(
                        ModuleJsBridge(module, onOpenSettings) { command, timeoutSeconds ->
                            AdbModuleManager.runWebUiCommand(
                                module, ModuleCommandLine(command, command), approve, timeoutSeconds
                            )
                        },
                        "Shizuku"
                    )

                    // The KernelSU/WebUI X name for the same bridge, so a module written for
                    // those managers runs its page here without an extra app. Same gate, same
                    // approval, same shell - see ModuleKsuBridge.
                    val view = this
                    addJavascriptInterface(
                        ModuleKsuBridge(
                            module = module,
                            context = context.applicationContext,
                            evaluateJs = { js ->
                                view.post { view.evaluateJavascript(js, null) }
                            },
                            onFullScreen = { fullScreen = it },
                            onInsets = { insets = it },
                            onExit = onBack,
                            runCommand = { line, timeoutSeconds ->
                                AdbModuleManager.runWebUiCommand(
                                    module, line, approve, timeoutSeconds
                                )
                            },
                            runStreaming = { line, timeoutSeconds, onStdout, onStderr ->
                                AdbModuleManager.runWebUiCommandStreaming(
                                    module, line, approve, timeoutSeconds, onStdout, onStderr
                                )
                            }
                        ),
                        "ksu"
                    )

                    // AxManager's own object beside it, same gate and shell.
                    addJavascriptInterface(
                        ModuleAxeronBridge(
                            module = module,
                            context = context.applicationContext,
                            evaluateJs = { js ->
                                view.post { view.evaluateJavascript(js, null) }
                            },
                            runCommand = { line, timeoutSeconds ->
                                AdbModuleManager.runWebUiCommand(
                                    module, line, approve, timeoutSeconds
                                )
                            }
                        ),
                        "Axeron"
                    )

                    loadUrl("https://${moduleWebUiHost(module.id)}/${ModuleProp.WEB_UI_ENTRY}")
                }
            }
        )
    }

    pendingCommand?.let { request ->
        CommandReviewDialog(
            request = request,
            onApprove = { trust ->
                if (trust) ModuleSettings.setTrusted(request.module.id, true)
                pendingCommand = null
                approval?.complete(true)
                approval = null
            },
            onReject = {
                pendingCommand = null
                approval?.complete(false)
                approval = null
            }
        )
    }
}

/**
 * The virtual origin a module's page is served from. Derived from the module
 * id so each module gets its own origin (and its own DOM storage), and never
 * a name that resolves anywhere real.
 */
internal fun moduleWebUiHost(moduleId: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(moduleId.toByteArray(Charsets.UTF_8))
    val hex = digest.take(8).joinToString("") { "%02x".format(it) }
    return "m$hex.module.local"
}

/**
 * Serves one file from inside [webRoot] for [uri], or a 404. The requested
 * path is resolved against the canonical web root and refused unless the
 * canonical result stays inside it, so `..`, encoded separators and symlinks
 * pointing out of the folder cannot escape.
 */
private fun serveModuleWebFile(
    context: android.content.Context,
    webRoot: File,
    uri: Uri,
): WebResourceResponse {
    fun notFound() = WebResourceResponse(
        "text/plain", "utf-8", 404, "Not Found",
        emptyMap(), ByteArrayInputStream(ByteArray(0))
    )

    // The KernelSU/AxManager helper modules, served for real: a page importing "kernelsu" or
    // "axeron" (the import map injected into index.html points here), or fetching these paths
    // directly, gets the working helper that wraps window.ksu / window.Axeron.
    val helper = when (uri.path) {
        "/kernelsu.js", "/internal/kernelsu.js" -> "module-webui/kernelsu.js"
        "/axeron.js", "/internal/axeron.js" -> "module-webui/axeron.js"
        else -> null
    }
    if (helper != null) {
        val bytes = runCatching { context.assets.open(helper).readBytes() }.getOrNull()
            ?: return notFound()
        return WebResourceResponse(
            "text/javascript", "utf-8", 200, "OK",
            mapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff"),
            ByteArrayInputStream(bytes)
        )
    }

    val segments = uri.pathSegments.orEmpty()
    if (segments.any { it == ".." || it.contains('/') || it.contains('\\') || it.contains('\u0000') }) {
        return notFound()
    }
    val root = webRoot.canonicalFile
    var target = if (segments.isEmpty()) root else File(root, segments.joinToString("/")).canonicalFile
    if (target != root && !target.path.startsWith(root.path + File.separator)) return notFound()
    if (target.isDirectory) {
        target = File(target, ModuleProp.WEB_UI_ENTRY).canonicalFile
        if (!target.path.startsWith(root.path + File.separator)) return notFound()
    }
    if (!target.isFile) return notFound()

    val extension = target.extension.lowercase()
    val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        ?: when (extension) {
            "js", "mjs" -> "text/javascript"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "wasm" -> "application/wasm"
            else -> "application/octet-stream"
        }
    val charset = if (mime.startsWith("text/") || mime == "application/json") "utf-8" else null
    val stream = if (target.name == ModuleProp.WEB_UI_ENTRY) {
        // Bare imports of the helper modules resolve to the copies served above. The map is
        // injected rather than asked of the page, because a KernelSU page that writes
        // `import { exec } from "kernelsu"` was written for a manager that provides it.
        val html = target.readText()
        val importMap = "<script type=\"importmap\">" +
            "{\"imports\":{\"kernelsu\":\"/kernelsu.js\",\"axeron\":\"/axeron.js\"}}" +
            "</script>"
        val injected = when {
            html.contains("</head>", ignoreCase = true) ->
                html.replaceFirst(Regex("(?i)</head>"), "$importMap</head>")
            else -> importMap + html
        }
        ByteArrayInputStream(injected.toByteArray(Charsets.UTF_8))
    } else {
        target.inputStream()
    }
    return WebResourceResponse(
        mime, charset, 200, "OK",
        mapOf(
            "Cache-Control" to "no-store",
            "X-Content-Type-Options" to "nosniff",
        ),
        stream
    )
}


    /** One package's launcher icon as PNG, for `ksu://icon/<pkg>` image loads. */
    private fun servePackageIcon(
        context: android.content.Context,
        packageName: String?,
    ): WebResourceResponse {
        fun notFound() = WebResourceResponse(
            "text/plain", "utf-8", 404, "Not Found",
            emptyMap(), ByteArrayInputStream(ByteArray(0))
        )
        if (packageName.isNullOrBlank()) return notFound()
        val bytes = runCatching {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            val bitmap = android.graphics.Bitmap.createBitmap(
                96, 96, android.graphics.Bitmap.Config.ARGB_8888
            )
            drawable.setBounds(0, 0, 96, 96)
            drawable.draw(android.graphics.Canvas(bitmap))
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }.getOrNull() ?: return notFound()
        return WebResourceResponse(
            "image/png", null, 200, "OK",
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(bytes)
        )
    }
