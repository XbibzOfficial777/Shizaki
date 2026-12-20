package moe.shizuku.manager.module

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The BusyBox ash wrapping compat-format commands run in.
 *
 * The fixture is the syntax that failed on a real phone: Stellar Tweaks'
 * `customize.sh` opens with `function name() { ... }`, which Android's system `sh`
 * rejects with `syntax error: unexpected '('` and BusyBox ash (bash-compatible)
 * accepts - verified against the bundled Magisk BusyBox 1.36.1.1 binary itself,
 * where the same fixture exits 2 under a POSIX sh and 0 under `busybox ash`.
 * What is asserted here is that such a command is handed to that ash, quoted whole,
 * and that a module with no BusyBox known still runs unwrapped as before.
 */
class ModuleShellTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val stellarFixture = """
        function detect_env() { echo "Axeron detected"; }
        detect_env
        [[ "${'$'}ARCH" == arm64* ]] && echo ok
    """.trimIndent()

    @Test
    fun `a compat command is wrapped in busybox ash standalone, quoted whole`() {
        val wrapped = ModuleShell.wrap(stellarFixture, path = "/data/app/lib/arm64/libbusybox.so")
        assertTrue(wrapped.startsWith("ASH_STANDALONE=1 '/data/app/lib/arm64/libbusybox.so' ash -c '"))
        // The fixture survives quoting byte for byte inside the ash -c argument.
        assertTrue(wrapped.contains("function detect_env()"))
        assertTrue(wrapped.endsWith("'"))
    }

    @Test
    fun `without a known busybox the command runs unwrapped`() {
        assertEquals(stellarFixture, ModuleShell.wrap(stellarFixture, path = null))
    }

    @Test
    fun `quotes inside the command cannot break out of the ash argument`() {
        val wrapped = ModuleShell.wrap("echo 'hi'; rm -rf /", path = "/bin/libbusybox.so")
        assertTrue(wrapped.contains("'\\''hi'\\''"))
        assertFalse(wrapped.contains("ash -c 'echo 'hi'"))
    }

    @Test
    fun `install failed marker is read off disk`() {
        val dir = folder.newFolder("stellar")
        File(dir, ModuleProp.FILE_NAME).writeText("id=stellar\nname=Stellar Tweaks\n")
        val module = AdbModule(ModuleProp.parse("id=stellar\nname=Stellar Tweaks\n")!!, dir)
        assertFalse(module.installFailed)
        File(dir, AdbModule.INSTALL_FAILED_MARKER).writeText("customize.sh exit 1\n")
        assertTrue(module.installFailed)
    }
}
