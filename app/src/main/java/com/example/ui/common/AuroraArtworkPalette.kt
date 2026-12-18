package com.example.ui.common

import android.graphics.Bitmap
import android.graphics.Color
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

data class AuroraDynamicPalette(
    @param:ColorInt val dominantColor: Int,
    @param:ColorInt val secondaryColor: Int,
    @param:ColorInt val accentColor: Int,
    @param:ColorInt val backdropTopColor: Int,
    @param:ColorInt val backdropBottomColor: Int,
    @param:ColorInt val auraColor: Int,
    @param:ColorInt val controlSurfaceColor: Int,
    @param:ColorInt val onControlColor: Int,
    @param:ColorInt val progressColor: Int,
    val primaryTextContrast: Double,
    val controlContrast: Double,
    val usedFallback: Boolean
)

/**
 * Lightweight HSV dominant/vibrant color extractor with strict WCAG AA contrast guardrails
 * tailored for <= 384px bitmaps on low-RAM Android 11 hardware.
 */
object AuroraArtworkPalette {

    private const val HUE_BINS = 24
    private const val SAMPLE_GRID = 24
    private const val MIN_TEXT_CONTRAST_AA = 4.5
    private const val MIN_GRAPHIC_CONTRAST_AA = 3.0

    private data class HsvBin(
        var weight: Float = 0f,
        var hueWeighted: Float = 0f,
        var satWeighted: Float = 0f,
        var valWeighted: Float = 0f
    )

    fun extract(
        bitmap: Bitmap?,
        isLightTheme: Boolean,
        @ColorInt canvasColor: Int,
        @ColorInt textPrimaryColor: Int,
        @ColorInt textSecondaryColor: Int,
        @ColorInt fallbackAccent: Int
    ): AuroraDynamicPalette {
        val opaqueCanvas = ColorUtils.setAlphaComponent(canvasColor, 0xFF)
        val opaquePrimary = ColorUtils.setAlphaComponent(textPrimaryColor, 0xFF)
        val opaqueSecondary = ColorUtils.setAlphaComponent(textSecondaryColor, 0xFF)
        val opaqueFallback = ColorUtils.setAlphaComponent(fallbackAccent, 0xFF)

        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return buildCheckedPalette(
                dominantSeed = opaqueFallback,
                secondarySeed = shiftHue(opaqueFallback, 34f),
                accentSeed = opaqueFallback,
                isLightTheme = isLightTheme,
                canvasColor = opaqueCanvas,
                textPrimaryColor = opaquePrimary,
                textSecondaryColor = opaqueSecondary,
                usedFallback = true
            )
        }

        val w = bitmap.width
        val h = bitmap.height
        val stepX = (w / SAMPLE_GRID).coerceAtLeast(1)
        val stepY = (h / SAMPLE_GRID).coerceAtLeast(1)
        val bins = Array(HUE_BINS) { HsvBin() }
        val hsv = FloatArray(3)
        var totalChromaticWeight = 0f

        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) >= 128) {
                    Color.colorToHSV(pixel, hsv)
                    val hue = hsv[0]
                    val sat = hsv[1]
                    val value = hsv[2]
                    val notTooDark = value >= 0.14f
                    val notNearWhite = !(value > 0.92f && sat < 0.18f)
                    val notFlatGray = sat >= 0.20f
                    if (notTooDark && notNearWhite && notFlatGray) {
                        val binIndex = ((hue / 360f) * HUE_BINS).toInt().coerceIn(0, HUE_BINS - 1)
                        val wSample = 0.35f + (0.65f * sat)
                        val bin = bins[binIndex]
                        bin.weight += wSample
                        bin.hueWeighted += hue * wSample
                        bin.satWeighted += sat * wSample
                        bin.valWeighted += value * wSample
                        totalChromaticWeight += wSample
                    }
                }
                x += stepX
            }
            y += stepY
        }

        if (totalChromaticWeight <= 0.01f) {
            return buildCheckedPalette(
                dominantSeed = opaqueFallback,
                secondarySeed = shiftHue(opaqueFallback, 34f),
                accentSeed = opaqueFallback,
                isLightTheme = isLightTheme,
                canvasColor = opaqueCanvas,
                textPrimaryColor = opaquePrimary,
                textSecondaryColor = opaqueSecondary,
                usedFallback = true
            )
        }

        var primaryIdx = 0
        for (i in 1 until HUE_BINS) {
            if (bins[i].weight > bins[primaryIdx].weight) {
                primaryIdx = i
            }
        }

        val pBin = bins[primaryIdx]
        val domHsv = floatArrayOf(
            (pBin.hueWeighted / pBin.weight).coerceIn(0f, 359.9f),
            (pBin.satWeighted / pBin.weight).coerceIn(0.32f, 0.92f),
            (pBin.valWeighted / pBin.weight).coerceIn(0.32f, 0.88f)
        )
        val dominantSeed = Color.HSVToColor(domHsv)

        var secondaryIdx = -1
        var secondaryWeight = 0f
        for (i in 0 until HUE_BINS) {
            val rawDist = abs(i - primaryIdx)
            val circularDist = minOf(rawDist, HUE_BINS - rawDist)
            if (circularDist >= 2 && bins[i].weight > secondaryWeight) {
                secondaryWeight = bins[i].weight
                secondaryIdx = i
            }
        }

        val secondarySeed = if (secondaryIdx >= 0 && secondaryWeight >= pBin.weight * 0.12f) {
            val sBin = bins[secondaryIdx]
            Color.HSVToColor(
                floatArrayOf(
                    (sBin.hueWeighted / sBin.weight).coerceIn(0f, 359.9f),
                    (sBin.satWeighted / sBin.weight).coerceIn(0.32f, 0.90f),
                    (sBin.valWeighted / sBin.weight).coerceIn(0.34f, 0.88f)
                )
            )
        } else {
            shiftHue(dominantSeed, 36f)
        }

        // Accent chooses the most vibrant high-saturation cluster (primary or strong secondary)
        val accentSeed = if (secondaryIdx >= 0 &&
            bins[secondaryIdx].weight >= pBin.weight * 0.35f &&
            (bins[secondaryIdx].satWeighted / bins[secondaryIdx].weight) > domHsv[1] + 0.10f
        ) {
            secondarySeed
        } else {
            dominantSeed
        }

        return buildCheckedPalette(
            dominantSeed = dominantSeed,
            secondarySeed = secondarySeed,
            accentSeed = accentSeed,
            isLightTheme = isLightTheme,
            canvasColor = opaqueCanvas,
            textPrimaryColor = opaquePrimary,
            textSecondaryColor = opaqueSecondary,
            usedFallback = false
        )
    }

    fun buildFallbackPalette(
        isLightTheme: Boolean,
        @ColorInt canvasColor: Int,
        @ColorInt textPrimaryColor: Int,
        @ColorInt textSecondaryColor: Int,
        @ColorInt fallbackAccent: Int
    ): AuroraDynamicPalette = buildCheckedPalette(
        dominantSeed = ColorUtils.setAlphaComponent(fallbackAccent, 0xFF),
        secondarySeed = shiftHue(fallbackAccent, 34f),
        accentSeed = ColorUtils.setAlphaComponent(fallbackAccent, 0xFF),
        isLightTheme = isLightTheme,
        canvasColor = ColorUtils.setAlphaComponent(canvasColor, 0xFF),
        textPrimaryColor = ColorUtils.setAlphaComponent(textPrimaryColor, 0xFF),
        textSecondaryColor = ColorUtils.setAlphaComponent(textSecondaryColor, 0xFF),
        usedFallback = true
    )

    fun buildManualAccentPalette(
        @ColorInt manualAccent: Int,
        isLightTheme: Boolean,
        @ColorInt canvasColor: Int,
        @ColorInt textPrimaryColor: Int,
        @ColorInt textSecondaryColor: Int
    ): AuroraDynamicPalette {
        val opaqueAccent = ColorUtils.setAlphaComponent(manualAccent, 0xFF)
        return buildCheckedPalette(
            dominantSeed = opaqueAccent,
            secondarySeed = shiftHue(opaqueAccent, 32f),
            accentSeed = opaqueAccent,
            isLightTheme = isLightTheme,
            canvasColor = ColorUtils.setAlphaComponent(canvasColor, 0xFF),
            textPrimaryColor = ColorUtils.setAlphaComponent(textPrimaryColor, 0xFF),
            textSecondaryColor = ColorUtils.setAlphaComponent(textSecondaryColor, 0xFF),
            usedFallback = false
        )
    }

    private fun buildCheckedPalette(
        @ColorInt dominantSeed: Int,
        @ColorInt secondarySeed: Int,
        @ColorInt accentSeed: Int,
        isLightTheme: Boolean,
        @ColorInt canvasColor: Int,
        @ColorInt textPrimaryColor: Int,
        @ColorInt textSecondaryColor: Int,
        usedFallback: Boolean
    ): AuroraDynamicPalette {
        // Respect >= 72% dark canvas or >= 82% light canvas mixing ratios while enforcing >= 4.5:1 text contrast
        val startBlend = if (isLightTheme) 0.16f else 0.26f
        var backdropTop = canvasColor
        var ratio = startBlend
        while (ratio >= 0f) {
            val candidate = ColorUtils.blendARGB(canvasColor, dominantSeed, ratio)
            val cPrimary = ColorUtils.calculateContrast(textPrimaryColor, candidate)
            val cSecondary = ColorUtils.calculateContrast(textSecondaryColor, candidate)
            if (cPrimary >= MIN_TEXT_CONTRAST_AA && cSecondary >= MIN_TEXT_CONTRAST_AA) {
                backdropTop = candidate
                break
            }
            ratio -= 0.04f
        }

        val adjustedAccent = ensureContrastOverBackgrounds(
            seedColor = accentSeed,
            bgA = backdropTop,
            bgB = canvasColor,
            isLightTheme = isLightTheme,
            minContrast = MIN_GRAPHIC_CONTRAST_AA
        )

        val (controlSurface, onControl) = ensureAccessibleButtonColors(
            seedColor = accentSeed,
            canvasColor = canvasColor,
            isLightTheme = isLightTheme
        )

        val aura = ensureContrastOverBackgrounds(
            seedColor = secondarySeed,
            bgA = backdropTop,
            bgB = canvasColor,
            isLightTheme = isLightTheme,
            minContrast = 2.0
        )

        return AuroraDynamicPalette(
            dominantColor = dominantSeed,
            secondaryColor = secondarySeed,
            accentColor = adjustedAccent,
            backdropTopColor = backdropTop,
            backdropBottomColor = canvasColor,
            auraColor = aura,
            controlSurfaceColor = controlSurface,
            onControlColor = onControl,
            progressColor = adjustedAccent,
            primaryTextContrast = ColorUtils.calculateContrast(textPrimaryColor, backdropTop),
            controlContrast = ColorUtils.calculateContrast(onControl, controlSurface),
            usedFallback = usedFallback
        )
    }

    private fun ensureContrastOverBackgrounds(
        @ColorInt seedColor: Int,
        @ColorInt bgA: Int,
        @ColorInt bgB: Int,
        isLightTheme: Boolean,
        minContrast: Double
    ): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(seedColor, hsv)
        hsv[1] = hsv[1].coerceIn(0.38f, 0.90f)
        if (!isLightTheme) {
            hsv[2] = hsv[2].coerceAtLeast(0.58f)
        } else {
            hsv[2] = hsv[2].coerceAtMost(0.62f)
        }

        for (step in 0..14) {
            val candidate = Color.HSVToColor(hsv)
            val cA = ColorUtils.calculateContrast(candidate, bgA)
            val cB = ColorUtils.calculateContrast(candidate, bgB)
            if (cA >= minContrast && cB >= minContrast) {
                return candidate
            }
            if (!isLightTheme) {
                hsv[2] = (hsv[2] + 0.04f).coerceAtMost(0.98f)
                if (hsv[2] >= 0.95f) {
                    hsv[1] = (hsv[1] - 0.06f).coerceAtLeast(0.25f)
                }
            } else {
                hsv[2] = (hsv[2] - 0.04f).coerceAtLeast(0.18f)
            }
        }
        return if (isLightTheme) Color.rgb(12, 92, 152) else Color.rgb(112, 208, 252)
    }

    private fun ensureAccessibleButtonColors(
        @ColorInt seedColor: Int,
        @ColorInt canvasColor: Int,
        isLightTheme: Boolean
    ): Pair<Int, Int> {
        val softWhite = Color.rgb(244, 247, 252)
        val deepInk = Color.rgb(15, 23, 42)
        val hsv = FloatArray(3)
        Color.colorToHSV(seedColor, hsv)
        hsv[1] = hsv[1].coerceIn(0.42f, 0.88f)
        // Prefer saturated mid-tone button surface that holds >= 4.5:1 against white icon
        hsv[2] = if (isLightTheme) hsv[2].coerceIn(0.32f, 0.56f) else hsv[2].coerceIn(0.36f, 0.60f)

        for (step in 0..12) {
            val candidate = Color.HSVToColor(hsv)
            val contrastWithCanvas = ColorUtils.calculateContrast(candidate, canvasColor)
            val contrastWhite = ColorUtils.calculateContrast(softWhite, candidate)
            val contrastInk = ColorUtils.calculateContrast(deepInk, candidate)
            val bestIcon = if (contrastWhite >= contrastInk) softWhite else deepInk
            val bestIconContrast = maxOf(contrastWhite, contrastInk)
            if (bestIconContrast >= MIN_TEXT_CONTRAST_AA && contrastWithCanvas >= MIN_GRAPHIC_CONTRAST_AA) {
                return candidate to bestIcon
            }
            if (contrastWithCanvas < MIN_GRAPHIC_CONTRAST_AA) {
                hsv[2] = if (isLightTheme) (hsv[2] - 0.04f).coerceAtLeast(0.22f)
                else (hsv[2] + 0.04f).coerceAtMost(0.86f)
            } else {
                hsv[2] = (hsv[2] - 0.04f).coerceAtLeast(0.22f)
            }
        }
        val fallbackSurface = Color.HSVToColor(hsv)
        val cw = ColorUtils.calculateContrast(softWhite, fallbackSurface)
        val ci = ColorUtils.calculateContrast(deepInk, fallbackSurface)
        return fallbackSurface to if (cw >= ci) softWhite else deepInk
    }

    @ColorInt
    private fun shiftHue(@ColorInt color: Int, deltaDeg: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + deltaDeg + 360f) % 360f
        hsv[1] = hsv[1].coerceIn(0.38f, 0.88f)
        hsv[2] = hsv[2].coerceIn(0.36f, 0.86f)
        return Color.HSVToColor(hsv)
    }
}
