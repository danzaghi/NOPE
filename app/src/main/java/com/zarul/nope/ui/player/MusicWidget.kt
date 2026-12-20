package com.zarul.nope.ui.player

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.unit.ColorProvider
import com.zarul.nope.MainActivity
import com.zarul.nope.R
import kotlinx.coroutines.delay

/**
 * Full-bleed *Kid A*-inspired Music Glance widget:
 * - Edge-to-edge album art with smooth Palette-tinted dark bottom scrim
 * - Space Grotesk title & artist rendered via [MusicWidgetBitmapRenderer]
 * - Thin hairline progress bar (no timestamps)
 * - Floating translucent Shuffle / Smart Shuffle, Previous, Play/Pause, and Next controls
 * - Responsive layouts for 4x1, 2x2, 4x2 (default), and 4x3 / 4x4+ poster sizes
 */
class MusicGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repository = MusicRepository(context)
        val initialPrefs = repository.getPreferences()
        val initialSnapshot = NopeNotificationListenerService.refreshNow(context)

        provideContent {
            val localContext = LocalContext.current
            val size = LocalSize.current
            val widthDp = size.width.value.takeIf { it > 0f } ?: DEFAULT_WIDGET_WIDTH_DP
            val heightDp = size.height.value.takeIf { it > 0f } ?: DEFAULT_WIDGET_HEIGHT_DP
            val mode = resolveMusicLayoutMode(widthDp, heightDp)

            // Observe live StateFlows INSIDE provideContent so Glance recomposes immediately
            // on optimistic Play/Pause taps, track changes, preference toggles, and 1s progress ticks!
            val snapshot by MusicPlaybackStore.playbackState.collectAsState(initial = initialSnapshot)
            val prefs by repository.preferences.collectAsState(initial = initialPrefs)
            val progressTick by MusicPlaybackStore.progressTick.collectAsState()

            val palette = AlbumPaletteExtractor.extract(
                albumArt = if (prefs.showAlbumArt) snapshot.albumArtBitmap else null,
                usePalette = prefs.useAlbumPalette,
            )

            val liveProgress = if (snapshot.hasActiveSession && snapshot.durationMs > 0L) {
                val nowElapsed = maxOf(progressTick, android.os.SystemClock.elapsedRealtime())
                snapshot.progressFraction(nowElapsed)
            } else {
                0f
            }

            val bitmap = MusicWidgetBitmapRenderer.render(
                context = localContext,
                snapshot = snapshot,
                preferences = prefs,
                palette = palette,
                widthDp = widthDp,
                heightDp = heightDp,
                cornerRadiusDp = WIDGET_CORNER_RADIUS_DP,
                progressOverride = liveProgress,
            )

            val controlColor = Color(palette.controlColor)
            val mutedControlColor = Color(palette.controlColor).copy(alpha = 0.42f)
            val secondaryIconRes = when (snapshot.secondaryActionKind) {
                SecondaryActionKind.SMART_SHUFFLE -> R.drawable.ic_music_smart_shuffle
                SecondaryActionKind.SHUFFLE -> R.drawable.ic_music_shuffle
                SecondaryActionKind.LIKE -> if (snapshot.secondaryActionActive) {
                    R.drawable.ic_music_heart_filled
                } else {
                    R.drawable.ic_music_heart
                }
                SecondaryActionKind.NONE -> R.drawable.ic_music_shuffle
            }
            val secondaryTint = when (snapshot.secondaryActionKind) {
                SecondaryActionKind.SMART_SHUFFLE,
                SecondaryActionKind.SHUFFLE,
                -> if (snapshot.secondaryActionActive) Color(palette.accentColor) else controlColor.copy(alpha = 0.65f)
                SecondaryActionKind.LIKE -> if (snapshot.secondaryActionActive) {
                    Color(palette.accentColor)
                } else {
                    controlColor.copy(alpha = 0.78f)
                }
                SecondaryActionKind.NONE -> mutedControlColor
            }
            val secondaryDesc = when (snapshot.secondaryActionKind) {
                SecondaryActionKind.SMART_SHUFFLE -> "Smart Shuffle"
                SecondaryActionKind.SHUFFLE -> if (snapshot.secondaryActionActive) "Shuffle on" else "Shuffle off"
                SecondaryActionKind.LIKE -> if (snapshot.secondaryActionActive) "Saved" else "Save track"
                SecondaryActionKind.NONE -> "Secondary action unavailable"
            }

            Box(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .cornerRadius(WIDGET_CORNER_RADIUS_DP.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                // Full-bleed Canvas-composited card (tap anywhere above controls to open player app).
                Image(
                    provider = ImageProvider(bitmap),
                    contentDescription = snapshot.title.ifBlank { "Now playing" },
                    contentScale = ContentScale.FillBounds,
                    modifier = GlanceModifier
                        .fillMaxSize()
                        .cornerRadius(WIDGET_CORNER_RADIUS_DP.dp)
                        .clickable(actionRunCallback<MusicOpenAppAction>()),
                )

                // Floating controls aligned precisely with the reserved strip in MusicWidgetBitmapRenderer.
                when (mode) {
                    MusicWidgetLayoutMode.COMPACT_WIDE -> CompactWideControls(
                        isPlaying = snapshot.isPlaying,
                        controlColor = controlColor,
                    )

                    MusicWidgetLayoutMode.COMPACT_SQUARE -> CompactSquareControls(
                        isPlaying = snapshot.isPlaying,
                        controlColor = controlColor,
                    )

                    MusicWidgetLayoutMode.WIDE,
                    MusicWidgetLayoutMode.TALL_POSTER,
                    -> FullControls(
                        mode = mode,
                        isPlaying = snapshot.isPlaying,
                        controlColor = controlColor,
                        shuffleColor = secondaryTint,
                        shuffleIconRes = secondaryIconRes,
                        shuffleContentDescription = secondaryDesc,
                    )
                }
            }
        }
    }

    @Composable
    private fun CompactWideControls(
        isPlaying: Boolean,
        controlColor: Color,
    ) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(end = 10.dp, bottom = 6.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FloatingIconButton(
                    iconRes = R.drawable.ic_music_prev,
                    contentDescription = "Previous track",
                    tint = controlColor,
                    buttonSize = 36.dp,
                    iconSize = 20.dp,
                    action = actionRunCallback<MusicPrevAction>(),
                )
                FloatingIconButton(
                    iconRes = if (isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = controlColor,
                    buttonSize = 40.dp,
                    iconSize = 24.dp,
                    action = actionRunCallback<MusicPlayPauseAction>(),
                )
                FloatingIconButton(
                    iconRes = R.drawable.ic_music_next,
                    contentDescription = "Next track",
                    tint = controlColor,
                    buttonSize = 36.dp,
                    iconSize = 20.dp,
                    action = actionRunCallback<MusicNextAction>(),
                )
            }
        }
    }

    @Composable
    private fun CompactSquareControls(
        isPlaying: Boolean,
        controlColor: Color,
    ) {
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(44.dp)
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FloatingIconButton(
                iconRes = R.drawable.ic_music_prev,
                contentDescription = "Previous track",
                tint = controlColor.copy(alpha = 0.85f),
                buttonSize = 38.dp,
                iconSize = 20.dp,
                action = actionRunCallback<MusicPrevAction>(),
            )
            Spacer(modifier = GlanceModifier.width(8.dp))
            FloatingIconButton(
                iconRes = if (isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = controlColor,
                buttonSize = 40.dp,
                iconSize = 24.dp,
                action = actionRunCallback<MusicPlayPauseAction>(),
            )
            Spacer(modifier = GlanceModifier.width(8.dp))
            FloatingIconButton(
                iconRes = R.drawable.ic_music_next,
                contentDescription = "Next track",
                tint = controlColor.copy(alpha = 0.85f),
                buttonSize = 38.dp,
                iconSize = 20.dp,
                action = actionRunCallback<MusicNextAction>(),
            )
        }
    }

    @Composable
    private fun FullControls(
        mode: MusicWidgetLayoutMode,
        isPlaying: Boolean,
        controlColor: Color,
        shuffleColor: Color,
        shuffleIconRes: Int,
        shuffleContentDescription: String,
    ) {
        val barHeight = if (mode == MusicWidgetLayoutMode.TALL_POSTER) 54.dp else 48.dp
        val sidePad = if (mode == MusicWidgetLayoutMode.TALL_POSTER) 16.dp else 14.dp
        val gap = if (mode == MusicWidgetLayoutMode.TALL_POSTER) 18.dp else 14.dp
        val playIconSize = if (mode == MusicWidgetLayoutMode.TALL_POSTER) 30.dp else 26.dp
        val skipIconSize = if (mode == MusicWidgetLayoutMode.TALL_POSTER) 24.dp else 22.dp

        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(barHeight)
                .padding(horizontal = sidePad),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FloatingIconButton(
                iconRes = shuffleIconRes,
                contentDescription = shuffleContentDescription,
                tint = shuffleColor,
                buttonSize = 38.dp,
                iconSize = 20.dp,
                action = actionRunCallback<MusicSecondaryAction>(),
            )
            Spacer(modifier = GlanceModifier.width(gap))
            FloatingIconButton(
                iconRes = R.drawable.ic_music_prev,
                contentDescription = "Previous track",
                tint = controlColor.copy(alpha = 0.9f),
                buttonSize = 40.dp,
                iconSize = skipIconSize,
                action = actionRunCallback<MusicPrevAction>(),
            )
            Spacer(modifier = GlanceModifier.width(gap))
            FloatingIconButton(
                iconRes = if (isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
                contentDescription = if (isPlaying) "Pause" else "Play",
                tint = controlColor,
                buttonSize = 44.dp,
                iconSize = playIconSize,
                action = actionRunCallback<MusicPlayPauseAction>(),
            )
            Spacer(modifier = GlanceModifier.width(gap))
            FloatingIconButton(
                iconRes = R.drawable.ic_music_next,
                contentDescription = "Next track",
                tint = controlColor.copy(alpha = 0.9f),
                buttonSize = 40.dp,
                iconSize = skipIconSize,
                action = actionRunCallback<MusicNextAction>(),
            )
            // Optical balance spacer matching the shuffle icon width on the left.
            Spacer(modifier = GlanceModifier.width(gap))
            Spacer(modifier = GlanceModifier.size(38.dp))
        }
    }

    @Composable
    private fun FloatingIconButton(
        iconRes: Int,
        contentDescription: String,
        tint: Color,
        buttonSize: Dp,
        iconSize: Dp,
        action: Action,
    ) {
        Box(
            modifier = GlanceModifier
                .size(buttonSize)
                .cornerRadius(buttonSize / 2)
                .clickable(action),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(iconRes),
                contentDescription = contentDescription,
                colorFilter = ColorFilter.tint(ColorProvider(tint)),
                modifier = GlanceModifier.size(iconSize),
            )
        }
    }

    companion object {
        const val WIDGET_CORNER_RADIUS_DP = 18f
        const val DEFAULT_WIDGET_WIDTH_DP = 320f
        const val DEFAULT_WIDGET_HEIGHT_DP = 160f
    }
}

class MusicSecondaryAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        if (!NopeNotificationListenerService.triggerSecondaryAction(context)) {
            openPlayerHome(context)
            return
        }
        // Push optimistic Like/Shuffle update immediately, then reconcile briefly after.
        MusicGlanceWidget().updateAll(context)
        delay(350)
        MusicGlanceWidget().updateAll(context)
    }
}

class MusicPrevAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        if (!NopeNotificationListenerService.skipPrevious(context)) {
            openPlayerHome(context)
            return
        }
        delay(180)
        MusicGlanceWidget().updateAll(context)
    }
}

class MusicPlayPauseAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        if (!NopeNotificationListenerService.togglePlayPause(context)) {
            openPlayerHome(context)
            return
        }
        // Optimistic icon swap immediately — zero perceptible delay.
        MusicGlanceWidget().updateAll(context)
    }
}

class MusicNextAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        if (!NopeNotificationListenerService.skipNext(context)) {
            openPlayerHome(context)
            return
        }
        delay(180)
        MusicGlanceWidget().updateAll(context)
    }
}

class MusicOpenAppAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val hasPermission = MusicPlaybackStore.hasNotificationListenerPermission(context)
        if (!hasPermission || !NopeNotificationListenerService.launchSourceApp(context)) {
            openPlayerHome(context)
        }
    }
}

private fun openPlayerHome(context: Context) {
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    context.startActivity(intent)
}
