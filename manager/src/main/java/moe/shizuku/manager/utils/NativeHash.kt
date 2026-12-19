package moe.shizuku.manager.utils

import java.io.File
import java.security.MessageDigest

/**
 * Streaming SHA-256 for the downloaded update APK, backed by the Rust
 * `libshizaki_hash.so` (manager/src/main/rust/shizaki-hash) when it is
 * present.
 *
 * The Rust library is an optimisation of memory, not a requirement: local
 * builds without the Rust artifacts, an ABI we did not ship, or any native
 * failure all fall back to a streaming [MessageDigest] here. Either way
 * the file is read in chunks — the old implementation loaded the whole
 * APK with `readBytes()` before hashing it. Update verification must
 * never break because of the native library, so every native call is
 * guarded and a null/exception simply means "use the fallback".
 */
object NativeHash {

    private val loaded: Boolean = runCatching {
        System.loadLibrary("shizaki_hash")
    }.isSuccess

    /** Rust entry point: lowercase hex digest, or null on any failure. */
    private external fun sha256File(path: String): String?

    /** Lowercase hex SHA-256 of [file], streamed in chunks either way. */
    fun sha256(file: File): String {
        if (loaded) {
            val native = runCatching { sha256File(file.absolutePath) }.getOrNull()
            // A well-formed digest is the only native answer we trust; a
            // malformed one (wrong length, non-hex) falls through to the
            // Kotlin implementation rather than failing verification.
            if (native != null && native.length == 64 &&
                native.all { it in '0'..'9' || it in 'a'..'f' }
            ) {
                return native
            }
        }
        return sha256Streaming(file)
    }

    private fun sha256Streaming(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
