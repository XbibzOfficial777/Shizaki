package moe.shizuku.manager.module

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import moe.shizuku.manager.utils.AppLocale
import moe.shizuku.manager.R
import moe.shizuku.manager.ui.screen.ModuleWebUiScreen
import moe.shizuku.manager.ui.theme.ShizukuTheme

/**
 * A module's WebUI as its own activity, opened by component the way AxManager opens one.
 *
 * AxManager's `WebUIActivity` is exported, takes `ACTION_VIEW` with data `axwebui:<pluginId>`
 * and an `id` extra, and is documented in its manifest as "opened by component only". That is
 * the shape a module's `action.sh` can reach from the shell with `am start`, so Shizaki offers
 * the same shape under its own component, and accepts AxManager's `axwebui:` scheme as well as
 * its own `shizakiwebui:` - a script written for either manager opens the page here.
 *
 * The activity is guarded by `INTERACT_ACROSS_USERS_FULL`, which the shell and root hold and
 * an ordinary app does not: a module script running as shell can open its page, and no other
 * app can pop a module's WebUI up uninvited. Opening the page grants nothing by itself - the
 * bridge inside still follows the module's enabled state, access mode and trust.
 */
class ModuleWebUiActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    private fun show(intent: Intent?) {
        val id = webUiModuleId(intent?.dataString, intent?.getStringExtra(EXTRA_ID))
        val module = id?.let { wanted ->
            installedModules(AdbModuleManager.modulesRoot(this)).firstOrNull { it.id == wanted }
        }
        val problem = when {
            module == null -> R.string.modules_web_ui_not_found
            !module.enabled -> R.string.modules_web_ui_disabled
            !module.hasWebUi -> R.string.modules_web_ui_none
            else -> null
        }
        if (problem != null || module == null) {
            Toast.makeText(this, problem ?: R.string.modules_web_ui_not_found, Toast.LENGTH_LONG)
                .show()
            finish()
            return
        }
        setContent {
            ShizukuTheme {
                var settingsAsked by remember { mutableStateOf(false) }
                LaunchedEffect(settingsAsked) {
                    if (settingsAsked) {
                        // The settings live in the main activity's module tab; the page asking
                        // for them gets taken there rather than left on a dead end.
                        startActivity(
                            Intent(this@ModuleWebUiActivity, moe.shizuku.manager.MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                        settingsAsked = false
                    }
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    ModuleWebUiScreen(
                        module = module,
                        onBack = { finish() },
                        onOpenSettings = { settingsAsked = true },
                    )
                }
            }
        }
    }

    companion object {
        const val EXTRA_ID = "id"

        /** The intent that opens [moduleId]'s WebUI, AxManager's shape under Shizaki's name. */
        fun intentFor(context: Context, moduleId: String): Intent =
            Intent(context, ModuleWebUiActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.fromParts("shizakiwebui", moduleId, null))
                .putExtra(EXTRA_ID, moduleId)
    }
}

/**
 * The module id a WebUI intent names, from its data or its `id` extra.
 *
 * AxManager writes the id as the scheme-specific part of `axwebui:<id>`; Shizaki writes
 * `shizakiwebui:<id>` and reads both, plus a bare `id` extra, which is what
 * `am start ... --es id stellar` sends. Anything else names no module.
 */
fun webUiModuleId(data: String?, extraId: String?): String? {
    val fromData = data?.let { raw ->
        val scheme = raw.substringBefore(':', "")
        if (scheme == "axwebui" || scheme == "shizakiwebui") {
            raw.substringAfter(':').substringBefore('/').takeIf { it.isNotBlank() }
        } else {
            null
        }
    }
    return fromData ?: extraId?.takeIf { it.isNotBlank() }
}

/**
 * Whether an `action.sh` is only a launcher for a standalone WebUI app.
 *
 * On Magisk, which has no WebUI of its own, a module's action button is a shim: it looks for
 * KSUWebUIStandalone (`io.github.a13e300.ksuwebui`) or WebUI X (`com.dergoogler.mmrl.wx`),
 * starts that app's WebUI activity, and when neither is installed sends the user to a store
 * to fetch one. Stellar Tweaks is that shape - its action prints "WebUI App is required" and
 * opens the Play Store. KernelSU and AxManager provide the WebUI in the manager, so there the
 * shim is dead weight (installers for those managers delete it); Shizaki provides it too, so
 * running the shim here can only fail the same way. An action that names a standalone WebUI
 * package while the module ships a WebUI of its own is recognised as that shim, and the
 * manager opens the page itself instead. An action that does anything else still runs.
 */
fun isStandaloneWebUiShim(actionScriptText: String, hasWebUi: Boolean): Boolean =
    hasWebUi && STANDALONE_WEB_UI_PACKAGES.any { actionScriptText.contains(it) }

/** The standalone WebUI apps a Magisk action shim looks for, by package name. */
val STANDALONE_WEB_UI_PACKAGES = listOf(
    "com.dergoogler.mmrl.wx",
    "io.github.a13e300.ksuwebui",
)
