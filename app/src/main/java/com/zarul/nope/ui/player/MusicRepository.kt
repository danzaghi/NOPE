package com.zarul.nope.ui.player

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

internal val Context.musicDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "music_widget_preferences",
)

/**
 * In-process reactive bridge sharing the live [PlaybackStateSnapshot] between
 * [NopeNotificationListenerService], Compose UI, and [MusicGlanceWidget].
 */
object MusicPlaybackStore {
    private val _playbackState = MutableStateFlow(PlaybackStateSnapshot.Empty)
    val playbackState: StateFlow<PlaybackStateSnapshot> = _playbackState.asStateFlow()

    // Bumped every 1s while playing with screen on so live Glance sessions recompose progress smoothly.
    private val _progressTick = MutableStateFlow(0L)
    val progressTick: StateFlow<Long> = _progressTick.asStateFlow()

    fun bumpProgressTick() {
        _progressTick.value = android.os.SystemClock.elapsedRealtime()
    }

    @Volatile
    var lastActivePackageName: String? = null
        private set

    // Short optimistic override so Play/Pause icon swaps immediately on tap
    // before the player (e.g. Spotify) emits its updated PlaybackState.
    @Volatile
    private var optimisticIsPlaying: Boolean? = null

    @Volatile
    private var optimisticExpiresAtMs: Long = 0L

    fun update(snapshot: PlaybackStateSnapshot) {
        if (snapshot.packageName.isNotBlank()) {
            lastActivePackageName = snapshot.packageName
        }
        val now = android.os.SystemClock.elapsedRealtime()
        val pendingPlayState = optimisticIsPlaying
        val resolved = if (pendingPlayState != null && now < optimisticExpiresAtMs) {
            if (snapshot.isPlaying == pendingPlayState) {
                // Real player state caught up!
                optimisticIsPlaying = null
                snapshot
            } else {
                snapshot.copy(isPlaying = pendingPlayState)
            }
        } else {
            optimisticIsPlaying = null
            snapshot
        }
        _playbackState.value = resolved
    }

    /**
     * Immediately flips [PlaybackStateSnapshot.isPlaying] for instant widget & preview feedback,
     * anchoring position/time so the live progress bar freezes or resumes smoothly right away.
     */
    fun applyOptimisticPlayState(targetIsPlaying: Boolean): PlaybackStateSnapshot {
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        val current = _playbackState.value
        val anchoredPos = current.estimatedPositionMs(nowElapsed)
        optimisticIsPlaying = targetIsPlaying
        optimisticExpiresAtMs = nowElapsed + OPTIMISTIC_WINDOW_MS
        val updated = current.copy(
            isPlaying = targetIsPlaying,
            positionMs = anchoredPos,
            lastPositionUpdateTimeMs = nowElapsed,
            playbackSpeed = if (targetIsPlaying) 1f else 0f,
            updatedAtMs = System.currentTimeMillis(),
        )
        _playbackState.value = updated
        return updated
    }

    fun applyOptimisticSecondaryActive(active: Boolean): PlaybackStateSnapshot {
        val updated = _playbackState.value.copy(
            secondaryActionActive = active,
            updatedAtMs = System.currentTimeMillis(),
        )
        _playbackState.value = updated
        return updated
    }

    fun applyOptimisticLiked(liked: Boolean): PlaybackStateSnapshot {
        val updated = _playbackState.value.copy(
            isLiked = liked,
            secondaryActionActive = if (_playbackState.value.secondaryActionKind == SecondaryActionKind.LIKE) {
                liked
            } else {
                _playbackState.value.secondaryActionActive
            },
            updatedAtMs = System.currentTimeMillis(),
        )
        _playbackState.value = updated
        return updated
    }

    fun applyOptimisticShuffle(mode: ShuffleMode): PlaybackStateSnapshot {
        val updated = _playbackState.value.copy(
            shuffleMode = mode,
            updatedAtMs = System.currentTimeMillis(),
        )
        _playbackState.value = updated
        return updated
    }

    /**
     * Immediately anchors playback position on tap-to-seek or drag-seek so the dot
     * and elapsed timestamp jump with zero snap-back while Spotify catches up.
     */
    fun applyOptimisticSeek(targetPositionMs: Long): PlaybackStateSnapshot {
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        val current = _playbackState.value
        val clamped = if (current.durationMs > 0L) {
            targetPositionMs.coerceIn(0L, current.durationMs)
        } else {
            targetPositionMs.coerceAtLeast(0L)
        }
        val updated = current.copy(
            positionMs = clamped,
            lastPositionUpdateTimeMs = nowElapsed,
            updatedAtMs = System.currentTimeMillis(),
        )
        _playbackState.value = updated
        return updated
    }

    private const val OPTIMISTIC_WINDOW_MS = 1_800L

    fun updatePermission(context: Context) {
        val granted = hasNotificationListenerPermission(context)
        val current = _playbackState.value
        if (current.hasPermission != granted) {
            _playbackState.value = if (granted) {
                current.copy(hasPermission = true)
            } else {
                PlaybackStateSnapshot(hasPermission = false, updatedAtMs = System.currentTimeMillis())
            }
        }
    }

    fun hasNotificationListenerPermission(context: Context): Boolean {
        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners",
        ).orEmpty()
        if (enabledListeners.isBlank()) return false

        val expectedComponent = ComponentName(context, NopeNotificationListenerService::class.java)
            .flattenToString()
        val expectedShort = ComponentName(context, NopeNotificationListenerService::class.java)
            .flattenToShortString()

        return enabledListeners.split(':').any { entry ->
            entry.equals(expectedComponent, ignoreCase = true) ||
                entry.equals(expectedShort, ignoreCase = true)
        }
    }
}

/**
 * DataStore-backed repository for [MusicPreferences], paired with [MusicPlaybackStore].
 */
class MusicRepository(private val context: Context) {

    private object Keys {
        val USE_ALBUM_PALETTE = booleanPreferencesKey("useAlbumPalette")
        val SHOW_ALBUM_ART = booleanPreferencesKey("showAlbumArt")
        val PREFER_LAST_ACTIVE_SESSION = booleanPreferencesKey("preferLastActiveSession")
    }

    val preferences: Flow<MusicPreferences> = context.musicDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            MusicPreferences(
                useAlbumPalette = prefs[Keys.USE_ALBUM_PALETTE] ?: true,
                showAlbumArt = prefs[Keys.SHOW_ALBUM_ART] ?: true,
                preferLastActiveSession = prefs[Keys.PREFER_LAST_ACTIVE_SESSION] ?: true,
            )
        }

    val playbackState: StateFlow<PlaybackStateSnapshot> = MusicPlaybackStore.playbackState

    suspend fun getPreferences(): MusicPreferences = preferences.first()

    suspend fun setUseAlbumPalette(enabled: Boolean) {
        context.musicDataStore.edit { prefs -> prefs[Keys.USE_ALBUM_PALETTE] = enabled }
    }

    suspend fun setShowAlbumArt(enabled: Boolean) {
        context.musicDataStore.edit { prefs -> prefs[Keys.SHOW_ALBUM_ART] = enabled }
    }

    suspend fun setPreferLastActiveSession(enabled: Boolean) {
        context.musicDataStore.edit { prefs -> prefs[Keys.PREFER_LAST_ACTIVE_SESSION] = enabled }
    }

    fun hasNotificationAccess(): Boolean =
        MusicPlaybackStore.hasNotificationListenerPermission(context)
}
