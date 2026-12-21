package com.listen.samebeat.data.stream

import android.net.Uri
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.listen.samebeat.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.IOException
import java.util.concurrent.TimeUnit

data class StreamSource(
    val trackId: String,
    val audioUri: Uri,
    val videoUri: Uri? = null,
    val userAgent: String = DEFAULT_STREAM_USER_AGENT,
    val headers: Map<String, String> = emptyMap(),
    val durationMs: Long = 0L,
    val expiresAtMs: Long = Long.MAX_VALUE
) {
    companion object {
        const val DEFAULT_STREAM_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
    }
}

interface StreamExtractor {
    suspend fun resolve(
        track: Track,
        audioOnly: Boolean,
        dataSaver: Boolean
    ): Result<StreamSource>
}

/**
 * Real YouTube / YouTube Music stream extractor powered by:
 *  1) NewPipeExtractor (handles signature & n-parameter deobfuscation for full-length unthrottled audio/video)
 *  2) Direct InnerTube /youtubei/v1/player multi-client fallback (ANDROID_VR -> IOS -> TVHTML5_SIMPLY_EMBEDDED_PLAYER)
 *
 * NEVER generates synthetic/fake audio when stream resolution fails — surfaces real errors cleanly.
 */
class YouTubeStreamExtractor : StreamExtractor {

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    @Volatile
    private var newPipeInitialized = false

    private fun ensureNewPipeInitialized() {
        if (newPipeInitialized) return
        synchronized(this) {
            if (!newPipeInitialized) {
                NewPipe.init(OkHttpNewPipeDownloader(httpClient))
                newPipeInitialized = true
            }
        }
    }

    override suspend fun resolve(
        track: Track,
        audioOnly: Boolean,
        dataSaver: Boolean
    ): Result<StreamSource> = withContext(Dispatchers.IO) {
        val rawId = track.id.trim()
        if (rawId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Track has an empty ID."))
        }

        // Direct http(s) media URL passthrough
        if (rawId.startsWith("http://") || rawId.startsWith("https://")) {
            val uri = Uri.parse(rawId)
            return@withContext Result.success(
                StreamSource(
                    trackId = rawId,
                    audioUri = uri,
                    videoUri = if (audioOnly) null else uri,
                    durationMs = track.durationMs
                )
            )
        }

        val errors = mutableListOf<String>()

        // Strategy 1: NewPipeExtractor (handles JS cipher & n-param deobfuscation natively)
        val npResult = resolveViaNewPipe(rawId, audioOnly, dataSaver)
        if (npResult.isSuccess) {
            return@withContext npResult
        } else {
            val err = npResult.exceptionOrNull()?.message ?: "NewPipe extraction failed"
            Log.w(TAG, "NewPipeExtractor failed for $rawId: $err")
            errors.add("NewPipe: $err")
        }

        // Strategy 2: Direct InnerTube /youtubei/v1/player fallbacks (ANDROID_VR -> IOS -> TVHTML5_SIMPLY_EMBEDDED_PLAYER)
        val clients = listOf(
            PlayerClientConfig(
                name = "ANDROID_VR",
                version = "1.61.48",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                clientNameHeader = "28",
                extraFields = mapOf(
                    "androidSdkVersion" to 32,
                    "deviceMake" to "Oculus",
                    "deviceModel" to "Quest 3",
                    "osName" to "Android",
                    "osVersion" to "12L"
                )
            ),
            PlayerClientConfig(
                name = "IOS",
                version = "20.10.4",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                clientNameHeader = "5",
                extraFields = mapOf(
                    "deviceMake" to "Apple",
                    "deviceModel" to "iPhone16,2",
                    "osName" to "iPhone",
                    "osVersion" to "18.3.2.22D82"
                )
            ),
            PlayerClientConfig(
                name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                version = "2.0",
                userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
                clientNameHeader = "85",
                extraFields = emptyMap(),
                includeThirdPartyEmbed = true
            )
        )

        for (cfg in clients) {
            val res = resolveViaInnerTubePlayer(rawId, cfg, audioOnly, dataSaver)
            if (res.isSuccess) {
                return@withContext res
            } else {
                val msg = res.exceptionOrNull()?.message ?: "failed"
                Log.w(TAG, "InnerTube ${cfg.name} failed for $rawId: $msg")
                errors.add("${cfg.name}: $msg")
            }
        }

        Result.failure(
            IllegalStateException("Could not load stream for \"${track.title}\". ${errors.lastOrNull().orEmpty()}")
        )
    }

    private fun resolveViaNewPipe(
        videoId: String,
        audioOnly: Boolean,
        dataSaver: Boolean
    ): Result<StreamSource> = runCatching {
        ensureNewPipeInitialized()
        val url = "https://www.youtube.com/watch?v=$videoId"
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)

        val audioStreams = info.audioStreams
            .filter { !it.content.isNullOrBlank() }
        val selectedAudio = pickBestNewPipeAudio(audioStreams, dataSaver)
            ?: throw IllegalStateException("No playable audio streams returned")

        val selectedVideo: VideoStream? = if (!audioOnly) {
            // Prefer muxed MP4 stream (audio+video in one URL) for reliable Video Pop-up on Android 8.1+
            val muxed = info.videoStreams
                .filter { !it.content.isNullOrBlank() && it.format?.mimeType?.contains("mp4", true) == true }
                .sortedBy { it.height }
            muxed.lastOrNull { it.height <= if (dataSaver) 480 else 720 } ?: muxed.firstOrNull()
        } else null

        val durationMs = if (info.duration > 0L) info.duration * 1000L else 0L
        StreamSource(
            trackId = videoId,
            audioUri = Uri.parse(selectedAudio.content),
            videoUri = selectedVideo?.content?.let { Uri.parse(it) },
            userAgent = OkHttpNewPipeDownloader.USER_AGENT,
            headers = mapOf(
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/"
            ),
            durationMs = durationMs
        )
    }

    private fun pickBestNewPipeAudio(streams: List<AudioStream>, dataSaver: Boolean): AudioStream? {
        if (streams.isEmpty()) return null
        // Prefer M4A (AAC) or WebM (Opus) cleanly supported by Media3 ExoPlayer on API 26+
        val preferred = streams.filter {
            val mime = it.format?.mimeType.orEmpty().lowercase()
            mime.contains("mp4") || mime.contains("m4a") || mime.contains("webm") || mime.contains("opus")
        }.ifEmpty { streams }

        return if (dataSaver) {
            preferred.sortedBy { it.averageBitrate.takeIf { b -> b > 0 } ?: 128 }
                .firstOrNull { (it.averageBitrate.takeIf { b -> b > 0 } ?: 128) >= 48 }
                ?: preferred.first()
        } else {
            preferred.maxByOrNull { it.averageBitrate } ?: preferred.first()
        }
    }

    private fun resolveViaInnerTubePlayer(
        videoId: String,
        cfg: PlayerClientConfig,
        audioOnly: Boolean,
        dataSaver: Boolean
    ): Result<StreamSource> = runCatching {
        val clientObj = JsonObject().apply {
            addProperty("clientName", cfg.name)
            addProperty("clientVersion", cfg.version)
            addProperty("hl", "en")
            addProperty("gl", "US")
            cfg.extraFields.forEach { (k, v) ->
                when (v) {
                    is Number -> addProperty(k, v)
                    is Boolean -> addProperty(k, v)
                    else -> addProperty(k, v.toString())
                }
            }
        }
        val contextObj = JsonObject().apply {
            add("client", clientObj)
            if (cfg.includeThirdPartyEmbed) {
                add("thirdParty", JsonObject().apply {
                    addProperty("embedUrl", "https://www.youtube.com/")
                })
            }
        }
        val payload = JsonObject().apply {
            add("context", contextObj)
            addProperty("videoId", videoId)
            addProperty("contentCheckOk", true)
            addProperty("racyCheckOk", true)
        }

        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Content-Type", "application/json")
            .header("User-Agent", cfg.userAgent)
            .header("X-YouTube-Client-Name", cfg.clientNameHeader)
            .header("X-YouTube-Client-Version", cfg.version)
            .header("Origin", "https://www.youtube.com")
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val json = JsonParser.parseString(body).asJsonObject
            val statusObj = json.getAsJsonObject("playabilityStatus")
            val status = statusObj?.get("status")?.asString.orEmpty()
            if (status != "OK") {
                val reason = statusObj?.get("reason")?.asString ?: status.ifBlank { "UNPLAYABLE" }
                throw IllegalStateException(reason)
            }

            val streamingData = json.getAsJsonObject("streamingData")
                ?: throw IllegalStateException("Missing streamingData")

            val audioCandidates = mutableListOf<InnerTubeFormat>()
            val muxedCandidates = mutableListOf<InnerTubeFormat>()

            streamingData.getAsJsonArray("adaptiveFormats")?.forEach { el ->
                val f = parseFormat(el.asJsonObject) ?: return@forEach
                if (f.mimeType.startsWith("audio/")) audioCandidates.add(f)
            }
            streamingData.getAsJsonArray("formats")?.forEach { el ->
                val f = parseFormat(el.asJsonObject) ?: return@forEach
                if (f.mimeType.startsWith("video/")) muxedCandidates.add(f)
            }

            val bestAudio = if (dataSaver) {
                audioCandidates.sortedBy { it.bitrate }
                    .firstOrNull { it.bitrate >= 48_000 } ?: audioCandidates.firstOrNull()
            } else {
                audioCandidates.maxByOrNull { it.bitrate }
            } ?: muxedCandidates.firstOrNull()
                ?: throw IllegalStateException("No direct adaptive audio URL returned")

            val bestVideo = if (!audioOnly) {
                muxedCandidates
                    .filter { it.mimeType.contains("mp4", true) }
                    .sortedBy { it.height }
                    .lastOrNull { it.height <= if (dataSaver) 480 else 720 }
                    ?: muxedCandidates.firstOrNull()
            } else null

            val durationSec = json.getAsJsonObject("videoDetails")
                ?.get("lengthSeconds")?.asString?.toLongOrNull() ?: 0L

            StreamSource(
                trackId = videoId,
                audioUri = Uri.parse(bestAudio.url),
                videoUri = bestVideo?.url?.let { Uri.parse(it) },
                userAgent = cfg.userAgent,
                headers = mapOf("Origin" to "https://www.youtube.com"),
                durationMs = durationSec * 1000L
            )
        }
    }

    private fun parseFormat(obj: JsonObject): InnerTubeFormat? {
        val url = obj.get("url")?.asString?.takeIf { it.startsWith("http") } ?: return null
        val mime = obj.get("mimeType")?.asString.orEmpty()
        val bitrate = obj.get("bitrate")?.asInt ?: 0
        val height = obj.get("height")?.asInt ?: 0
        return InnerTubeFormat(url = url, mimeType = mime, bitrate = bitrate, height = height)
    }

    private data class InnerTubeFormat(
        val url: String,
        val mimeType: String,
        val bitrate: Int,
        val height: Int
    )

    private data class PlayerClientConfig(
        val name: String,
        val version: String,
        val userAgent: String,
        val clientNameHeader: String,
        val extraFields: Map<String, Any>,
        val includeThirdPartyEmbed: Boolean = false
    )

    private class OkHttpNewPipeDownloader(
        private val client: OkHttpClient
    ) : Downloader() {
        @Throws(IOException::class, ReCaptchaException::class)
        override fun execute(request: NpRequest): NpResponse {
            val reqBuilder = Request.Builder()
                .url(request.url())
                .header("User-Agent", USER_AGENT)

            request.headers().forEach { (key, values) ->
                if (!key.equals("User-Agent", ignoreCase = true)) {
                    values.forEach { v -> reqBuilder.addHeader(key, v) }
                }
            }

            val dataToSend = request.dataToSend()
            when (request.httpMethod().uppercase()) {
                "POST" -> {
                    val body = (dataToSend ?: ByteArray(0)).toRequestBody(null)
                    reqBuilder.post(body)
                }
                "HEAD" -> reqBuilder.head()
                else -> reqBuilder.get()
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                }
                val bodyString = resp.body?.string().orEmpty()
                return NpResponse(
                    resp.code,
                    resp.message,
                    resp.headers.toMultimap(),
                    bodyString,
                    resp.request.url.toString()
                )
            }
        }

        companion object {
            const val USER_AGENT =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:136.0) Gecko/20100101 Firefox/136.0"
        }
    }

    companion object {
        private const val TAG = "SameBeatStreamExtractor"
    }
}
