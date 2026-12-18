package com.example.ui.personalization

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.FragmentPersonalizationBinding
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
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.AuroraManualSwatch
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.common.AuroraThemeResolver
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.example.widget.AuroraWidgetDispatcher
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

class PersonalizationFragment : Fragment() {

    private var _binding: FragmentPersonalizationBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()
    private var syncingUi = false
    private var viewStateRestored = false
    private val manualSwatchViews = mutableListOf<Pair<AuroraManualSwatch, View>>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPersonalizationBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        binding.btnPersBack.setOnClickListener { navigator?.navigateBack() }
        val resetAction = {
            GlassDialog.builder(requireContext())
                .setTitle("Restaurar personalización")
                .setMessage("¿Volver al estilo original Polar Aurora Dark, Liquid Glass 90% y animaciones cósmicas?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Restaurar") { _, _ ->
                    viewModel.resetPersonalizationDefaults()
                    Snackbar.make(binding.root, "Estilo original restaurado", Snackbar.LENGTH_SHORT).show()
                }
                .show()
        }
        binding.btnPersResetIcon.setOnClickListener { resetAction() }
        binding.btnPersResetAll.setOnClickListener { resetAction() }

        binding.btnPersPreviewSplash.setOnClickListener {
            navigator?.replayCosmicSplash()
        }

        // Curated 1-Tap Presets
        binding.chipPresetPolar.setOnClickListener {
            viewModel.applyPersonalizationPreset(
                theme = ThemePreference.DARK,
                accent = AuroraAccentStyle.CYAN,
                backdrop = AuroraBackdropStyle.AURORA_GLOW,
                glassAlpha = 0.90f,
                corner = AuroraCornerStyle.ROUNDED,
                density = AuroraUiDensity.BALANCED,
                artworkStyle = NowPlayingArtworkStyle.ROUNDED_CARD,
                splashStyle = AuroraSplashStyle.COSMIC_AURORA
            )
        }
        binding.chipPresetBoreal.setOnClickListener {
            viewModel.applyPersonalizationPreset(
                theme = ThemePreference.DARK,
                accent = AuroraAccentStyle.EMERALD,
                backdrop = AuroraBackdropStyle.AURORA_GLOW,
                glassAlpha = 0.84f,
                corner = AuroraCornerStyle.PILL,
                density = AuroraUiDensity.SPACIOUS,
                artworkStyle = NowPlayingArtworkStyle.VINYL_DISC,
                splashStyle = AuroraSplashStyle.COSMIC_AURORA
            )
        }
        binding.chipPresetNebula.setOnClickListener {
            viewModel.applyPersonalizationPreset(
                theme = ThemePreference.DARK,
                accent = AuroraAccentStyle.VIOLET,
                backdrop = AuroraBackdropStyle.DEEP_SPACE,
                glassAlpha = 0.82f,
                corner = AuroraCornerStyle.ROUNDED,
                density = AuroraUiDensity.BALANCED,
                artworkStyle = NowPlayingArtworkStyle.VINYL_DISC,
                splashStyle = AuroraSplashStyle.COSMIC_AURORA
            )
        }
        binding.chipPresetOled.setOnClickListener {
            viewModel.applyPersonalizationPreset(
                theme = ThemePreference.DARK,
                accent = AuroraAccentStyle.CORAL,
                backdrop = AuroraBackdropStyle.PURE_BLACK,
                glassAlpha = 0.96f,
                corner = AuroraCornerStyle.COMPACT,
                density = AuroraUiDensity.COMPACT,
                artworkStyle = NowPlayingArtworkStyle.IMMERSIVE_SQUARE,
                splashStyle = AuroraSplashStyle.MINIMAL_GLOW
            )
        }

        // Theme & Accent
        binding.chipPersThemeDark.setOnClickListener { viewModel.setThemePreference(ThemePreference.DARK) }
        binding.chipPersThemeLight.setOnClickListener { viewModel.setThemePreference(ThemePreference.LIGHT) }
        binding.chipPersThemeSystem.setOnClickListener { viewModel.setThemePreference(ThemePreference.SYSTEM) }

        binding.chipAccentCyan.setOnClickListener { viewModel.setAccentStyle(AuroraAccentStyle.CYAN) }
        binding.chipAccentEmerald.setOnClickListener { viewModel.setAccentStyle(AuroraAccentStyle.EMERALD) }
        binding.chipAccentViolet.setOnClickListener { viewModel.setAccentStyle(AuroraAccentStyle.VIOLET) }
        binding.chipAccentCoral.setOnClickListener { viewModel.setAccentStyle(AuroraAccentStyle.CORAL) }
        binding.chipAccentGold.setOnClickListener { viewModel.setAccentStyle(AuroraAccentStyle.GOLD) }

        // Backdrop & Liquid Glass material
        binding.chipBackdropAurora.setOnClickListener { viewModel.setBackdropStyle(AuroraBackdropStyle.AURORA_GLOW) }
        binding.chipBackdropCosmos.setOnClickListener { viewModel.setBackdropStyle(AuroraBackdropStyle.DEEP_SPACE) }
        binding.chipBackdropOled.setOnClickListener { viewModel.setBackdropStyle(AuroraBackdropStyle.PURE_BLACK) }

        binding.persGlassAlphaSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !syncingUi) {
                    val pct = (55 + progress).coerceIn(55, 100)
                    binding.persGlassAlphaValue.text = "${pct}%"
                    viewModel.setGlassSurfaceAlpha(pct / 100f)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.persBrightnessSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !syncingUi) {
                    val pct = (60 + progress).coerceIn(60, 100)
                    binding.persBrightnessValue.text = "${pct}%"
                    viewModel.setUiBrightness(pct / 100f)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.switchPersSpecular.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setSpecularBordersEnabled(checked)
        }

        // Geometry, Density & Chrome
        binding.chipCornerCompact.setOnClickListener { viewModel.setCornerStyle(AuroraCornerStyle.COMPACT) }
        binding.chipCornerRounded.setOnClickListener { viewModel.setCornerStyle(AuroraCornerStyle.ROUNDED) }
        binding.chipCornerPill.setOnClickListener { viewModel.setCornerStyle(AuroraCornerStyle.PILL) }

        binding.chipDensityCompact.setOnClickListener { viewModel.setUiDensity(AuroraUiDensity.COMPACT) }
        binding.chipDensityBalanced.setOnClickListener { viewModel.setUiDensity(AuroraUiDensity.BALANCED) }
        binding.chipDensitySpacious.setOnClickListener { viewModel.setUiDensity(AuroraUiDensity.SPACIOUS) }

        binding.switchPersNavLabels.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setNavLabelsVisible(checked)
        }
        binding.switchPersMiniArt.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setMiniArtworkVisible(checked)
        }

        // Player & Splash
        binding.chipArtCard.setOnClickListener { viewModel.setArtworkStyle(NowPlayingArtworkStyle.ROUNDED_CARD) }
        binding.chipArtVinyl.setOnClickListener { viewModel.setArtworkStyle(NowPlayingArtworkStyle.VINYL_DISC) }
        binding.chipArtSquare.setOnClickListener { viewModel.setArtworkStyle(NowPlayingArtworkStyle.IMMERSIVE_SQUARE) }

        binding.chipSplashCosmic.setOnClickListener { viewModel.setSplashStyle(AuroraSplashStyle.COSMIC_AURORA) }
        binding.chipSplashMinimal.setOnClickListener { viewModel.setSplashStyle(AuroraSplashStyle.MINIMAL_GLOW) }
        binding.chipSplashInstant.setOnClickListener { viewModel.setSplashStyle(AuroraSplashStyle.INSTANT) }

        // Phase 6.5: Visual Profiles (independent of EQ)
        binding.chipVpDefault.setOnClickListener { viewModel.applyVisualProfile(AuroraVisualProfile.DEFAULT) }
        binding.chipVpMinimal.setOnClickListener { viewModel.applyVisualProfile(AuroraVisualProfile.MINIMAL) }
        binding.chipVpImmersive.setOnClickListener { viewModel.applyVisualProfile(AuroraVisualProfile.IMMERSIVE) }
        binding.chipVpAmoled.setOnClickListener { viewModel.applyVisualProfile(AuroraVisualProfile.AMOLED) }
        binding.chipVpDynamic.setOnClickListener { viewModel.applyVisualProfile(AuroraVisualProfile.DYNAMIC) }
        binding.chipVpGaming.setOnClickListener { viewModel.applyVisualProfile(AuroraVisualProfile.GAMING) }

        // Phase 6.5: 8 Complete Themes
        binding.chipTpDark.setOnClickListener { viewModel.setThemePreset(AuroraThemePreset.AURORA_DARK) }
        binding.chipTpLight.setOnClickListener { viewModel.setThemePreset(AuroraThemePreset.AURORA_LIGHT) }
        binding.chipTpMidnight.setOnClickListener { viewModel.setThemePreset(AuroraThemePreset.MIDNIGHT) }
        binding.chipTpAmoled.setOnClickListener { viewModel.setThemePreset(AuroraThemePreset.AMOLED_BLACK) }
        binding.chipTpOcean.setOnClickListener { viewModel.setThemePreset(AuroraThemePreset.OCEAN) }
        binding.chipTpViolet.setOnClickListener { viewModel.setThemePreset(AuroraThemePreset.VIOLET) }
        binding.chipTpEmerald.setOnClickListener { viewModel.setThemePreset(AuroraThemePreset.EMERALD) }
        binding.chipTpSunset.setOnClickListener { viewModel.setThemePreset(AuroraThemePreset.SUNSET) }

        // Phase 6.5: Dynamic Color Mode & Manual Accent Swatches
        binding.chipDcArtwork.setOnClickListener { viewModel.setDynamicColorMode(DynamicColorMode.ARTWORK_DYNAMIC) }
        binding.chipDcManual.setOnClickListener { viewModel.setDynamicColorMode(DynamicColorMode.MANUAL_ACCENT) }
        binding.chipDcTheme.setOnClickListener { viewModel.setDynamicColorMode(DynamicColorMode.THEME_ACCENT) }
        binding.chipDcDisabled.setOnClickListener { viewModel.setDynamicColorMode(DynamicColorMode.DISABLED) }
        setupManualSwatches()

        // Phase 6.5: Player & MiniPlayer Customization
        binding.chipProgStandard.setOnClickListener { viewModel.setNpProgressStyle(AuroraProgressStyle.STANDARD) }
        binding.chipProgThin.setOnClickListener { viewModel.setNpProgressStyle(AuroraProgressStyle.THIN) }
        binding.chipProgCapsule.setOnClickListener { viewModel.setNpProgressStyle(AuroraProgressStyle.CAPSULE) }

        binding.chipCtrlFilled.setOnClickListener { viewModel.setNpControlStyle(AuroraControlStyle.FILLED) }
        binding.chipCtrlOutlined.setOnClickListener { viewModel.setNpControlStyle(AuroraControlStyle.OUTLINED) }
        binding.chipCtrlMinimal.setOnClickListener { viewModel.setNpControlStyle(AuroraControlStyle.MINIMAL) }

        binding.persDecorIntensitySlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !syncingUi) {
                    val pct = progress.coerceIn(0, 100)
                    binding.persDecorIntensityValue.text = "${pct}%"
                    viewModel.setDecorativeIntensity(pct / 100f)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.switchPersAnimations.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setAnimationsEnabledPref(checked)
        }
        binding.switchPersNpSecondary.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setNpShowSecondaryInfo(checked)
        }
        binding.switchPersNpLyricsPreview.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setNpShowLyricsPreview(checked)
        }
        binding.switchPersNpCompact.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setNpCompactLayout(checked)
        }
        binding.switchPersMiniCompact.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setMiniCompactMode(checked)
        }

        // Phase 6.5: Widgets
        binding.switchPersWidgetArtwork.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setWidgetsShowArtwork(checked)
        }
        binding.switchPersWidgetProgress.setOnCheckedChangeListener { _, checked ->
            if (viewStateRestored && !syncingUi) viewModel.setWidgetsCompactProgress(checked)
        }
        binding.btnPersRefreshWidgets.setOnClickListener {
            viewModel.refreshHomeWidgets()
            updateWidgetStatus()
            Snackbar.make(binding.root, getString(R.string.pers_widget_refreshed), Snackbar.LENGTH_SHORT).show()
        }

        updateWidgetStatus()
        observeState()
    }

    override fun onViewStateRestored(savedInstanceState: Bundle?) {
        // Prevent stale Switch/SeekBar view-state restoration after theme recreate() from overwriting DataStore.
        syncingUi = true
        super.onViewStateRestored(savedInstanceState)
        syncingUi = false
        viewStateRestored = true
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            updateWidgetStatus()
        }
    }

    private fun setupManualSwatches() {
        val container = binding.persManualSwatchesRow
        container.removeAllViews()
        manualSwatchViews.clear()
        val density = resources.displayMetrics.density
        val touchSize = (48f * density).toInt()
        val circleSize = (32f * density).toInt()
        AuroraThemeResolver.MANUAL_SWATCHES.forEach { swatch ->
            val wrapper = FrameLayout(requireContext()).apply {
                layoutParams = LinearLayout.LayoutParams(0, touchSize, 1f)
                isClickable = true
                isFocusable = true
                contentDescription = swatch.label
                foreground = requireContext().obtainStyledAttributes(
                    intArrayOf(android.R.attr.selectableItemBackgroundBorderless)
                ).let { ta ->
                    val d = ta.getDrawable(0)
                    ta.recycle()
                    d
                }
                setOnClickListener {
                    viewModel.setManualAccentArgb(swatch.argb)
                    viewModel.setDynamicColorMode(DynamicColorMode.MANUAL_ACCENT)
                }
            }
            val dot = View(requireContext()).apply {
                layoutParams = FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(swatch.argb)
                }
            }
            wrapper.addView(dot)
            container.addView(wrapper)
            manualSwatchViews.add(swatch to dot)
        }
    }

    private fun updateManualSwatchSelection(selectedArgb: Int?, isManualMode: Boolean) {
        val density = resources.displayMetrics.density
        val ringPx = (3f * density).toInt().coerceAtLeast(2)
        val idlePx = (1f * density).toInt().coerceAtLeast(1)
        val selectedRingColor = Color.WHITE
        val idleRingColor = Color.argb(0x48, 255, 255, 255)
        manualSwatchViews.forEach { (swatch, dot) ->
            val selected = isManualMode && swatch.argb == selectedArgb
            val bg = dot.background as? GradientDrawable ?: return@forEach
            bg.setColor(swatch.argb)
            bg.setStroke(if (selected) ringPx else idlePx, if (selected) selectedRingColor else idleRingColor)
            dot.scaleX = if (selected) 1.12f else 1.0f
            dot.scaleY = if (selected) 1.12f else 1.0f
        }
    }

    private fun updateWidgetStatus() {
        val count = AuroraWidgetDispatcher.installedWidgetCount(requireContext())
        binding.persWidgetStatus.text = if (count > 0) {
            getString(R.string.pers_widget_status_count, count)
        } else {
            getString(R.string.pers_widget_status_none)
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnPersBack.glassTier = tier
                        binding.btnPersResetIcon.glassTier = tier
                        binding.persPreviewCard.glassTier = tier
                        binding.persCardPresets.glassTier = tier
                        binding.persCardColors.glassTier = tier
                        binding.persCardGlass.glassTier = tier
                        binding.persCardLayout.glassTier = tier
                        binding.persCardPlayer.glassTier = tier
                        binding.btnPersPreviewSplash.glassTier = tier
                        binding.btnPersResetAll.glassTier = tier
                        binding.btnPersRefreshWidgets.glassTier = tier
                        phase65Chips().forEach { it.glassTier = tier }
                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.personalizationRoot,
                            spec.mode,
                            viewModel.prefs.value.backdropStyle
                        )
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.personalizationRoot,
                            viewModel.engineSpec.value.mode,
                            prefs.backdropStyle
                        )
                        syncingUi = true

                        // Presets active indicators
                        binding.chipPresetPolar.isSelected =
                            prefs.accentStyle == AuroraAccentStyle.CYAN &&
                            prefs.backdropStyle == AuroraBackdropStyle.AURORA_GLOW &&
                            prefs.artworkStyle == NowPlayingArtworkStyle.ROUNDED_CARD
                        binding.chipPresetBoreal.isSelected =
                            prefs.accentStyle == AuroraAccentStyle.EMERALD &&
                            prefs.backdropStyle == AuroraBackdropStyle.AURORA_GLOW
                        binding.chipPresetNebula.isSelected =
                            prefs.accentStyle == AuroraAccentStyle.VIOLET &&
                            prefs.backdropStyle == AuroraBackdropStyle.DEEP_SPACE
                        binding.chipPresetOled.isSelected =
                            prefs.backdropStyle == AuroraBackdropStyle.PURE_BLACK

                        binding.chipPersThemeDark.isSelected = prefs.themePreference == ThemePreference.DARK
                        binding.chipPersThemeLight.isSelected = prefs.themePreference == ThemePreference.LIGHT
                        binding.chipPersThemeSystem.isSelected = prefs.themePreference == ThemePreference.SYSTEM

                        binding.chipAccentCyan.isSelected = prefs.accentStyle == AuroraAccentStyle.CYAN
                        binding.chipAccentEmerald.isSelected = prefs.accentStyle == AuroraAccentStyle.EMERALD
                        binding.chipAccentViolet.isSelected = prefs.accentStyle == AuroraAccentStyle.VIOLET
                        binding.chipAccentCoral.isSelected = prefs.accentStyle == AuroraAccentStyle.CORAL
                        binding.chipAccentGold.isSelected = prefs.accentStyle == AuroraAccentStyle.GOLD

                        binding.chipBackdropAurora.isSelected = prefs.backdropStyle == AuroraBackdropStyle.AURORA_GLOW
                        binding.chipBackdropCosmos.isSelected = prefs.backdropStyle == AuroraBackdropStyle.DEEP_SPACE
                        binding.chipBackdropOled.isSelected = prefs.backdropStyle == AuroraBackdropStyle.PURE_BLACK

                        val glassPct = (prefs.glassSurfaceAlpha * 100).toInt().coerceIn(55, 100)
                        binding.persGlassAlphaSlider.progress = glassPct - 55
                        binding.persGlassAlphaValue.text = "${glassPct}%"

                        val brightPct = (prefs.uiBrightness * 100).toInt().coerceIn(60, 100)
                        binding.persBrightnessSlider.progress = brightPct - 60
                        binding.persBrightnessValue.text = "${brightPct}%"

                        binding.switchPersSpecular.isChecked = prefs.specularBordersEnabled

                        binding.chipCornerCompact.isSelected = prefs.cornerStyle == AuroraCornerStyle.COMPACT
                        binding.chipCornerRounded.isSelected = prefs.cornerStyle == AuroraCornerStyle.ROUNDED
                        binding.chipCornerPill.isSelected = prefs.cornerStyle == AuroraCornerStyle.PILL

                        binding.chipDensityCompact.isSelected = prefs.uiDensity == AuroraUiDensity.COMPACT
                        binding.chipDensityBalanced.isSelected = prefs.uiDensity == AuroraUiDensity.BALANCED
                        binding.chipDensitySpacious.isSelected = prefs.uiDensity == AuroraUiDensity.SPACIOUS

                        binding.switchPersNavLabels.isChecked = prefs.navLabelsVisible
                        binding.switchPersMiniArt.isChecked = prefs.miniArtworkVisible

                        binding.chipArtCard.isSelected = prefs.artworkStyle == NowPlayingArtworkStyle.ROUNDED_CARD
                        binding.chipArtVinyl.isSelected = prefs.artworkStyle == NowPlayingArtworkStyle.VINYL_DISC
                        binding.chipArtSquare.isSelected = prefs.artworkStyle == NowPlayingArtworkStyle.IMMERSIVE_SQUARE

                        binding.chipSplashCosmic.isSelected = prefs.splashStyle == AuroraSplashStyle.COSMIC_AURORA
                        binding.chipSplashMinimal.isSelected = prefs.splashStyle == AuroraSplashStyle.MINIMAL_GLOW
                        binding.chipSplashInstant.isSelected = prefs.splashStyle == AuroraSplashStyle.INSTANT

                        // Phase 6.5 state sync
                        binding.chipVpDefault.isSelected = prefs.visualProfile == AuroraVisualProfile.DEFAULT
                        binding.chipVpMinimal.isSelected = prefs.visualProfile == AuroraVisualProfile.MINIMAL
                        binding.chipVpImmersive.isSelected = prefs.visualProfile == AuroraVisualProfile.IMMERSIVE
                        binding.chipVpAmoled.isSelected = prefs.visualProfile == AuroraVisualProfile.AMOLED
                        binding.chipVpDynamic.isSelected = prefs.visualProfile == AuroraVisualProfile.DYNAMIC
                        binding.chipVpGaming.isSelected = prefs.visualProfile == AuroraVisualProfile.GAMING

                        binding.chipTpDark.isSelected = prefs.themePreset == AuroraThemePreset.AURORA_DARK
                        binding.chipTpLight.isSelected = prefs.themePreset == AuroraThemePreset.AURORA_LIGHT
                        binding.chipTpMidnight.isSelected = prefs.themePreset == AuroraThemePreset.MIDNIGHT
                        binding.chipTpAmoled.isSelected = prefs.themePreset == AuroraThemePreset.AMOLED_BLACK
                        binding.chipTpOcean.isSelected = prefs.themePreset == AuroraThemePreset.OCEAN
                        binding.chipTpViolet.isSelected = prefs.themePreset == AuroraThemePreset.VIOLET
                        binding.chipTpEmerald.isSelected = prefs.themePreset == AuroraThemePreset.EMERALD
                        binding.chipTpSunset.isSelected = prefs.themePreset == AuroraThemePreset.SUNSET

                        binding.chipDcArtwork.isSelected = prefs.dynamicColorMode == DynamicColorMode.ARTWORK_DYNAMIC
                        binding.chipDcManual.isSelected = prefs.dynamicColorMode == DynamicColorMode.MANUAL_ACCENT
                        binding.chipDcTheme.isSelected = prefs.dynamicColorMode == DynamicColorMode.THEME_ACCENT
                        binding.chipDcDisabled.isSelected = prefs.dynamicColorMode == DynamicColorMode.DISABLED
                        val isManualMode = prefs.dynamicColorMode == DynamicColorMode.MANUAL_ACCENT
                        binding.persManualSwatchLabel.alpha = if (isManualMode) 1f else 0.72f
                        updateManualSwatchSelection(prefs.manualAccentArgb, isManualMode)

                        binding.chipProgStandard.isSelected = prefs.npProgressStyle == AuroraProgressStyle.STANDARD
                        binding.chipProgThin.isSelected = prefs.npProgressStyle == AuroraProgressStyle.THIN
                        binding.chipProgCapsule.isSelected = prefs.npProgressStyle == AuroraProgressStyle.CAPSULE

                        binding.chipCtrlFilled.isSelected = prefs.npControlStyle == AuroraControlStyle.FILLED
                        binding.chipCtrlOutlined.isSelected = prefs.npControlStyle == AuroraControlStyle.OUTLINED
                        binding.chipCtrlMinimal.isSelected = prefs.npControlStyle == AuroraControlStyle.MINIMAL

                        val decorPct = (prefs.decorativeIntensity * 100).toInt().coerceIn(0, 100)
                        binding.persDecorIntensitySlider.progress = decorPct
                        binding.persDecorIntensityValue.text = "${decorPct}%"

                        binding.switchPersAnimations.isChecked = prefs.animationsEnabledPref
                        binding.switchPersNpSecondary.isChecked = prefs.npShowSecondaryInfo
                        binding.switchPersNpLyricsPreview.isChecked = prefs.npShowLyricsPreview
                        binding.switchPersNpCompact.isChecked = prefs.npCompactLayout
                        binding.switchPersMiniCompact.isChecked = prefs.miniCompactMode
                        binding.switchPersWidgetArtwork.isChecked = prefs.widgetsShowArtwork
                        binding.switchPersWidgetProgress.isChecked = prefs.widgetsCompactProgress

                        // Update Live Preview & studio chrome immediately
                        binding.persPreviewCard.refreshPersonalization()
                        binding.persCardPresets.refreshPersonalization()
                        binding.persCardColors.refreshPersonalization()
                        binding.persCardGlass.refreshPersonalization()
                        binding.persCardLayout.refreshPersonalization()
                        binding.persCardPlayer.refreshPersonalization()
                        binding.btnPersPreviewSplash.refreshPersonalization()
                        binding.btnPersResetAll.refreshPersonalization()
                        binding.btnPersRefreshWidgets.refreshPersonalization()
                        listOf(
                            binding.chipPresetPolar, binding.chipPresetBoreal, binding.chipPresetNebula, binding.chipPresetOled,
                            binding.chipPersThemeDark, binding.chipPersThemeLight, binding.chipPersThemeSystem,
                            binding.chipAccentCyan, binding.chipAccentEmerald, binding.chipAccentViolet,
                            binding.chipAccentCoral, binding.chipAccentGold,
                            binding.chipBackdropAurora, binding.chipBackdropCosmos, binding.chipBackdropOled,
                            binding.chipCornerCompact, binding.chipCornerRounded, binding.chipCornerPill,
                            binding.chipDensityCompact, binding.chipDensityBalanced, binding.chipDensitySpacious,
                            binding.chipArtCard, binding.chipArtVinyl, binding.chipArtSquare,
                            binding.chipSplashCosmic, binding.chipSplashMinimal, binding.chipSplashInstant
                        ).forEach { it.refreshPersonalization() }
                        phase65Chips().forEach { it.refreshPersonalization() }

                        binding.persPreviewBadge.text = "${prefs.themePreset.label} · ${glassPct}%"
                        binding.persPreviewMeta.text =
                            "${prefs.visualProfile.label} · ${prefs.dynamicColorMode.label} · ${prefs.artworkStyle.label}"

                        val artRadiusPx = when (prefs.artworkStyle) {
                            NowPlayingArtworkStyle.VINYL_DISC -> 27f * resources.displayMetrics.density
                            NowPlayingArtworkStyle.IMMERSIVE_SQUARE -> 6f * resources.displayMetrics.density
                            NowPlayingArtworkStyle.ROUNDED_CARD -> prefs.cornerStyle.cardRadiusDp * resources.displayMetrics.density
                        }
                        binding.persPreviewArt.shapeAppearanceModel = ShapeAppearanceModel.builder()
                            .setAllCorners(CornerFamily.ROUNDED, artRadiusPx)
                            .build()

                        syncingUi = false
                    }
                }
            }
        }
    }

    private fun phase65Chips() = listOf(
        binding.chipVpDefault, binding.chipVpMinimal, binding.chipVpImmersive,
        binding.chipVpAmoled, binding.chipVpDynamic, binding.chipVpGaming,
        binding.chipTpDark, binding.chipTpLight, binding.chipTpMidnight, binding.chipTpAmoled,
        binding.chipTpOcean, binding.chipTpViolet, binding.chipTpEmerald, binding.chipTpSunset,
        binding.chipDcArtwork, binding.chipDcManual, binding.chipDcTheme, binding.chipDcDisabled,
        binding.chipProgStandard, binding.chipProgThin, binding.chipProgCapsule,
        binding.chipCtrlFilled, binding.chipCtrlOutlined, binding.chipCtrlMinimal
    )

    override fun onDestroyView() {
        super.onDestroyView()
        viewStateRestored = false
        manualSwatchViews.clear()
        _binding = null
    }
}
