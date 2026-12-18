package com.example.ui.common

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import androidx.annotation.ColorInt
import androidx.annotation.StyleRes
import androidx.core.graphics.ColorUtils
import com.example.R
import com.example.domain.model.AuroraAccentStyle
import com.example.domain.model.AuroraBackdropStyle
import com.example.domain.model.AuroraControlStyle
import com.example.domain.model.AuroraCornerStyle
import com.example.domain.model.AuroraProgressStyle
import com.example.domain.model.AuroraSplashStyle
import com.example.domain.model.AuroraThemePreset
import com.example.domain.model.AuroraUiDensity
import com.example.domain.model.AuroraVisualProfile
import com.example.domain.model.DynamicColorMode
import com.example.domain.model.NowPlayingArtworkStyle
import com.example.domain.model.ThemePreference

data class AuroraManualSwatch(
    val id: String,
    val label: String,
    @param:ColorInt val argb: Int
)

data class AuroraVisualProfileSpec(
    val profile: AuroraVisualProfile,
    val themePreference: ThemePreference,
    val themePreset: AuroraThemePreset,
    val accentStyle: AuroraAccentStyle,
    val dynamicColorMode: DynamicColorMode,
    val backdropStyle: AuroraBackdropStyle,
    val glassSurfaceAlpha: Float,
    val cornerStyle: AuroraCornerStyle,
    val uiDensity: AuroraUiDensity,
    val artworkStyle: NowPlayingArtworkStyle,
    val splashStyle: AuroraSplashStyle,
    val specularBordersEnabled: Boolean,
    val navLabelsVisible: Boolean,
    val miniArtworkVisible: Boolean,
    val miniCompactMode: Boolean,
    val npShowSecondaryInfo: Boolean,
    val npShowLyricsPreview: Boolean,
    val npCompactLayout: Boolean,
    val npProgressStyle: AuroraProgressStyle,
    val npControlStyle: AuroraControlStyle,
    val decorativeIntensity: Float,
    val animationsEnabledPref: Boolean
)

/**
 * Single source of truth for Phase 6.5 themes, accent overlays, manual accent swatches,
 * contrast-checked primary play buttons, and curated visual appearance profiles.
 */
object AuroraThemeResolver {

    val MANUAL_SWATCHES: List<AuroraManualSwatch> = listOf(
        AuroraManualSwatch("cyan", "Cian", Color.rgb(56, 189, 248)),
        AuroraManualSwatch("emerald", "Esmeralda", Color.rgb(16, 185, 129)),
        AuroraManualSwatch("violet", "Violeta", Color.rgb(167, 139, 250)),
        AuroraManualSwatch("coral", "Coral", Color.rgb(251, 113, 133)),
        AuroraManualSwatch("gold", "Ámbar", Color.rgb(251, 191, 36)),
        AuroraManualSwatch("ocean", "Turquesa", Color.rgb(45, 212, 191))
    )

    @StyleRes
    fun resolveThemeStyle(
        themePreference: ThemePreference,
        themePreset: AuroraThemePreset,
        uiModeNightMask: Int
    ): Int {
        return when (themePreference) {
            ThemePreference.SYSTEM -> {
                if (uiModeNightMask == Configuration.UI_MODE_NIGHT_YES) {
                    if (themePreset.isLight) R.style.Theme_AuroraMusic else styleForPreset(themePreset)
                } else {
                    R.style.Theme_AuroraMusic_Light
                }
            }
            ThemePreference.LIGHT -> R.style.Theme_AuroraMusic_Light
            ThemePreference.DARK -> styleForPreset(themePreset)
        }
    }

    @StyleRes
    fun styleForPreset(preset: AuroraThemePreset): Int = when (preset) {
        AuroraThemePreset.AURORA_DARK -> R.style.Theme_AuroraMusic
        AuroraThemePreset.AURORA_LIGHT -> R.style.Theme_AuroraMusic_Light
        AuroraThemePreset.MIDNIGHT -> R.style.Theme_AuroraMusic_Midnight
        AuroraThemePreset.AMOLED_BLACK -> R.style.Theme_AuroraMusic_Amoled
        AuroraThemePreset.OCEAN -> R.style.Theme_AuroraMusic_Ocean
        AuroraThemePreset.VIOLET -> R.style.Theme_AuroraMusic_Violet
        AuroraThemePreset.EMERALD -> R.style.Theme_AuroraMusic_Emerald
        AuroraThemePreset.SUNSET -> R.style.Theme_AuroraMusic_Sunset
    }

    fun isLightStyle(@StyleRes styleRes: Int): Boolean =
        styleRes == R.style.Theme_AuroraMusic_Light

    @StyleRes
    fun resolveAccentOverlay(accent: AuroraAccentStyle, isLight: Boolean): Int? = when (accent) {
        AuroraAccentStyle.CYAN -> null
        AuroraAccentStyle.EMERALD -> if (isLight) {
            R.style.ThemeOverlay_Aurora_Accent_Emerald_Light
        } else {
            R.style.ThemeOverlay_Aurora_Accent_Emerald
        }
        AuroraAccentStyle.VIOLET -> if (isLight) {
            R.style.ThemeOverlay_Aurora_Accent_Violet_Light
        } else {
            R.style.ThemeOverlay_Aurora_Accent_Violet
        }
        AuroraAccentStyle.CORAL -> if (isLight) {
            R.style.ThemeOverlay_Aurora_Accent_Coral_Light
        } else {
            R.style.ThemeOverlay_Aurora_Accent_Coral
        }
        AuroraAccentStyle.GOLD -> if (isLight) {
            R.style.ThemeOverlay_Aurora_Accent_Gold_Light
        } else {
            R.style.ThemeOverlay_Aurora_Accent_Gold
        }
    }

    fun defaultAccentForPreset(preset: AuroraThemePreset): AuroraAccentStyle = when (preset) {
        AuroraThemePreset.AURORA_DARK,
        AuroraThemePreset.AURORA_LIGHT,
        AuroraThemePreset.MIDNIGHT,
        AuroraThemePreset.AMOLED_BLACK,
        AuroraThemePreset.OCEAN -> AuroraAccentStyle.CYAN
        AuroraThemePreset.VIOLET -> AuroraAccentStyle.VIOLET
        AuroraThemePreset.EMERALD -> AuroraAccentStyle.EMERALD
        AuroraThemePreset.SUNSET -> AuroraAccentStyle.CORAL
    }

    @ColorInt
    fun previewCanvasColorForPreset(preset: AuroraThemePreset): Int = when (preset) {
        AuroraThemePreset.AURORA_DARK -> Color.rgb(7, 9, 15)
        AuroraThemePreset.AURORA_LIGHT -> Color.rgb(240, 245, 253)
        AuroraThemePreset.MIDNIGHT -> Color.rgb(6, 9, 22)
        AuroraThemePreset.AMOLED_BLACK -> Color.rgb(0, 0, 0)
        AuroraThemePreset.OCEAN -> Color.rgb(4, 16, 22)
        AuroraThemePreset.VIOLET -> Color.rgb(11, 8, 22)
        AuroraThemePreset.EMERALD -> Color.rgb(5, 17, 14)
        AuroraThemePreset.SUNSET -> Color.rgb(21, 10, 14)
    }

    @ColorInt
    fun previewAccentColorForPreset(preset: AuroraThemePreset): Int = when (preset) {
        AuroraThemePreset.AURORA_DARK -> Color.rgb(56, 189, 248)
        AuroraThemePreset.AURORA_LIGHT -> Color.rgb(2, 132, 199)
        AuroraThemePreset.MIDNIGHT -> Color.rgb(96, 165, 250)
        AuroraThemePreset.AMOLED_BLACK -> Color.rgb(56, 189, 248)
        AuroraThemePreset.OCEAN -> Color.rgb(45, 212, 191)
        AuroraThemePreset.VIOLET -> Color.rgb(167, 139, 250)
        AuroraThemePreset.EMERALD -> Color.rgb(52, 211, 153)
        AuroraThemePreset.SUNSET -> Color.rgb(251, 146, 60)
    }

    fun buildControlDrawable(
        context: Context,
        controlStyle: AuroraControlStyle,
        @ColorInt surfaceColor: Int,
        @ColorInt accentColor: Int,
        @ColorInt onSurfaceColor: Int
    ): Pair<Drawable, Int> {
        val density = context.resources.displayMetrics.density
        val strokePx = (1.5f * density).toInt().coerceAtLeast(1)
        val shape = GradientDrawable().apply {
            this.shape = GradientDrawable.OVAL
            when (controlStyle) {
                AuroraControlStyle.FILLED -> {
                    setColor(surfaceColor)
                    setStroke(strokePx.coerceAtMost(2), ColorUtils.setAlphaComponent(onSurfaceColor, 0x38))
                }
                AuroraControlStyle.OUTLINED -> {
                    setColor(ColorUtils.setAlphaComponent(surfaceColor, 0x28))
                    setStroke(strokePx, accentColor)
                }
                AuroraControlStyle.MINIMAL -> {
                    setColor(Color.TRANSPARENT)
                    setStroke(0, Color.TRANSPARENT)
                }
            }
        }
        val iconTint = when (controlStyle) {
            AuroraControlStyle.FILLED -> onSurfaceColor
            AuroraControlStyle.OUTLINED -> accentColor
            AuroraControlStyle.MINIMAL -> accentColor
        }
        val ripple = RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(iconTint, 0x3A)),
            shape,
            null
        )
        return ripple to iconTint
    }

    fun specForVisualProfile(profile: AuroraVisualProfile): AuroraVisualProfileSpec = when (profile) {
        AuroraVisualProfile.DEFAULT, AuroraVisualProfile.CUSTOM -> AuroraVisualProfileSpec(
            profile = AuroraVisualProfile.DEFAULT,
            themePreference = ThemePreference.DARK,
            themePreset = AuroraThemePreset.AURORA_DARK,
            accentStyle = AuroraAccentStyle.CYAN,
            dynamicColorMode = DynamicColorMode.ARTWORK_DYNAMIC,
            backdropStyle = AuroraBackdropStyle.AURORA_GLOW,
            glassSurfaceAlpha = 0.90f,
            cornerStyle = AuroraCornerStyle.ROUNDED,
            uiDensity = AuroraUiDensity.BALANCED,
            artworkStyle = NowPlayingArtworkStyle.ROUNDED_CARD,
            splashStyle = AuroraSplashStyle.COSMIC_AURORA,
            specularBordersEnabled = true,
            navLabelsVisible = true,
            miniArtworkVisible = true,
            miniCompactMode = false,
            npShowSecondaryInfo = true,
            npShowLyricsPreview = true,
            npCompactLayout = false,
            npProgressStyle = AuroraProgressStyle.STANDARD,
            npControlStyle = AuroraControlStyle.FILLED,
            decorativeIntensity = 1.0f,
            animationsEnabledPref = true
        )
        AuroraVisualProfile.MINIMAL -> AuroraVisualProfileSpec(
            profile = AuroraVisualProfile.MINIMAL,
            themePreference = ThemePreference.DARK,
            themePreset = AuroraThemePreset.AURORA_DARK,
            accentStyle = AuroraAccentStyle.CYAN,
            dynamicColorMode = DynamicColorMode.THEME_ACCENT,
            backdropStyle = AuroraBackdropStyle.DEEP_SPACE,
            glassSurfaceAlpha = 0.96f,
            cornerStyle = AuroraCornerStyle.COMPACT,
            uiDensity = AuroraUiDensity.COMPACT,
            artworkStyle = NowPlayingArtworkStyle.IMMERSIVE_SQUARE,
            splashStyle = AuroraSplashStyle.INSTANT,
            specularBordersEnabled = false,
            navLabelsVisible = false,
            miniArtworkVisible = true,
            miniCompactMode = true,
            npShowSecondaryInfo = false,
            npShowLyricsPreview = false,
            npCompactLayout = true,
            npProgressStyle = AuroraProgressStyle.THIN,
            npControlStyle = AuroraControlStyle.MINIMAL,
            decorativeIntensity = 0.15f,
            animationsEnabledPref = false
        )
        AuroraVisualProfile.IMMERSIVE -> AuroraVisualProfileSpec(
            profile = AuroraVisualProfile.IMMERSIVE,
            themePreference = ThemePreference.DARK,
            themePreset = AuroraThemePreset.MIDNIGHT,
            accentStyle = AuroraAccentStyle.VIOLET,
            dynamicColorMode = DynamicColorMode.ARTWORK_DYNAMIC,
            backdropStyle = AuroraBackdropStyle.AURORA_GLOW,
            glassSurfaceAlpha = 0.80f,
            cornerStyle = AuroraCornerStyle.PILL,
            uiDensity = AuroraUiDensity.SPACIOUS,
            artworkStyle = NowPlayingArtworkStyle.VINYL_DISC,
            splashStyle = AuroraSplashStyle.COSMIC_AURORA,
            specularBordersEnabled = true,
            navLabelsVisible = true,
            miniArtworkVisible = true,
            miniCompactMode = false,
            npShowSecondaryInfo = true,
            npShowLyricsPreview = true,
            npCompactLayout = false,
            npProgressStyle = AuroraProgressStyle.CAPSULE,
            npControlStyle = AuroraControlStyle.FILLED,
            decorativeIntensity = 1.0f,
            animationsEnabledPref = true
        )
        AuroraVisualProfile.AMOLED -> AuroraVisualProfileSpec(
            profile = AuroraVisualProfile.AMOLED,
            themePreference = ThemePreference.DARK,
            themePreset = AuroraThemePreset.AMOLED_BLACK,
            accentStyle = AuroraAccentStyle.CYAN,
            dynamicColorMode = DynamicColorMode.THEME_ACCENT,
            backdropStyle = AuroraBackdropStyle.PURE_BLACK,
            glassSurfaceAlpha = 0.98f,
            cornerStyle = AuroraCornerStyle.COMPACT,
            uiDensity = AuroraUiDensity.BALANCED,
            artworkStyle = NowPlayingArtworkStyle.ROUNDED_CARD,
            splashStyle = AuroraSplashStyle.INSTANT,
            specularBordersEnabled = false,
            navLabelsVisible = true,
            miniArtworkVisible = true,
            miniCompactMode = true,
            npShowSecondaryInfo = true,
            npShowLyricsPreview = true,
            npCompactLayout = false,
            npProgressStyle = AuroraProgressStyle.THIN,
            npControlStyle = AuroraControlStyle.OUTLINED,
            decorativeIntensity = 0.0f,
            animationsEnabledPref = false
        )
        AuroraVisualProfile.DYNAMIC -> AuroraVisualProfileSpec(
            profile = AuroraVisualProfile.DYNAMIC,
            themePreference = ThemePreference.DARK,
            themePreset = AuroraThemePreset.OCEAN,
            accentStyle = AuroraAccentStyle.CYAN,
            dynamicColorMode = DynamicColorMode.ARTWORK_DYNAMIC,
            backdropStyle = AuroraBackdropStyle.AURORA_GLOW,
            glassSurfaceAlpha = 0.86f,
            cornerStyle = AuroraCornerStyle.ROUNDED,
            uiDensity = AuroraUiDensity.BALANCED,
            artworkStyle = NowPlayingArtworkStyle.ROUNDED_CARD,
            splashStyle = AuroraSplashStyle.COSMIC_AURORA,
            specularBordersEnabled = true,
            navLabelsVisible = true,
            miniArtworkVisible = true,
            miniCompactMode = false,
            npShowSecondaryInfo = true,
            npShowLyricsPreview = true,
            npCompactLayout = false,
            npProgressStyle = AuroraProgressStyle.CAPSULE,
            npControlStyle = AuroraControlStyle.FILLED,
            decorativeIntensity = 0.90f,
            animationsEnabledPref = true
        )
        AuroraVisualProfile.GAMING -> AuroraVisualProfileSpec(
            profile = AuroraVisualProfile.GAMING,
            themePreference = ThemePreference.DARK,
            themePreset = AuroraThemePreset.AMOLED_BLACK,
            accentStyle = AuroraAccentStyle.EMERALD,
            dynamicColorMode = DynamicColorMode.DISABLED,
            backdropStyle = AuroraBackdropStyle.PURE_BLACK,
            glassSurfaceAlpha = 1.0f,
            cornerStyle = AuroraCornerStyle.COMPACT,
            uiDensity = AuroraUiDensity.COMPACT,
            artworkStyle = NowPlayingArtworkStyle.IMMERSIVE_SQUARE,
            splashStyle = AuroraSplashStyle.INSTANT,
            specularBordersEnabled = false,
            navLabelsVisible = true,
            miniArtworkVisible = false,
            miniCompactMode = true,
            npShowSecondaryInfo = false,
            npShowLyricsPreview = false,
            npCompactLayout = true,
            npProgressStyle = AuroraProgressStyle.THIN,
            npControlStyle = AuroraControlStyle.OUTLINED,
            decorativeIntensity = 0.0f,
            animationsEnabledPref = false
        )
    }

    fun applyThemeToActivity(
        activity: android.app.Activity,
        themePreference: ThemePreference,
        themePreset: AuroraThemePreset,
        accentStyle: AuroraAccentStyle
    ): Int {
        val nightMask = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val styleRes = resolveThemeStyle(themePreference, themePreset, nightMask)
        activity.setTheme(styleRes)
        val isLight = isLightStyle(styleRes)
        if (themePreset == AuroraThemePreset.AURORA_DARK ||
            themePreset == AuroraThemePreset.AURORA_LIGHT ||
            themePreset == AuroraThemePreset.AMOLED_BLACK ||
            isLight
        ) {
            resolveAccentOverlay(accentStyle, isLight)?.let {
                activity.theme.applyStyle(it, true)
            }
        }
        return styleRes
    }
}
