package com.listen.samebeat.data.local

import android.content.Context
import android.content.SharedPreferences
import com.listen.samebeat.data.model.HostSettings
import com.listen.samebeat.data.model.UserPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PreferencesRepository internal constructor(
    private val prefs: SharedPreferences
) {

    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        )
    )

    private val _preferences = MutableStateFlow(loadPreferences())
    val preferences: StateFlow<UserPreferences> = _preferences.asStateFlow()

    private val _romanizedTrackIds = MutableStateFlow(
        prefs.getStringSet(KEY_ROMANIZED_TRACK_IDS, emptySet())?.toSet().orEmpty()
    )
    val romanizedTrackIds: StateFlow<Set<String>> = _romanizedTrackIds.asStateFlow()

    private val _ytmBannerDismissedAtMs = MutableStateFlow(
        prefs.getLong(KEY_YTM_BANNER_DISMISSED_AT, 0L)
    )
    val ytmBannerDismissedAtMs: StateFlow<Long> = _ytmBannerDismissedAtMs.asStateFlow()

    fun toggleTrackRomanized(videoId: String): Boolean {
        val clean = videoId.trim()
        if (clean.isBlank()) return false
        val current = _romanizedTrackIds.value
        val nextEnabled = clean !in current
        val updated = if (nextEnabled) {
            (current + clean).let { set ->
                if (set.size > 500) set.drop(set.size - 500).toSet() else set
            }
        } else {
            current - clean
        }
        prefs.edit().putStringSet(KEY_ROMANIZED_TRACK_IDS, updated).apply()
        _romanizedTrackIds.value = updated
        return nextEnabled
    }

    fun dismissYtmConnectBanner(nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_YTM_BANNER_DISMISSED_AT, nowMs).apply()
        _ytmBannerDismissedAtMs.value = nowMs
    }

    fun clearYtmConnectBannerDismissal() {
        if (_ytmBannerDismissedAtMs.value == 0L) return
        prefs.edit().putLong(KEY_YTM_BANNER_DISMISSED_AT, 0L).apply()
        _ytmBannerDismissedAtMs.value = 0L
    }

    private fun loadPreferences(): UserPreferences = UserPreferences(
        displayName = prefs.getString(KEY_DISPLAY_NAME, "Midnight Listener") ?: "Midnight Listener",
        remoteMode = prefs.getBoolean(KEY_REMOTE_MODE, false),
        autoResync = prefs.getBoolean(KEY_AUTO_RESYNC, true),
        toleratedGapSec = prefs.getFloat(KEY_TOLERATED_GAP, 2.5f).coerceIn(0.5f, 5.0f),
        dataSaver = prefs.getBoolean(KEY_DATA_SAVER, false),
        language = prefs.getString(KEY_LANGUAGE, "English") ?: "English",
        playbackNotification = prefs.getBoolean(KEY_PLAYBACK_NOTIFICATION, true),
        defaultGuestsRemote = prefs.getBoolean(KEY_DEFAULT_GUESTS_REMOTE, false),
        defaultSignInRequired = prefs.getBoolean(KEY_DEFAULT_SIGN_IN_REQUIRED, false),
        defaultSkipUnavailable = prefs.getBoolean(KEY_DEFAULT_SKIP_UNAVAILABLE, true),
        lyricsFontScale = com.listen.samebeat.data.model.LyricsFontScaleUtils.clamp(
            prefs.getFloat(KEY_LYRICS_FONT_SCALE, com.listen.samebeat.data.model.LyricsFontScaleUtils.DEFAULT_SCALE)
        ),
        downloadStorageType = runCatching {
            com.listen.samebeat.data.model.DownloadStorageType.valueOf(
                prefs.getString(KEY_DOWNLOAD_STORAGE_TYPE, com.listen.samebeat.data.model.DownloadStorageType.INTERNAL.name)
                    ?: com.listen.samebeat.data.model.DownloadStorageType.INTERNAL.name
            )
        }.getOrDefault(com.listen.samebeat.data.model.DownloadStorageType.INTERNAL),
        eqEnabled = prefs.getBoolean(KEY_EQ_ENABLED, false),
        eqPreset = prefs.getString(KEY_EQ_PRESET, com.listen.samebeat.playback.EqualizerPresetEngine.PRESET_FLAT)
            ?: com.listen.samebeat.playback.EqualizerPresetEngine.PRESET_FLAT,
        eqBandLevelsMb = com.listen.samebeat.playback.EqualizerPresetEngine.decodeLevels(
            prefs.getString(KEY_EQ_BAND_LEVELS, null)
        ).ifEmpty { listOf(0, 0, 0, 0, 0) },
        eqBassBoost = com.listen.samebeat.playback.EqualizerPresetEngine.clampBassBoost(
            prefs.getInt(KEY_EQ_BASS_BOOST, 0)
        ),
        downloadWifiOnly = prefs.getBoolean(KEY_DOWNLOAD_WIFI_ONLY, true),
        autoDownloadRecentlyPlayed = prefs.getBoolean(KEY_AUTO_DOWNLOAD_RECENT, false),
        autoDownloadRecentCap = prefs.getInt(KEY_AUTO_DOWNLOAD_RECENT_CAP, 50).coerceIn(10, 200),
        smartDownloadsEnabled = prefs.getBoolean(KEY_SMART_DOWNLOADS, false),
        smartDownloadBudgetMb = prefs.getInt(KEY_SMART_DOWNLOAD_BUDGET_MB, 500).coerceIn(100, 4000),
        defaultLyricsProvider = prefs.getString(KEY_DEFAULT_LYRICS_PROVIDER, "AUTO") ?: "AUTO",
        karaokeSweepEnabled = prefs.getBoolean(KEY_KARAOKE_SWEEP_ENABLED, true),
        uiStyle = com.listen.samebeat.data.model.SameBeatUiStyle.fromId(
            prefs.getString(KEY_UI_STYLE, com.listen.samebeat.data.model.SameBeatUiStyle.MINIMAL_PRO.id)
        ),
        appIconStyle = com.listen.samebeat.data.model.AppIconStyle.fromId(
            prefs.getString(KEY_APP_ICON_STYLE, com.listen.samebeat.data.model.AppIconStyle.MINIMAL_PRO.id)
        )
    )

    fun update(transform: (UserPreferences) -> UserPreferences) {
        val updated = transform(_preferences.value).let {
            it.copy(
                toleratedGapSec = it.toleratedGapSec.coerceIn(0.5f, 5.0f),
                lyricsFontScale = com.listen.samebeat.data.model.LyricsFontScaleUtils.clamp(it.lyricsFontScale),
                eqBassBoost = com.listen.samebeat.playback.EqualizerPresetEngine.clampBassBoost(it.eqBassBoost),
                autoDownloadRecentCap = it.autoDownloadRecentCap.coerceIn(10, 200),
                smartDownloadBudgetMb = it.smartDownloadBudgetMb.coerceIn(100, 4000)
            )
        }
        prefs.edit()
            .putString(KEY_DISPLAY_NAME, updated.displayName)
            .putBoolean(KEY_REMOTE_MODE, updated.remoteMode)
            .putBoolean(KEY_AUTO_RESYNC, updated.autoResync)
            .putFloat(KEY_TOLERATED_GAP, updated.toleratedGapSec)
            .putBoolean(KEY_DATA_SAVER, updated.dataSaver)
            .putString(KEY_LANGUAGE, updated.language)
            .putBoolean(KEY_PLAYBACK_NOTIFICATION, updated.playbackNotification)
            .putBoolean(KEY_DEFAULT_GUESTS_REMOTE, updated.defaultGuestsRemote)
            .putBoolean(KEY_DEFAULT_SIGN_IN_REQUIRED, updated.defaultSignInRequired)
            .putBoolean(KEY_DEFAULT_SKIP_UNAVAILABLE, updated.defaultSkipUnavailable)
            .putFloat(KEY_LYRICS_FONT_SCALE, updated.lyricsFontScale)
            .putString(KEY_DOWNLOAD_STORAGE_TYPE, updated.downloadStorageType.name)
            .putBoolean(KEY_EQ_ENABLED, updated.eqEnabled)
            .putString(KEY_EQ_PRESET, updated.eqPreset)
            .putString(
                KEY_EQ_BAND_LEVELS,
                com.listen.samebeat.playback.EqualizerPresetEngine.encodeLevels(updated.eqBandLevelsMb)
            )
            .putInt(KEY_EQ_BASS_BOOST, updated.eqBassBoost)
            .putBoolean(KEY_DOWNLOAD_WIFI_ONLY, updated.downloadWifiOnly)
            .putBoolean(KEY_AUTO_DOWNLOAD_RECENT, updated.autoDownloadRecentlyPlayed)
            .putInt(KEY_AUTO_DOWNLOAD_RECENT_CAP, updated.autoDownloadRecentCap)
            .putBoolean(KEY_SMART_DOWNLOADS, updated.smartDownloadsEnabled)
            .putInt(KEY_SMART_DOWNLOAD_BUDGET_MB, updated.smartDownloadBudgetMb)
            .putString(KEY_DEFAULT_LYRICS_PROVIDER, updated.defaultLyricsProvider)
            .putBoolean(KEY_KARAOKE_SWEEP_ENABLED, updated.karaokeSweepEnabled)
            .putString(KEY_UI_STYLE, updated.uiStyle.id)
            .putString(KEY_APP_ICON_STYLE, updated.appIconStyle.id)
            .apply()
        _preferences.value = updated
    }

    fun saveRoomDefaults(settings: HostSettings) {
        update {
            it.copy(
                defaultGuestsRemote = settings.guestsJoinRemote,
                defaultSignInRequired = settings.signInRequired,
                defaultSkipUnavailable = settings.skipUnavailableTracks
            )
        }
    }

    fun getDefaultHostSettings(): HostSettings {
        val p = _preferences.value
        return HostSettings(
            guestsJoinRemote = p.defaultGuestsRemote,
            signInRequired = p.defaultSignInRequired,
            skipUnavailableTracks = p.defaultSkipUnavailable
        )
    }

    companion object {
        private const val PREFS_NAME = "samebeat_user_prefs"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_REMOTE_MODE = "remote_mode"
        private const val KEY_AUTO_RESYNC = "auto_resync"
        private const val KEY_TOLERATED_GAP = "tolerated_gap_sec"
        private const val KEY_DATA_SAVER = "data_saver"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_PLAYBACK_NOTIFICATION = "playback_notification"
        private const val KEY_DEFAULT_GUESTS_REMOTE = "default_guests_remote"
        private const val KEY_DEFAULT_SIGN_IN_REQUIRED = "default_sign_in_required"
        private const val KEY_DEFAULT_SKIP_UNAVAILABLE = "default_skip_unavailable"
        private const val KEY_LYRICS_FONT_SCALE = "lyrics_font_scale"
        private const val KEY_DOWNLOAD_STORAGE_TYPE = "download_storage_type"
        private const val KEY_EQ_ENABLED = "eq_enabled"
        private const val KEY_EQ_PRESET = "eq_preset"
        private const val KEY_EQ_BAND_LEVELS = "eq_band_levels_mb"
        private const val KEY_EQ_BASS_BOOST = "eq_bass_boost"
        private const val KEY_DOWNLOAD_WIFI_ONLY = "download_wifi_only"
        private const val KEY_AUTO_DOWNLOAD_RECENT = "auto_download_recent"
        private const val KEY_AUTO_DOWNLOAD_RECENT_CAP = "auto_download_recent_cap"
        private const val KEY_SMART_DOWNLOADS = "smart_downloads"
        private const val KEY_SMART_DOWNLOAD_BUDGET_MB = "smart_download_budget_mb"
        private const val KEY_DEFAULT_LYRICS_PROVIDER = "default_lyrics_provider"
        private const val KEY_KARAOKE_SWEEP_ENABLED = "karaoke_sweep_enabled"
        private const val KEY_UI_STYLE = "ui_style"
        internal const val KEY_APP_ICON_STYLE = "app_icon_style"
        private const val KEY_ROMANIZED_TRACK_IDS = "romanized_track_ids"
        private const val KEY_YTM_BANNER_DISMISSED_AT = "ytm_banner_dismissed_at_ms"
        private const val KEY_LAST_SEEN_NOTIFICATION_TOP_ID = "last_seen_notification_top_id"
        private const val KEY_CACHED_SUBSCRIBED_ARTISTS = "cached_subscribed_artists_json"
    }

    /** Persisted ID of the top notification the user saw when they last opened the panel. */
    fun getLastSeenNotificationTopId(): String? =
        prefs.getString(KEY_LAST_SEEN_NOTIFICATION_TOP_ID, null)?.takeIf { it.isNotBlank() }

    fun setLastSeenNotificationTopId(id: String?) {
        prefs.edit().apply {
            if (id.isNullOrBlank()) remove(KEY_LAST_SEEN_NOTIFICATION_TOP_ID)
            else putString(KEY_LAST_SEEN_NOTIFICATION_TOP_ID, id)
        }.apply()
    }

    private fun hiddenChatKey(uid: String, roomCode: String): String {
        val safeUid = uid.trim().ifBlank { "guest" }
        val safeRoom = roomCode.trim().uppercase().ifBlank { "GLOBAL" }
        return "hidden_chat_msgs_${safeUid}_$safeRoom"
    }

    fun getHiddenChatMessageIds(uid: String, roomCode: String): Set<String> {
        return prefs.getStringSet(hiddenChatKey(uid, roomCode), emptySet())?.toSet().orEmpty()
    }

    fun hideChatMessageForMe(uid: String, roomCode: String, messageId: String): Set<String> {
        val cleanId = messageId.trim()
        if (cleanId.isBlank()) return getHiddenChatMessageIds(uid, roomCode)
        val key = hiddenChatKey(uid, roomCode)
        val updated = LinkedHashSet(prefs.getStringSet(key, emptySet()).orEmpty()).apply {
            add(cleanId)
        }
        val capped = if (updated.size > 500) {
            updated.toList().takeLast(500).toSet()
        } else {
            updated.toSet()
        }
        prefs.edit().putStringSet(key, capped).apply()
        return capped
    }

    fun loadCachedSubscribedArtists(): List<com.listen.samebeat.data.model.SimilarArtistItem> {
        val raw = prefs.getString(KEY_CACHED_SUBSCRIBED_ARTISTS, null)?.takeIf { it.isNotBlank() }
            ?: return emptyList()
        return runCatching {
            val arr = com.google.gson.JsonParser.parseString(raw).asJsonArray
            arr.mapNotNull { el ->
                val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val channelId = obj.get("channelId")?.asString?.trim().orEmpty()
                val name = obj.get("name")?.asString?.trim().orEmpty()
                if (channelId.isBlank() || name.isBlank()) return@mapNotNull null
                com.listen.samebeat.data.model.SimilarArtistItem(
                    channelId = channelId,
                    name = name,
                    subscriberText = obj.get("subscriberText")?.asString.orEmpty(),
                    thumbUrl = obj.get("thumbUrl")?.asString.orEmpty()
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveCachedSubscribedArtists(artists: List<com.listen.samebeat.data.model.SimilarArtistItem>) {
        if (artists.isEmpty()) {
            prefs.edit().remove(KEY_CACHED_SUBSCRIBED_ARTISTS).apply()
            return
        }
        runCatching {
            val arr = com.google.gson.JsonArray()
            artists.take(1500).forEach { artist ->
                arr.add(com.google.gson.JsonObject().apply {
                    addProperty("channelId", artist.channelId)
                    addProperty("name", artist.name)
                    addProperty("subscriberText", artist.subscriberText)
                    addProperty("thumbUrl", artist.thumbUrl)
                })
            }
            prefs.edit().putString(KEY_CACHED_SUBSCRIBED_ARTISTS, arr.toString()).apply()
        }
    }
}

/**
 * Pure unread-dot policy for the Music Notifications bell.
 * The dot appears ONLY when the current top notification differs from the top
 * notification the user saw the last time they opened the panel (persisted across restarts).
 * Server-side "unread" flags are ignored because they never get cleared on our side and
 * caused a dot on every cold start.
 */
object NotificationUnreadPolicy {
    fun computeHasUnread(itemIds: List<String>, lastSeenTopId: String?): Boolean {
        val topId = itemIds.firstOrNull()?.takeIf { it.isNotBlank() } ?: return false
        return topId != lastSeenTopId
    }

    /** IDs newer than [lastSeenTopId] (everything above it in the list). Empty when nothing new. */
    fun newItemIds(itemIds: List<String>, lastSeenTopId: String?): Set<String> {
        if (itemIds.isEmpty()) return emptySet()
        if (lastSeenTopId == null) return itemIds.toSet()
        val idx = itemIds.indexOf(lastSeenTopId)
        return if (idx < 0) itemIds.toSet() else itemIds.take(idx).toSet()
    }
}

/**
 * Pure visibility & snooze policy for the animated YT Music Connect banner.
 */
object YtmConnectBannerPolicy {
    const val DEFAULT_SNOOZE_MS: Long = 3L * 24L * 60L * 60_000L // 3 days

    fun shouldShowBanner(
        status: com.listen.samebeat.data.model.YtMusicStatus,
        error: String?,
        dismissedAtMs: Long,
        nowMs: Long,
        snoozeDurationMs: Long = DEFAULT_SNOOZE_MS
    ): Boolean {
        val hasError = !error.isNullOrBlank()
        if (status == com.listen.samebeat.data.model.YtMusicStatus.CONNECTED && !hasError) {
            return false
        }
        if (status == com.listen.samebeat.data.model.YtMusicStatus.EXPIRED || hasError) {
            return true
        }
        if (dismissedAtMs <= 0L) return true
        return (nowMs - dismissedAtMs) >= snoozeDurationMs
    }
}
