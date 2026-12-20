package com.zarul.nope.ui.player

import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.zarul.nope.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PreviewSizePreset(
    val label: String,
    val widthDp: Float,
    val heightDp: Float,
    val maxWidthFraction: Float,
) {
    WIDE_4X2("4×2", 320f, 160f, 1f),
    POSTER_4X3("4×3", 320f, 250f, 1f),
    SQUARE_2X2("2×2", 160f, 160f, 0.56f),
    BAR_4X1("4×1", 320f, 76f, 1f),
}

/**
 * Music widget dashboard showing Notification Access status, an exact live preview across
 * all responsive widget sizes (4x2, 4x3, 2x2, 4x1), and Music widget preferences.
 */
@Composable
fun MusicPlayerSection(
    onMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val repository = remember(context) { MusicRepository(context.applicationContext) }

    val preferences by repository.preferences.collectAsState(initial = MusicPreferences())
    val liveSnapshot by repository.playbackState.collectAsState()
    var hasAccess by remember { mutableStateOf(repository.hasNotificationAccess()) }
    var selectedPreset by remember { mutableStateOf(PreviewSizePreset.WIDE_4X2) }

    fun syncAccessAndSession() {
        hasAccess = repository.hasNotificationAccess()
        NopeNotificationListenerService.refreshNow(context.applicationContext)
        MusicRemoteViewsUpdater.updateAll(context.applicationContext)
    }

    LaunchedEffect(Unit) {
        syncAccessAndSession()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                syncAccessAndSession()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snapshotWithAccess = remember(liveSnapshot, hasAccess) {
        liveSnapshot.copy(hasPermission = hasAccess)
    }

    val palette = remember(
        snapshotWithAccess.albumArtBitmap,
        preferences.useAlbumPalette,
        preferences.showAlbumArt,
    ) {
        AlbumPaletteExtractor.extract(
            albumArt = if (preferences.showAlbumArt) snapshotWithAccess.albumArtBitmap else null,
            usePalette = preferences.useAlbumPalette,
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Notification Access Status Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Notification Access",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Surface(
                        color = if (hasAccess) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                        shape = RoundedCornerShape(999.dp),
                    ) {
                        Text(
                            text = if (hasAccess) "Connected" else "Required",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (hasAccess) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                Text(
                    text = if (hasAccess) {
                        "NOPE is listening for Spotify, Apple Music, YouTube Music, and other active players."
                    } else {
                        "Enable Notification Access to read now-playing artwork, progress, and shuffle controls."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { context.startActivity(intent) }
                                .onFailure { onMessage("Unable to open Notification Access settings") }
                        },
                    ) {
                        Text(if (hasAccess) "Manage Access" else "Enable Access")
                    }

                    OutlinedButton(
                        onClick = {
                            syncAccessAndSession()
                            onMessage("Media session refreshed")
                        },
                    ) {
                        Text("Refresh")
                    }
                }
            }
        }

        // Size Switcher + Live Preview (exact same renderer as Glance widget)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "LIVE PREVIEW",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PreviewSizePreset.entries.forEach { preset ->
                    FilterChip(
                        selected = selectedPreset == preset,
                        onClick = { selectedPreset = preset },
                        label = { Text(preset.label) },
                    )
                }
            }

            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                MusicWidgetLivePreview(
                    preset = selectedPreset,
                    snapshot = snapshotWithAccess,
                    preferences = preferences,
                    palette = palette,
                    onShuffle = {
                        if (!NopeNotificationListenerService.toggleShuffle(context.applicationContext)) {
                            onMessage("Shuffle unavailable for this queue")
                        } else {
                            MusicRemoteViewsUpdater.updateProgressAndIconsOnly(context.applicationContext)
                        }
                    },
                    onLike = {
                        if (!NopeNotificationListenerService.toggleLike(context.applicationContext)) {
                            onMessage("Like action unavailable")
                        } else {
                            MusicRemoteViewsUpdater.updateProgressAndIconsOnly(context.applicationContext)
                        }
                    },
                    onSeek = { fraction ->
                        if (NopeNotificationListenerService.seekToFraction(context.applicationContext, fraction)) {
                            MusicRemoteViewsUpdater.updateProgressAndIconsOnly(context.applicationContext)
                        }
                    },
                    onPrev = {
                        if (!NopeNotificationListenerService.skipPrevious(context.applicationContext)) {
                            onMessage("No active media session")
                        }
                    },
                    onPlayPause = {
                        if (!NopeNotificationListenerService.togglePlayPause(context.applicationContext)) {
                            onMessage("No active media session")
                        } else {
                            MusicRemoteViewsUpdater.updateProgressAndIconsOnly(context.applicationContext)
                        }
                    },
                    onNext = {
                        if (!NopeNotificationListenerService.skipNext(context.applicationContext)) {
                            onMessage("No active media session")
                        }
                    },
                    onOpenApp = {
                        if (!NopeNotificationListenerService.launchSourceApp(context.applicationContext)) {
                            onMessage("No active player app to open")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(selectedPreset.maxWidthFraction),
                )
            }
        }

        // Widget Preferences Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                PreferenceToggleRow(
                    title = "Palette-tinted bottom scrim",
                    description = "Subtly tint the dark scrim gradient from the album cover.",
                    checked = preferences.useAlbumPalette,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            repository.setUseAlbumPalette(enabled)
                            MusicRemoteViewsUpdater.updateAll(context.applicationContext)
                        }
                    },
                )
                PreferenceToggleRow(
                    title = "Full-bleed album artwork",
                    description = "Fill the entire card with album art behind the scrim.",
                    checked = preferences.showAlbumArt,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            repository.setShowAlbumArt(enabled)
                            MusicRemoteViewsUpdater.updateAll(context.applicationContext)
                        }
                    },
                )
                PreferenceToggleRow(
                    title = "Prefer last active session",
                    description = "Keep showing the most recently used player when paused.",
                    checked = preferences.preferLastActiveSession,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            repository.setPreferLastActiveSession(enabled)
                            NopeNotificationListenerService.refreshNow(context.applicationContext)
                            MusicRemoteViewsUpdater.updateAll(context.applicationContext)
                        }
                    },
                )
            }
        }

        OutlinedButton(
            onClick = {
                NopeNotificationListenerService.refreshNow(context.applicationContext)
                MusicRemoteViewsUpdater.updateAll(context.applicationContext)
                onMessage("Music widget refreshed")
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Refresh Music Widget")
        }

        Spacer(modifier = Modifier.height(12.dp))
    }
}

@Composable
private fun MusicWidgetLivePreview(
    preset: PreviewSizePreset,
    snapshot: PlaybackStateSnapshot,
    preferences: MusicPreferences,
    palette: MusicPaletteColors,
    onShuffle: () -> Unit,
    onLike: () -> Unit,
    onSeek: (Float) -> Unit,
    onPrev: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onOpenApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mode = resolveMusicLayoutMode(preset.widthDp, preset.heightDp)

    BoxWithConstraints(
        modifier = modifier
            .aspectRatio(preset.widthDp / preset.heightDp)
            .clip(RoundedCornerShape(MusicGlanceWidget.WIDGET_CORNER_RADIUS_DP.dp)),
    ) {
        var bitmap by remember { mutableStateOf<Bitmap?>(null) }
        var liveProgress by remember { mutableStateOf(snapshot.progressFraction()) }
        var isDragging by remember { mutableStateOf(false) }

        // Smooth real-time progress ticker for the in-app preview (250 ms), paused while dragging.
        LaunchedEffect(snapshot.isPlaying, snapshot.durationMs, snapshot.positionMs, snapshot.lastPositionUpdateTimeMs, isDragging) {
            if (!isDragging) {
                liveProgress = snapshot.progressFraction()
                while (snapshot.isPlaying && snapshot.durationMs > 0L && !isDragging) {
                    delay(250L)
                    liveProgress = snapshot.progressFraction()
                }
            }
        }

        val hideCanvasBar = mode == MusicWidgetLayoutMode.WIDE || mode == MusicWidgetLayoutMode.TALL_POSTER
        LaunchedEffect(preset, snapshot, preferences, palette, liveProgress, hideCanvasBar) {
            bitmap = withContext(Dispatchers.Default) {
                MusicWidgetBitmapRenderer.render(
                    context = context.applicationContext,
                    snapshot = snapshot,
                    preferences = preferences,
                    palette = palette,
                    widthDp = preset.widthDp,
                    heightDp = preset.heightDp,
                    cornerRadiusDp = MusicGlanceWidget.WIDGET_CORNER_RADIUS_DP,
                    progressOverride = liveProgress,
                    drawProgressBar = !hideCanvasBar,
                )
            }
        }

        val rendered = bitmap
        if (rendered != null) {
            Image(
                bitmap = rendered.asImageBitmap(),
                contentDescription = "Music widget live preview",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(enabled = snapshot.hasActiveSession, onClick = onOpenApp),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(palette.cardFallbackColor)),
            )
        }

        val controlColor = Color(palette.controlColor)
        val shuffleTint = when (snapshot.shuffleMode) {
            ShuffleMode.SMART, ShuffleMode.ON -> Color(palette.accentColor)
            ShuffleMode.OFF -> controlColor.copy(alpha = 0.72f)
            ShuffleMode.UNAVAILABLE -> controlColor.copy(alpha = 0.30f)
        }
        val shuffleIconRes = if (snapshot.shuffleMode == ShuffleMode.SMART) {
            R.drawable.ic_music_smart_shuffle
        } else {
            R.drawable.ic_music_shuffle
        }
        val likeTint = when {
            !snapshot.hasLikeAction -> controlColor.copy(alpha = 0.30f)
            snapshot.isLiked -> Color(palette.accentColor)
            else -> controlColor.copy(alpha = 0.85f)
        }
        val likeIconRes = if (snapshot.isLiked) {
            R.drawable.ic_music_heart_filled
        } else {
            R.drawable.ic_music_heart
        }

        when (mode) {
            MusicWidgetLayoutMode.COMPACT_WIDE -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(end = 10.dp, bottom = 6.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PreviewControlIcon(R.drawable.ic_music_prev, "Previous", controlColor, 36.dp, 20.dp, onPrev)
                        PreviewControlIcon(
                            if (snapshot.isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
                            if (snapshot.isPlaying) "Pause" else "Play",
                            controlColor,
                            40.dp,
                            24.dp,
                            onPlayPause,
                        )
                        PreviewControlIcon(R.drawable.ic_music_next, "Next", controlColor, 36.dp, 20.dp, onNext)
                    }
                }
            }

            MusicWidgetLayoutMode.COMPACT_SQUARE -> {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(44.dp)
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewControlIcon(R.drawable.ic_music_prev, "Previous", controlColor.copy(alpha = 0.85f), 38.dp, 20.dp, onPrev)
                    Spacer(modifier = Modifier.width(8.dp))
                    PreviewControlIcon(
                        if (snapshot.isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
                        if (snapshot.isPlaying) "Pause" else "Play",
                        controlColor,
                        40.dp,
                        24.dp,
                        onPlayPause,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    PreviewControlIcon(R.drawable.ic_music_next, "Next", controlColor.copy(alpha = 0.85f), 38.dp, 20.dp, onNext)
                }
            }

            MusicWidgetLayoutMode.WIDE,
            MusicWidgetLayoutMode.TALL_POSTER,
            -> {
                val padH = if (mode == MusicWidgetLayoutMode.TALL_POSTER) 20.dp else 18.dp
                val elapsedText = if (snapshot.hasActiveSession && snapshot.durationMs > 0L) {
                    formatDurationMs((liveProgress * snapshot.durationMs).toLong())
                } else {
                    ""
                }
                val totalText = if (snapshot.hasActiveSession && snapshot.durationMs > 0L) {
                    formatDurationMs(snapshot.durationMs)
                } else {
                    ""
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                ) {
                    // Custom interactive scrubber: dot grows smoothly while holding/dragging and shrinks on release.
                    HoldGrowProgressScrubber(
                        progress = liveProgress.coerceIn(0f, 1f),
                        enabled = snapshot.hasActiveSession && snapshot.durationMs > 0L,
                        onDragStart = { isDragging = true },
                        onProgressChange = { fraction -> liveProgress = fraction },
                        onDragEnd = { fraction ->
                            onSeek(fraction)
                            isDragging = false
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(24.dp)
                            .padding(horizontal = padH),
                    )

                    // Live tabular-numeral timestamps right below the progress bar.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(15.dp)
                            .padding(horizontal = padH),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = elapsedText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = controlColor.copy(alpha = 0.78f),
                        )
                        Text(
                            text = totalText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = controlColor.copy(alpha = 0.78f),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Optical spacer keeping Play/Pause dead-center under the progress bar.
                        Spacer(modifier = Modifier.size(40.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        PreviewControlIcon(R.drawable.ic_music_prev, "Previous", controlColor.copy(alpha = 0.9f), 44.dp, 22.dp, onPrev)
                        Spacer(modifier = Modifier.width(10.dp))
                        PreviewControlIcon(
                            if (snapshot.isPlaying) R.drawable.ic_music_pause else R.drawable.ic_music_play,
                            if (snapshot.isPlaying) "Pause" else "Play",
                            controlColor,
                            48.dp,
                            28.dp,
                            onPlayPause,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        PreviewControlIcon(R.drawable.ic_music_next, "Next", controlColor.copy(alpha = 0.9f), 44.dp, 22.dp, onNext)
                        Spacer(modifier = Modifier.width(10.dp))
                        PreviewControlIcon(likeIconRes, "Like", likeTint, 40.dp, 20.dp, onLike)
                    }
                }
            }
        }
    }
}

@Composable
private fun HoldGrowProgressScrubber(
    progress: Float,
    enabled: Boolean,
    onDragStart: () -> Unit,
    onProgressChange: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var isPressedOrDragging by remember { mutableStateOf(false) }
    var latestProgress by remember { mutableStateOf(progress) }

    LaunchedEffect(progress, isPressedOrDragging) {
        if (!isPressedOrDragging) {
            latestProgress = progress
        }
    }

    val dotRadius by animateDpAsState(
        targetValue = if (isPressedOrDragging && enabled) 8.dp else 4.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "scrubberDotRadius",
    )
    val trackHeight by animateDpAsState(
        targetValue = if (isPressedOrDragging && enabled) 5.dp else 2.8.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "scrubberTrackHeight",
    )

    Canvas(
        modifier = modifier
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = { offset ->
                        isPressedOrDragging = true
                        onDragStart()
                        val fraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestProgress = fraction
                        onProgressChange(fraction)
                        tryAwaitRelease()
                        isPressedOrDragging = false
                        onDragEnd(latestProgress)
                    },
                )
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        isPressedOrDragging = true
                        onDragStart()
                        val fraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestProgress = fraction
                        onProgressChange(fraction)
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        val fraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        latestProgress = fraction
                        onProgressChange(fraction)
                    },
                    onDragEnd = {
                        isPressedOrDragging = false
                        onDragEnd(latestProgress)
                    },
                    onDragCancel = {
                        isPressedOrDragging = false
                        onDragEnd(latestProgress)
                    },
                )
            },
    ) {
        val centerY = size.height / 2f
        val barH = trackHeight.toPx()
        val thumbR = dotRadius.toPx()
        val left = 0f
        val right = size.width
        val clamped = latestProgress.coerceIn(0f, 1f)
        val thumbX = (left + (right - left) * clamped).coerceIn(thumbR, (right - thumbR).coerceAtLeast(thumbR))
        val trackCorner = CornerRadius(barH / 2f, barH / 2f)

        // Inactive track
        drawRoundRect(
            color = Color.White.copy(alpha = if (enabled) 0.28f else 0.18f),
            topLeft = Offset(left, centerY - barH / 2f),
            size = Size(right - left, barH),
            cornerRadius = trackCorner,
        )

        // Active fill
        if (clamped > 0f) {
            drawRoundRect(
                color = Color.White.copy(alpha = if (enabled) 0.95f else 0.35f),
                topLeft = Offset(left, centerY - barH / 2f),
                size = Size((right - left) * clamped, barH),
                cornerRadius = trackCorner,
            )
        }

        // Subtle outer glow while pressed/dragging
        if (isPressedOrDragging && enabled) {
            drawCircle(
                color = Color.White.copy(alpha = 0.22f),
                radius = thumbR + 4.dp.toPx(),
                center = Offset(thumbX, centerY),
            )
        }

        // Moving circular dot (thumb)
        drawCircle(
            color = Color.White.copy(alpha = if (enabled) 1f else 0.45f),
            radius = thumbR,
            center = Offset(thumbX, centerY),
        )
    }
}

@Composable
private fun PreviewControlIcon(
    iconRes: Int,
    contentDescription: String,
    tint: Color,
    buttonSize: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun PreferenceToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}
