package com.listen.samebeat.playback

/**
 * Live diagnostic snapshot of the single MediaSessionService ExoPlayer pipeline,
 * shown in Settings -> Playback Diagnostics and copyable for troubleshooting.
 */
data class PlaybackDiagnostics(
    val exoStateLabel: String = "DETACHED",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val volume: Float = 1f,
    val remoteMode: Boolean = false,
    val audioTrackSelected: Boolean = false,
    val exoPositionMs: Long = 0L,
    val roomSyncPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeClient: String = "None",
    val mimeType: String = "None",
    val lastProbeHttpCode: Int? = null,
    val lastResolveMs: Long? = null,
    val lastProbeMs: Long? = null,
    val clientTimingBreakdown: String? = null,
    val lastChunkError: String? = null,
    val lastPlaybackError: String? = null
) {
    fun toClipboardSummary(): String = buildString {
        appendLine("SameBeat Playback Diagnostics")
        appendLine("ExoPlayer State: $exoStateLabel (isPlaying=$isPlaying, isBuffering=$isBuffering)")
        appendLine("Audio Output: volume=${String.format("%.2f", volume)}, remoteMode=$remoteMode, audioTrackSelected=$audioTrackSelected")
        appendLine("Position: exo=${exoPositionMs}ms | roomSync=${roomSyncPositionMs}ms | duration=${durationMs}ms")
        appendLine("Stream: client=$activeClient | mime=$mimeType")
        appendLine("Last Probe HTTP: ${lastProbeHttpCode?.toString() ?: "N/A"}")
        if (lastResolveMs != null || lastProbeMs != null) {
            appendLine("Resolve Timing: resolve=${lastResolveMs ?: 0}ms | probe=${lastProbeMs ?: 0}ms")
        }
        if (!clientTimingBreakdown.isNullOrBlank()) {
            appendLine("Client Timings: $clientTimingBreakdown")
        }
        if (!lastChunkError.isNullOrBlank()) {
            appendLine("Last Chunk Error: $lastChunkError")
        }
        append("Last Error: ${lastPlaybackError ?: "None"}")
    }
}
