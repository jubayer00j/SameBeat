package com.listen.samebeat.data.remote

import com.google.gson.JsonParser
import com.listen.samebeat.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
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
}

data class GifItem(
    val id: String,
    val title: String,
    val mediaUrl: String,
    val previewUrl: String,
    val width: Int,
    val height: Int
)

/**
 * Lightweight GIF search & trending client supporting Giphy or Tenor via BuildConfig keys
 * injected from local.properties or GitHub Actions Secrets (never hardcoded).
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
                parseGiphyResponse(executeGet(url.toString()))
            } else {
                val url = "https://tenor.googleapis.com/v2/featured".toHttpUrl().newBuilder()
                    .addQueryParameter("key", tenorApiKey)
                    .addQueryParameter("limit", limit.toString())
                    .addQueryParameter("contentfilter", "medium")
                    .addQueryParameter("media_filter", "tinygif,gif")
                    .build()
                parseTenorResponse(executeGet(url.toString()))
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
                parseGiphyResponse(executeGet(url.toString()))
            } else {
                val url = "https://tenor.googleapis.com/v2/search".toHttpUrl().newBuilder()
                    .addQueryParameter("key", tenorApiKey)
                    .addQueryParameter("q", trimmed)
                    .addQueryParameter("limit", limit.toString())
                    .addQueryParameter("contentfilter", "medium")
                    .addQueryParameter("media_filter", "tinygif,gif")
                    .build()
                parseTenorResponse(executeGet(url.toString()))
            }
        }
    }

    private fun executeGet(url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("GIF request failed (${resp.code})")
            }
            return resp.body?.string().orEmpty()
        }
    }

    companion object {
        fun parseGiphyResponse(json: String): List<GifItem> {
            if (json.isBlank()) return emptyList()
            return runCatching {
                val root = JsonParser.parseString(json).takeIf { it.isJsonObject }?.asJsonObject
                    ?: return emptyList()
                val data = root.get("data")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?: return emptyList()
                data.mapNotNull { elem ->
                    val obj = elem.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    val id = obj.get("id")?.asString.orEmpty()
                    val title = obj.get("title")?.asString.orEmpty()
                    val images = obj.get("images")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: return@mapNotNull null
                    val primary = images.get("fixed_width")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: images.get("downsized")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: return@mapNotNull null
                    val preview = images.get("fixed_width_small")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: images.get("fixed_width_still")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: primary
                    val mediaUrl = primary.get("url")?.asString.orEmpty().trim()
                    val previewUrl = preview.get("url")?.asString.orEmpty().trim().ifBlank { mediaUrl }
                    if (id.isBlank() || !mediaUrl.startsWith("https://")) return@mapNotNull null
                    val w = primary.get("width")?.asString?.toIntOrNull() ?: 240
                    val h = primary.get("height")?.asString?.toIntOrNull() ?: 180
                    GifItem(
                        id = id,
                        title = title,
                        mediaUrl = mediaUrl,
                        previewUrl = previewUrl,
                        width = w.coerceAtLeast(1),
                        height = h.coerceAtLeast(1)
                    )
                }
            }.getOrDefault(emptyList())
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
                    val id = obj.get("id")?.asString.orEmpty()
                    val title = obj.get("content_description")?.asString.orEmpty()
                    val formats = obj.get("media_formats")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: return@mapNotNull null
                    val primary = formats.get("tinygif")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: formats.get("gif")?.takeIf { it.isJsonObject }?.asJsonObject
                        ?: return@mapNotNull null
                    val mediaUrl = primary.get("url")?.asString.orEmpty().trim()
                    if (id.isBlank() || !mediaUrl.startsWith("https://")) return@mapNotNull null
                    val dims = primary.get("dims")?.takeIf { it.isJsonArray }?.asJsonArray
                    val w = dims?.getOrNull(0)?.asInt ?: 240
                    val h = dims?.getOrNull(1)?.asInt ?: 180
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

        private fun com.google.gson.JsonArray.getOrNull(index: Int): com.google.gson.JsonElement? =
            if (index in 0 until size()) get(index) else null
    }
}
