package com.zarul.nope.ui.player

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import kotlin.math.min

/**
 * System-wide [NotificationListenerService] that monitors active media sessions across apps,
 * exposes instant optimistic transport feedback, detects Shuffle / Smart Shuffle / Like custom
 * actions, and drives a lightweight 1 s progress bar ticker only while playing with screen on.
 */
class NopeNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var mediaSessionManager: MediaSessionManager? = null
    private var powerManager: PowerManager? = null
    private val registeredCallbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private var widgetUpdateJob: Job? = null
    private var progressTickJob: Job? = null
    private var lastSnapshotSignature: String? = null
    private var screenReceiverRegistered = false

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            onSessionsUpdated(controllers.orEmpty())
        }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> {
                    val snapshot = MusicPlaybackStore.playbackState.value
                    updateProgressTicker(snapshot.isPlaying && snapshot.durationMs > 0L)
                    if (snapshot.isPlaying) {
                        scheduleWidgetRefresh(immediate = true)
                    }
                }
                Intent.ACTION_SCREEN_OFF -> {
                    progressTickJob?.cancel()
                    progressTickJob = null
                }
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = WeakReference(this)
        powerManager = getSystemService(PowerManager::class.java)
        val manager = getSystemService(MediaSessionManager::class.java)
        mediaSessionManager = manager
        val component = ComponentName(this, NopeNotificationListenerService::class.java)

        if (!screenReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            registerReceiver(screenReceiver, filter)
            screenReceiverRegistered = true
        }

        runCatching {
            manager?.addOnActiveSessionsChangedListener(
                sessionsChangedListener,
                component,
                mainHandler,
            )
        }
        syncActiveSessions()
    }

    override fun onListenerDisconnected() {
        cleanupListeners()
        MusicPlaybackStore.updatePermission(this)
        scheduleWidgetRefresh(immediate = true)
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        cleanupListeners()
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun cleanupListeners() {
        progressTickJob?.cancel()
        progressTickJob = null
        detachAllCallbacks()
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            screenReceiverRegistered = false
        }
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        }
        mediaSessionManager = null
        activeInstance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val hasMediaToken = sbn.notification.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true
        if (hasMediaToken) {
            syncActiveSessions()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val hasMediaToken = sbn.notification.extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true
        if (hasMediaToken) {
            syncActiveSessions()
        }
    }

    private fun syncActiveSessions() {
        val manager = mediaSessionManager ?: getSystemService(MediaSessionManager::class.java)
        val component = ComponentName(this, NopeNotificationListenerService::class.java)
        val controllers = runCatching {
            manager?.getActiveSessions(component).orEmpty()
        }.getOrDefault(emptyList())
        onSessionsUpdated(controllers)
    }

    private fun onSessionsUpdated(controllers: List<MediaController>) {
        detachAllCallbacks()
        controllers.forEach { controller ->
            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    publishFromControllers(currentControllers())
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    publishFromControllers(currentControllers())
                }

                override fun onSessionDestroyed() {
                    syncActiveSessions()
                }
            }
            registeredCallbacks[controller] = callback
            runCatching { controller.registerCallback(callback, mainHandler) }
        }
        publishFromControllers(controllers)
    }

    private fun currentControllers(): List<MediaController> = registeredCallbacks.keys.toList()

    private fun detachAllCallbacks() {
        registeredCallbacks.forEach { (controller, callback) ->
            runCatching { controller.unregisterCallback(callback) }
        }
        registeredCallbacks.clear()
    }

    private fun publishFromControllers(controllers: List<MediaController>) {
        serviceScope.launch {
            val prefs = MusicRepository(applicationContext).getPreferences()
            val selected = selectBestController(
                controllers = controllers,
                preferLastActive = prefs.preferLastActiveSession,
            )
            val snapshot = buildSnapshot(
                context = applicationContext,
                controller = selected,
                hasPermission = true,
            )
            MusicPlaybackStore.update(snapshot)
            val effective = MusicPlaybackStore.playbackState.value
            val fullSignature = buildFullSignature(effective)
            updateProgressTicker(effective.isPlaying && effective.durationMs > 0L)
            if (fullSignature != lastSnapshotSignature) {
                lastSnapshotSignature = fullSignature
                MusicRemoteViewsUpdater.updateAll(applicationContext, effective, prefs)
            } else {
                MusicRemoteViewsUpdater.updateProgressAndIconsOnly(applicationContext, effective)
            }
        }
    }

    /**
     * Drives a crisp 1-second partial update (~200 bytes!) while playing with screen on.
     * Automatically triggers a full bitmap update if the track/artwork ever changes.
     */
    private fun updateProgressTicker(shouldTick: Boolean) {
        val isInteractive = powerManager?.isInteractive ?: true
        if (!shouldTick || !isInteractive) {
            progressTickJob?.cancel()
            progressTickJob = null
            return
        }
        if (progressTickJob?.isActive == true) return
        progressTickJob = serviceScope.launch {
            while (isActive) {
                delay(PROGRESS_TICK_INTERVAL_MS)
                val current = MusicPlaybackStore.playbackState.value
                val screenOn = powerManager?.isInteractive ?: true
                if (!current.isPlaying || current.durationMs <= 0L || !screenOn) {
                    break
                }
                val latest = refreshNow(applicationContext)
                val fullSignature = buildFullSignature(latest)
                if (fullSignature != lastSnapshotSignature) {
                    lastSnapshotSignature = fullSignature
                    MusicRemoteViewsUpdater.updateAll(applicationContext, latest)
                } else {
                    MusicRemoteViewsUpdater.updateProgressAndIconsOnly(applicationContext, latest)
                }
            }
        }
    }

    private fun scheduleWidgetRefresh(immediate: Boolean = false) {
        widgetUpdateJob?.cancel()
        widgetUpdateJob = serviceScope.launch {
            if (!immediate) delay(WIDGET_UPDATE_DEBOUNCE_MS)
            MusicRemoteViewsUpdater.updateAll(applicationContext)
        }
    }

    private fun buildFullSignature(snapshot: PlaybackStateSnapshot): String {
        val artHash = snapshot.albumArtBitmap?.let { bmp ->
            "${bmp.width}x${bmp.height}:${bmp.generationId}"
        } ?: "none"
        return buildString {
            append(snapshot.hasPermission).append('|')
            append(snapshot.packageName).append('|')
            append(snapshot.title).append('|')
            append(snapshot.artist).append('|')
            append(artHash)
        }
    }

    companion object {
        private const val MAX_ARTWORK_SIZE_PX = 512
        private const val WIDGET_UPDATE_DEBOUNCE_MS = 80L
        private const val PROGRESS_TICK_INTERVAL_MS = 1_000L

        @Volatile
        private var activeInstance: WeakReference<NopeNotificationListenerService>? = null

        /**
         * Forces a fresh query of active media sessions and updates [MusicPlaybackStore]
         * (preserving any active optimistic Play/Pause override).
         */
        fun refreshNow(context: Context): PlaybackStateSnapshot {
            val hasPermission = MusicPlaybackStore.hasNotificationListenerPermission(context)
            if (!hasPermission) {
                val empty = PlaybackStateSnapshot(
                    hasPermission = false,
                    updatedAtMs = System.currentTimeMillis(),
                )
                MusicPlaybackStore.update(empty)
                return empty
            }

            val instance = activeInstance?.get()
            val controllers = if (instance != null) {
                instance.currentControllers().ifEmpty { queryControllers(context) }
            } else {
                queryControllers(context)
            }

            val selected = selectBestController(
                controllers = controllers,
                preferLastActive = true,
            )
            val snapshot = buildSnapshot(
                context = context,
                controller = selected,
                hasPermission = true,
            )
            MusicPlaybackStore.update(snapshot)
            return MusicPlaybackStore.playbackState.value
        }

        /**
         * Optimistically flips Play/Pause state immediately so UI/widget icons swap on tap
         * without waiting for the player app's Binder callback round-trip.
         */
        fun togglePlayPause(context: Context): Boolean {
            val controller = resolveController(context) ?: return false
            val state = controller.playbackState?.state
            val currentlyPlaying = state == PlaybackState.STATE_PLAYING ||
                state == PlaybackState.STATE_BUFFERING
            val targetPlaying = !currentlyPlaying

            // Flip immediately so the widget updates in < 50 ms.
            MusicPlaybackStore.applyOptimisticPlayState(targetPlaying)
            MusicPlaybackStore.bumpProgressTick()
            activeInstance?.get()?.updateProgressTicker(targetPlaying)

            return runCatching {
                if (currentlyPlaying) {
                    controller.transportControls.pause()
                } else {
                    controller.transportControls.play()
                }
                true
            }.getOrDefault(false)
        }

        fun skipNext(context: Context): Boolean {
            val controller = resolveController(context) ?: return false
            return runCatching {
                controller.transportControls.skipToNext()
                true
            }.getOrDefault(false)
        }

        fun skipPrevious(context: Context): Boolean {
            val controller = resolveController(context) ?: return false
            return runCatching {
                controller.transportControls.skipToPrevious()
                true
            }.getOrDefault(false)
        }

        /**
         * Seeks playback to `[fraction]` in `0f..1f` and updates [MusicPlaybackStore] optimistically
         * so the widget dot and elapsed timestamp jump instantaneously.
         */
        fun seekToFraction(context: Context, fraction: Float): Boolean {
            val controller = resolveController(context) ?: return false
            val durationMs = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)
                ?.takeIf { it > 0L }
                ?: MusicPlaybackStore.playbackState.value.durationMs
            if (durationMs <= 0L) return false

            val clamped = fraction.coerceIn(0f, 1f)
            val targetMs = (clamped * durationMs).toLong()
            MusicPlaybackStore.applyOptimisticSeek(targetMs)
            return runCatching {
                controller.transportControls.seekTo(targetMs)
                true
            }.getOrDefault(false)
        }

        @Volatile
        private var lastKnownSpotifyShuffleMode: ShuffleMode = ShuffleMode.OFF

        /**
         * Triggers the active player's Shuffle / Smart Shuffle custom action independently.
         */
        fun toggleShuffle(context: Context): Boolean {
            val controller = resolveController(context) ?: return false
            val action = findShuffleAction(controller.playbackState) ?: return false
            val currentMode = MusicPlaybackStore.playbackState.value.shuffleMode
            val nextMode = when (currentMode) {
                ShuffleMode.OFF -> ShuffleMode.ON
                ShuffleMode.ON -> ShuffleMode.OFF
                ShuffleMode.SMART -> ShuffleMode.OFF
                ShuffleMode.UNAVAILABLE -> ShuffleMode.ON
            }
            lastKnownSpotifyShuffleMode = nextMode
            MusicPlaybackStore.applyOptimisticShuffle(nextMode)
            android.util.Log.d(
                "NOPE_MEDIA",
                "toggleShuffle action='${action.action}' name='${action.name}' icon=${action.icon} -> next=$nextMode",
            )
            return runCatching {
                controller.transportControls.sendCustomAction(action.action, action.extras)
                true
            }.getOrDefault(false)
        }

        /**
         * Triggers the active player's Like / Add-to-collection custom action independently.
         */
        fun toggleLike(context: Context): Boolean {
            val controller = resolveController(context) ?: return false
            val resolved = findLikeAction(controller.playbackState) ?: return false
            MusicPlaybackStore.applyOptimisticLiked(!resolved.second)
            android.util.Log.d(
                "NOPE_MEDIA",
                "toggleLike action='${resolved.first.action}' name='${resolved.first.name}' wasLiked=${resolved.second}",
            )
            return runCatching {
                controller.transportControls.sendCustomAction(
                    resolved.first.action,
                    resolved.first.extras,
                )
                true
            }.getOrDefault(false)
        }

        /**
         * Triggers the left secondary action (legacy compatibility).
         */
        fun triggerSecondaryAction(context: Context): Boolean {
            return toggleShuffle(context) || toggleLike(context)
        }

        fun launchSourceApp(context: Context): Boolean {
            val pkg = MusicPlaybackStore.playbackState.value.packageName
                .ifBlank { resolveController(context)?.packageName.orEmpty() }
            if (pkg.isBlank()) return false

            val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: return false

            return runCatching {
                context.startActivity(launchIntent)
                true
            }.getOrDefault(false)
        }

        private fun resolveController(context: Context): MediaController? {
            if (!MusicPlaybackStore.hasNotificationListenerPermission(context)) return null
            val controllers = activeInstance?.get()?.currentControllers()
                ?.takeIf { it.isNotEmpty() }
                ?: queryControllers(context)
            return selectBestController(controllers, preferLastActive = true)
        }

        private fun queryControllers(context: Context): List<MediaController> {
            val manager = context.getSystemService(MediaSessionManager::class.java) ?: return emptyList()
            val component = ComponentName(context, NopeNotificationListenerService::class.java)
            return runCatching { manager.getActiveSessions(component) }.getOrDefault(emptyList())
        }

        private fun selectBestController(
            controllers: List<MediaController>,
            preferLastActive: Boolean,
        ): MediaController? {
            if (controllers.isEmpty()) return null

            controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?.let { return it }

            if (preferLastActive) {
                val lastPkg = MusicPlaybackStore.lastActivePackageName
                if (!lastPkg.isNullOrBlank()) {
                    controllers.firstOrNull { it.packageName == lastPkg }?.let { return it }
                }
            }

            controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED }
                ?.let { return it }

            return controllers.firstOrNull()
        }

        private fun findShuffleAction(state: PlaybackState?): PlaybackState.CustomAction? {
            val actions = state?.customActions ?: return null
            return actions.firstOrNull {
                val token = "${it.action} ${it.name}".lowercase()
                token.contains("smart_shuffle") || token.contains("smart shuffle")
            } ?: actions.firstOrNull {
                val token = "${it.action} ${it.name}".lowercase()
                token.contains("shuffle")
            }
        }

        private fun inferShuffleMode(action: PlaybackState.CustomAction?): ShuffleMode {
            if (action == null) return ShuffleMode.UNAVAILABLE
            val actionLower = action.action.lowercase()
            val nameLower = action.name.toString().lowercase()
            val token = "$actionLower $nameLower"

            return when {
                // Explicit OFF tokens (action offers to turn shuffle ON -> currently OFF)
                token.contains("turn_on_shuffle") ||
                    token.contains("turn on shuffle") ||
                    token.contains("shuffle_off") ||
                    token.contains("shuffle off") ||
                    token.contains("enable_shuffle") ||
                    token.contains("enable shuffle") ||
                    token.contains("start shuffling") ||
                    token.contains("start_shuffling") -> {
                    lastKnownSpotifyShuffleMode = ShuffleMode.OFF
                    ShuffleMode.OFF
                }
                // Explicit Smart Shuffle ON tokens
                token.contains("smart_shuffle_off") ||
                    token.contains("turn_off_smart_shuffle") ||
                    token.contains("smart_shuffle") ||
                    token.contains("smart shuffle") -> {
                    lastKnownSpotifyShuffleMode = ShuffleMode.SMART
                    ShuffleMode.SMART
                }
                // Explicit ON tokens (action offers to turn shuffle OFF -> currently ON)
                token.contains("turn_off_shuffle") ||
                    token.contains("turn off shuffle") ||
                    token.contains("shuffle_on") ||
                    token.contains("shuffle on") ||
                    token.contains("disable_shuffle") ||
                    token.contains("disable shuffle") ||
                    token.contains("stop shuffling") ||
                    token.contains("stop_shuffling") -> {
                    lastKnownSpotifyShuffleMode = ShuffleMode.ON
                    ShuffleMode.ON
                }
                // Ambiguous "Toggle shuffle" label (Spotify) — keep tracked state (defaults OFF).
                else -> lastKnownSpotifyShuffleMode
            }
        }

        private fun findLikeAction(state: PlaybackState?): Pair<PlaybackState.CustomAction, Boolean>? {
            val actions = state?.customActions ?: return null
            val action = actions.firstOrNull {
                val token = "${it.action} ${it.name}".lowercase()
                token.contains("collection") ||
                    token.contains("favorite") ||
                    token.contains("favourite") ||
                    token.contains("like") ||
                    token.contains("save") ||
                    token.contains("heart")
            } ?: return null

            val token = "${action.action} ${action.name}".lowercase()
            val isLiked = token.contains("remove") ||
                token.contains("already") ||
                token.contains("unlike") ||
                token.contains("saved")
            return action to isLiked
        }

        private fun buildSnapshot(
            context: Context,
            controller: MediaController?,
            hasPermission: Boolean,
        ): PlaybackStateSnapshot {
            if (controller == null) {
                return PlaybackStateSnapshot(
                    hasPermission = hasPermission,
                    updatedAtMs = System.currentTimeMillis(),
                )
            }

            val metadata = controller.metadata
            val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
            val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?.takeIf { it.isNotBlank() }
                ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
            val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
            val durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L
            val rawArt = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            val scaledArt = scaleArtworkForStorage(rawArt)

            val state = controller.playbackState
            val stateCode = state?.state
            val isPlaying = stateCode == PlaybackState.STATE_PLAYING ||
                stateCode == PlaybackState.STATE_BUFFERING

            val positionMs = state?.position?.coerceAtLeast(0L) ?: 0L
            val playbackSpeed = state?.playbackSpeed?.takeIf { it > 0f } ?: 1f
            val lastUpdateMs = state?.lastPositionUpdateTime ?: 0L

            val shuffleAction = findShuffleAction(state)
            val shuffleMode = inferShuffleMode(shuffleAction)
            val likePair = findLikeAction(state)
            val sourceLabel = resolveAppLabel(context, controller.packageName)

            return PlaybackStateSnapshot(
                title = title,
                artist = artist,
                album = album,
                packageName = controller.packageName,
                sourceLabel = sourceLabel,
                isPlaying = isPlaying,
                positionMs = positionMs,
                durationMs = durationMs,
                playbackSpeed = playbackSpeed,
                lastPositionUpdateTimeMs = lastUpdateMs,
                shuffleMode = shuffleMode,
                shuffleActionId = shuffleAction?.action,
                isLiked = likePair?.second ?: false,
                likeActionId = likePair?.first?.action,
                secondaryActionKind = when {
                    shuffleMode == ShuffleMode.SMART -> SecondaryActionKind.SMART_SHUFFLE
                    shuffleAction != null -> SecondaryActionKind.SHUFFLE
                    likePair != null -> SecondaryActionKind.LIKE
                    else -> SecondaryActionKind.NONE
                },
                secondaryActionId = shuffleAction?.action ?: likePair?.first?.action,
                secondaryActionActive = when {
                    shuffleAction != null -> shuffleMode == ShuffleMode.ON || shuffleMode == ShuffleMode.SMART
                    likePair != null -> likePair.second
                    else -> false
                },
                secondaryActionLabel = shuffleAction?.name?.toString()
                    ?: likePair?.first?.name?.toString().orEmpty(),
                albumArtBitmap = scaledArt,
                updatedAtMs = System.currentTimeMillis(),
                hasPermission = hasPermission,
            )
        }

        private fun resolveAppLabel(context: Context, packageName: String): String {
            if (packageName.isBlank()) return ""
            return runCatching {
                val info = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(info).toString()
            }.getOrElse {
                packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            }
        }

        private fun scaleArtworkForStorage(source: Bitmap?): Bitmap? {
            if (source == null || source.isRecycled) return null
            val side = min(source.width, source.height)
            if (side <= 0) return null

            val cropX = (source.width - side) / 2
            val cropY = (source.height - side) / 2
            val cropped = if (source.width != source.height) {
                Bitmap.createBitmap(source, cropX, cropY, side, side)
            } else {
                source
            }

            val result = if (side > MAX_ARTWORK_SIZE_PX) {
                Bitmap.createScaledBitmap(cropped, MAX_ARTWORK_SIZE_PX, MAX_ARTWORK_SIZE_PX, true)
            } else {
                cropped.copy(Bitmap.Config.ARGB_8888, false) ?: cropped
            }

            if (cropped !== source && cropped !== result && !cropped.isRecycled) {
                cropped.recycle()
            }
            return result
        }
    }
}
