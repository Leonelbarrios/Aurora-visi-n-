package com.example.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.core.DeviceTierHelper
import com.example.core.FormatUtils
import com.example.core.PermissionHelper
import com.example.databinding.FragmentSettingsBinding
import com.example.domain.model.GamingProfile
import com.example.domain.model.InterruptionPolicy
import com.example.domain.model.ThemePreference
import com.example.domain.model.VisualQuality
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import kotlinx.coroutines.launch

class SettingsFragment : Fragment() {

    enum class SettingsSectionFilter { ALL, MUSIC, VIDEO, GENERAL }

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()
    private var activeFilter: SettingsSectionFilter = SettingsSectionFilter.ALL

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        binding.btnSettingsBack.setOnClickListener { navigator?.navigateBack() }
        binding.btnSettingsControlCenter.setOnClickListener { navigator?.openControlCenter() }

        binding.chipSettingsSecAll.setOnClickListener { applySectionFilter(SettingsSectionFilter.ALL) }
        binding.chipSettingsSecMusic.setOnClickListener { applySectionFilter(SettingsSectionFilter.MUSIC) }
        binding.chipSettingsSecVideo.setOnClickListener { applySectionFilter(SettingsSectionFilter.VIDEO) }
        binding.chipSettingsSecGeneral.setOnClickListener { applySectionFilter(SettingsSectionFilter.GENERAL) }
        applySectionFilter(SettingsSectionFilter.ALL)

        binding.settingsCatAppearance.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_APPEARANCE)
        }
        binding.settingsCatPlayback.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_PLAYBACK)
        }
        binding.settingsCatAudio.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_AUDIO)
        }
        binding.settingsCatEqualizer.setOnClickListener {
            navigator?.openEqualizerScreen()
        }
        binding.settingsCatVideoPlayer.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_VIDEO_PLAYER)
        }
        binding.settingsCatVideoLibrary.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_VIDEO_LIBRARY)
        }
        binding.settingsCatGaming.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_GAMING)
        }
        binding.settingsCatLibrary.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_LIBRARY)
        }
        binding.settingsCatNotifications.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_NOTIFICATIONS)
        }
        binding.settingsCatPerformance.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_PERFORMANCE)
        }
        binding.settingsCatStorage.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_STORAGE)
        }
        binding.settingsCatAbout.setOnClickListener {
            navigator?.openSettingsCategoryScreen(SettingsCategoryFragment.CAT_ABOUT)
        }

        val hw = DeviceTierHelper.inspect(requireContext())
        binding.summaryAbout.text = "Aurora Visión 1.0.0 · RAM ${hw.totalRamMb} MB"

        viewModel.refreshMemoryTelemetry()
        observeSummaries()
    }

    private fun applySectionFilter(filter: SettingsSectionFilter) {
        activeFilter = filter
        binding.chipSettingsSecAll.isSelected = filter == SettingsSectionFilter.ALL
        binding.chipSettingsSecMusic.isSelected = filter == SettingsSectionFilter.MUSIC
        binding.chipSettingsSecVideo.isSelected = filter == SettingsSectionFilter.VIDEO
        binding.chipSettingsSecGeneral.isSelected = filter == SettingsSectionFilter.GENERAL

        val showMusic = filter == SettingsSectionFilter.ALL || filter == SettingsSectionFilter.MUSIC
        val showVideo = filter == SettingsSectionFilter.ALL || filter == SettingsSectionFilter.VIDEO
        val showGeneral = filter == SettingsSectionFilter.ALL || filter == SettingsSectionFilter.GENERAL

        binding.sectionLabelAudio.visibility = if (showMusic) View.VISIBLE else View.GONE
        binding.settingsGroupAudio.visibility = if (showMusic) View.VISIBLE else View.GONE

        binding.sectionLabelVideo.visibility = if (showVideo) View.VISIBLE else View.GONE
        binding.settingsGroupVideo.visibility = if (showVideo) View.VISIBLE else View.GONE

        binding.sectionLabelInterface.visibility = if (showGeneral) View.VISIBLE else View.GONE
        binding.settingsGroupInterface.visibility = if (showGeneral) View.VISIBLE else View.GONE
        binding.sectionLabelPerformance.visibility = if (showGeneral) View.VISIBLE else View.GONE
        binding.settingsGroupPerformance.visibility = if (showGeneral) View.VISIBLE else View.GONE
        binding.sectionLabelSystem.visibility = if (showGeneral) View.VISIBLE else View.GONE
        binding.settingsGroupSystem.visibility = if (showGeneral) View.VISIBLE else View.GONE
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            val notifOk = PermissionHelper.hasNotificationPermission(requireContext())
            binding.summaryNotifications.text =
                if (notifOk) "Controles multimedia activos" else "Permiso de notificaciones pendiente"
            updateStorageSummary()
            viewModel.refreshMemoryTelemetry()
        }
    }

    private fun updateStorageSummary() {
        val audioOk = viewModel.hasAudioPermission.value
        val videoOk = viewModel.hasVideoPermission.value
        val prefs = viewModel.prefs.value
        val totalSaf = prefs.safFolderUris.size + prefs.videoSafFolderUris.size
        binding.summaryStorage.text =
            "Audio: ${if (audioOk) "OK" else "Pend."} · Vídeo: ${if (videoOk) "OK" else "Pend."} · $totalSaf SAF"
    }

    private fun updateVideoSummaries() {
        val prefs = viewModel.prefs.value
        val gesturesStr = if (prefs.videoGesturesEnabled) "Gestos ON" else "Gestos OFF"
        val pipStr = if (prefs.videoPipEnabled) "PiP ON" else "PiP OFF"
        binding.summaryVideoPlayer.text =
            "${prefs.videoDefaultSpeed}x · Salto ${prefs.videoSeekSeconds}s · ${prefs.videoOrientationMode.label} · $gesturesStr · $pipStr"

        val vidCount = viewModel.allVideos.value.size
        val vidSaf = prefs.videoSafFolderUris.size
        val vidLabel = if (vidCount == 1) "1 vídeo" else "$vidCount vídeos"
        binding.summaryVideoLibrary.text = "$vidLabel · $vidSaf carpetas SAF"
    }

    private fun observeSummaries() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnSettingsBack.glassTier = tier
                        binding.btnSettingsControlCenter.glassTier = tier
                        binding.chipSettingsSecAll.glassTier = tier
                        binding.chipSettingsSecMusic.glassTier = tier
                        binding.chipSettingsSecVideo.glassTier = tier
                        binding.chipSettingsSecGeneral.glassTier = tier
                        val groupBg = if (tier == AuroraGlassTier.GAMING_EXTREME) {
                            com.example.R.drawable.bg_liquid_glass_solid
                        } else {
                            com.example.R.drawable.bg_settings_group
                        }
                        binding.settingsGroupInterface.setBackgroundResource(groupBg)
                        binding.settingsGroupAudio.setBackgroundResource(groupBg)
                        binding.settingsGroupVideo.setBackgroundResource(groupBg)
                        binding.settingsGroupPerformance.setBackgroundResource(groupBg)
                        binding.settingsGroupSystem.setBackgroundResource(groupBg)
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        val themeStr = when (prefs.themePreference) {
                            ThemePreference.DARK -> "Oscuro"
                            ThemePreference.LIGHT -> "Claro"
                            ThemePreference.SYSTEM -> "Sistema"
                        }
                        val qualityStr = when (prefs.visualQuality) {
                            VisualQuality.ULTRA_LIGHT -> "Ultra Ligero"
                            VisualQuality.STANDARD -> "Estándar"
                        }
                        val brightPct = (prefs.uiBrightness * 100).toInt().coerceIn(60, 100)
                        binding.summaryAppearance.text = "$themeStr · $qualityStr · Brillo $brightPct%"

                        binding.summaryAudio.text = when (prefs.interruptionPolicy) {
                            InterruptionPolicy.DUCK_VOLUME -> "Audio Focus: Atenuar (Ducking)"
                            InterruptionPolicy.PAUSE_AND_RESUME -> "Audio Focus: Pausar y reanudar"
                            InterruptionPolicy.PAUSE_MANUAL_RESUME -> "Audio Focus: Pausa manual"
                        }

                        binding.summaryGaming.text = when (prefs.gamingProfile) {
                            GamingProfile.OFF -> "Premium: Liquid Glass y portadas activos"
                            GamingProfile.BALANCED -> "Equilibrado: animaciones reducidas, caché 50%"
                            GamingProfile.EXTREME -> "Gaming Extremo: cero portadas y bypass DSP"
                        }

                        val notifOk = PermissionHelper.hasNotificationPermission(requireContext())
                        binding.summaryNotifications.text =
                            if (notifOk) "Controles multimedia activos" else "Permiso de notificaciones pendiente"

                        updateStorageSummary()
                        updateVideoSummaries()
                    }
                }

                launch {
                    viewModel.playbackState.collect { pb ->
                        val rem = pb.sleepTimerRemainingMs
                        binding.summaryPlayback.text = if (rem > 0L) {
                            "Temporizador activo: ${FormatUtils.formatDuration(rem)}"
                        } else {
                            pb.currentTrack?.let { "Última pista: ${it.title}" }
                                ?: "Reanudación automática · Temporizador inactivo"
                        }
                    }
                }

                launch {
                    viewModel.eqState.collect { eq ->
                        val isExtreme = viewModel.gamingConfig.value.profile == GamingProfile.EXTREME
                        binding.summaryEqualizer.text = when {
                            isExtreme -> "Bypass forzado por Gaming Extremo"
                            eq.enabled -> "Activo · Perfil ${eq.activePresetId}"
                            else -> "Bypass inactivo (0% CPU)"
                        }
                    }
                }

                launch {
                    viewModel.allTracks.collect { list ->
                        binding.summaryLibrary.text =
                            if (list.size == 1) "1 canción indexada" else "${list.size} canciones indexadas"
                    }
                }

                launch {
                    viewModel.allVideos.collect {
                        updateVideoSummaries()
                    }
                }

                launch {
                    viewModel.memoryTelemetry.collect { tel ->
                        val pssMb = tel.pssKb / 1024f
                        binding.summaryPerformance.text =
                            "PSS ${String.format("%.1f", pssMb)} MB · Caché ${tel.cachedThumbnails} carátulas"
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
