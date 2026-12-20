package moe.shizuku.manager.module

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The command a module's script is run as.
 *
 * This string is the whole of the module's contract: the environment variables it may rely on, the
 * directory it is run from, and nothing else. A module in this format is written against the names
 * here, so they are asserted rather than assumed - a typo in one of them is a module that silently
 * finds nothing where it expects itself to be.
 */
class ModuleCommandTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun module(name: String = "my-module"): AdbModule {
        val dir = folder.newFolder(name)
        File(dir, ModuleProp.FILE_NAME).writeText("id=$name\nname=$name\n")
        return AdbModule(ModuleProp.parse("id=$name\nname=$name\n")!!, dir)
    }

    private fun command(module: AdbModule, mode: ModuleAccessMode = ModuleAccessMode.SAFE) =
        moduleScriptCommand(
            module = module,
            script = File(module.directory, "action.sh"),
            mode = mode,
            trusted = false,
            background = false
        )

    @Test
    fun `the module is run from its own directory with the environment the format promises`() {
        val module = module()
        val command = command(module, ModuleAccessMode.FULL)

        assertTrue(command.full.startsWith("cd '${module.directory.absolutePath}' && "))
        assertTrue(command.full.contains("MODDIR='${module.directory.absolutePath}'"))
        assertTrue(command.full.contains("ASH_STANDALONE=1"))
        assertTrue(command.full.contains("SHIZUKU_MODULE_ID='my-module'"))
        assertTrue(command.full.contains("SHIZUKU_MODULE_MODE='full'"))
        assertTrue(command.full.contains("SHIZUKU_MODULE_TRUSTED=0"))
        assertTrue(command.full.contains("SHIZUKU_MODULE_BACKGROUND=0"))
        assertTrue(command.full.endsWith("sh '${File(module.directory, "action.sh").absolutePath}'"))
    }

    @Test
    fun `safe mode is what an unset or unknown mode means`() {
        assertEquals(ModuleAccessMode.SAFE, ModuleAccessMode.fromValue(null))
        assertEquals(ModuleAccessMode.SAFE, ModuleAccessMode.fromValue("nonsense"))
        assertEquals(ModuleAccessMode.FULL, ModuleAccessMode.fromValue("full"))
        assertTrue(command(module()).full.contains("SHIZUKU_MODULE_MODE='safe'"))
    }

    @Test
    fun `trust and background are passed as the 1 or 0 the format uses`() {
        val module = module()

        val command = moduleScriptCommand(
            module = module,
            script = File(module.directory, "service.sh"),
            mode = ModuleAccessMode.FULL,
            trusted = true,
            background = true
        )

        assertTrue(command.full.contains("SHIZUKU_MODULE_TRUSTED=1"))
        assertTrue(command.full.contains("SHIZUKU_MODULE_BACKGROUND=1"))
    }

    @Test
    fun `a value with a quote in it cannot break out of its own quoting`() {
        assertEquals("'it'\\''s'", shellQuote("it's"))

        val dir = File(folder.root, "dir with ' and a space")
        dir.mkdirs()
        File(dir, ModuleProp.FILE_NAME).writeText("id=odd-module\nname=Odd\n")
        val module = AdbModule(ModuleProp.parse("id=odd-module\nname=Odd\n")!!, dir)

        val command = command(module)

        // The path appears twice - as the directory to run from and as MODDIR - and both are a
        // single shell word each.
        assertEquals(2, Regex(Regex.escape("'${dir.absolutePath.replace("'", "'\\''")}'")).findAll(command.full).count())
    }

    @Test
    fun `a customize module without axeronPlugin still gets the installer environment`() {
        // Stellar Tweaks' shape: customize.sh, no axeronPlugin declaration. Its
        // installer detects the environment from these variables and aborted with
        // "No environment detected" when it got none of them.
        val module = module("stellar-like")
        File(module.directory, "customize.sh").writeText("ui_print hi\n")

        val env = moduleCompatEnv(module, arch = "arm64", apiLevel = 35)
        assertTrue(env.contains("AXERON=true"))
        assertTrue(env.contains("AXERONVER=30000"))
        assertTrue(env.contains("AXERON_PLUGIN='stellar-like'"))
        assertTrue(env.contains("BOOTMODE=true"))
        assertTrue(env.contains("ARCH='arm64'"))
        assertTrue(env.contains("IS64BIT=true"))
        assertTrue(env.contains("API=35"))
        assertTrue(env.contains("TMPDIR='${File(folder.root, "cache").absolutePath}'"))
        // The folders the variables name are real.
        assertTrue(File(folder.root, "cache").isDirectory)
        assertTrue(File(folder.root, "bin").isDirectory)
    }

    @Test
    fun `an action module gets the AxManager environment and the WebUI helper`() {
        // AxManager gives every plugin process the same environment, action.sh included:
        // AXERON, AXERONVER, AXERONDIR/BIN/XBIN, TMPDIR, HOSTNAME, AXERON_PLUGIN, and
        // $AXERONXBIN:$AXERONBIN at the front of PATH.
        val module = module("stellar-like")
        File(module.directory, "action.sh").writeText("echo hi\n")
        File(module.directory, "webroot").mkdirs()
        File(module.directory, "webroot/index.html").writeText("<html></html>")

        val env = moduleCompatEnv(module, arch = "arm64", apiLevel = 35)
        assertTrue(env.contains("HOSTNAME=axeron"))
        assertTrue(env.contains("AXERON=true"))
        assertTrue(env.contains("SHIZAKI_WEBUI=true"))
        assertTrue(env.contains("AXERON_PLUGIN='stellar-like'"))
        val bin = File(folder.root, "bin")
        val xbin = File(folder.root, "xbin")
        assertTrue(env.contains("PATH='${xbin.absolutePath}':'${bin.absolutePath}':\$PATH"))
        // The helper a script opens its own WebUI with, in AXERONBIN, executable.
        val helper = File(bin, "shizaki-webui")
        assertTrue(helper.isFile)
        assertTrue(helper.canExecute())
        val text = helper.readText()
        assertTrue(text.contains("moe.shizuku.manager.module.ModuleWebUiActivity"))
        assertTrue(text.contains("axwebui:\$id"))
        assertTrue(text.contains("AXERON_PLUGIN"))
    }

    @Test
    fun `customize runs sourced with installer variables and functions`() {
        val module = module("stellar-like")
        val script = File(module.directory, "customize.sh").apply { writeText("ui_print hi\n") }
        val zip = File(folder.root, "cache/stellar-like-install.zip")

        val line = moduleCustomizeCommand(module, script, zip, arch = "arm64", apiLevel = 35)

        assertEquals("customize.sh", line.shown)
        assertTrue(line.full.contains("MODPATH='${module.directory.absolutePath}'"))
        assertTrue(line.full.contains("ZIPFILE='${zip.absolutePath}'"))
        assertTrue(line.full.contains("AXERON=true"))
        assertTrue(line.full.contains("ui_print()"))
        assertTrue(line.full.contains("abort()"))
        assertTrue(line.full.contains("set_perm()"))
        assertTrue(line.full.contains("set_perm_recursive()"))
        assertTrue(line.full.endsWith(". '${script.absolutePath}'"))
        // The environment is the folded detail, not the headline.
        assertTrue(line.detail!!.contains("AXERONDIR="))
    }

    @Test
    fun `customize exports its environment before defining functions`() {
        // Regression, beta .14 on a real phone: `VAR=value ui_print() { ...; }` is a
        // parse error in ash (exit 2, syntax error: unexpected "("), because an
        // assignment prefix is only legal before a command. The environment must be
        // exported as its own command, terminated before the function definitions.
        val module = module("stellar-like")
        val script = File(module.directory, "customize.sh").apply { writeText("ui_print hi\n") }

        val line = moduleCustomizeCommand(module, script, null, arch = "arm64", apiLevel = 35)

        assertTrue(line.full.contains("&& export MODDIR="))
        val exportEnd = line.full.indexOf("; ui_print()")
        assertTrue(exportEnd > 0)
        assertTrue(line.full.substring(0, exportEnd).contains("AXERON=true"))
    }

    @Test
    fun `installer arch names follow the documented values`() {
        assertEquals("arm64", installerArch(listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("arm", installerArch(listOf("armeabi-v7a", "armeabi")))
        assertEquals("x64", installerArch(listOf("x86_64", "x86")))
        assertEquals("x86", installerArch(listOf("x86")))
    }

    @Test
    fun `the limits are the ones the format documents`() {
        assertEquals(120, ModuleRunLimits.SCRIPT_TIMEOUT_SECONDS)
        assertEquals(124, ModuleRunLimits.TIMEOUT_EXIT_CODE)
        assertEquals(64 * 1024, ModuleRunLimits.MAX_OUTPUT_BYTES)

        // What a page may ask for with timeoutSeconds, and what it is clamped to.
        assertEquals(1, ModuleRunLimits.MIN_WEB_UI_TIMEOUT_SECONDS)
        assertEquals(600, ModuleRunLimits.MAX_WEB_UI_TIMEOUT_SECONDS)
    }

    @Test
    fun `extinguish finds the daemon by its plugin environment and binary name`() {
        val module = module("stellar")
        val bin = File(module.directory, "system/bin").apply { mkdirs() }
        File(bin, "stellar-daemon").writeText("x")
        val command = moduleExtinguishCommand(module)
        // A daemon started by name has no module path in its command line; the
        // AXERON_PLUGIN entry it inherited is the marker that finds it.
        assertTrue(command.contains("/proc/[0-9]*"))
        assertTrue(command.contains("grep -qx 'AXERON_PLUGIN=stellar'"))
        assertTrue(command.contains("pkill -x 'stellar-daemon'"))
        assertTrue(!command.contains("pkill -f"))
    }

    @Test
    fun `the axeron plugin path is bridged to the real module directory`() {
        val module = module("stellar")
        val command = axeronPluginLinkCommand(module)
        assertTrue(
            command.contains(
                "/data/user_de/0/com.android.shell/axeron/plugins/stellar"
            )
        )
        assertTrue(command.contains("ln -s '${module.directory.absolutePath}'"))
        // An existing real .config is moved in, never just deleted.
        assertTrue(command.contains("cp -a"))
    }
}
