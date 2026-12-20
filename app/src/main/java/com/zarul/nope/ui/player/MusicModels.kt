package com.zarul.nope.ui.player

import android.graphics.Bitmap
import android.os.SystemClock

/**
 * Shuffle state inferred from the active player's [android.media.session.PlaybackState.CustomAction]s.
 */
enum class ShuffleMode {
    UNAVAILABLE,
    OFF,
    ON,
    SMART,
}

/**
 * Smart secondary button mapped on the left of the transport row.
 * Spotify doesn't expose Shuffle over Android's MediaSession API, so when Shuffle is absent
 * we cleanly fall back to its exposed Like / Add to collection custom action.
 */
enum class SecondaryActionKind {
    NONE,
    SHUFFLE,
    SMART_SHUFFLE,
    LIKE,
}

/**
 * Snapshot of the currently tracked media session across installed music apps.
 */
data class PlaybackStateSnapshot(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val packageName: String = "",
    val sourceLabel: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val lastPositionUpdateTimeMs: Long = 0L,
    val shuffleMode: ShuffleMode = ShuffleMode.UNAVAILABLE,
    val shuffleActionId: String? = null,
    val isLiked: Boolean = false,
    val likeActionId: String? = null,
    val secondaryActionKind: SecondaryActionKind = SecondaryActionKind.NONE,
    val secondaryActionId: String? = null,
    val secondaryActionActive: Boolean = false,
    val secondaryActionLabel: String = "",
    val albumArtBitmap: Bitmap? = null,
    val updatedAtMs: Long = 0L,
    val hasPermission: Boolean = false,
) {
    val hasActiveSession: Boolean
        get() = packageName.isNotBlank() || title.isNotBlank() || artist.isNotBlank()

    val hasShuffleAction: Boolean
        get() = shuffleActionId != null

    val hasLikeAction: Boolean
        get() = likeActionId != null

    /**
     * Estimates current progress in `[0f, 1f]` without needing rapid Binder queries.
     */
    fun progressFraction(nowElapsedRealtimeMs: Long = SystemClock.elapsedRealtime()): Float {
        if (durationMs <= 0L) return 0f
        val elapsedDelta = if (isPlaying && lastPositionUpdateTimeMs > 0L) {
            ((nowElapsedRealtimeMs - lastPositionUpdateTimeMs).coerceAtLeast(0L) * playbackSpeed).toLong()
        } else {
            0L
        }
        val estimatedPos = (positionMs + elapsedDelta).coerceIn(0L, durationMs)
        return (estimatedPos.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Estimates current playback position in milliseconds.
     */
    fun estimatedPositionMs(nowElapsedRealtimeMs: Long = SystemClock.elapsedRealtime()): Long {
        if (durationMs <= 0L) return positionMs.coerceAtLeast(0L)
        val elapsedDelta = if (isPlaying && lastPositionUpdateTimeMs > 0L) {
            ((nowElapsedRealtimeMs - lastPositionUpdateTimeMs).coerceAtLeast(0L) * playbackSpeed).toLong()
        } else {
            0L
        }
        return (positionMs + elapsedDelta).coerceIn(0L, durationMs)
    }

    companion object {
        val Empty = PlaybackStateSnapshot()
    }
}

/**
 * Formats milliseconds into `m:ss` (or `h:mm:ss` for tracks over an hour).
 */
fun formatDurationMs(durationMs: Long): String {
    val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

/**
 * User preferences persisted for the Music Glance widget.
 */
data class MusicPreferences(
    val useAlbumPalette: Boolean = true,
    val showAlbumArt: Boolean = true,
    val preferLastActiveSession: Boolean = true,
)

/**
 * Derived color scheme used to tint the full-bleed bottom scrim and floating controls.
 */
data class MusicPaletteColors(
    val scrimColor: Int,
    val cardFallbackColor: Int,
    val foregroundColor: Int,
    val secondaryTextColor: Int,
    val controlColor: Int,
    val accentColor: Int,
    val progressTrackColor: Int,
    val progressFillColor: Int,
    val borderColor: Int,
)
