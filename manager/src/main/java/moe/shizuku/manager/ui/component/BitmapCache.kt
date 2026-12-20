package moe.shizuku.manager.ui.component

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Decoded pictures for the catalog and module cards, kept between rows.
 *
 * A card that scrolls away is disposed, and its avatar or banner was fetched
 * and decoded again on the way back - at whatever size the author uploaded,
 * which for a banner can be a multi-megabyte bitmap behind a card a few
 * hundred pixels wide, decoded on the main thread. Here the decode is on IO,
 * downsampled to about the size drawn, and the result is cached by the
 * caller's key (a URL, or a file with its mtime) in a bounded LruCache.
 */
object BitmapCache {

    private val cache = object : LruCache<String, ImageBitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }

    /** The cached picture for [key] at [maxPx], or null when not decoded yet. */
    fun peek(key: String, maxPx: Int): ImageBitmap? = cache.get("$key@$maxPx")

    /**
     * The picture for [key], fetching its bytes with [fetch] only on a miss.
     *
     * [maxPx] is the largest dimension worth keeping; the decode samples down
     * by powers of two to the first size at or under twice that, which is what
     * BitmapFactory can do without a second scaling pass.
     */
    suspend fun load(
        key: String,
        maxPx: Int,
        fetch: suspend () -> ByteArray
    ): ImageBitmap? {
        // The size is part of the key: the same avatar is a 44dp picture in
        // one list and a card-wide banner in another.
        val sizedKey = "$key@$maxPx"
        cache.get(sizedKey)?.let { return it }
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = fetch()
                decodeDownsampled(bytes, maxPx)?.asImageBitmap()
            }.getOrNull()
        }
        if (bitmap != null) cache.put(sizedKey, bitmap)
        return bitmap
    }

    /** The picture in [file], keyed by its path, mtime and length so an update is seen. */
    suspend fun loadFile(file: File, maxPx: Int): ImageBitmap? {
        val key = file.absolutePath + "#" + file.lastModified() + "#" + file.length() +
            "@" + maxPx
        cache.get(key)?.let { return it }
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                decodeDownsampled(file.readBytes(), maxPx)?.asImageBitmap()
            }.getOrNull()
        }
        if (bitmap != null) cache.put(key, bitmap)
        return bitmap
    }

    private fun decodeDownsampled(bytes: ByteArray, maxPx: Int): android.graphics.Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxPx &&
            bounds.outHeight / (sample * 2) >= maxPx
        ) {
            sample *= 2
        }
        // A wide banner is bounded by its width alone: the loop above stops
        // when either side would fall under, so keep sampling on the long side.
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}
