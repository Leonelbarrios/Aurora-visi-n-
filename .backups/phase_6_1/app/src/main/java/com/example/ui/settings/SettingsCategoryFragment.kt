package com.example.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.core.DeviceTierHelper
import com.example.core.FormatUtils
import com.example.core.PermissionHelper
import com.example.databinding.FragmentSettingsCategoryBinding
import com.example.domain.model.GamingProfile
import com.example.domain.model.InterruptionPolicy
import com.example.domain.model.ThemePreference
import com.example.domain.model.VideoOrientationMode
import com.example.domain.model.VisualQuality
import com.example.gaming.AuroraEngineMode
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.common.AuroraThemeColors
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassButton
import com.example.ui.glass.GlassDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import kotlin.math.abs

class SettingsCategoryFragment : Fragment() {

    private var _binding: FragmentSettingsCategoryBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private var categoryKey: String = CAT_APPEARANCE
    private var syncingUi = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raw = arguments?.getString(ARG_CATEGORY) ?: CAT_APPEARANCE
        categoryKey = if (raw == "video") CAT_VIDEO_PLAYER else raw
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsCategoryBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator

        binding.btnCategoryBack.setOnClickListener { navigator?.navigateBack() }
        binding.btnCategoryControlCenter.setOnClickListener { navigator?.openControlCenter() }

        showOnlySelectedCategory()
        bindInteractions(navigator)
        viewModel.refreshMemoryTelemetry()
        observeState()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            val notifOk = PermissionHelper.hasNotificationPermission(requireContext())
            binding.settingsNotificationsStatus.text =
                if (notifOk) {
                    "Notificación multimedia real activa en la cortina y pantalla de bloqueo (Anterior · Reproducir/Pausa · Siguiente · Favorita · Gaming)."
                } else {
                    "Permiso de notificaciones pendiente en Android 13+."
                }
            viewModel.refreshMemoryTelemetry()
        }
    }

    private fun showOnlySelectedCategory() {
        binding.categoryTitle.text = when (categoryKey) {
            CAT_APPEARANCE -> "Apariencia y brillo"
            CAT_PLAYBACK -> "Reproducción y apagado"
            CAT_AUDIO -> "Audio y Audio Focus"
            CAT_VIDEO_PLAYER -> "Reproductor de vídeo"
            CAT_VIDEO_LIBRARY -> "Biblioteca de vídeo y SAF"
            CAT_GAMING -> "Gaming Engine"
            CAT_LIBRARY -> "Biblioteca local"
            CAT_NOTIFICATIONS -> "Notificaciones"
            CAT_PERFORMANCE -> "Memoria PSS y caché"
            CAT_STORAGE -> "Carpetas y permisos"
            CAT_ABOUT -> "Acerca de AURORA"
            else -> "Ajustes"
        }

        binding.settingsCardAppearance.visibility =
            if (categoryKey == CAT_APPEARANCE) View.VISIBLE else View.GONE
        binding.settingsCardPlayback.visibility =
            if (categoryKey == CAT_PLAYBACK) View.VISIBLE else View.GONE
        binding.settingsCardAudio.visibility =
            if (categoryKey == CAT_AUDIO) View.VISIBLE else View.GONE
        binding.settingsCardVideoPlayer.visibility =
            if (categoryKey == CAT_VIDEO_PLAYER) View.VISIBLE else View.GONE
        binding.settingsCardVideoLibrary.visibility =
            if (categoryKey == CAT_VIDEO_LIBRARY) View.VISIBLE else View.GONE
        binding.settingsCardGaming.visibility =
            if (categoryKey == CAT_GAMING) View.VISIBLE else View.GONE
        binding.settingsCardLibrary.visibility =
            if (categoryKey == CAT_LIBRARY) View.VISIBLE else View.GONE
        binding.settingsCardNotifications.visibility =
            if (categoryKey == CAT_NOTIFICATIONS) View.VISIBLE else View.GONE
        binding.settingsCardPerformance.visibility =
            if (categoryKey == CAT_PERFORMANCE) View.VISIBLE else View.GONE
        binding.settingsCardStorage.visibility =
            if (categoryKey == CAT_STORAGE) View.VISIBLE else View.GONE
        binding.settingsCardAbout.visibility =
            if (categoryKey == CAT_ABOUT) View.VISIBLE else View.GONE
    }

    private fun bindInteractions(navigator: AuroraHostNavigator?) {
        // 1. Apariencia
        binding.chipThemeDark.setOnClickListener { viewModel.setThemePreference(ThemePreference.DARK) }
        binding.chipThemeLight.setOnClickListener { viewModel.setThemePreference(ThemePreference.LIGHT) }
        binding.chipThemeSystem.setOnClickListener { viewModel.setThemePreference(ThemePreference.SYSTEM) }

        binding.chipQualityUltra.setOnClickListener { viewModel.setVisualQuality(VisualQuality.ULTRA_LIGHT) }
        binding.chipQualityStandard.setOnClickListener { viewModel.setVisualQuality(VisualQuality.STANDARD) }

        binding.settingsBrightnessSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && !syncingUi) {
                    val pct = 60 + progress
                    binding.settingsBrightnessValue.text = "${pct}%"
                    viewModel.setUiBrightness(pct / 100f)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.btnOpenFullPersonalization.setOnClickListener {
            navigator?.openPersonalizationScreen()
        }

        // 2. Reproducción
        binding.chipTimer15.setOnClickListener { viewModel.startSleepTimer(15) }
        binding.chipTimer30.setOnClickListener { viewModel.startSleepTimer(30) }
        binding.chipTimer45.setOnClickListener { viewModel.startSleepTimer(45) }
        binding.chipTimer60.setOnClickListener { viewModel.startSleepTimer(60) }
        binding.chipTimerCancel.setOnClickListener { viewModel.cancelSleepTimer() }
        binding.chipTimerTrackEnd.setOnClickListener { viewModel.toggleSleepAfterCurrentTrack() }

        binding.chipAudSpeed085.setOnClickListener { viewModel.setAudioPlaybackSpeed(0.85f) }
        binding.chipAudSpeed100.setOnClickListener { viewModel.setAudioPlaybackSpeed(1.0f) }
        binding.chipAudSpeed125.setOnClickListener { viewModel.setAudioPlaybackSpeed(1.25f) }
        binding.chipAudSpeed150.setOnClickListener { viewModel.setAudioPlaybackSpeed(1.5f) }

        binding.switchAutoResumeStart.setOnCheckedChangeListener { _, checked ->
            if (!syncingUi) viewModel.setAutoResumeOnStart(checked)
        }

        // 3. Audio Focus y silencio
        binding.chipFocusDuck.setOnClickListener { viewModel.setInterruptionPolicy(InterruptionPolicy.DUCK_VOLUME) }
        binding.chipFocusPauseResume.setOnClickListener {
            viewModel.setInterruptionPolicy(InterruptionPolicy.PAUSE_AND_RESUME)
        }
        binding.chipFocusManual.setOnClickListener {
            viewModel.setInterruptionPolicy(InterruptionPolicy.PAUSE_MANUAL_RESUME)
        }
        binding.switchSkipSilence.setOnCheckedChangeListener { _, checked ->
            if (!syncingUi) viewModel.setSkipSilenceEnabled(checked)
        }

        // 4A. Reproductor de vídeo
        binding.chipVidSpeed075.setOnClickListener { viewModel.setVideoDefaultSpeed(0.75f) }
        binding.chipVidSpeed100.setOnClickListener { viewModel.setVideoDefaultSpeed(1.0f) }
        binding.chipVidSpeed125.setOnClickListener { viewModel.setVideoDefaultSpeed(1.25f) }
        binding.chipVidSpeed150.setOnClickListener { viewModel.setVideoDefaultSpeed(1.5f) }

        binding.chipVidSeek5.setOnClickListener { viewModel.setVideoSeekSeconds(5) }
        binding.chipVidSeek10.setOnClickListener { viewModel.setVideoSeekSeconds(10) }
        binding.chipVidSeek15.setOnClickListener { viewModel.setVideoSeekSeconds(15) }
        binding.chipVidSeek30.setOnClickListener { viewModel.setVideoSeekSeconds(30) }

        binding.chipVidOrientAuto.setOnClickListener { viewModel.setVideoOrientationMode(VideoOrientationMode.AUTO) }
        binding.chipVidOrientLand.setOnClickListener { viewModel.setVideoOrientationMode(VideoOrientationMode.LANDSCAPE) }
        binding.chipVidOrientPort.setOnClickListener { viewModel.setVideoOrientationMode(VideoOrientationMode.PORTRAIT) }

        binding.switchVidGestures.setOnCheckedChangeListener { _, checked ->
            if (!syncingUi) viewModel.setVideoGesturesEnabled(checked)
        }
        binding.switchVidPip.setOnCheckedChangeListener { _, checked ->
            if (!syncingUi) viewModel.setVideoPipEnabled(checked)
        }
        binding.switchVidResume.setOnCheckedChangeListener { _, checked ->
            if (!syncingUi) viewModel.setVideoResumePrompt(checked)
        }
        binding.switchVidSubtitles.setOnCheckedChangeListener { _, checked ->
            if (!syncingUi) viewModel.setVideoSubtitlesEnabled(checked)
        }

        binding.chipVidSubSmall.setOnClickListener { viewModel.setVideoSubtitleScale(0.85f) }
        binding.chipVidSubNormal.setOnClickListener { viewModel.setVideoSubtitleScale(1.0f) }
        binding.chipVidSubLarge.setOnClickListener { viewModel.setVideoSubtitleScale(1.25f) }

        // 4B. Biblioteca de vídeo y SAF
        binding.btnSettingsRescanVideos.setOnClickListener {
            viewModel.rescanVideos(incremental = true)
            Snackbar.make(binding.root, "Escaneando vídeos locales…", Snackbar.LENGTH_SHORT).show()
        }
        binding.btnSettingsAddVideoSaf.setOnClickListener { navigator?.launchVideoSafFolderPicker() }
        binding.btnSettingsGrantVideoPermission.setOnClickListener { navigator?.requestVideoPermission() }
        binding.btnSettingsClearVideoHistory.setOnClickListener {
            GlassDialog.builder(requireContext())
                .setTitle("Limpiar historial de vídeo")
                .setMessage("¿Borrar posiciones guardadas y el historial reciente de vídeo? Tus archivos y favoritos se mantienen.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Limpiar") { _, _ ->
                    viewModel.clearVideoHistory()
                    Snackbar.make(binding.root, "Historial de vídeo limpiado", Snackbar.LENGTH_SHORT).show()
                }
                .show()
        }

        // 5. Gaming Engine
        binding.chipSetPremium.setOnClickListener { viewModel.setGamingProfile(GamingProfile.OFF) }
        binding.chipSetBalanced.setOnClickListener { viewModel.setGamingProfile(GamingProfile.BALANCED) }
        binding.chipSetExtreme.setOnClickListener { viewModel.setGamingProfile(GamingProfile.EXTREME) }

        // 6. Biblioteca
        binding.btnSettingsRescan.setOnClickListener {
            viewModel.rescanLibrary(incremental = true)
            Snackbar.make(binding.root, "Escaneando biblioteca local…", Snackbar.LENGTH_SHORT).show()
        }

        // 7. Notificaciones
        binding.btnSettingsOpenNotif.setOnClickListener { openSystemNotificationSettings() }

        // 8. Rendimiento
        binding.btnRefreshTelemetry.setOnClickListener { viewModel.refreshMemoryTelemetry() }
        binding.btnClearArtworkCache.setOnClickListener {
            viewModel.clearArtworkCache()
            Snackbar.make(binding.root, "Caché de carátulas liberada", Snackbar.LENGTH_SHORT).show()
        }
        binding.btnOptimizeRamNow.setOnClickListener {
            viewModel.optimizeMemoryNow()
            Snackbar.make(binding.root, "RAM compactada y caché liberada", Snackbar.LENGTH_SHORT).show()
        }

        // 9. Almacenamiento
        binding.btnSettingsAddSaf.setOnClickListener { navigator?.launchSafFolderPicker() }
        binding.btnSettingsGrantPermission.setOnClickListener { navigator?.requestAudioPermission() }

        // 10. Hardware Info & Reset
        val hw = DeviceTierHelper.inspect(requireContext())
        binding.settingsAboutHardware.text =
            "AURORA 1.0.0 — Ultra Light Edition\n" +
                "Hardware detectado: RAM ${hw.totalRamMb} MB · SDK ${Build.VERSION.SDK_INT}\n" +
                "Perfil recomendado: ${if (hw.recommendedUltraLight) "Ultra Ligero (A10 / Low-RAM)" else "Estándar"}\n" +
                "100% sin conexión · Sin permisos de red · Sin anuncios."

        binding.btnSettingsResetDefaults.setOnClickListener {
            GlassDialog.builder(requireContext())
                .setTitle("Restablecer interfaz")
                .setMessage("¿Restaurar colores, transparencia Liquid Glass y estilo de carátula a sus valores originales?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Restablecer") { _, _ ->
                    viewModel.resetPersonalizationDefaults()
                    Snackbar.make(binding.root, "Interfaz restablecida", Snackbar.LENGTH_SHORT).show()
                }
                .show()
        }
    }

    private fun openSystemNotificationSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", requireContext().packageName, null)
            }
        }
        runCatching { startActivity(intent) }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnCategoryBack.glassTier = tier
                        binding.btnCategoryControlCenter.glassTier = tier
                        binding.settingsCardAppearance.glassTier = tier
                        binding.settingsCardPlayback.glassTier = tier
                        binding.settingsCardAudio.glassTier = tier
                        binding.settingsCardVideoPlayer.glassTier = tier
                        binding.settingsCardVideoLibrary.glassTier = tier
                        binding.settingsCardGaming.glassTier = tier
                        binding.settingsCardLibrary.glassTier = tier
                        binding.settingsCardNotifications.glassTier = tier
                        binding.settingsCardPerformance.glassTier = tier
                        binding.settingsCardStorage.glassTier = tier
                        binding.settingsCardAbout.glassTier = tier

                        binding.btnSettingsRescanVideos.glassTier = tier
                        binding.btnSettingsAddVideoSaf.glassTier = tier
                        binding.btnSettingsGrantVideoPermission.glassTier = tier
                        binding.btnSettingsClearVideoHistory.glassTier = tier
                        binding.btnOpenFullPersonalization.glassTier = tier
                        binding.btnSettingsResetDefaults.glassTier = tier
                        binding.btnClearArtworkCache.glassTier = tier
                        binding.btnOptimizeRamNow.glassTier = tier

                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.settingsCategoryRoot,
                            spec.mode,
                            viewModel.prefs.value.backdropStyle
                        )

                        binding.settingsGamingDesc.text = when (spec.mode) {
                            AuroraEngineMode.PREMIUM_MODE ->
                                "Premium: Liquid Glass completo, portadas y animaciones táctiles."
                            AuroraEngineMode.GAMING_BALANCED ->
                                "Equilibrado: animaciones reducidas y caché de carátulas al 50%."
                            AuroraEngineMode.GAMING_EXTREME ->
                                "Gaming Extremo: cero portadas, cero blur y DSP en bypass para priorizar el juego."
                        }
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.settingsCategoryRoot,
                            viewModel.engineSpec.value.mode,
                            prefs.backdropStyle
                        )
                        binding.settingsCardAppearance.refreshPersonalization()
                        binding.settingsCardPlayback.refreshPersonalization()
                        binding.settingsCardAudio.refreshPersonalization()
                        binding.settingsCardVideoPlayer.refreshPersonalization()
                        binding.settingsCardVideoLibrary.refreshPersonalization()
                        binding.settingsCardGaming.refreshPersonalization()
                        binding.settingsCardLibrary.refreshPersonalization()
                        binding.settingsCardNotifications.refreshPersonalization()
                        binding.settingsCardPerformance.refreshPersonalization()
                        binding.settingsCardStorage.refreshPersonalization()
                        binding.settingsCardAbout.refreshPersonalization()

                        syncingUi = true
                        binding.chipSetPremium.isSelected = prefs.gamingProfile == GamingProfile.OFF
                        binding.chipSetBalanced.isSelected = prefs.gamingProfile == GamingProfile.BALANCED
                        binding.chipSetExtreme.isSelected = prefs.gamingProfile == GamingProfile.EXTREME

                        binding.chipThemeDark.isSelected = prefs.themePreference == ThemePreference.DARK
                        binding.chipThemeLight.isSelected = prefs.themePreference == ThemePreference.LIGHT
                        binding.chipThemeSystem.isSelected = prefs.themePreference == ThemePreference.SYSTEM

                        binding.chipQualityUltra.isSelected = prefs.visualQuality == VisualQuality.ULTRA_LIGHT
                        binding.chipQualityStandard.isSelected = prefs.visualQuality == VisualQuality.STANDARD

                        binding.chipFocusDuck.isSelected = prefs.interruptionPolicy == InterruptionPolicy.DUCK_VOLUME
                        binding.chipFocusPauseResume.isSelected = prefs.interruptionPolicy == InterruptionPolicy.PAUSE_AND_RESUME
                        binding.chipFocusManual.isSelected = prefs.interruptionPolicy == InterruptionPolicy.PAUSE_MANUAL_RESUME

                        binding.chipVidSpeed075.isSelected = abs(prefs.videoDefaultSpeed - 0.75f) < 0.05f
                        binding.chipVidSpeed100.isSelected = abs(prefs.videoDefaultSpeed - 1.0f) < 0.05f
                        binding.chipVidSpeed125.isSelected = abs(prefs.videoDefaultSpeed - 1.25f) < 0.05f
                        binding.chipVidSpeed150.isSelected = abs(prefs.videoDefaultSpeed - 1.5f) < 0.05f

                        binding.chipVidSeek5.isSelected = prefs.videoSeekSeconds == 5
                        binding.chipVidSeek10.isSelected = prefs.videoSeekSeconds == 10
                        binding.chipVidSeek15.isSelected = prefs.videoSeekSeconds == 15
                        binding.chipVidSeek30.isSelected = prefs.videoSeekSeconds == 30

                        binding.chipVidOrientAuto.isSelected = prefs.videoOrientationMode == VideoOrientationMode.AUTO
                        binding.chipVidOrientLand.isSelected = prefs.videoOrientationMode == VideoOrientationMode.LANDSCAPE
                        binding.chipVidOrientPort.isSelected = prefs.videoOrientationMode == VideoOrientationMode.PORTRAIT

                        binding.switchVidGestures.isChecked = prefs.videoGesturesEnabled
                        binding.switchVidPip.isChecked = prefs.videoPipEnabled
                        binding.switchVidResume.isChecked = prefs.videoResumePrompt
                        binding.switchVidSubtitles.isChecked = prefs.videoSubtitlesEnabled

                        binding.chipVidSubSmall.isSelected = prefs.videoSubtitleScale < 0.92f
                        binding.chipVidSubNormal.isSelected = prefs.videoSubtitleScale in 0.92f..1.12f
                        binding.chipVidSubLarge.isSelected = prefs.videoSubtitleScale > 1.12f

                        val pct = (prefs.uiBrightness * 100).toInt().coerceIn(60, 100)
                        binding.settingsBrightnessSlider.progress = pct - 60
                        binding.settingsBrightnessValue.text = "${pct}%"

                        binding.chipAudSpeed085.isSelected = abs(prefs.audioPlaybackSpeed - 0.85f) < 0.05f
                        binding.chipAudSpeed100.isSelected = abs(prefs.audioPlaybackSpeed - 1.0f) < 0.05f
                        binding.chipAudSpeed125.isSelected = abs(prefs.audioPlaybackSpeed - 1.25f) < 0.05f
                        binding.chipAudSpeed150.isSelected = abs(prefs.audioPlaybackSpeed - 1.5f) < 0.05f
                        binding.switchAutoResumeStart.isChecked = prefs.autoResumeOnStart
                        binding.switchSkipSilence.isChecked = prefs.skipSilenceEnabled
                        syncingUi = false

                        renderSafFolders(binding.settingsSafList, prefs.safFolderUris) { uri ->
                            viewModel.removeSafFolder(uri)
                        }
                        renderSafFolders(binding.settingsVideoSafList, prefs.videoSafFolderUris) { uri ->
                            viewModel.removeVideoSafFolder(uri)
                        }

                        val trackCount = viewModel.allTracks.value.size
                        val scanStr = if (prefs.lastScanTimestampMs > 0L) {
                            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(prefs.lastScanTimestampMs))
                        } else {
                            "Pendiente"
                        }
                        binding.settingsLibraryStatus.text =
                            "$trackCount canciones indexadas · Último escaneo: $scanStr"

                        val videoCount = viewModel.allVideos.value.size
                        val vidScanStr = if (prefs.lastVideoScanTimestampMs > 0L) {
                            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(prefs.lastVideoScanTimestampMs))
                        } else {
                            "Pendiente"
                        }
                        binding.settingsVideoLibraryStatus.text =
                            "$videoCount vídeos indexados · Último escaneo: $vidScanStr"
                    }
                }

                launch {
                    viewModel.allTracks.collect { list ->
                        val lastScan = viewModel.prefs.value.lastScanTimestampMs
                        val scanStr = if (lastScan > 0L) {
                            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastScan))
                        } else {
                            "Pendiente"
                        }
                        binding.settingsLibraryStatus.text =
                            "${list.size} canciones indexadas · Último escaneo: $scanStr"
                    }
                }

                launch {
                    viewModel.allVideos.collect { videos ->
                        val lastScan = viewModel.prefs.value.lastVideoScanTimestampMs
                        val scanStr = if (lastScan > 0L) {
                            DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastScan))
                        } else {
                            "Pendiente"
                        }
                        binding.settingsVideoLibraryStatus.text =
                            "${videos.size} vídeos indexados · Último escaneo: $scanStr"
                        val resumeCount = videos.count { it.hasMeaningfulResume }
                        val playedCount = videos.count { it.lastPlayedAtMs > 0L }
                        binding.settingsVideoHistoryStatus.text = if (playedCount == 0 && resumeCount == 0) {
                            "Sin historial ni posiciones guardadas"
                        } else {
                            "$resumeCount con reanudación · $playedCount en historial"
                        }
                    }
                }

                launch {
                    viewModel.hasAudioPermission.collect { granted ->
                        val notifOk = PermissionHelper.hasNotificationPermission(requireContext())
                        binding.settingsPermissionsStatus.text =
                            "Audio local: ${if (granted) "Concedido" else "Pendiente"} · " +
                                "Carpetas SAF: ${viewModel.prefs.value.safFolderUris.size}"
                        binding.settingsNotificationsStatus.text =
                            if (notifOk) {
                                "Notificación multimedia real activa en la cortina y pantalla de bloqueo (Anterior · Reproducir/Pausa · Siguiente · Favorita · Gaming)."
                            } else {
                                "Permiso de notificaciones pendiente en Android 13+."
                            }
                        binding.btnSettingsGrantPermission.visibility =
                            if (granted) View.GONE else View.VISIBLE
                    }
                }

                launch {
                    viewModel.hasVideoPermission.collect { granted ->
                        binding.btnSettingsGrantVideoPermission.visibility =
                            if (granted) View.GONE else View.VISIBLE
                    }
                }

                launch {
                    viewModel.playbackState.collect { pb ->
                        val remaining = pb.sleepTimerRemainingMs
                        binding.settingsSleepTitle.text = when {
                            pb.sleepAfterCurrentTrack -> "Se detendrá al terminar pista actual"
                            remaining > 0L -> "Temporizador (${FormatUtils.formatDuration(remaining)})"
                            else -> "Temporizador y reanudación"
                        }
                        binding.chipTimer15.isSelected = remaining in 1L..900_000L
                        binding.chipTimer30.isSelected = remaining in 900_001L..1_800_000L
                        binding.chipTimer45.isSelected = remaining in 1_800_001L..2_700_000L
                        binding.chipTimer60.isSelected = remaining > 2_700_000L
                        binding.chipTimerTrackEnd.isSelected = pb.sleepAfterCurrentTrack
                        binding.chipTimerCancel.isSelected = remaining == 0L && !pb.sleepAfterCurrentTrack

                        binding.settingsResumeStatus.text = pb.currentTrack?.let {
                            "Pista actual: ${it.title} · ${it.artist}"
                        } ?: "Reanudación automática activa en última pista."
                    }
                }

                launch {
                    viewModel.memoryTelemetry.collect { tel ->
                        val pssMb = tel.pssKb / 1024f
                        binding.settingsTelemetryText.text = buildString {
                            append("PSS proceso actual: ${String.format("%.1f", pssMb)} MB\n")
                            append("Heap Java: ${String.format("%.1f", tel.javaHeapUsedMb)} / ${String.format("%.0f", tel.javaHeapMaxMb)} MB\n")
                            append("Caché carátulas: ${tel.artworkCacheSizeKb} / ${tel.artworkCacheMaxKb} KB (${tel.cachedThumbnails} miniaturas)\n")
                            append("Hardware: ${if (tel.isLowRamHardware) "Perfil Low-RAM (${tel.totalDeviceRamMb} MB)" else "Estándar (${tel.totalDeviceRamMb} MB)"}")
                        }
                    }
                }
            }
        }
    }

    private fun renderSafFolders(
        container: LinearLayout,
        uris: Set<String>,
        onRemove: (String) -> Unit
    ) {
        container.removeAllViews()
        if (uris.isEmpty()) return

        uris.forEach { uriStr ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, 6, 0, 6)
            }
            val label = TextView(requireContext()).apply {
                text = Uri.parse(uriStr).lastPathSegment ?: uriStr
                setTextColor(
                    AuroraThemeColors.resolve(
                        context,
                        R.attr.auroraColorTextPrimary,
                        R.color.aurora_soft_white
                    )
                )
                textSize = 12f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = resources.getDimensionPixelSize(android.R.dimen.app_icon_size) / 6
                }
            }
            val removeBtn = GlassButton(requireContext()).apply {
                buttonStyle = GlassButton.Style.SECONDARY
                setText("Quitar")
                setOnClickListener { onRemove(uriStr) }
            }
            row.addView(label)
            row.addView(removeBtn)
            container.addView(row)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_CATEGORY = "category_key"
        const val CAT_APPEARANCE = "appearance"
        const val CAT_PLAYBACK = "playback"
        const val CAT_AUDIO = "audio"
        const val CAT_VIDEO_PLAYER = "video_player"
        const val CAT_VIDEO_LIBRARY = "video_library"
        const val CAT_GAMING = "gaming"
        const val CAT_LIBRARY = "library"
        const val CAT_NOTIFICATIONS = "notifications"
        const val CAT_PERFORMANCE = "performance"
        const val CAT_STORAGE = "storage"
        const val CAT_ABOUT = "about"

        fun newInstance(categoryKey: String): SettingsCategoryFragment {
            return SettingsCategoryFragment().apply {
                arguments = Bundle().apply { putString(ARG_CATEGORY, categoryKey) }
            }
        }
    }
}
