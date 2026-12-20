package com.zarul.nope.ui.player

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette

/**
 * Derives a subtle, atmospheric bottom scrim and high-contrast foreground tones from
 * album art using Android's [Palette] API, keeping the artwork itself vibrant and untouched.
 */
object AlbumPaletteExtractor {

    private val DefaultFallback = MusicPaletteColors(
        scrimColor = 0xFF0B0B0F.toInt(),
        cardFallbackColor = 0xFF141418.toInt(),
        foregroundColor = 0xFFF7F7F8.toInt(),
        secondaryTextColor = 0xB8F7F7F8.toInt(),
        controlColor = 0xE6FFFFFF.toInt(),
        accentColor = 0xFFB8F2D0.toInt(),
        progressTrackColor = 0x47FFFFFF,
        progressFillColor = 0xF2FFFFFF.toInt(),
        borderColor = 0x24FFFFFF,
    )

    @Volatile
    private var cachedKey: String? = null

    @Volatile
    private var cachedColors: MusicPaletteColors? = null

    fun fallback(): MusicPaletteColors = DefaultFallback

    /**
     * Extracts scrim and accent colors from [albumArt] when [usePalette] is enabled.
     * Cached by bitmap identity/generationId so live progress ticks never re-run Palette.
     */
    fun extract(albumArt: Bitmap?, usePalette: Boolean): MusicPaletteColors {
        if (!usePalette || albumArt == null || albumArt.isRecycled) {
            return DefaultFallback
        }

        val key = "${albumArt.width}x${albumArt.height}:${albumArt.generationId}"
        if (key == cachedKey && cachedColors != null) {
            return cachedColors!!
        }

        val palette = runCatching {
            Palette.from(albumArt)
                .maximumColorCount(16)
                .generate()
        }.getOrNull() ?: return DefaultFallback

        val rawDark = palette.darkMutedSwatch?.rgb
            ?: palette.darkVibrantSwatch?.rgb
            ?: palette.mutedSwatch?.rgb
            ?: palette.dominantSwatch?.rgb
            ?: return DefaultFallback

        // Keep the scrim deep and moody so white typography always has crisp legibility.
        val scrimColor = darkenToMaxLuminance(
            color = rawDark,
            maxLuminance = 0.065f,
            mixWith = 0xFF09090C.toInt(),
        )

        val cardFallbackColor = darkenToMaxLuminance(
            color = rawDark,
            maxLuminance = 0.11f,
            mixWith = 0xFF101015.toInt(),
        )

        val rawAccent = palette.lightVibrantSwatch?.rgb
            ?: palette.vibrantSwatch?.rgb
            ?: palette.lightMutedSwatch?.rgb
            ?: 0xFFB8F2D0.toInt()
        val accentColor = ensureContrast(rawAccent, scrimColor)

        val result = MusicPaletteColors(
            scrimColor = scrimColor,
            cardFallbackColor = cardFallbackColor,
            foregroundColor = 0xFFF7F7F8.toInt(),
            secondaryTextColor = 0xBFF7F7F8.toInt(),
            controlColor = 0xEBFFFFFF.toInt(),
            accentColor = accentColor,
            progressTrackColor = 0x47FFFFFF,
            progressFillColor = 0xF5FFFFFF.toInt(),
            borderColor = ColorUtils.setAlphaComponent(0xFFFFFFFF.toInt(), 32),
        )
        cachedKey = key
        cachedColors = result
        return result
    }

    private fun darkenToMaxLuminance(color: Int, maxLuminance: Float, mixWith: Int): Int {
        var current = color
        var fraction = 0.35f
        while (ColorUtils.calculateLuminance(current) > maxLuminance && fraction <= 0.90f) {
            current = ColorUtils.blendARGB(color, mixWith, fraction)
            fraction += 0.14f
        }
        return ColorUtils.setAlphaComponent(current, 255)
    }

    private fun ensureContrast(accent: Int, background: Int): Int {
        if (ColorUtils.calculateContrast(accent, background) >= 4.2) {
            return ColorUtils.setAlphaComponent(accent, 255)
        }
        val lightened = ColorUtils.blendARGB(accent, Color.WHITE, 0.55f)
        return ColorUtils.setAlphaComponent(lightened, 255)
    }
}
