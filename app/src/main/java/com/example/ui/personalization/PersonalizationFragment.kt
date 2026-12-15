package com.example.ui.personalization

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.databinding.FragmentPersonalizationBinding
import com.example.domain.model.AuroraAccentStyle
import com.example.domain.model.AuroraBackdropStyle
import com.example.domain.model.AuroraCornerStyle
import com.example.domain.model.AuroraSplashStyle
import com.example.domain.model.AuroraUiDensity
import com.example.domain.model.NowPlayingArtworkStyle
import com.example.domain.model.ThemePreference
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassDialog
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

class PersonalizationFragment : Fragment() {

    private var _binding: FragmentPersonalizationBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()
    private var syncingUi = false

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
            if (!syncingUi) viewModel.setSpecularBordersEnabled(checked)
        }

        // Geometry, Density & Chrome
        binding.chipCornerCompact.setOnClickListener { viewModel.setCornerStyle(AuroraCornerStyle.COMPACT) }
        binding.chipCornerRounded.setOnClickListener { viewModel.setCornerStyle(AuroraCornerStyle.ROUNDED) }
        binding.chipCornerPill.setOnClickListener { viewModel.setCornerStyle(AuroraCornerStyle.PILL) }

        binding.chipDensityCompact.setOnClickListener { viewModel.setUiDensity(AuroraUiDensity.COMPACT) }
        binding.chipDensityBalanced.setOnClickListener { viewModel.setUiDensity(AuroraUiDensity.BALANCED) }
        binding.chipDensitySpacious.setOnClickListener { viewModel.setUiDensity(AuroraUiDensity.SPACIOUS) }

        binding.switchPersNavLabels.setOnCheckedChangeListener { _, checked ->
            if (!syncingUi) viewModel.setNavLabelsVisible(checked)
        }
        binding.switchPersMiniArt.setOnCheckedChangeListener { _, checked ->
            if (!syncingUi) viewModel.setMiniArtworkVisible(checked)
        }

        // Player & Splash
        binding.chipArtCard.setOnClickListener { viewModel.setArtworkStyle(NowPlayingArtworkStyle.ROUNDED_CARD) }
        binding.chipArtVinyl.setOnClickListener { viewModel.setArtworkStyle(NowPlayingArtworkStyle.VINYL_DISC) }
        binding.chipArtSquare.setOnClickListener { viewModel.setArtworkStyle(NowPlayingArtworkStyle.IMMERSIVE_SQUARE) }

        binding.chipSplashCosmic.setOnClickListener { viewModel.setSplashStyle(AuroraSplashStyle.COSMIC_AURORA) }
        binding.chipSplashMinimal.setOnClickListener { viewModel.setSplashStyle(AuroraSplashStyle.MINIMAL_GLOW) }
        binding.chipSplashInstant.setOnClickListener { viewModel.setSplashStyle(AuroraSplashStyle.INSTANT) }

        observeState()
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

                        // Update Live Preview & studio chrome immediately
                        binding.persPreviewCard.refreshPersonalization()
                        binding.persCardPresets.refreshPersonalization()
                        binding.persCardColors.refreshPersonalization()
                        binding.persCardGlass.refreshPersonalization()
                        binding.persCardLayout.refreshPersonalization()
                        binding.persCardPlayer.refreshPersonalization()
                        binding.btnPersPreviewSplash.refreshPersonalization()
                        binding.btnPersResetAll.refreshPersonalization()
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

                        binding.persPreviewBadge.text = "${prefs.accentStyle.label} · ${glassPct}%"
                        binding.persPreviewMeta.text =
                            "${prefs.backdropStyle.label} · ${prefs.cornerStyle.label} · ${prefs.artworkStyle.label}"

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

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
