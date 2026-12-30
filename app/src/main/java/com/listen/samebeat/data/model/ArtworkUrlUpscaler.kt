package com.listen.samebeat.data.model

/**
 * Pure Kotlin artwork URL upscaler for YouTube / Google CDN thumbnails so hero artwork
 * and album backdrops render razor sharp instead of blurry 120px/hqdefault previews.
 */
object ArtworkUrlUpscaler {

    const val DEFAULT_HERO_SIZE_PX = 720

    private val GOOGLE_WH_REGEX = Regex("""=w(\d+)-h(\d+)([^/?#&]*)""")
    private val GOOGLE_S_REGEX = Regex("""=s(\d+)([^/?#&]*)""")
    private val YT_IMG_REGEX = Regex("""^((?:https?://)?(?:i\d*\.ytimg\.com|img\.youtube\.com)/vi(?:_webp)?/[^/]+/)(?:hqdefault|mqdefault|sddefault|default)(\.(?:jpg|webp)(?:\?.*)?)$""", RegexOption.IGNORE_CASE)

    /**
     * Returns `(primaryUrl, fallbackUrl)`. `fallbackUrl` is non-null only when `primaryUrl`
     * points to an upgraded asset (e.g. `maxresdefault.jpg`) that might 404 on older uploads
     * so Coil can fall back seamlessly to the original URL.
     */
    fun upscaleCandidates(url: String?, targetPx: Int = DEFAULT_HERO_SIZE_PX): Pair<String?, String?> {
        val raw = url?.trim()
        if (raw.isNullOrEmpty()) return null to null

        val lower = raw.lowercase()
        val isGoogleCdn = lower.contains("lh3.googleusercontent.com") ||
            lower.contains("googleusercontent.com/") ||
            lower.contains("yt3.ggpht.com")
        val isYtImg = lower.contains("ytimg.com/") || lower.contains("img.youtube.com/")

        if (isGoogleCdn) {
            val whMatch = GOOGLE_WH_REGEX.find(raw)
            if (whMatch != null) {
                val curW = whMatch.groupValues[1].toIntOrNull() ?: 0
                val curH = whMatch.groupValues[2].toIntOrNull() ?: 0
                if (curW >= targetPx && curH >= targetPx) {
                    return raw to null
                }
                val upgraded = GOOGLE_WH_REGEX.replaceFirst(raw, "=w${targetPx}-h${targetPx}-l90-rj")
                return upgraded to raw
            }
            val sMatch = GOOGLE_S_REGEX.find(raw)
            if (sMatch != null) {
                val curS = sMatch.groupValues[1].toIntOrNull() ?: 0
                if (curS >= targetPx) {
                    return raw to null
                }
                val upgraded = GOOGLE_S_REGEX.replaceFirst(raw, "=s${targetPx}")
                return upgraded to raw
            }
            return raw to null
        }

        if (isYtImg) {
            val ytMatch = YT_IMG_REGEX.matchEntire(raw)
            if (ytMatch != null) {
                val upgraded = "${ytMatch.groupValues[1]}maxresdefault${ytMatch.groupValues[2]}"
                return upgraded to raw
            }
        }

        return raw to null
    }

    /** Convenience helper returning the preferred upscaled URL directly. */
    fun upscale(url: String?, targetPx: Int = DEFAULT_HERO_SIZE_PX): String? =
        upscaleCandidates(url, targetPx).first
}
