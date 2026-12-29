package com.listen.samebeat.data.remote

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.listen.samebeat.BuildConfig
import com.listen.samebeat.data.model.ChatMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Locale
import java.util.concurrent.TimeUnit

data class BuiltInSticker(
    val id: String,
    val title: String,
    val emoji: String,
    val tagline: String,
    val accentStart: Long,
    val accentEnd: Long
) {
    val uri: String get() = "sticker://$id"

    fun toChatMediaItem(): ChatMediaItem = ChatMediaItem(
        id = "builtin_$id",
        title = title,
        mediaType = ChatMediaType.STICKER,
        mediaUrl = uri,
        previewUrl = uri,
        width = 256,
        height = 256,
        isBuiltIn = true
    )
}

/**
 * Lightweight, zero-bloat built-in offline sticker pack rendered natively in Midnight Aurora style.
 * Works 100% offline with zero API keys and zero Firebase Storage usage.
 */
object BuiltInStickerCatalog {
    val ALL: List<BuiltInSticker> = listOf(
        BuiltInSticker("vibe_check", "Vibe Check", "🎧", "PURE VIBES", 0xFF22D3EE, 0xFF10B981),
        BuiltInSticker("fire_track", "Fire Track", "🔥", "ABSOLUTE HEAT", 0xFFF97316, 0xFFEF4444),
        BuiltInSticker("on_repeat", "On Repeat", "🔁", "ON REPEAT", 0xFF38BDF8, 0xFFA78BFA),
        BuiltInSticker("midnight_chill", "Midnight Chill", "🌙", "LATE NIGHT", 0xFF6366F1, 0xFF22D3EE),
        BuiltInSticker("drop_bass", "Drop Bass", "🔊", "BASS BOOST", 0xFF10B981, 0xFF22D3EE),
        BuiltInSticker("sing_along", "Sing Along", "🎤", "SING IT", 0xFFEC4899, 0xFFA78BFA),
        BuiltInSticker("heart_eyes", "Love This", "😍", "SO GOOD", 0xFFF43F5E, 0xFFFB7185),
        BuiltInSticker("mind_blown", "Mind Blown", "🤯", "NO WAY", 0xFFA78BFA, 0xFF22D3EE),
        BuiltInSticker("party_time", "Party Time", "🎉", "TURN UP", 0xFFF59E0B, 0xFF10B981),
        BuiltInSticker("cry_banger", "Feels", "🥹", "RIGHT IN FEELS", 0xFF60A5FA, 0xFFA78BFA),
        BuiltInSticker("dj_mode", "DJ Mode", "🪩", "AUX KING", 0xFF22D3EE, 0xFF818CF8),
        BuiltInSticker("sleepy_lofi", "Lo-Fi Chill", "☕", "CHILL MODE", 0xFF34D399, 0xFF06B6D4),
        BuiltInSticker("applause", "Encore", "👏", "ENCORE!", 0xFFFBBF24, 0xFFF97316),
        BuiltInSticker("crown_hit", "Certified Hit", "👑", "CERTIFIED", 0xFFFACC15, 0xFF22D3EE),
        BuiltInSticker("laugh_out", "LOL", "😂", "DEAD LOL", 0xFF38BDF8, 0xFF34D399),
        BuiltInSticker("heart_sync", "Same Beat", "🫶", "SAME BEAT", 0xFF22D3EE, 0xFFEC4899)
    )

    private val byId = ALL.associateBy { it.id }

    fun findByUri(uri: String): BuiltInSticker? {
        val id = uri.removePrefix("sticker://").trim()
        return byId[id]
    }

    /**
     * Filters built-in offline stickers by title, tagline, ID token, or emoji so
     * local sticker search remains instant even without network connectivity.
     */
    fun filter(query: String): List<BuiltInSticker> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return ALL
        val qCompact = q.replace("-", "").replace(" ", "")
        return ALL.filter { sticker ->
            val titleLower = sticker.title.lowercase(Locale.ROOT)
            val taglineLower = sticker.tagline.lowercase(Locale.ROOT)
            val idWords = sticker.id.replace('_', ' ').lowercase(Locale.ROOT)
            titleLower.contains(q) ||
                taglineLower.contains(q) ||
                idWords.contains(q) ||
                (qCompact.isNotEmpty() && titleLower.replace("-", "").replace(" ", "").contains(qCompact)) ||
                sticker.emoji.contains(q)
        }
    }
}

data class GifItem(
    val id: String,
    val title: String,
    val mediaUrl: String,
    val previewUrl: String,
    val width: Int,
    val height: Int
)

data class ChatMediaItem(
    val id: String,
    val title: String,
    val mediaType: String = ChatMediaType.GIF,
    val mediaUrl: String,
    val previewUrl: String,
    val width: Int,
    val height: Int,
    val isBuiltIn: Boolean = false
)

/**
 * Lightweight GIF & Sticker search/trending client supporting GIPHY (GIFs + transparent animated Stickers)
 * and Tenor (GIFs) via BuildConfig keys injected from local.properties or GitHub Actions Secrets
 * (never hardcoded or logged).
 */
class ChatGifRepository(
    private val giphyApiKey: String = BuildConfig.GIPHY_API_KEY,
    private val tenorApiKey: String = BuildConfig.TENOR_API_KEY,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
) {
    val isConfigured: Boolean
        get() = giphyApiKey.isNotBlank() || tenorApiKey.isNotBlank()

    val isGiphyConfigured: Boolean
        get() = giphyApiKey.isNotBlank()

    val providerLabel: String
        get() = when {
            giphyApiKey.isNotBlank() -> "GIPHY"
            tenorApiKey.isNotBlank() -> "Tenor"
            else -> ""
        }

    suspend fun fetchTrending(limit: Int = 24): Result<List<GifItem>> = withContext(Dispatchers.IO) {
        if (!isConfigured) return@withContext Result.success(emptyList())
        runCatching {
            if (giphyApiKey.isNotBlank()) {
                val url = "https://api.giphy.com/v1/gifs/trending".toHttpUrl().newBuilder()
                    .addQueryParameter("api_key", giphyApiKey)
                    .addQueryParameter("limit", limit.toString())
                    .addQueryParameter("rating", "pg-13")
                    .build()
                parseGiphyResponse(executeGet(url.toString(), label = "GIF"))
            } else {
                val url = "https://tenor.googleapis.com/v2/featured".toHttpUrl().newBuilder()
                    .addQueryParameter("key", tenorApiKey)
                    .addQueryParameter("limit", limit.toString())
                    .addQueryParameter("contentfilter", "medium")
                    .addQueryParameter("media_filter", "tinygif,gif")
                    .build()
                parseTenorResponse(executeGet(url.toString(), label = "GIF"))
            }
        }
    }

    suspend fun search(query: String, limit: Int = 24): Result<List<GifItem>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext fetchTrending(limit)
        if (!isConfigured) return@withContext Result.success(emptyList())
        runCatching {
            if (giphyApiKey.isNotBlank()) {
                val url = "https://api.giphy.com/v1/gifs/search".toHttpUrl().newBuilder()
                    .addQueryParameter("api_key", giphyApiKey)
                    .addQueryParameter("q", trimmed)
                    .addQueryParameter("limit", limit.toString())
                    .addQueryParameter("rating", "pg-13")
                    .build()
                parseGiphyResponse(executeGet(url.toString(), label = "GIF"))
            } else {
                val url = "https://tenor.googleapis.com/v2/search".toHttpUrl().newBuilder()
                    .addQueryParameter("key", tenorApiKey)
                    .addQueryParameter("q", trimmed)
                    .addQueryParameter("limit", limit.toString())
                    .addQueryParameter("contentfilter", "medium")
                    .addQueryParameter("media_filter", "tinygif,gif")
                    .build()
                parseTenorResponse(executeGet(url.toString(), label = "GIF"))
            }
        }
    }

    suspend fun fetchTrendingStickers(limit: Int = 24): Result<List<ChatMediaItem>> = withContext(Dispatchers.IO) {
        if (!isGiphyConfigured) return@withContext Result.success(emptyList())
        runCatching {
            val url = "https://api.giphy.com/v1/stickers/trending".toHttpUrl().newBuilder()
                .addQueryParameter("api_key", giphyApiKey)
                .addQueryParameter("limit", limit.toString())
                .addQueryParameter("rating", "pg-13")
                .build()
            parseGiphyStickersResponse(executeGet(url.toString(), label = "Sticker"))
        }
    }

    suspend fun searchStickers(query: String, limit: Int = 24): Result<List<ChatMediaItem>> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext fetchTrendingStickers(limit)
        if (!isGiphyConfigured) return@withContext Result.success(emptyList())
        runCatching {
            val url = "https://api.giphy.com/v1/stickers/search".toHttpUrl().newBuilder()
                .addQueryParameter("api_key", giphyApiKey)
                .addQueryParameter("q", trimmed)
                .addQueryParameter("limit", limit.toString())
                .addQueryParameter("rating", "pg-13")
                .build()
            parseGiphyStickersResponse(executeGet(url.toString(), label = "Sticker"))
        }
    }

    private fun executeGet(url: String, label: String): String {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                // Never include the request URL or api_key in thrown error messages
                throw IllegalStateException("$label request failed (${resp.code})")
            }
            return resp.body?.string().orEmpty()
        }
    }

    companion object {
        fun parseGiphyResponse(json: String): List<GifItem> =
            parseGiphyMediaResponse(json = json, mediaType = ChatMediaType.GIF, preferWebp = false)
                .map { item ->
                    GifItem(
                        id = item.id,
                        title = item.title,
                        mediaUrl = item.mediaUrl,
                        previewUrl = item.previewUrl,
                        width = item.width,
                        height = item.height
                    )
                }

        /**
         * Parses GIPHY `/v1/stickers/trending` and `/v1/stickers/search` responses into [ChatMediaItem]s
         * with `mediaType = "STICKER"`, supporting both transparent animated GIF and WebP renditions.
         *
         * By default [preferWebp] is false so shared Firebase RTDB URLs use transparent animated `.gif`
         * when available (which animates with alpha on both Android 8.1 / API 26–27 `GifDecoder` and
         * API 28+ `ImageDecoderDecoder`), falling back seamlessly to `.webp` when `url` is absent.
         */
        fun parseGiphyStickersResponse(
            json: String,
            preferWebp: Boolean = false
        ): List<ChatMediaItem> =
            parseGiphyMediaResponse(json = json, mediaType = ChatMediaType.STICKER, preferWebp = preferWebp)

        private fun parseGiphyMediaResponse(
            json: String,
            mediaType: String,
            preferWebp: Boolean
        ): List<ChatMediaItem> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val root = JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
                    ?: return emptyList()
                val data = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?: return emptyList()
                data.mapNotNull { elem ->
                    val obj = elem.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    val id = obj.safeString("id")
                    val title = obj.safeString("title")
                    val images = obj.get("images")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: return@mapNotNull null
                    val primary = images.safeObject("fixed_width")
                        ?: images.safeObject("fixed_height")
                        ?: images.safeObject("downsized")
                        ?: images.safeObject("original")
                        ?: return@mapNotNull null
                    val preview = images.safeObject("fixed_width_small")
                        ?: images.safeObject("fixed_height_small")
                        ?: images.safeObject("fixed_width_still")
                        ?: primary
                    val mediaUrl = pickHttpsRenditionUrl(primary, preferWebp)
                    val previewUrl = pickHttpsRenditionUrl(preview, preferWebp).ifBlank { mediaUrl }
                    if (id.isBlank() || mediaUrl.isBlank()) return@mapNotNull null
                    val defaultSize = if (mediaType == ChatMediaType.STICKER) 200 else 240
                    val defaultHeight = if (mediaType == ChatMediaType.STICKER) 200 else 180
                    val w = primary.safeInt("width", defaultSize)
                    val h = primary.safeInt("height", defaultHeight)
                    ChatMediaItem(
                        id = id,
                        title = title,
                        mediaType = mediaType,
                        mediaUrl = mediaUrl,
                        previewUrl = previewUrl,
                        width = w.coerceAtLeast(1),
                        height = h.coerceAtLeast(1),
                        isBuiltIn = false
                    )
                }
            }.getOrDefault(emptyList())
        }

        private fun pickHttpsRenditionUrl(rendition: JsonObject, preferWebp: Boolean): String {
            val gifUrl = rendition.safeString("url").takeIf { it.startsWith("https://") }.orEmpty()
            val webpUrl = rendition.safeString("webp").takeIf { it.startsWith("https://") }.orEmpty()
            return if (preferWebp) {
                webpUrl.ifBlank { gifUrl }
            } else {
                gifUrl.ifBlank { webpUrl }
            }
        }

        fun parseTenorResponse(json: String): List<GifItem> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val root = JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
                    ?: return emptyList()
                val results = root.get("results")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?: return emptyList()
                results.mapNotNull { elem ->
                    val obj = elem.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    val id = obj.safeString("id")
                    val title = obj.safeString("content_description")
                    val formats = obj.safeObject("media_formats") ?: return@mapNotNull null
                    val primary = formats.safeObject("tinygif")
                        ?: formats.safeObject("gif")
                        ?: return@mapNotNull null
                    val mediaUrl = primary.safeString("url")
                    if (id.isBlank() || !mediaUrl.startsWith("https://")) return@mapNotNull null
                    val dims = primary.get("dims")?.takeIf { it.isJsonArray }?.asJsonArray
                    val w = dims?.getOrNull(0)?.takeIf { it.isJsonPrimitive }?.asInt ?: 240
                    val h = dims?.getOrNull(1)?.takeIf { it.isJsonPrimitive }?.asInt ?: 180
                    GifItem(
                        id = id,
                        title = title,
                        mediaUrl = mediaUrl,
                        previewUrl = mediaUrl,
                        width = w.coerceAtLeast(1),
                        height = h.coerceAtLeast(1)
                    )
                }
            }.getOrDefault(emptyList())
        }

        private fun JsonObject.safeObject(key: String): JsonObject? =
            get(key)?.takeIf { it.isJsonObject }?.asJsonObject

        private fun JsonObject.safeString(key: String): String =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim().orEmpty()

        private fun JsonObject.safeInt(key: String, fallback: Int): Int {
            val el = get(key)?.takeIf { it.isJsonPrimitive } ?: return fallback
            return runCatching {
                if (el.asJsonPrimitive.isNumber) el.asInt else el.asString.toIntOrNull() ?: fallback
            }.getOrDefault(fallback)
        }

        private fun JsonArray.getOrNull(index: Int): JsonElement? =
            if (index in 0 until size()) get(index) else null
    }
}
