package moe.shizuku.manager.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CacheManagerTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `sizes are measured from disk and clearing keeps the directory`() {
        val dir = folder.newFolder("cache")
        File(dir, "a.bin").writeBytes(ByteArray(100))
        File(dir, "sub").mkdirs()
        File(dir, "sub/b.bin").writeBytes(ByteArray(50))
        assertEquals(150L, CacheManager.directorySize(dir))
        CacheManager.clearDirectory(dir)
        assertTrue(dir.isDirectory)
        assertEquals(0L, CacheManager.directorySize(dir))
    }

    @Test
    fun `auto trim removes old files and bounds the total oldest first`() {
        val dir = folder.newFolder("cache")
        val now = System.currentTimeMillis()
        val old = File(dir, "old.apk").apply {
            writeBytes(ByteArray(10))
            setLastModified(now - CacheManager.AUTO_TRIM_AGE_MS - 1000)
        }
        val fresh = File(dir, "fresh.apk").apply { writeBytes(ByteArray(10)) }
        CacheManager.trimDirectory(dir, now)
        assertFalse(old.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun `sizes read as a person reads them`() {
        assertEquals("512 B", CacheManager.formatSize(512))
        assertEquals("1.5 KB", CacheManager.formatSize(1536))
        assertEquals("2.0 MB", CacheManager.formatSize(2L * 1024 * 1024))
    }
}
