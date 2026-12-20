package moe.shizuku.manager.settings

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.accessibility.AccessibilityKeepAlive
import moe.shizuku.manager.accessibility.AccessibilityKeepAliveService
import moe.shizuku.manager.authorization.PermissionExpiry
import moe.shizuku.manager.manage.AutoStartGate
import moe.shizuku.manager.manage.FirewallKey
import moe.shizuku.manager.manage.PackageTools
import moe.shizuku.manager.service.HidingWatchService
import moe.shizuku.manager.service.RingerLockService
import moe.shizuku.manager.shell.ShellBookmarks
import moe.shizuku.manager.utils.Diag
import moe.shizuku.manager.worker.UpdateCheckWorker
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A file the user can keep of everything they configured, and put back after a reinstall.
 *
 * The preference files are written by name rather than through the app's own getters, because
 * this has to include the Labs lists, the accessibility locks and the shell's bookmarks, and not
 * the shell's history. Runtime bookkeeping - the auth token, the ADB key, the last port, the last
 * boot, the hiding originals - is left out on purpose: those are facts about this install, not
 * settings.
 */
object SettingsBackup {

    private const val FORMAT = "shizaki-settings"

    /** What this app called the same file before it was Shizaki; still read, never written. */
    private const val LEGACY_FORMAT = "shizuku-next-settings"
    private const val VERSION = 1

    private const val KEY_FORMAT = "format"
    private const val KEY_VERSION = "version"
    private const val KEY_EXPORTED_AT = "exportedAt"
    private const val KEY_APP_VERSION = "appVersion"
    private const val KEY_SETTINGS = "settings"
    private const val KEY_ACCESSIBILITY = "accessibility"
    private const val KEY_BOOKMARKS = "bookmarks"
    private const val KEY_AUTOSTART = "autostart"
    private const val KEY_TYPE = "type"
    private const val KEY_VALUE = "value"

    /**
     * Keys that describe what the app is doing right now, or that must not travel in a plain file.
     *
     * The ADB private key and the intent auth token are per-install credentials. The rest are
     * observations - boot count, the last port, whether a hiding operation is in progress - and
     * restoring an old observation would make the app act on something that is no longer true.
     */
    private val EXCLUDED_KEYS = setOf(
        "adbkey",
        // The software fallback is the other half of "adbkey": exporting it alone would put the
        // AES key in a plain file, and restoring it alone would point the app at a key that
        // cannot open the ciphertext this install holds.
        "adbkey_encryption_mode",
        "adbkey_software_key",
        "auth_token",
        "boot_count",
        "force_dark_applied",
        "force_dark_saved_night_mode",
        "hiding_paused",
        "hiding_since",
        "hiding_vpn_client",
        "hotspot_displaces_wifi_build",
        // Incomplete AppOps writes belong to the current device.
        AutoStartGate.PENDING,
        AutoStartGate.DISARMING,
        "last_notified_update",
        "last_adb_port",
        "last_adb_port_boot",
        "last_adb_transport",
        "last_verified_adb_port",
        "manually_stopped",
        "mode",
        "persist_adb_port",
        "persist_adb_port_auto",
        "persist_adb_port_declined",
        "persist_adb_port_refused_build",
        "running_start_method",
        "ringer_lock_mode",
        "server_ran_since_boot",
        "setup_done",
        // Security switches are this install's own decision. A backup file -
        // which anyone can hand the user - must not be able to turn the intent
        // token or grant authentication off by being restored.
        "require_intent_token",
        "require_grant_authentication"
    )

    /** The largest backup file read: settings are kilobytes, not megabytes. */
    private const val MAX_BACKUP_BYTES = 1024 * 1024
    private const val MAX_ENTRIES_PER_SECTION = 5000
    private const val MAX_STRING_LENGTH = 256 * 1024
    private const val MAX_SET_SIZE = 1000

    /**
     * Keys a restore may write: an allowlist, not a denylist.
     *
     * The named settings come from [ShizukuSettings.Keys] itself so a new
     * setting is restorable without editing this file, plus the keys other
     * features keep in the same files. Anything else in a backup - a key this
     * build does not know, or one planted in a hand-edited file - is dropped
     * instead of parked in the preferences for some future code to trust.
     * [EXCLUDED_KEYS] still wins over this list.
     */
    private val RESTORABLE_KEYS: Set<String> by lazy {
        val fromSettings = ShizukuSettings.Keys::class.java.fields
            .filter { it.type == String::class.java }
            .mapNotNull { runCatching { it.get(null) as? String }.getOrNull() }
        (fromSettings + listOf(
            // accessibility keep-alive file
            "enabled", "auto_boot", "pinned",
            // shell bookmarks file
            "bookmarks",
            // features that keep their own keys in the settings file
            "activities_saved", "adb_root", "adb_wifi_enabled",
            "firewall_blocked_packages", "firewall_mobile_only_packages",
            "force_dark_apps", "force_dark_enabled", "force_dark_system_theme",
            "force_normal",
            "hiding_disabled_signals", "hiding_hidden_keys",
            "hiding_restart_on_open", "hiding_restore_delay_seconds",
            "hiding_vpn_chosen",
            "labs_pinned_apps",
            "module_access_mode", "module_allow_background",
            "rotation_applied", "rotation_base", "rotation_enabled", "rotation_modes",
            "voice_interaction_service"
        )).toSet()
    }

    /** Per-package/per-module keys, restored by prefix; the suffix is checked in [isRestorable]. */
    private val RESTORABLE_PREFIXES = listOf(
        "permission_expiry_", "permission_expires_", "grant_expiry_", "grant_expires_",
        "firewall_app_mode_",
        "hiding_apps_",
        "labs_gate_",
        "labs_kept_",
        "labs_sort_keep_place_",
        "labs_sort_order_",
        "module_source_",
        "module_trusted_"
    )

    private val KEY_SHAPE = Regex("[A-Za-z0-9_.\\-:]{1,256}")

    /** The values remembered to put a hidden setting back, which are not settings themselves. */
    private val EXCLUDED_PREFIXES = listOf("hiding_originals_")

    /**
     * Per-app permission expiry, under whichever spelling the grant code keeps it.
     *
     * These are settings the user chose - "this app until Friday" - not observations, so they
     * travel with the backup like any other eligible key. Named here so a future entry in
     * [EXCLUDED_KEYS] or [EXCLUDED_PREFIXES] cannot quietly swallow them: [isEligible] answers
     * for these prefixes first. An expiry already in the past is restored as it stands, which
     * is the safe direction - the grant reads as expired, not as renewed.
     */
    private val PERMISSION_EXPIRY_PREFIXES = listOf(
        "permission_expiry_",
        "permission_expires_",
        "grant_expiry_",
        "grant_expires_"
    )

    data class Backup(
        val settings: Map<String, Value>,
        val accessibility: Map<String, Value>,
        val exportedAt: String?,
        /** Null means it was not read because Shizuku was not running, so do not touch it. */
        val autostart: Set<String>? = null,
        /** Null means the backup predates bookmark support, so leave the current list alone. */
        val bookmarks: Map<String, Value>? = null
    ) {
        val count: Int
            get() = settings.size + accessibility.size + (bookmarks?.size ?: 0) +
                if (autostart != null) 1 else 0
    }

    sealed interface Value {
        fun write(editor: SharedPreferences.Editor, key: String)

        data class Bool(val value: Boolean) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putBoolean(key, value)
            }
        }

        data class Text(val value: String) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putString(key, value)
            }
        }

        data class IntValue(val value: Int) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putInt(key, value)
            }
        }

        data class LongValue(val value: Long) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putLong(key, value)
            }
        }

        data class FloatValue(val value: Float) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putFloat(key, value)
            }
        }

        data class StringSetValue(val value: Set<String>) : Value {
            override fun write(editor: SharedPreferences.Editor, key: String) {
                editor.putStringSet(key, value)
            }
        }
    }

    /** A name that says what the file is and when it was made. */
    fun fileName(): String {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        return "shizaki-settings-$stamp.json"
    }

    /** Writes the current settings to [uri], returning how many were written, or null on failure. */
    fun export(context: Context, uri: Uri): Int? {
        return runCatching {
            val settings = encode(ShizukuSettings.getPreferences())
            val accessibility = encode(accessibilityPreferences(context))
            val bookmarks = encode(bookmarkPreferences(context))
            val autostart = if (shellAvailable()) {
                // Every user, not the reader's: a work copy is its own autostart entry.
                PackageTools.readOpDeniedInstalledKeys(context, AutoStartGate.OP)
            } else {
                null
            }
            val root = JSONObject()
                .put(KEY_FORMAT, FORMAT)
                .put(KEY_VERSION, VERSION)
                .put(KEY_EXPORTED_AT, SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                .put(KEY_APP_VERSION, BuildConfig.VERSION_NAME)
                .put(KEY_SETTINGS, settings)
                .put(KEY_ACCESSIBILITY, accessibility)
                .put(KEY_BOOKMARKS, bookmarks)
            autostart?.let { root.put(KEY_AUTOSTART, JSONArray(it.sorted())) }

            context.contentResolver.openOutputStream(uri)?.use { output ->
                output.write(root.toString(2).toByteArray(Charsets.UTF_8))
            } ?: return@runCatching null

            settings.length() + accessibility.length() + bookmarks.length() +
                if (autostart != null) 1 else 0
        }.getOrNull()
    }

    /** Reads a backup chosen by the user, or null when the file is not one of ours. */
    fun read(context: Context, uri: Uri): Backup? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BACKUP_BYTES) return@runCatching null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            } ?: return@runCatching null
            val text = bytes.toString(Charsets.UTF_8)

            val root = JSONObject(text)
            // The legacy name is the same file from before the rename, not a different format:
            // refusing it would strand every backup made under the old name.
            if (root.optString(KEY_FORMAT) !in setOf(FORMAT, LEGACY_FORMAT)) return@runCatching null
            // Older versions are read; a newer one may mean keys this build would misread.
            if (root.optInt(KEY_VERSION, -1) !in 1..VERSION) return@runCatching null

            val settings = decode(root.getJSONObject(KEY_SETTINGS)) ?: return@runCatching null
            val accessibility = root.optJSONObject(KEY_ACCESSIBILITY)?.let(::decode) ?: emptyMap()
            val bookmarks = if (root.has(KEY_BOOKMARKS)) {
                decode(root.getJSONObject(KEY_BOOKMARKS)) ?: return@runCatching null
            } else {
                null
            }
            val exportedAt = root.optString(KEY_EXPORTED_AT, "").takeIf { it.isNotEmpty() }
            val autostart = root.optJSONArray(KEY_AUTOSTART)?.let { array ->
                decodePackages(array) ?: return@runCatching null
            }
            Backup(settings, accessibility, exportedAt, autostart, bookmarks)
        }.getOrNull()
    }

    /**
     * Replaces the current settings with [backup].
     *
     * Existing user-facing keys are removed first, not the whole preference file: clearing it
     * would also take the auth token and the ADB key, which are deliberately not in the backup.
     */
    fun apply(context: Context, backup: Backup): Int? = synchronized(AutoStartGate) {
        val preferences = ShizukuSettings.getPreferences()
        // The backup covers the current user's AppOps, but local recovery can span profiles.
        if (preferences.contains(AutoStartGate.DISARMING) ||
            !preferences.getStringSet(AutoStartGate.PENDING, null).isNullOrEmpty()
        ) {
            Diag.warn("SettingsBackup", "Finish the pending autostart operation before restoring a backup")
            return@synchronized null
        }
        val oldAutostart = if (backup.autostart != null && shellAvailable()) {
            PackageTools.readOpDeniedInstalledKeys(context, AutoStartGate.OP)
        } else {
            null
        }

        val editor = preferences.edit()
        preferences.all.keys.filter(::isRestorable).forEach(editor::remove)
        val settings = backup.settings.filterKeys(::isRestorable)
        settings.forEach { (key, value) -> value.write(editor, key) }
        if (!editor.commit()) return@synchronized null

        var applied = settings.size
        val accessibility = accessibilityPreferences(context)
        val accessibilityEditor = accessibility.edit()
        accessibility.all.keys.filter(::isRestorable).forEach(accessibilityEditor::remove)
        // The same allowlist the main file got: a hand-edited file must not be able to park
        // a key in a side file that the main preferences would have refused.
        backup.accessibility.filterKeys(::isRestorable).forEach { (key, value) ->
            value.write(accessibilityEditor, key)
            applied++
        }
        if (!accessibilityEditor.commit()) return@synchronized null

        backup.bookmarks?.let { bookmarks ->
            val bookmarksPrefs = bookmarkPreferences(context)
            val bookmarksEditor = bookmarksPrefs.edit()
            bookmarksPrefs.all.keys.filter(::isRestorable).forEach(bookmarksEditor::remove)
            bookmarks.filterKeys(::isRestorable).forEach { (key, value) ->
                value.write(bookmarksEditor, key)
                applied++
            }
            if (!bookmarksEditor.commit()) return@synchronized null
        }

        // Put the services that are driven by these preferences back in step with them.
        ShizukuSettings.updateBootReceiver(context)
        ShizukuSettings.setWatchdog(context, ShizukuSettings.getWatchdog())
        AccessibilityKeepAliveService.refresh(context)
        HidingWatchService.refresh(context)
        RingerLockService.refresh(context)
        UpdateCheckWorker.schedule(context)
        // Restored permission deadlines are only words in a file until the worker that enforces
        // them is armed for the earliest one - including one already past, which a backup made
        // before a reinstall can legitimately carry.
        PermissionExpiry.schedule(context)

        if (backup.autostart != null && oldAutostart != null) {
            // The keys name the user as well as the package. A backup written before that holds
            // bare package names, and those parse as the owner's, which is where they were from.
            (oldAutostart - backup.autostart).forEach { key ->
                PackageTools.setOpBlocked(
                    context, FirewallKey.packageOf(key), AutoStartGate.OP, false,
                    FirewallKey.userIdOf(key)
                )
            }
            (backup.autostart - oldAutostart).forEach { key ->
                PackageTools.setOpBlocked(
                    context, FirewallKey.packageOf(key), AutoStartGate.OP, true,
                    FirewallKey.userIdOf(key)
                )
            }
        }

        applied
    }.also { applied ->
        // The firewall list is this app's own record; the platform has to be asked to apply it.
        if (applied != null) PackageTools.reapplyNetworkBlocked(context)
    }

    private fun accessibilityPreferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(
            AccessibilityKeepAlive.FILE,
            Context.MODE_PRIVATE
        )

    private fun bookmarkPreferences(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(
            ShellBookmarks.PREFS,
            Context.MODE_PRIVATE
        )

    /**
     * Whether a restore may write [key]: on the allowlist (or a known
     * per-package prefix), well-formed, and not excluded. The security
     * switches are in [EXCLUDED_KEYS], so they are never restored - and
     * because apply only removes restorable keys, restoring cannot clear
     * them either.
     */
    private fun isRestorable(key: String): Boolean {
        if (key in EXCLUDED_KEYS || EXCLUDED_PREFIXES.any { key.startsWith(it) }) return false
        if (!KEY_SHAPE.matches(key)) return false
        return key in RESTORABLE_KEYS || RESTORABLE_PREFIXES.any { key.startsWith(it) }
    }

    private fun isEligible(key: String): Boolean =
        PERMISSION_EXPIRY_PREFIXES.any { key.startsWith(it) } ||
            (key !in EXCLUDED_KEYS && EXCLUDED_PREFIXES.none { key.startsWith(it) })

    private fun shellAvailable(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    private fun decodePackages(array: JSONArray): Set<String>? {
        if (array.length() > MAX_ENTRIES_PER_SECTION) return null
        val packages = mutableSetOf<String>()
        for (index in 0 until array.length()) {
            val packageName = array.opt(index) as? String ?: return null
            if (packageName.isNotBlank()) packages.add(packageName)
        }
        return packages
    }

    private fun encode(preferences: SharedPreferences): JSONObject {
        val result = JSONObject()
        preferences.all.forEach { (key, value) ->
            if (!isEligible(key)) return@forEach
            encodeValue(value)?.let { result.put(key, it) }
        }
        return result
    }

    private fun decode(json: JSONObject): Map<String, Value>? {
        if (json.length() > MAX_ENTRIES_PER_SECTION) return null
        val result = mutableMapOf<String, Value>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (!KEY_SHAPE.matches(key)) return null
            val value = json.optJSONObject(key)?.let(::decodeValue) ?: return null
            result[key] = value
        }
        return result
    }

    private fun encodeValue(value: Any?): JSONObject? {
        return when (value) {
            is Boolean -> JSONObject().put(KEY_TYPE, "boolean").put(KEY_VALUE, value)
            is String -> JSONObject().put(KEY_TYPE, "string").put(KEY_VALUE, value)
            is Int -> JSONObject().put(KEY_TYPE, "int").put(KEY_VALUE, value)
            is Long -> JSONObject().put(KEY_TYPE, "long").put(KEY_VALUE, value)
            is Float -> value.takeIf { it.isFinite() }?.let { finite ->
                JSONObject().put(KEY_TYPE, "float").put(KEY_VALUE, finite)
            }

            is Set<*> -> {
                val strings = value.mapNotNull { it as? String }
                if (strings.size != value.size) return null
                JSONObject()
                    .put(KEY_TYPE, "string_set")
                    .put(KEY_VALUE, JSONArray(strings.sorted()))
            }

            else -> null
        }
    }

    private fun decodeValue(json: JSONObject): Value? {
        if (!json.has(KEY_VALUE)) return null

        // Types are checked, not coerced: a backup that says "boolean" and
        // carries a string is malformed or hand-edited, and guessing what it
        // meant is how a security switch ends up flipped by a file.
        val raw = json.opt(KEY_VALUE)
        return when (json.optString(KEY_TYPE)) {
            "boolean" -> (raw as? Boolean)?.let { Value.Bool(it) }
            "string" -> (raw as? String)
                ?.takeIf { it.length <= MAX_STRING_LENGTH }
                ?.let { Value.Text(it) }
            "int" -> (raw as? Number)
                ?.takeIf { it.toDouble() % 1.0 == 0.0 && it.toDouble() in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble() }
                ?.let { Value.IntValue(it.toInt()) }
            "long" -> (raw as? Number)
                ?.takeIf { it.toDouble() % 1.0 == 0.0 }
                ?.let { Value.LongValue(it.toLong()) }
            "float" -> (raw as? Number)
                ?.let { it.toFloat().takeIf { value -> value.isFinite() } }
                ?.let { Value.FloatValue(it) }

            "string_set" -> {
                val array = json.optJSONArray(KEY_VALUE) ?: return null
                if (array.length() > MAX_SET_SIZE) return null
                val values = mutableSetOf<String>()
                for (index in 0 until array.length()) {
                    val item = array.opt(index) as? String ?: return null
                    if (item.length > MAX_STRING_LENGTH) return null
                    values.add(item)
                }
                Value.StringSetValue(values)
            }

            else -> null
        }
    }
}
