package moe.shizuku.manager.module

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The KernelSU/WebUI X shape of the module bridge.
 *
 * A page written for those managers must find the answers it was written against, and nothing
 * about the other name may loosen the rules: the options are bounded to the module's own
 * directory, the callback is only ever a plain identifier, and the command line the user
 * approves is the whole of what runs.
 */
class ModuleKsuBridgeTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun moduleDir(): File = File(folder.root, "my-module").apply {
        mkdirs()
        File(this, "webroot").mkdirs()
    }

    private fun supported(optionsJson: String?, dir: File): ModuleKsu.Options.Supported {
        val options = ModuleKsu.optionsFrom(optionsJson, dir)
        assertTrue("expected options to be honoured, not refused", options is ModuleKsu.Options.Supported)
        return options as ModuleKsu.Options.Supported
    }

    private fun refused(optionsJson: String?, dir: File): String {
        val options = ModuleKsu.optionsFrom(optionsJson, dir)
        assertTrue("expected options to be refused", options is ModuleKsu.Options.Refused)
        return (options as ModuleKsu.Options.Refused).reason
    }

    @Test
    fun `no options means the module directory and no extra environment`() {
        val dir = moduleDir()
        assertEquals(dir.canonicalFile, supported(null, dir).cwd)
        assertEquals(dir.canonicalFile, supported("", dir).cwd)
        assertEquals(dir.canonicalFile, supported("{}", dir).cwd)
        assertTrue(supported("{}", dir).env.isEmpty())
    }

    @Test
    fun `cwd may name the module directory or a folder inside it`() {
        val dir = moduleDir()
        assertEquals(dir.canonicalFile, supported("""{"cwd":"${dir.absolutePath}"}""", dir).cwd)
        assertEquals(
            File(dir, "webroot").canonicalFile,
            supported("""{"cwd":"webroot"}""", dir).cwd
        )
        assertEquals(
            File(dir, "webroot").canonicalFile,
            supported("""{"cwd":"${File(dir, "webroot").absolutePath}"}""", dir).cwd
        )
    }

    @Test
    fun `cwd may not leave the module directory`() {
        val dir = moduleDir()
        assertTrue(refused("""{"cwd":"/sdcard"}""", dir).contains("cwd"))
        assertTrue(refused("""{"cwd":".."}""", dir).contains("cwd"))
        assertTrue(refused("""{"cwd":"webroot/../.."}""", dir).contains("cwd"))
        // A sibling whose name merely starts with the module's is still outside it.
        val sibling = File(folder.root, "my-module-evil").apply { mkdirs() }
        assertTrue(refused("""{"cwd":"${sibling.absolutePath}"}""", dir).contains("cwd"))
    }

    @Test
    fun `env is honoured for plain names and refused otherwise`() {
        val dir = moduleDir()
        val options = supported("""{"env":{"FOO":"bar baz","_X1":"y"}}""", dir)
        assertEquals(mapOf("FOO" to "bar baz", "_X1" to "y"), options.env)

        assertTrue(refused("""{"env":{"1FOO":"bar"}}""", dir).contains("env"))
        assertTrue(refused("""{"env":{"FOO-BAR":"bar"}}""", dir).contains("env"))
        assertTrue(refused("""{"env":{"FOO":{"nested":true}}}""", dir).contains("env"))
        assertTrue(refused("""{"env":"FOO=bar"}""", dir).contains("env"))
    }

    @Test
    fun `an unknown option is refused by name, and malformed options too`() {
        val dir = moduleDir()
        assertTrue(refused("""{"stdin":"hello"}""", dir).contains("stdin"))
        assertTrue(refused("""{"timeoutSeconds":30}""", dir).contains("timeoutSeconds"))
        assertTrue(refused("{not json", dir).contains("options"))
        assertTrue(refused("""{"cwd":42}""", dir).contains("cwd"))
    }

    @Test
    fun `the command line shows the cd, the exports and the command itself`() {
        val dir = moduleDir()
        val options = supported("""{"cwd":"webroot","env":{"FOO":"a'b"}}""", dir)
        val line = ModuleKsu.commandLine("sh ./run.sh", options, dir)

        assertTrue(line.startsWith("cd '${File(dir, "webroot").canonicalPath}' && "))
        assertTrue(line.contains("export MODDIR='${dir.canonicalPath}'"))
        // The value is quoted, so a quote inside it cannot break out of the assignment.
        assertTrue(line.contains("FOO='a'\\''b'"))
        assertTrue(line.endsWith("; sh ./run.sh"))
    }

    @Test
    fun `spawn arguments are read as a JSON array of strings or not at all`() {
        assertEquals(emptyList<String>(), ModuleKsu.argsFrom(null))
        assertEquals(emptyList<String>(), ModuleKsu.argsFrom("[]"))
        assertEquals(listOf("-d", "a b"), ModuleKsu.argsFrom("""["-d","a b"]"""))

        assertNull(ModuleKsu.argsFrom("""{"not":"an array"}"""))
        assertNull(ModuleKsu.argsFrom("""[1,2]"""))
        assertNull(ModuleKsu.argsFrom("not json"))

        assertEquals("logcat '-d' 'a b'", ModuleKsu.spawnCommandLine("logcat", listOf("-d", "a b")))
        assertEquals("logcat", ModuleKsu.spawnCommandLine("logcat", emptyList()))
    }

    @Test
    fun `a callback name is a plain identifier or it is not called`() {
        assertTrue(ModuleKsu.isCallbackName("exec_123"))
        assertTrue(ModuleKsu.isCallbackName("\$cb"))
        assertFalse(ModuleKsu.isCallbackName(null))
        assertFalse(ModuleKsu.isCallbackName(""))
        assertFalse(ModuleKsu.isCallbackName("a.b"))
        assertFalse(ModuleKsu.isCallbackName("a();evil()"))
        assertFalse(ModuleKsu.isCallbackName("1abc"))
    }

    @Test
    fun `the synchronous exec answers stdout, then stderr after a newline`() {
        assertEquals("hello", ModuleKsu.syncOutput(ModuleActionResult(0, "hello", "")))
        assertEquals("out\nerr", ModuleKsu.syncOutput(ModuleActionResult(1, "out", "err")))
        assertEquals("\nerr", ModuleKsu.syncOutput(ModuleActionResult(1, "", "err")))
    }

    @Test
    fun `callbacks are evaluated with JSON-escaped strings`() {
        val result = ModuleActionResult(3, "a\"b\nc", "e\\f")
        assertEquals(
            """window["cb_1"](3, "a\"b\nc", "e\\f")""",
            ModuleKsu.execCallbackJs("cb_1", result)
        )
        assertEquals(
            """window["cb_1"].stdout.emit('data', "chunk\n")""",
            ModuleKsu.spawnDataJs("cb_1", "stdout", "chunk\n")
        )
    }

    @Test
    fun `a spawn ends with error before exit, and exit alone when it worked`() {
        assertEquals(
            """window["cb"].emit('error', {exitCode: 2, message: "no"});window["cb"].emit('exit', 2)""",
            ModuleKsu.spawnEndJs("cb", ModuleActionResult(2, "", "no"))
        )
        assertEquals(
            """window["cb"].emit('exit', 0)""",
            ModuleKsu.spawnEndJs("cb", ModuleActionResult(0, "ok", ""))
        )
    }

    @Test
    fun `moduleInfo names the module and both spellings of its directory`() {
        val dir = moduleDir()
        File(dir, ModuleProp.FILE_NAME)
            .writeText("id=my-module\nname=My Module\nversion=1.2\nversionCode=12\nauthor=Me\n")
        val module = AdbModule(
            ModuleProp.parse(File(dir, ModuleProp.FILE_NAME).readText())!!,
            dir
        )

        val info = Json.parseToJsonElement(ModuleKsu.moduleInfoJson(module)) as JsonObject
        assertEquals("my-module", info["id"]?.jsonPrimitive?.content)
        assertEquals("1.2", info["version"]?.jsonPrimitive?.content)
        assertEquals(dir.absolutePath, info["moduleDir"]?.jsonPrimitive?.content)
        assertEquals(dir.absolutePath, info["modDir"]?.jsonPrimitive?.content)
        assertTrue(info["webRoot"]?.jsonPrimitive?.content!!.endsWith("webroot"))
    }

    @Test
    fun `a module with only webroot and no webui key is found`() {
        val dir = moduleDir()
        File(dir, "webroot/index.html").writeText("<html></html>")
        File(dir, ModuleProp.FILE_NAME).writeText("id=my-module\nname=My Module\n")

        val module = installedModules(folder.root).single()
        assertEquals("webroot", module.webRoot?.name)
        assertTrue(module.hasWebUi)
    }

    @Test
    fun `package answers keep the order asked and name the missing ones`() {
        val entry = ModuleKsu.PackageEntry(
            packageName = "com.example.app",
            versionName = "1.0",
            versionCode = 10,
            appLabel = "Example",
            isSystem = false,
            uid = 10234
        )
        assertEquals(
            """["com.example.app"]""",
            ModuleKsu.packageNamesJson(listOf(entry))
        )

        val info = Json.parseToJsonElement(
            ModuleKsu.packagesInfoJson(
                listOf("com.missing", "com.example.app"),
                mapOf(entry.packageName to entry)
            )
        ) as JsonArray
        assertEquals(2, info.size)
        val missing = info[0] as JsonObject
        assertEquals("com.missing", missing["packageName"]?.jsonPrimitive?.content)
        assertTrue(missing.containsKey("error"))
        val found = info[1] as JsonObject
        assertEquals("Example", found["appLabel"]?.jsonPrimitive?.content)
        assertEquals("10234", found["uid"]?.jsonPrimitive?.content)
    }
}
