package com.listen.samebeat.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Memory-safe, off-main-thread WebP compressor for Room Chat image sharing on Android 8.1+ (3 GB RAM).
 * Hard-rejects videos, downscales longest edge to <= 720px, and steps lossy WebP quality/dimensions
 * down to stay strictly <= 90 KB raw bytes for Firebase Spark safety.
 */
object ChatImageCompressor {
    const val MAX_LONGEST_EDGE_PX = 720
    const val MAX_WEBP_BYTES = 90 * 1024 // 92,160 bytes
    const val INITIAL_QUALITY = 70
    const val MIN_QUALITY = 20
    const val QUALITY_STEP = 10
    const val MIN_SCALED_LONGEST_EDGE_PX = 240
    const val MAX_DIMENSION_RETRIES = 4
    const val VIDEO_REJECTED_MESSAGE = "Only images are supported in room chat"

    private val VIDEO_EXTENSIONS = setOf(
        "mp4", "mkv", "mov", "webm", "avi", "3gp", "m4v", "ts", "flv", "wmv"
    )

    data class CompressedImageResult(
        val webpBytes: ByteArray,
        val width: Int,
        val height: Int,
        val quality: Int
    )

    sealed class ImageCompressOutcome {
        data class Success(val result: CompressedImageResult) : ImageCompressOutcome()
        data object VideoRejected : ImageCompressOutcome()
        data class Error(val message: String) : ImageCompressOutcome()
    }

    fun isVideoMimeType(mimeType: String?, fileNameOrUri: String? = null): Boolean {
        val cleanMime = mimeType?.trim()?.lowercase().orEmpty()
        if (cleanMime.startsWith("video/")) return true
        val cleanPath = fileNameOrUri?.substringBefore('?')?.substringBefore('#')?.trim()?.lowercase().orEmpty()
        val ext = cleanPath.substringAfterLast('.', missingDelimiterValue = "")
        return ext.isNotEmpty() && ext in VIDEO_EXTENSIONS
    }

    fun computeScaledDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxEdge: Int = MAX_LONGEST_EDGE_PX
    ): Pair<Int, Int> {
        val safeW = srcWidth.coerceAtLeast(1)
        val safeH = srcHeight.coerceAtLeast(1)
        val safeMax = maxEdge.coerceAtLeast(1)
        val longest = max(safeW, safeH)
        if (longest <= safeMax) return safeW to safeH
        val scale = safeMax.toFloat() / longest.toFloat()
        return (safeW * scale).roundToInt().coerceAtLeast(1) to
            (safeH * scale).roundToInt().coerceAtLeast(1)
    }

    fun computeInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        maxEdge: Int = MAX_LONGEST_EDGE_PX
    ): Int {
        val safeW = srcWidth.coerceAtLeast(1)
        val safeH = srcHeight.coerceAtLeast(1)
        val safeMax = maxEdge.coerceAtLeast(1)
        var inSampleSize = 1
        while (max(safeW / inSampleSize, safeH / inSampleSize) > safeMax * 2) {
            inSampleSize *= 2
        }
        return inSampleSize.coerceAtLeast(1)
    }

    /**
     * Pure JVM-testable compression loop: starts at [INITIAL_QUALITY] (70) and steps down by
     * [QUALITY_STEP] (10) to [MIN_QUALITY] (20); if still exceeding [maxBytes], downscales by 0.8x
     * up to [MAX_DIMENSION_RETRIES] times until output fits within [maxBytes].
     */
    fun compressWithSizeCap(
        initialWidth: Int,
        initialHeight: Int,
        maxBytes: Int = MAX_WEBP_BYTES,
        encoder: (width: Int, height: Int, quality: Int) -> ByteArray?
    ): CompressedImageResult? {
        if (initialWidth <= 0 || initialHeight <= 0 || maxBytes <= 0) return null
        var (curW, curH) = computeScaledDimensions(initialWidth, initialHeight, MAX_LONGEST_EDGE_PX)

        for (dimStep in 0..MAX_DIMENSION_RETRIES) {
            var quality = INITIAL_QUALITY
            while (quality >= MIN_QUALITY) {
                val encoded = encoder(curW, curH, quality)
                if (encoded != null && encoded.isNotEmpty() && encoded.size <= maxBytes) {
                    return CompressedImageResult(
                        webpBytes = encoded,
                        width = curW,
                        height = curH,
                        quality = quality
                    )
                }
                quality -= QUALITY_STEP
            }
            val longest = max(curW, curH)
            if (longest <= MIN_SCALED_LONGEST_EDGE_PX) break
            val nextW = (curW * 0.8f).roundToInt().coerceAtLeast(1)
            val nextH = (curH * 0.8f).roundToInt().coerceAtLeast(1)
            if (nextW == curW && nextH == curH) break
            curW = nextW
            curH = nextH
        }
        return null
    }

    suspend fun compressFromUri(context: Context, uri: Uri): ImageCompressOutcome =
        withContext(Dispatchers.IO) {
            val resolver = context.applicationContext.contentResolver
            val mime = runCatching { resolver.getType(uri) }.getOrNull()
            if (isVideoMimeType(mime, uri.toString())) {
                return@withContext ImageCompressOutcome.VideoRejected
            }
            if (!mime.isNullOrBlank() && !mime.lowercase().startsWith("image/")) {
                return@withContext ImageCompressOutcome.Error(VIDEO_REJECTED_MESSAGE)
            }

            val rotationDegrees = runCatching {
                resolver.openInputStream(uri)?.use { stream ->
                    when (ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                        else -> 0f
                    }
                } ?: 0f
            }.getOrDefault(0f)

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            runCatching {
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, bounds)
                }
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return@withContext ImageCompressOutcome.Error("Couldn't read image file.")
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, MAX_LONGEST_EDGE_PX)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = runCatching {
                resolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                }
            }.getOrNull() ?: return@withContext ImageCompressOutcome.Error("Couldn't decode image.")

            val oriented: Bitmap = if (rotationDegrees != 0f) {
                val matrix = Matrix().apply { postRotate(rotationDegrees) }
                val rotated = runCatching {
                    Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                }.getOrDefault(decoded)
                if (rotated !== decoded) decoded.recycle()
                rotated
            } else {
                decoded
            }

            var lastScaled: Bitmap? = null
            var lastScaledW = -1
            var lastScaledH = -1
            try {
                val result = compressWithSizeCap(oriented.width, oriented.height, MAX_WEBP_BYTES) { w, h, q ->
                    val target = if (w == oriented.width && h == oriented.height) {
                        oriented
                    } else if (lastScaled != null && lastScaledW == w && lastScaledH == h) {
                        lastScaled!!
                    } else {
                        lastScaled?.takeIf { it !== oriented }?.recycle()
                        val created = Bitmap.createScaledBitmap(oriented, w, h, true)
                        lastScaled = created
                        lastScaledW = w
                        lastScaledH = h
                        created
                    }
                    encodeWebp(target, q)
                }
                if (result != null) {
                    ImageCompressOutcome.Success(result)
                } else {
                    ImageCompressOutcome.Error("Image is too large to send (max 90 KB after compression).")
                }
            } finally {
                lastScaled?.takeIf { it !== oriented && !it.isRecycled }?.recycle()
                if (!oriented.isRecycled) oriented.recycle()
            }
        }

    private fun encodeWebp(bitmap: Bitmap, quality: Int): ByteArray? {
        return runCatching {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            ByteArrayOutputStream().use { out ->
                if (!bitmap.compress(format, quality.coerceIn(1, 100), out)) return null
                out.toByteArray()
            }
        }.getOrNull()
    }
}
