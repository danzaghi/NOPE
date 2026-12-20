package com.zarul.nope.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.ColorUtils
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Layout bucket chosen dynamically from the placed widget dimensions.
 */
enum class MusicWidgetLayoutMode {
    COMPACT_WIDE, // 4x1
    COMPACT_SQUARE, // 2x2
    WIDE, // 4x2 (default)
    TALL_POSTER, // 4x3 / 4x4+
}

/**
 * Resolves the responsive layout bucket for a widget of [widthDp] x [heightDp].
 */
fun resolveMusicLayoutMode(widthDp: Float, heightDp: Float): MusicWidgetLayoutMode = when {
    heightDp < 105f -> MusicWidgetLayoutMode.COMPACT_WIDE
    widthDp < 230f -> MusicWidgetLayoutMode.COMPACT_SQUARE
    heightDp >= 210f -> MusicWidgetLayoutMode.TALL_POSTER
    else -> MusicWidgetLayoutMode.WIDE
}

/**
 * Renders the full-bleed *Kid A*-inspired Music widget background, smooth Palette-tinted
 * bottom scrim, **Space Grotesk** track metadata, and hairline progress bar onto an
 * IPC-safe [Bitmap]. Interactive Glance controls float cleanly over the reserved bottom zone.
 */
object MusicWidgetBitmapRenderer {

    private const val FONT_ASSET_PATH = "nope_fonts/SpaceGrotesk-Regular.ttf"
    private const val MAX_BITMAP_BYTES = 1_400_000L
    private const val BYTES_PER_PIXEL = 4L
    private const val MIN_WIDTH_PX = 200
    private const val MIN_HEIGHT_PX = 100
    private const val MAX_DIMENSION_PX = 1280

    private const val KEY_REGULAR = "space_grotesk_regular"
    private const val KEY_BOLD = "space_grotesk_bold"
    private val typefaceCache = ConcurrentHashMap<String, Typeface>()

    private data class CachedBaseCard(
        val key: String,
        val bitmap: Bitmap,
        val barLeft: Float,
        val barRight: Float,
        val barCenterY: Float,
        val barHeight: Float,
        val trackColor: Int,
        val fillColor: Int,
    )

    @Volatile
    private var cachedBaseCard: CachedBaseCard? = null

    fun render(
        context: Context,
        snapshot: PlaybackStateSnapshot,
        preferences: MusicPreferences,
        palette: MusicPaletteColors,
        widthDp: Float,
        heightDp: Float,
        cornerRadiusDp: Float = MusicGlanceWidget.WIDGET_CORNER_RADIUS_DP,
        progressOverride: Float? = null,
        drawProgressBar: Boolean = true,
    ): Bitmap {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val safeWidthDp = widthDp.coerceAtLeast(120f)
        val safeHeightDp = heightDp.coerceAtLeast(60f)
        val mode = resolveMusicLayoutMode(safeWidthDp, safeHeightDp)

        val (widthPx, heightPx, scale) = computeSafeDimensions(
            widthDp = safeWidthDp,
            heightDp = safeHeightDp,
            density = density,
        )

        val artwork = if (preferences.showAlbumArt) snapshot.albumArtBitmap else null
        val titleText = resolveDisplayTitle(snapshot)
        val artistText = resolveDisplaySubtitle(snapshot)
        val progress = progressOverride ?: if (snapshot.hasActiveSession && snapshot.durationMs > 0L) {
            snapshot.progressFraction()
        } else {
            0f
        }

        val artKey = artwork?.takeIf { !it.isRecycled }?.let {
            "${it.width}x${it.height}:${it.generationId}"
        } ?: "none"
        val cacheKey = "$widthPx|$heightPx|$mode|$cornerRadiusDp|$artKey|$titleText|$artistText|${palette.scrimColor}|${palette.cardFallbackColor}"

        val baseCard = cachedBaseCard?.takeIf { it.key == cacheKey && !it.bitmap.isRecycled }
            ?: buildAndCacheBaseCard(
                context = context,
                cacheKey = cacheKey,
                artwork = artwork,
                titleText = titleText,
                artistText = artistText,
                palette = palette,
                mode = mode,
                widthPx = widthPx,
                heightPx = heightPx,
                scale = scale,
                cornerRadiusDp = cornerRadiusDp,
            )

        if (!drawProgressBar) {
            // Return cached base card directly for native RemoteViews <ProgressBar> overlay!
            return baseCard.bitmap
        }

        // Clone cached base card and stamp only the thin hairline progress bar (< 2 ms).
        val frame = baseCard.bitmap.copy(Bitmap.Config.ARGB_8888, true)
            ?: Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(frame)
        drawProgressBar(
            canvas = canvas,
            left = baseCard.barLeft,
            right = baseCard.barRight,
            centerY = baseCard.barCenterY,
            barHeight = baseCard.barHeight,
            progress = progress,
            trackColor = baseCard.trackColor,
            fillColor = baseCard.fillColor,
        )
        return frame
    }

    private fun buildAndCacheBaseCard(
        context: Context,
        cacheKey: String,
        artwork: Bitmap?,
        titleText: String,
        artistText: String,
        palette: MusicPaletteColors,
        mode: MusicWidgetLayoutMode,
        widthPx: Int,
        heightPx: Int,
        scale: Float,
        cornerRadiusDp: Float,
    ): CachedBaseCard {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cardRect = RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat())
        val radiusPx = (cornerRadiusDp * scale).coerceAtMost(min(widthPx, heightPx) * 0.24f)

        val clipPath = Path().apply {
            addRoundRect(cardRect, radiusPx, radiusPx, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clipPath)

        // 1. Full-bleed album art or atmospheric matte dark fallback
        if (artwork != null && !artwork.isRecycled) {
            drawCenterCropBitmap(canvas, artwork, cardRect)
        } else {
            val endTone = ColorUtils.blendARGB(palette.cardFallbackColor, Color.WHITE, 0.08f)
            val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    0f,
                    widthPx.toFloat(),
                    heightPx.toFloat(),
                    endTone,
                    palette.cardFallbackColor,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(cardRect, fallbackPaint)
        }

        // 2. Smooth Palette-tinted bottom scrim gradient
        drawScrim(canvas, cardRect, palette.scrimColor, mode, hasArtwork = artwork != null)

        // 3. Space Grotesk typography (progress bar stamped per frame)
        val titleTypeface = loadSpaceGrotesk(context, bold = true)
        val artistTypeface = loadSpaceGrotesk(context, bold = false)

        val barGeometry = when (mode) {
            MusicWidgetLayoutMode.COMPACT_WIDE -> drawCompactWideText(
                canvas, widthPx.toFloat(), heightPx.toFloat(), scale,
                titleText, artistText, palette, titleTypeface, artistTypeface,
            )
            MusicWidgetLayoutMode.COMPACT_SQUARE -> drawCompactSquareText(
                canvas, widthPx.toFloat(), heightPx.toFloat(), scale,
                titleText, artistText, palette, titleTypeface, artistTypeface,
            )
            MusicWidgetLayoutMode.WIDE,
            MusicWidgetLayoutMode.TALL_POSTER,
            -> drawFullText(
                canvas, widthPx.toFloat(), heightPx.toFloat(), scale, mode,
                titleText, artistText, palette, titleTypeface, artistTypeface,
            )
        }

        canvas.restore()

        // 4. Crisp hairline border stroke around the rounded card edge
        val strokeWidth = max(1f, 1.0f * scale)
        val half = strokeWidth / 2f
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            color = palette.borderColor
        }
        canvas.drawRoundRect(
            RectF(half, half, widthPx - half, heightPx - half),
            radiusPx - half,
            radiusPx - half,
            borderPaint,
        )

        val built = CachedBaseCard(
            key = cacheKey,
            bitmap = bitmap,
            barLeft = barGeometry.first,
            barRight = barGeometry.second,
            barCenterY = barGeometry.third,
            barHeight = when (mode) {
                MusicWidgetLayoutMode.COMPACT_WIDE,
                MusicWidgetLayoutMode.COMPACT_SQUARE,
                -> max(2f, 2.5f * scale)
                MusicWidgetLayoutMode.WIDE,
                MusicWidgetLayoutMode.TALL_POSTER,
                -> max(2f, 3f * scale)
            },
            trackColor = palette.progressTrackColor,
            fillColor = palette.progressFillColor,
        )
        cachedBaseCard = built
        return built
    }

    private fun drawCenterCropBitmap(canvas: Canvas, src: Bitmap, dst: RectF) {
        val srcRatio = src.width.toFloat() / src.height.toFloat().coerceAtLeast(1f)
        val dstRatio = dst.width() / dst.height().coerceAtLeast(1f)
        val srcRect = if (srcRatio > dstRatio) {
            val cropWidth = (src.height * dstRatio).roundToInt().coerceAtMost(src.width)
            val left = (src.width - cropWidth) / 2
            android.graphics.Rect(left, 0, left + cropWidth, src.height)
        } else {
            val cropHeight = (src.width / dstRatio).roundToInt().coerceAtMost(src.height)
            val top = (src.height - cropHeight) / 2
            android.graphics.Rect(0, top, src.width, top + cropHeight)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, srcRect, dst, paint)
    }

    private fun drawScrim(
        canvas: Canvas,
        rect: RectF,
        scrimBase: Int,
        mode: MusicWidgetLayoutMode,
        hasArtwork: Boolean,
    ) {
        if (!hasArtwork) {
            // Subtle bottom grounding shadow even when there is no album art.
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f,
                    rect.height() * 0.35f,
                    0f,
                    rect.height(),
                    Color.TRANSPARENT,
                    ColorUtils.setAlphaComponent(scrimBase, 180),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(rect, paint)
            return
        }

        val (stops, colors) = when (mode) {
            MusicWidgetLayoutMode.COMPACT_WIDE -> {
                floatArrayOf(0f, 0.55f, 1f) to intArrayOf(
                    ColorUtils.setAlphaComponent(scrimBase, 155),
                    ColorUtils.setAlphaComponent(scrimBase, 195),
                    ColorUtils.setAlphaComponent(scrimBase, 228),
                )
            }
            MusicWidgetLayoutMode.COMPACT_SQUARE -> {
                floatArrayOf(0f, 0.32f, 0.68f, 1f) to intArrayOf(
                    Color.TRANSPARENT,
                    ColorUtils.setAlphaComponent(scrimBase, 72),
                    ColorUtils.setAlphaComponent(scrimBase, 192),
                    ColorUtils.setAlphaComponent(scrimBase, 238),
                )
            }
            MusicWidgetLayoutMode.WIDE -> {
                floatArrayOf(0f, 0.22f, 0.56f, 0.82f, 1f) to intArrayOf(
                    Color.TRANSPARENT,
                    ColorUtils.setAlphaComponent(scrimBase, 42),
                    ColorUtils.setAlphaComponent(scrimBase, 150),
                    ColorUtils.setAlphaComponent(scrimBase, 218),
                    ColorUtils.setAlphaComponent(scrimBase, 240),
                )
            }
            MusicWidgetLayoutMode.TALL_POSTER -> {
                floatArrayOf(0f, 0.42f, 0.68f, 0.88f, 1f) to intArrayOf(
                    Color.TRANSPARENT,
                    Color.TRANSPARENT,
                    ColorUtils.setAlphaComponent(scrimBase, 145),
                    ColorUtils.setAlphaComponent(scrimBase, 222),
                    ColorUtils.setAlphaComponent(scrimBase, 242),
                )
            }
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                0f,
                0f,
                rect.height(),
                colors,
                stops,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(rect, paint)
    }

    private fun drawCompactWideText(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        scale: Float,
        title: String,
        artist: String,
        palette: MusicPaletteColors,
        titleTypeface: Typeface,
        artistTypeface: Typeface,
    ): Triple<Float, Float, Float> {
        val padH = 16f * scale
        val controlsReserve = 128f * scale
        val maxTextWidth = (widthPx - padH * 2f - controlsReserve).coerceAtLeast(48f)

        val titlePaint = createTextPaint(palette.foregroundColor, titleTypeface, 14f * scale, scale)
        val artistPaint = createTextPaint(palette.secondaryTextColor, artistTypeface, 11.5f * scale, scale)

        val ellipsizedTitle = TextUtils.ellipsize(title, titlePaint, maxTextWidth, TextUtils.TruncateAt.END).toString()
        val ellipsizedArtist = TextUtils.ellipsize(artist, artistPaint, maxTextWidth, TextUtils.TruncateAt.END).toString()

        val textGap = 2f * scale
        val blockHeight = (titlePaint.fontSpacing + artistPaint.fontSpacing) * 0.88f
        val titleBaseline = (heightPx - blockHeight) / 2f - titlePaint.ascent() - 2f * scale
        val artistBaseline = titleBaseline + artistPaint.fontSpacing * 0.9f + textGap

        canvas.drawText(ellipsizedTitle, padH, titleBaseline, titlePaint)
        canvas.drawText(ellipsizedArtist, padH, artistBaseline, artistPaint)

        return Triple(padH, widthPx - padH, heightPx - 6.5f * scale)
    }

    private fun drawCompactSquareText(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        scale: Float,
        title: String,
        artist: String,
        palette: MusicPaletteColors,
        titleTypeface: Typeface,
        artistTypeface: Typeface,
    ): Triple<Float, Float, Float> {
        val padH = 14f * scale
        val maxTextWidth = (widthPx - padH * 2f).coerceAtLeast(48f)

        val titlePaint = createTextPaint(palette.foregroundColor, titleTypeface, 14.5f * scale, scale)
        val artistPaint = createTextPaint(palette.secondaryTextColor, artistTypeface, 11.5f * scale, scale)

        val ellipsizedTitle = TextUtils.ellipsize(title, titlePaint, maxTextWidth, TextUtils.TruncateAt.END).toString()
        val ellipsizedArtist = TextUtils.ellipsize(artist, artistPaint, maxTextWidth, TextUtils.TruncateAt.END).toString()

        val progressY = heightPx - 48f * scale
        val artistBaseline = progressY - 9f * scale - artistPaint.descent()
        val titleBaseline = artistBaseline + artistPaint.ascent() - 2f * scale - titlePaint.descent()

        canvas.drawText(ellipsizedTitle, padH, titleBaseline, titlePaint)
        canvas.drawText(ellipsizedArtist, padH, artistBaseline, artistPaint)

        return Triple(padH, widthPx - padH, progressY)
    }

    private fun drawFullText(
        canvas: Canvas,
        widthPx: Float,
        heightPx: Float,
        scale: Float,
        mode: MusicWidgetLayoutMode,
        title: String,
        artist: String,
        palette: MusicPaletteColors,
        titleTypeface: Typeface,
        artistTypeface: Typeface,
    ): Triple<Float, Float, Float> {
        val padH = (if (mode == MusicWidgetLayoutMode.TALL_POSTER) 20f else 18f) * scale
        val maxTextWidth = (widthPx - padH * 2f).coerceAtLeast(64f)

        val titleSizeDp = if (mode == MusicWidgetLayoutMode.TALL_POSTER) 22f else 18f
        val artistSizeDp = if (mode == MusicWidgetLayoutMode.TALL_POSTER) 14f else 12.5f

        val titlePaint = createTextPaint(palette.foregroundColor, titleTypeface, titleSizeDp * scale, scale)
        val artistPaint = createTextPaint(palette.secondaryTextColor, artistTypeface, artistSizeDp * scale, scale)

        val ellipsizedTitle = TextUtils.ellipsize(title, titlePaint, maxTextWidth, TextUtils.TruncateAt.END).toString()
        val ellipsizedArtist = TextUtils.ellipsize(artist, artistPaint, maxTextWidth, TextUtils.TruncateAt.END).toString()

        // Reserve bottom space for controls (46dp) + timestamps (15dp) + interactive progress strip (22dp).
        val progressY = heightPx - 72f * scale
        val textToBarGap = (if (mode == MusicWidgetLayoutMode.TALL_POSTER) 10f else 8f) * scale

        val artistBaseline = progressY - textToBarGap - artistPaint.descent()
        val titleBaseline = artistBaseline + artistPaint.ascent() - 2.5f * scale - titlePaint.descent()

        canvas.drawText(ellipsizedTitle, padH, titleBaseline, titlePaint)
        canvas.drawText(ellipsizedArtist, padH, artistBaseline, artistPaint)

        return Triple(padH, widthPx - padH, progressY)
    }

    /**
     * Renders a tiny, razor-sharp transparent bitmap containing the thin progress track,
     * active fill, and soft-shadowed circular dot (thumb) for [ImageView] overlay in RemoteViews.
     */
    fun renderProgressWithDot(
        widthDp: Float,
        progress: Float,
        trackColor: Int = 0x47FFFFFF,
        fillColor: Int = 0xF5FFFFFF.toInt(),
        dotColor: Int = 0xFFFFFFFF.toInt(),
    ): Bitmap {
        val scale = 2f
        val safeWidthDp = widthDp.coerceIn(160f, 380f)
        val widthPx = (safeWidthDp * scale).roundToInt().coerceAtMost(760)
        val heightPx = (22f * scale).roundToInt()

        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val dotRadius = 4.6f * scale
        val barHeight = 2.6f * scale
        val centerY = heightPx / 2f
        val left = dotRadius + 1f
        val right = widthPx - dotRadius - 1f
        val usableWidth = (right - left).coerceAtLeast(1f)
        val trackRadius = barHeight / 2f

        // Background track
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = trackColor }
        canvas.drawRoundRect(
            RectF(left, centerY - trackRadius, right, centerY + trackRadius),
            trackRadius,
            trackRadius,
            trackPaint,
        )

        // Active fill + moving circular dot (thumb)
        val clamped = progress.coerceIn(0f, 1f)
        val thumbX = left + usableWidth * clamped
        if (clamped > 0f) {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fillColor }
            canvas.drawRoundRect(
                RectF(left, centerY - trackRadius, thumbX, centerY + trackRadius),
                trackRadius,
                trackRadius,
                fillPaint,
            )
        }

        // Crisp circular dot with subtle shadow for depth over bright artwork.
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = dotColor
            setShadowLayer(2.5f * scale, 0f, 1f * scale, Color.argb(120, 0, 0, 0))
        }
        canvas.drawCircle(thumbX, centerY, dotRadius, dotPaint)

        return bitmap
    }

    private fun drawProgressBar(
        canvas: Canvas,
        left: Float,
        right: Float,
        centerY: Float,
        barHeight: Float,
        progress: Float,
        trackColor: Int,
        fillColor: Int,
    ) {
        val top = centerY - barHeight / 2f
        val bottom = centerY + barHeight / 2f
        val radius = barHeight / 2f

        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor
        }
        canvas.drawRoundRect(RectF(left, top, right, bottom), radius, radius, trackPaint)

        val clamped = progress.coerceIn(0f, 1f)
        if (clamped > 0f) {
            val fillRight = left + ((right - left) * clamped).coerceAtLeast(barHeight)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fillColor
            }
            canvas.drawRoundRect(
                RectF(left, top, fillRight.coerceAtMost(right), bottom),
                radius,
                radius,
                fillPaint,
            )
        }
    }

    private fun createTextPaint(
        color: Int,
        typeface: Typeface,
        sizePx: Float,
        scale: Float,
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.color = color
        this.typeface = typeface
        this.textSize = sizePx
        letterSpacing = -0.01f
        setShadowLayer(4f * scale, 0f, 1.5f * scale, Color.argb(120, 0, 0, 0))
    }

    private fun loadSpaceGrotesk(context: Context, bold: Boolean): Typeface {
        val key = if (bold) KEY_BOLD else KEY_REGULAR
        return typefaceCache.getOrPut(key) {
            val base = runCatching {
                Typeface.createFromAsset(context.assets, FONT_ASSET_PATH)
            }.getOrElse {
                Typeface.SANS_SERIF
            }
            if (bold) {
                Typeface.create(base, 700, false)
            } else {
                Typeface.create(base, 400, false)
            }
        }
    }

    private fun resolveDisplayTitle(snapshot: PlaybackStateSnapshot): String = when {
        !snapshot.hasPermission -> "Enable Notification Access"
        !snapshot.hasActiveSession -> "Nothing playing"
        snapshot.title.isNotBlank() -> snapshot.title
        else -> snapshot.sourceLabel.ifBlank { "Unknown track" }
    }

    private fun resolveDisplaySubtitle(snapshot: PlaybackStateSnapshot): String = when {
        !snapshot.hasPermission -> "Tap to grant access in NOPE"
        !snapshot.hasActiveSession -> "Play music in any app"
        snapshot.artist.isNotBlank() -> snapshot.artist
        snapshot.album.isNotBlank() -> snapshot.album
        else -> if (snapshot.isPlaying) "Playing" else "Paused"
    }

    private fun computeSafeDimensions(
        widthDp: Float,
        heightDp: Float,
        density: Float,
    ): Triple<Int, Int, Float> {
        var scale = density
        var widthPx = (widthDp * scale).roundToInt()
        var heightPx = (heightDp * scale).roundToInt()

        val longest = max(widthPx, heightPx)
        if (longest > MAX_DIMENSION_PX) {
            scale *= MAX_DIMENSION_PX.toFloat() / longest
            widthPx = (widthDp * scale).roundToInt()
            heightPx = (heightDp * scale).roundToInt()
        }

        val estimatedBytes = widthPx.toLong() * heightPx.toLong() * BYTES_PER_PIXEL
        if (estimatedBytes > MAX_BITMAP_BYTES) {
            val downscale = sqrt(MAX_BITMAP_BYTES.toDouble() / estimatedBytes.toDouble()).toFloat()
            scale *= downscale
            widthPx = (widthDp * scale).roundToInt()
            heightPx = (heightDp * scale).roundToInt()
        }

        return Triple(
            widthPx.coerceAtLeast(MIN_WIDTH_PX),
            heightPx.coerceAtLeast(MIN_HEIGHT_PX),
            scale,
        )
    }
}
