package com.example.ui.common

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.provider.Settings
import android.view.View
import androidx.core.content.ContextCompat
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
import com.example.gaming.AuroraEngineMode
import com.example.preferences.AuroraPrefsSnapshot

/**
 * Lightweight runtime snapshot holder & helpers so Glass views apply Personalization choices immediately.
 */
object AuroraPersonalizationRuntime {
    @Volatile var accentStyle: AuroraAccentStyle = AuroraAccentStyle.CYAN
    @Volatile var backdropStyle: AuroraBackdropStyle = AuroraBackdropStyle.AURORA_GLOW
    @Volatile var glassSurfaceAlpha: Float = 0.90f
    @Volatile var cornerStyle: AuroraCornerStyle = AuroraCornerStyle.ROUNDED
    @Volatile var uiDensity: AuroraUiDensity = AuroraUiDensity.BALANCED
    @Volatile var artworkStyle: NowPlayingArtworkStyle = NowPlayingArtworkStyle.ROUNDED_CARD
    @Volatile var splashStyle: AuroraSplashStyle = AuroraSplashStyle.COSMIC_AURORA
    @Volatile var specularBordersEnabled: Boolean = true
    @Volatile var themePreset: AuroraThemePreset = AuroraThemePreset.AURORA_DARK
    @Volatile var dynamicColorMode: DynamicColorMode = DynamicColorMode.ARTWORK_DYNAMIC
    @Volatile var manualAccentArgb: Int? = null
    @Volatile var visualProfile: AuroraVisualProfile = AuroraVisualProfile.DEFAULT
    @Volatile var decorativeIntensity: Float = 1.0f
    @Volatile var animationsEnabledPref: Boolean = true
    @Volatile var npShowSecondaryInfo: Boolean = true
    @Volatile var npShowLyricsPreview: Boolean = true
    @Volatile var npCompactLayout: Boolean = false
    @Volatile var npProgressStyle: AuroraProgressStyle = AuroraProgressStyle.STANDARD
    @Volatile var npControlStyle: AuroraControlStyle = AuroraControlStyle.FILLED
    @Volatile var miniCompactMode: Boolean = false
    @Volatile var personalizationVersion: Int = 0

    fun syncFromPrefs(prefs: AuroraPrefsSnapshot) {
        val changed = accentStyle != prefs.accentStyle ||
            backdropStyle != prefs.backdropStyle ||
            glassSurfaceAlpha != prefs.glassSurfaceAlpha ||
            cornerStyle != prefs.cornerStyle ||
            uiDensity != prefs.uiDensity ||
            artworkStyle != prefs.artworkStyle ||
            splashStyle != prefs.splashStyle ||
            specularBordersEnabled != prefs.specularBordersEnabled ||
            themePreset != prefs.themePreset ||
            dynamicColorMode != prefs.dynamicColorMode ||
            manualAccentArgb != prefs.manualAccentArgb ||
            visualProfile != prefs.visualProfile ||
            decorativeIntensity != prefs.decorativeIntensity ||
            animationsEnabledPref != prefs.animationsEnabledPref ||
            npShowSecondaryInfo != prefs.npShowSecondaryInfo ||
            npShowLyricsPreview != prefs.npShowLyricsPreview ||
            npCompactLayout != prefs.npCompactLayout ||
            npProgressStyle != prefs.npProgressStyle ||
            npControlStyle != prefs.npControlStyle ||
            miniCompactMode != prefs.miniCompactMode
        accentStyle = prefs.accentStyle
        backdropStyle = prefs.backdropStyle
        glassSurfaceAlpha = prefs.glassSurfaceAlpha
        cornerStyle = prefs.cornerStyle
        uiDensity = prefs.uiDensity
        artworkStyle = prefs.artworkStyle
        splashStyle = prefs.splashStyle
        specularBordersEnabled = prefs.specularBordersEnabled
        themePreset = prefs.themePreset
        dynamicColorMode = prefs.dynamicColorMode
        manualAccentArgb = prefs.manualAccentArgb
        visualProfile = prefs.visualProfile
        decorativeIntensity = prefs.decorativeIntensity
        animationsEnabledPref = prefs.animationsEnabledPref
        npShowSecondaryInfo = prefs.npShowSecondaryInfo
        npShowLyricsPreview = prefs.npShowLyricsPreview
        npCompactLayout = prefs.npCompactLayout
        npProgressStyle = prefs.npProgressStyle
        npControlStyle = prefs.npControlStyle
        miniCompactMode = prefs.miniCompactMode
        if (changed) {
            personalizationVersion++
        }
    }

    fun effectiveAnimationsEnabled(context: Context, engineAllows: Boolean): Boolean =
        engineAllows && animationsEnabledPref && areSystemAnimatorsEnabled(context)

    fun densityScale(): Float = when (uiDensity) {
        AuroraUiDensity.COMPACT -> 0.80f
        AuroraUiDensity.BALANCED -> 1.0f
        AuroraUiDensity.SPACIOUS -> 1.16f
    }

    fun cardCornerRadiusDp(compact: Boolean): Float = when (cornerStyle) {
        AuroraCornerStyle.COMPACT -> if (compact) 10f else 13f
        AuroraCornerStyle.ROUNDED -> if (compact) 16f else 22f
        AuroraCornerStyle.PILL -> if (compact) 22f else 30f
    }

    fun buttonCornerRadiusDp(): Float = when (cornerStyle) {
        AuroraCornerStyle.COMPACT -> 12f
        AuroraCornerStyle.ROUNDED -> 22f
        AuroraCornerStyle.PILL -> 28f
    }

    fun chipCornerRadiusDp(): Float = when (cornerStyle) {
        AuroraCornerStyle.COMPACT -> 11f
        AuroraCornerStyle.ROUNDED -> 18f
        AuroraCornerStyle.PILL -> 26f
    }

    fun navCornerRadiusDp(): Float = when (cornerStyle) {
        AuroraCornerStyle.COMPACT -> 18f
        AuroraCornerStyle.ROUNDED -> 28f
        AuroraCornerStyle.PILL -> 34f
    }

    fun applyBackdrop(
        view: View,
        mode: AuroraEngineMode,
        backdrop: AuroraBackdropStyle = backdropStyle
    ) {
        if (mode == AuroraEngineMode.GAMING_EXTREME) {
            view.setBackgroundColor(
                AuroraThemeColors.resolve(
                    view.context,
                    R.attr.auroraColorCanvas,
                    R.color.aurora_obsidian
                )
            )
            return
        }
        when (backdrop) {
            AuroraBackdropStyle.AURORA_GLOW -> view.setBackgroundResource(R.drawable.bg_aurora_backdrop)
            AuroraBackdropStyle.DEEP_SPACE -> view.setBackgroundColor(
                AuroraThemeColors.resolve(
                    view.context,
                    R.attr.auroraColorCanvas,
                    R.color.aurora_obsidian
                )
            )
            AuroraBackdropStyle.PURE_BLACK -> view.setBackgroundColor(Color.BLACK)
        }
    }

    fun applyGlassBackground(
        view: View,
        bgRes: Int,
        radiusDp: Float?,
        alphaScale: Float? = null,
        applySpecularBorder: Boolean = false,
        specularHighlight: Boolean = false
    ) {
        val drawable = ContextCompat.getDrawable(view.context, bgRes)?.mutate()
        if (drawable == null) {
            view.setBackgroundResource(bgRes)
            return
        }
        val density = view.resources.displayMetrics.density
        val radiusPx = radiusDp?.let { it * density }
        val specularWidthPx = (1f * density).toInt().coerceAtLeast(1)
        val specularColor = if (specularHighlight) {
            AuroraThemeColors.resolve(
                view.context,
                R.attr.auroraColorBorderSpecular,
                R.color.aurora_glass_border
            )
        } else {
            AuroraThemeColors.resolve(
                view.context,
                R.attr.auroraColorBorderSubtle,
                R.color.aurora_glass_border
            )
        }

        mutateDrawableTree(
            drawable = drawable,
            radiusPx = radiusPx,
            applySpecularBorder = applySpecularBorder,
            specularEnabled = specularBordersEnabled,
            specularWidthPx = specularWidthPx,
            specularColor = specularColor
        )

        if (alphaScale != null) {
            drawable.alpha = (alphaScale * 255f).toInt().coerceIn(135, 255)
        }
        view.background = drawable
    }

    private fun mutateDrawableTree(
        drawable: Drawable,
        radiusPx: Float?,
        applySpecularBorder: Boolean,
        specularEnabled: Boolean,
        specularWidthPx: Int,
        specularColor: Int
    ) {
        when (drawable) {
            is GradientDrawable -> {
                if (radiusPx != null) {
                    drawable.cornerRadius = radiusPx
                }
                if (applySpecularBorder) {
                    if (specularEnabled) {
                        drawable.setStroke(specularWidthPx, specularColor)
                    } else {
                        drawable.setStroke(0, Color.TRANSPARENT)
                    }
                }
            }
            is LayerDrawable -> {
                for (i in 0 until drawable.numberOfLayers) {
                    val child = drawable.getDrawable(i) ?: continue
                    mutateDrawableTree(
                        drawable = child,
                        radiusPx = radiusPx,
                        applySpecularBorder = applySpecularBorder && i == 0,
                        specularEnabled = specularEnabled,
                        specularWidthPx = specularWidthPx,
                        specularColor = specularColor
                    )
                }
            }
        }
    }

    fun areSystemAnimatorsEnabled(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) > 0f
        }
}
