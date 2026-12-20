package com.zarul.nope.ui.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import com.zarul.nope.R
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToInt

/**
 * Direct native [RemoteViews] updater for the NOPE Music widget.
 *
 * - Full updates (`updateAll`) push the cached full-bleed Canvas bitmap + icons + PendingIntents.
 * - Partial updates (`updateProgressAndIconsOnly`) send ONLY the native `<ProgressBar>` int
 *   plus Play/Pause, Shuffle, and Heart icon state (~200 bytes) for instant response.
 */
object MusicRemoteViewsUpdater {

    const val ACTION_PLAY_PAUSE = "com.zarul.nope.action.MUSIC_PLAY_PAUSE"
    const val ACTION_PREV = "com.zarul.nope.action.MUSIC_PREV"
    const val ACTION_NEXT = "com.zarul.nope.action.MUSIC_NEXT"
    const val ACTION_LIKE = "com.zarul.nope.action.MUSIC_LIKE"
    const val ACTION_SEEK_TO = "com.zarul.nope.action.MUSIC_SEEK_TO"
    const val ACTION_OPEN_APP = "com.zarul.nope.action.MUSIC_OPEN_APP"
    const val EXTRA_SEEK_FRACTION = "extra_seek_fraction"

    private const val PROGRESS_MAX = 1000

    private val SEEK_VIEW_IDS = intArrayOf(
        R.id.seek_0,
        R.id.seek_1,
        R.id.seek_2,
        R.id.seek_3,
        R.id.seek_4,
        R.id.seek_5,
        R.id.seek_6,
        R.id.seek_7,
        R.id.seek_8,
        R.id.seek_9,
    )

    private val SEEK_FRACTIONS = floatArrayOf(
        0.0f, 0.15f, 0.25f, 0.35f, 0.45f, 0.55f, 0.65f, 0.75f, 0.85f, 0.95f,
    )

    fun updateAll(
        context: Context,
        snapshot: PlaybackStateSnapshot = MusicPlaybackStore.playbackState.value,
        prefsOverride: MusicPreferences? = null,
    ) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val component = ComponentName(context, MusicWidgetReceiver::class.java)
        val ids = manager.getAppWidgetIds(component)
        if (ids.isEmpty()) return

        val prefs = prefsOverride ?: runBlocking { MusicRepository(context).getPreferences() }
        val palette = AlbumPaletteExtractor.extract(
            albumArt = if (prefs.showAlbumArt) snapshot.albumArtBitmap else null,
            usePalette = prefs.useAlbumPalette,
        )

        ids.forEach { appWidgetId ->
            val views = buildFullRemoteViews(
                context = context,
                appWidgetManager = manager,
                appWidgetId = appWidgetId,
                snapshot = snapshot,
                prefs = prefs,
                palette = palette,
            )
            manager.updateAppWidget(appWidgetId, views)
        }
    }

    fun updateWidget(context: Context, appWidgetId: Int) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val snapshot = NopeNotificationListenerService.refreshNow(context)
        val prefs = runBlocking { MusicRepository(context).getPreferences() }
        val palette = AlbumPaletteExtractor.extract(
            albumArt = if (prefs.showAlbumArt) snapshot.albumArtBitmap else null,
            usePalette = prefs.useAlbumPalette,
        )
        val views = buildFullRemoteViews(
            context = context,
            appWidgetManager = manager,
            appWidgetId = appWidgetId,
            snapshot = snapshot,
            prefs = prefs,
            palette = palette,
        )
        manager.updateAppWidget(appWidgetId, views)
    }

    fun updateProgressAndIconsOnly(
        context: Context,
        snapshot: PlaybackStateSnapshot = MusicPlaybackStore.playbackState.value,
    ) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val component = ComponentName(context, MusicWidgetReceiver::class.java)
        val ids = manager.getAppWidgetIds(component)
        if (ids.isEmpty()) return

        val palette = AlbumPaletteExtractor.extract(
            albumArt = snapshot.albumArtBitmap,
            usePalette = true,
        )
        val progressFraction = computeProgressFraction(snapshot)
        val progressInt = (progressFraction * PROGRESS_MAX).roundToInt().coerceIn(0, PROGRESS_MAX)
        val elapsedText = formatElapsedText(snapshot)
        val totalText = formatTotalText(snapshot)

        ids.forEach { appWidgetId ->
            val options = manager.getAppWidgetOptions(appWidgetId)
            val (widthDp, heightDp) = resolveWidgetSizeDp(options)
            val mode = resolveMusicLayoutMode(widthDp, heightDp)
            val layoutRes = layoutResForMode(mode)

            val delta = RemoteViews(context.packageName, layoutRes).apply {
                if (layoutRes == R.layout.music_widget_full) {
                    val progressBitmap = MusicWidgetBitmapRenderer.renderProgressWithDot(
                        widthDp = (widthDp - 28f).coerceAtLeast(160f),
                        progress = progressFraction,
                        trackColor = palette.progressTrackColor,
                        fillColor = palette.progressFillColor,
                    )
                    setImageViewBitmap(R.id.widget_progress_img, progressBitmap)
                    setTextViewText(R.id.widget_time_elapsed, elapsedText)
                    setTextViewText(R.id.widget_time_total, totalText)
                    applyFullIcons(this, snapshot, palette)
                } else {
                    setProgressBar(R.id.widget_progress, PROGRESS_MAX, progressInt, false)
                    setImageViewResource(
                        R.id.btn_play_pause,
                        if (snapshot.isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
                    )
                }
            }
            manager.partiallyUpdateAppWidget(appWidgetId, delta)
        }
    }

    private fun buildFullRemoteViews(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        snapshot: PlaybackStateSnapshot,
        prefs: MusicPreferences,
        palette: MusicPaletteColors,
    ): RemoteViews {
        val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
        val (widthDp, heightDp) = resolveWidgetSizeDp(options)
        val mode = resolveMusicLayoutMode(widthDp, heightDp)
        val layoutRes = layoutResForMode(mode)

        val bitmap = MusicWidgetBitmapRenderer.render(
            context = context,
            snapshot = snapshot,
            preferences = prefs,
            palette = palette,
            widthDp = widthDp,
            heightDp = heightDp,
            cornerRadiusDp = MusicGlanceWidget.WIDGET_CORNER_RADIUS_DP,
            drawProgressBar = false,
        )

        val progressFraction = computeProgressFraction(snapshot)

        return RemoteViews(context.packageName, layoutRes).apply {
            setImageViewBitmap(R.id.widget_bg, bitmap)

            setOnClickPendingIntent(R.id.widget_bg, actionPendingIntent(context, ACTION_OPEN_APP, 10))
            setOnClickPendingIntent(R.id.btn_prev, actionPendingIntent(context, ACTION_PREV, 11))
            setOnClickPendingIntent(R.id.btn_play_pause, actionPendingIntent(context, ACTION_PLAY_PAUSE, 12))
            setOnClickPendingIntent(R.id.btn_next, actionPendingIntent(context, ACTION_NEXT, 13))

            if (layoutRes == R.layout.music_widget_full) {
                val progressBitmap = MusicWidgetBitmapRenderer.renderProgressWithDot(
                    widthDp = (widthDp - 28f).coerceAtLeast(160f),
                    progress = progressFraction,
                    trackColor = palette.progressTrackColor,
                    fillColor = palette.progressFillColor,
                )
                setImageViewBitmap(R.id.widget_progress_img, progressBitmap)
                setTextViewText(R.id.widget_time_elapsed, formatElapsedText(snapshot))
                setTextViewText(R.id.widget_time_total, formatTotalText(snapshot))
                setOnClickPendingIntent(R.id.btn_like, actionPendingIntent(context, ACTION_LIKE, 15))
                SEEK_VIEW_IDS.forEachIndexed { index, viewId ->
                    setOnClickPendingIntent(
                        viewId,
                        seekPendingIntent(context, SEEK_FRACTIONS[index], 20 + index),
                    )
                }
                applyFullIcons(this, snapshot, palette)
            } else {
                setProgressBar(
                    R.id.widget_progress,
                    PROGRESS_MAX,
                    (progressFraction * PROGRESS_MAX).roundToInt().coerceIn(0, PROGRESS_MAX),
                    false,
                )
                setImageViewResource(
                    R.id.btn_play_pause,
                    if (snapshot.isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
                )
            }
        }
    }

    private fun applyFullIcons(
        views: RemoteViews,
        snapshot: PlaybackStateSnapshot,
        palette: MusicPaletteColors,
    ) {
        views.setImageViewResource(
            R.id.btn_play_pause,
            if (snapshot.isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
        )

        // Independent Heart / Love button (right)
        val likeIcon = if (snapshot.isLiked) {
            R.drawable.ic_music_heart_filled
        } else {
            R.drawable.ic_music_heart
        }
        val likeTint = when {
            !snapshot.hasLikeAction -> 0x4DFFFFFF
            snapshot.isLiked -> palette.accentColor
            else -> 0xD9FFFFFF.toInt()
        }
        views.setImageViewResource(R.id.btn_like, likeIcon)
        views.setInt(R.id.btn_like, "setColorFilter", likeTint)
    }

    private fun formatElapsedText(snapshot: PlaybackStateSnapshot): String {
        if (!snapshot.hasActiveSession || snapshot.durationMs <= 0L) return ""
        return formatDurationMs(snapshot.estimatedPositionMs())
    }

    private fun formatTotalText(snapshot: PlaybackStateSnapshot): String {
        if (!snapshot.hasActiveSession || snapshot.durationMs <= 0L) return ""
        return formatDurationMs(snapshot.durationMs)
    }

    private fun layoutResForMode(mode: MusicWidgetLayoutMode): Int = when (mode) {
        MusicWidgetLayoutMode.COMPACT_WIDE -> R.layout.music_widget_compact_wide
        MusicWidgetLayoutMode.COMPACT_SQUARE -> R.layout.music_widget_compact_square
        MusicWidgetLayoutMode.WIDE,
        MusicWidgetLayoutMode.TALL_POSTER,
        -> R.layout.music_widget_full
    }

    private fun resolveWidgetSizeDp(options: Bundle?): Pair<Float, Float> {
        val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
        val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        val widthDp = if (minW > 0) minW.toFloat() else MusicGlanceWidget.DEFAULT_WIDGET_WIDTH_DP
        val heightDp = if (minH > 0) minH.toFloat() else MusicGlanceWidget.DEFAULT_WIDGET_HEIGHT_DP
        return widthDp to heightDp
    }

    private fun computeProgressFraction(snapshot: PlaybackStateSnapshot): Float {
        if (!snapshot.hasActiveSession || snapshot.durationMs <= 0L) return 0f
        return snapshot.progressFraction()
    }

    private fun seekPendingIntent(
        context: Context,
        fraction: Float,
        requestCode: Int,
    ): PendingIntent {
        val intent = Intent(context, MusicWidgetReceiver::class.java).apply {
            action = ACTION_SEEK_TO
            putExtra(EXTRA_SEEK_FRACTION, fraction)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionPendingIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MusicWidgetReceiver::class.java).apply {
            this.action = action
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
