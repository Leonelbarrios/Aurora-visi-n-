package com.example.performance

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.annotation.VisibleForTesting
import com.example.core.DeviceTierHelper
import com.example.domain.model.GamingProfile
import com.example.ui.common.AuroraArtworkPalette
import com.example.ui.common.AuroraDynamicPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class ArtworkCache(private val context: Context) {

    private val isLowRam = DeviceTierHelper.inspect(context).recommendedUltraLight
    private val maxCacheKb: Int = if (isLowRam) 2048 else 4096

    // Bounded LRU cache of compact Android Bitmaps (RGB_565 on low-RAM devices)
    private val memoryCache = object : LruCache<String, Bitmap>(maxCacheKb) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return (value.allocationByteCount / 1024).coerceAtLeast(1)
        }
    }

    // Bounded LRU cache of negative lookups (missing/unreadable URIs) with TTL to prevent scroll re-decode churn
    private val negativeCache = LruCache<String, Long>(128)

    // Bounded LRU cache of dynamic HSV/WCAG palettes keyed by artwork/theme signature
    private val paletteCache = LruCache<String, AuroraDynamicPalette>(32)

    private val decodeSemaphore = Semaphore(2)

    @Volatile
    private var currentProfile: GamingProfile = GamingProfile.OFF

    @Volatile
    var allowArtworkDecoding: Boolean = true
        private set

    private fun useCompactRgb565(): Boolean = isLowRam || currentProfile != GamingProfile.OFF

    fun setGamingProfile(profile: GamingProfile) {
        currentProfile = profile
        when (profile) {
            GamingProfile.EXTREME -> {
                allowArtworkDecoding = false
                clearAll()
            }
            GamingProfile.BALANCED -> {
                allowArtworkDecoding = true
                memoryCache.trimToSize(maxCacheKb / 2)
            }
            GamingProfile.OFF -> {
                allowArtworkDecoding = true
            }
        }
    }

    fun getCached(key: String): Bitmap? = memoryCache.get(key)

    fun peekCachedBitmap(trackUri: String?, albumArtUri: String?): Bitmap? {
        if (trackUri.isNullOrBlank() && albumArtUri.isNullOrBlank()) return null
        val base = albumArtUri ?: trackUri ?: return null
        val prefix = "${base}_"
        var best: Bitmap? = null
        var bestEdge = 0
        for ((k, bmp) in memoryCache.snapshot()) {
            if (k.startsWith(prefix) && !bmp.isRecycled) {
                val edge = maxOf(bmp.width, bmp.height)
                if (edge > bestEdge) {
                    best = bmp
                    bestEdge = edge
                }
            }
        }
        return best
    }

    suspend fun loadThumbnail(
        trackUri: String,
        albumArtUri: String?,
        targetPx: Int = if (isLowRam) 160 else 256
    ): Bitmap? {
        val safeTargetPx = targetPx.coerceIn(48, MAX_ARTWORK_PX)
        val baseKey = albumArtUri ?: trackUri
        val cacheKey = "${baseKey}_$safeTargetPx"
        memoryCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }
        if (!allowArtworkDecoding || isNegativelyCached(cacheKey)) return null

        // Reuse an already-decoded larger bitmap from RAM without touching disk or recycling the source
        reuseFromLargerCached(prefix = "${baseKey}_", targetPx = safeTargetPx, targetKey = cacheKey)
            ?.let { return it }

        return decodeSemaphore.withPermit {
            memoryCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return@withPermit it }
            if (!allowArtworkDecoding || isNegativelyCached(cacheKey)) return@withPermit null
            reuseFromLargerCached(prefix = "${baseKey}_", targetPx = safeTargetPx, targetKey = cacheKey)
                ?.let { return@withPermit it }

            withContext(Dispatchers.IO) {
                val bmp = decodeCompactBitmap(trackUri, albumArtUri, safeTargetPx)
                if (bmp != null) {
                    if (allowArtworkDecoding) {
                        memoryCache.put(cacheKey, bmp)
                        negativeCache.remove(cacheKey)
                    }
                } else if (allowArtworkDecoding) {
                    markNegative(cacheKey)
                }
                bmp
            }
        }
    }

    private fun reuseFromLargerCached(
        prefix: String,
        targetPx: Int,
        targetKey: String
    ): Bitmap? {
        val snapshot = memoryCache.snapshot()
        var bestSource: Bitmap? = null
        var bestSize = Int.MAX_VALUE
        for ((k, bmp) in snapshot) {
            if (k.startsWith(prefix) && !bmp.isRecycled) {
                val edge = maxOf(bmp.width, bmp.height)
                if (edge >= targetPx && edge < bestSize) {
                    bestSource = bmp
                    bestSize = edge
                }
            }
        }
        val source = bestSource ?: return null
        if (bestSize <= targetPx + 24 && (!useCompactRgb565() || source.config == Bitmap.Config.RGB_565)) {
            return source
        }
        val scale = minOf(
            targetPx.toFloat() / source.width.coerceAtLeast(1).toFloat(),
            targetPx.toFloat() / source.height.coerceAtLeast(1).toFloat(),
            1f
        )
        val outW = (source.width * scale).toInt().coerceAtLeast(1)
        val outH = (source.height * scale).toInt().coerceAtLeast(1)
        return runCatching {
            val scaled = Bitmap.createScaledBitmap(source, outW, outH, true)
            val finalBmp = if (useCompactRgb565() && scaled.config != Bitmap.Config.RGB_565) {
                val rgb = scaled.copy(Bitmap.Config.RGB_565, false)
                if (rgb != null) {
                    if (scaled !== source) scaled.recycle()
                    rgb
                } else {
                    scaled
                }
            } else {
                scaled
            }
            if (allowArtworkDecoding && !finalBmp.isRecycled) {
                memoryCache.put(targetKey, finalBmp)
            }
            finalBmp
        }.getOrNull()
    }

    suspend fun loadVideoThumbnail(
        videoUri: String,
        targetWidthPx: Int = if (isLowRam) 200 else 320,
        targetHeightPx: Int = if (isLowRam) 112 else 180
    ): Bitmap? {
        val cacheKey = "vid_${videoUri}_${targetWidthPx}x${targetHeightPx}"
        memoryCache.get(cacheKey)?.let { return it }
        if (!allowArtworkDecoding || isNegativelyCached(cacheKey)) return null

        return decodeSemaphore.withPermit {
            memoryCache.get(cacheKey)?.let { return@withPermit it }
            if (!allowArtworkDecoding || isNegativelyCached(cacheKey)) return@withPermit null

            withContext(Dispatchers.IO) {
                val bmp = decodeVideoThumbnailBitmap(videoUri, targetWidthPx, targetHeightPx)
                if (bmp != null) {
                    if (allowArtworkDecoding) {
                        memoryCache.put(cacheKey, bmp)
                        negativeCache.remove(cacheKey)
                    }
                } else if (allowArtworkDecoding) {
                    markNegative(cacheKey)
                }
                bmp
            }
        }
    }

    private fun isNegativelyCached(key: String): Boolean {
        val ts = negativeCache.get(key) ?: return false
        val expired = (System.currentTimeMillis() - ts) > NEGATIVE_TTL_MS
        if (expired) {
            negativeCache.remove(key)
            return false
        }
        return true
    }

    private fun markNegative(key: String) {
        negativeCache.put(key, System.currentTimeMillis())
    }

    suspend fun extractDynamicPalette(
        bitmap: Bitmap?,
        paletteKey: String,
        isLightTheme: Boolean,
        canvasColor: Int,
        textPrimaryColor: Int,
        textSecondaryColor: Int,
        fallbackAccent: Int
    ): AuroraDynamicPalette {
        val fullKey = "$paletteKey|$isLightTheme|$canvasColor|$fallbackAccent"
        paletteCache.get(fullKey)?.let { return it }
        return withContext(Dispatchers.Default) {
            paletteCache.get(fullKey)?.let { return@withContext it }
            val palette = AuroraArtworkPalette.extract(
                bitmap = bitmap,
                isLightTheme = isLightTheme,
                canvasColor = canvasColor,
                textPrimaryColor = textPrimaryColor,
                textSecondaryColor = textSecondaryColor,
                fallbackAccent = fallbackAccent
            )
            if (allowArtworkDecoding) {
                paletteCache.put(fullKey, palette)
            }
            palette
        }
    }

    suspend fun extractAccentArgb(bitmap: Bitmap?): Int? {
        if (bitmap == null || bitmap.isRecycled) return null
        return withContext(Dispatchers.Default) {
            val palette = AuroraArtworkPalette.extract(
                bitmap = bitmap,
                isLightTheme = false,
                canvasColor = android.graphics.Color.rgb(7, 9, 15),
                textPrimaryColor = android.graphics.Color.rgb(244, 247, 252),
                textSecondaryColor = android.graphics.Color.rgb(148, 163, 184),
                fallbackAccent = android.graphics.Color.rgb(56, 189, 248)
            )
            if (palette.usedFallback) null else palette.accentColor
        }
    }

    private fun decodeCompactBitmap(
        trackUri: String,
        albumArtUri: String?,
        targetPx: Int
    ): Bitmap? {
        val compactRgb = useCompactRgb565()
        if (!albumArtUri.isNullOrBlank()) {
            try {
                val uri = Uri.parse(albumArtUri)
                if (!compactRgb &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    uri.scheme == android.content.ContentResolver.SCHEME_CONTENT
                ) {
                    runCatching {
                        context.contentResolver.loadThumbnail(uri, Size(targetPx, targetPx), null)
                            .let { compactBitmap(it, targetPx, targetPx, false) }
                    }.getOrNull()?.let { return it }
                }
                decodeSampledFromUri(uri, targetPx)?.let {
                    return compactBitmap(it, targetPx, targetPx, compactRgb)
                }
            } catch (_: Exception) {
                // Fallback below
            }
        }

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(trackUri))
            val embedded = retriever.embeddedPicture
            if (embedded != null) {
                decodeSampledFromBytes(embedded, targetPx)?.let {
                    compactBitmap(it, targetPx, targetPx, compactRgb)
                }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun decodeVideoThumbnailBitmap(
        videoUri: String,
        targetWidthPx: Int,
        targetHeightPx: Int
    ): Bitmap? {
        val uri = runCatching { Uri.parse(videoUri) }.getOrNull() ?: return null
        val safeW = targetWidthPx.coerceAtLeast(96)
        val safeH = targetHeightPx.coerceAtLeast(54)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.contentResolver.loadThumbnail(uri, Size(safeW, safeH), null)
            }.getOrNull()?.let { loaded ->
                return compactBitmap(loaded, safeW, safeH, useCompactRgb565())
            }
        }

        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val rawFrame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    1_500_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    safeW,
                    safeH
                ) ?: retriever.getScaledFrameAtTime(
                    0L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    safeW,
                    safeH
                )
            } else {
                retriever.getFrameAtTime(
                    1_500_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: retriever.getFrameAtTime(
                    0L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
            }
            rawFrame?.let { compactBitmap(it, safeW, safeH, useCompactRgb565()) }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun compactBitmap(
        source: Bitmap,
        maxWidth: Int,
        maxHeight: Int,
        forceRgb565: Boolean
    ): Bitmap {
        val w = source.width.coerceAtLeast(1)
        val h = source.height.coerceAtLeast(1)
        val scale = minOf(
            maxWidth.toFloat() / w.toFloat(),
            maxHeight.toFloat() / h.toFloat(),
            1f
        )
        val targetW = (w * scale).toInt().coerceAtLeast(1)
        val targetH = (h * scale).toInt().coerceAtLeast(1)

        var working = source
        if (targetW < w || targetH < h) {
            val scaled = Bitmap.createScaledBitmap(working, targetW, targetH, true)
            if (scaled !== working) {
                working.recycle()
                working = scaled
            }
        }
        if (forceRgb565 && working.config != Bitmap.Config.RGB_565) {
            val rgb565 = working.copy(Bitmap.Config.RGB_565, false)
            if (rgb565 != null) {
                working.recycle()
                working = rgb565
            }
        }
        return working
    }

    private fun decodeSampledFromUri(uri: Uri, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= targetPx &&
            bounds.outHeight / (sampleSize * 2) >= targetPx
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = if (useCompactRgb565()) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        return context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        }
    }

    private fun decodeSampledFromBytes(data: ByteArray, targetPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= targetPx &&
            bounds.outHeight / (sampleSize * 2) >= targetPx
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = if (useCompactRgb565()) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(data, 0, data.size, decodeOpts)
    }

    @Suppress("DEPRECATION")
    fun onTrimMemory(level: Int) {
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                memoryCache.evictAll()
                paletteCache.evictAll()
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                memoryCache.trimToSize(maxCacheKb / 4)
                paletteCache.trimToSize(8)
            }
        }
    }

    fun evictTrack(trackUri: String, albumArtUri: String?) {
        val prefixes = buildList {
            add("${trackUri}_")
            if (!albumArtUri.isNullOrBlank()) add("${albumArtUri}_")
        }
        val keysToRemove = memoryCache.snapshot().keys.filter { key ->
            prefixes.any { prefix -> key.startsWith(prefix) }
        }
        keysToRemove.forEach { memoryCache.remove(it) }
        val negKeys = negativeCache.snapshot().keys.filter { key ->
            prefixes.any { prefix -> key.startsWith(prefix) }
        }
        negKeys.forEach { negativeCache.remove(it) }
        val palKeys = paletteCache.snapshot().keys.filter { key ->
            key.startsWith("${trackUri}|") || (!albumArtUri.isNullOrBlank() && key.startsWith("${albumArtUri}|"))
        }
        palKeys.forEach { paletteCache.remove(it) }
    }

    fun evictVideoThumbnail(videoUri: String) {
        val prefix = "vid_${videoUri}_"
        val keysToRemove = memoryCache.snapshot().keys.filter { it.startsWith(prefix) }
        keysToRemove.forEach { memoryCache.remove(it) }
        val negKeys = negativeCache.snapshot().keys.filter { it.startsWith(prefix) }
        negKeys.forEach { negativeCache.remove(it) }
    }

    fun clearAll() {
        memoryCache.evictAll()
        negativeCache.evictAll()
        paletteCache.evictAll()
    }

    fun stats(): Pair<Int, Int> = memoryCache.size() to memoryCache.maxSize()

    fun cachedCount(): Int = memoryCache.snapshot().size

    @VisibleForTesting
    internal fun negativeCachedCount(): Int = negativeCache.snapshot().size

    @VisibleForTesting
    internal fun paletteCachedCount(): Int = paletteCache.snapshot().size

    companion object {
        private const val NEGATIVE_TTL_MS = 60_000L
        const val MAX_ARTWORK_PX = 384
    }
}
