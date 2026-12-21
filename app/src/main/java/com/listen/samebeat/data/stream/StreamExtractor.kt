package com.listen.samebeat.data.stream

import android.content.Context
import android.net.Uri
import com.listen.samebeat.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

data class StreamSource(
    val trackId: String,
    val audioUri: Uri,
    val videoUri: Uri? = null,
    val headers: Map<String, String> = emptyMap(),
    val expiresAtMs: Long = Long.MAX_VALUE,
    val isFallbackPreview: Boolean = false
)

/**
 * Pluggable interface for resolving playable audio/video stream URLs from a Track ID.
 * Drop in your own extractor implementation (e.g., NewPipeExtractor or custom stream resolver)
 * and wire it into SameBeatContainer.streamExtractor.
 */
interface StreamExtractor {
    suspend fun resolve(
        track: Track,
        audioOnly: Boolean,
        dataSaver: Boolean
    ): Result<StreamSource>
}

/**
 * Clean, non-crashing fallback StreamExtractor used until a real stream extractor module is plugged in.
 * - If track.id is already an http(s) media URL, plays it directly.
 * - Otherwise generates a tiny warm ambient vinyl lo-fi preview WAV in cacheDir so Media3 ExoPlayer,
 *   background wake-locks, MediaStyle notification, and Audio-Only/Video Pop-up handoff all function
 *   end-to-end without crashing or stalling.
 */
class FallbackStreamExtractor(private val context: Context) : StreamExtractor {

    override suspend fun resolve(
        track: Track,
        audioOnly: Boolean,
        dataSaver: Boolean
    ): Result<StreamSource> = withContext(Dispatchers.IO) {
        runCatching {
            if (track.id.startsWith("http://") || track.id.startsWith("https://")) {
                val uri = Uri.parse(track.id)
                return@runCatching StreamSource(
                    trackId = track.id,
                    audioUri = uri,
                    videoUri = if (audioOnly) null else uri,
                    isFallbackPreview = false
                )
            }

            val previewFile = ensureAmbientPreviewWav(track.id)
            val fileUri = Uri.fromFile(previewFile)
            StreamSource(
                trackId = track.id,
                audioUri = fileUri,
                videoUri = null,
                isFallbackPreview = true
            )
        }
    }

    private fun ensureAmbientPreviewWav(trackId: String): File {
        val dir = File(context.cacheDir, "fallback_audio").apply { mkdirs() }
        // Vary chord root slightly per trackId so track changes are audibly recognizable during testing
        val bucket = (trackId.hashCode().and(0x7fffffff)) % 4
        val file = File(dir, "samebeat_ambient_$bucket.wav")
        if (file.exists() && file.length() > 1024) return file

        val sampleRate = 22050
        val durationSec = 16
        val numSamples = sampleRate * durationSec
        val pcmData = ByteArray(numSamples * 2)

        val roots = doubleArrayOf(220.0, 246.94, 196.0, 261.63) // A3, B3, G3, C4
        val f1 = roots[bucket]
        val f2 = f1 * 1.25 // Major/warm third
        val f3 = f1 * 1.5  // Fifth

        val buffer = ByteBuffer.wrap(pcmData).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            // Gentle breathing envelope + very low volume warm lo-fi pad
            val swell = 0.65 + 0.35 * sin(2.0 * PI * 0.25 * t)
            val fadeIn = (t / 0.8).coerceIn(0.0, 1.0)
            val fadeOut = ((durationSec - t) / 0.8).coerceIn(0.0, 1.0)
            val wave = (
                sin(2.0 * PI * f1 * t) * 0.50 +
                    sin(2.0 * PI * f2 * t) * 0.30 +
                    sin(2.0 * PI * f3 * t) * 0.20
                )
            val sample = (wave * swell * fadeIn * fadeOut * 2400.0).toInt().coerceIn(-32767, 32767)
            buffer.putShort(sample.toShort())
        }

        writeWavHeaderAndPcm(file, pcmData, sampleRate, channels = 1, bitsPerSample = 16)
        return file
    }

    private fun writeWavHeaderAndPcm(
        outFile: File,
        pcmData: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmData.size
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(1) // PCM format
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }

        FileOutputStream(outFile).use { fos ->
            fos.write(header.array())
            fos.write(pcmData)
        }
    }
}
