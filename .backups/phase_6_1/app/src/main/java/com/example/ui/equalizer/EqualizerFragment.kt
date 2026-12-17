package com.example.ui.equalizer

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.core.FormatUtils
import com.example.databinding.FragmentEqualizerBinding
import com.example.databinding.ItemEqBandBinding
import com.example.domain.model.GamingProfile
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassChip
import com.example.ui.glass.GlassMotion
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class EqualizerFragment : Fragment() {

    private var _binding: FragmentEqualizerBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MainViewModel by activityViewModels()

    private val bandHolders = mutableListOf<ItemEqBandBinding>()
    private var suppressListeners = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentEqualizerBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val navigator = activity as? AuroraHostNavigator
        binding.btnEqBack.setOnClickListener { navigator?.navigateBack() }
        binding.btnEqReset.setOnClickListener {
            viewModel.resetEqualizer()
            Snackbar.make(binding.root, "Ecualizador restablecido a plano", Snackbar.LENGTH_SHORT).show()
        }

        binding.switchEqEnabled.setOnCheckedChangeListener { _, checked ->
            if (!suppressListeners && viewModel.gamingConfig.value.profile != GamingProfile.EXTREME) {
                viewModel.setEqEnabled(checked)
            }
        }

        // Populate GlassChip presets
        val presets = viewModel.getAvailablePresets()
        val marginEnd = GlassMotion.dp(requireContext(), 8)
        presets.forEach { preset ->
            val chip = GlassChip(requireContext()).apply {
                setLabel(preset.name)
                tag = preset.id
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, marginEnd, 0) }
                setOnClickListener { viewModel.selectEqPreset(preset) }
            }
            binding.eqPresetChips.addView(chip)
        }

        binding.seekBassBoost.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.labelBassBoost.text = "Refuerzo de Graves: ${progress / 10}%"
                    viewModel.setBassBoost(progress)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekVirtualizer.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    binding.labelVirtualizer.text = "Virtualizador Espacial: ${progress / 10}%"
                    viewModel.setVirtualizer(progress)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekBalance.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val balance = (progress - 100) / 100f
                    binding.labelBalance.text = formatBalanceLabel(balance)
                    viewModel.setBalance(balance)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.seekBassBoost.applyAccentColor(R.color.aurora_electric_blue)
        binding.seekVirtualizer.applyAccentColor(R.color.aurora_violet)
        binding.seekBalance.applyAccentColor(R.color.aurora_mint_active)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.engineSpec.collect { spec ->
                        val tier = AuroraGlassTier.fromEngineMode(spec.mode)
                        binding.btnEqBack.glassTier = tier
                        binding.btnEqReset.glassTier = tier
                        binding.eqStatusBanner.glassTier = tier
                        binding.eqEffectsCard.glassTier = tier
                        bandHolders.forEach { it.root.glassTier = tier }
                        for (i in 0 until binding.eqPresetChips.childCount) {
                            (binding.eqPresetChips.getChildAt(i) as? GlassChip)?.glassTier = tier
                        }
                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.equalizerRoot,
                            spec.mode,
                            viewModel.prefs.value.backdropStyle
                        )
                    }
                }

                launch {
                    viewModel.prefs.collect { prefs ->
                        AuroraPersonalizationRuntime.applyBackdrop(
                            binding.equalizerRoot,
                            viewModel.engineSpec.value.mode,
                            prefs.backdropStyle
                        )
                        binding.btnEqBack.refreshPersonalization()
                        binding.btnEqReset.refreshPersonalization()
                        binding.eqStatusBanner.refreshPersonalization()
                        binding.eqEffectsCard.refreshPersonalization()
                        bandHolders.forEach { it.root.refreshPersonalization() }
                        for (i in 0 until binding.eqPresetChips.childCount) {
                            (binding.eqPresetChips.getChildAt(i) as? GlassChip)?.refreshPersonalization()
                        }
                    }
                }

                launch {
                    combine(viewModel.eqState, viewModel.gamingConfig) { eq, gaming -> eq to gaming }
                        .collect { (eq, gaming) ->
                            suppressListeners = true
                            val isExtreme = gaming.profile == GamingProfile.EXTREME
                            binding.switchEqEnabled.isChecked = eq.enabled
                            binding.switchEqEnabled.isEnabled = !isExtreme
                            rebuildBandSlidersIfNeeded(eq.bandFrequenciesHz, eq.minLevelMb, eq.maxLevelMb)

                            val activePresetName = viewModel.getAvailablePresets()
                                .firstOrNull { it.id == eq.activePresetId }?.name ?: "Personalizado"
                            binding.eqActivePresetLabel.text = "Perfil activo: $activePresetName"

                            binding.eqDspNote.text = when {
                                isExtreme ->
                                    "Bypass forzado por Gaming Extremo: EQ y balance estéreo en 0% CPU."
                                !eq.supported ->
                                    "DSP del sistema en espera: inicia o reproduce audio para vincular la sesión hardware."
                                eq.enabled ->
                                    "DSP activo (${eq.bandFrequenciesHz.size} bandas hardware + balance estéreo PCM)."
                                else ->
                                    "DSP en bypass: cero procesamiento de efectos hasta que lo actives."
                            }

                            binding.eqFrequencyCurve.updateCurve(
                                bandLevelsMb = eq.bandLevelsMb,
                                minLevelMb = eq.minLevelMb,
                                maxLevelMb = eq.maxLevelMb,
                                enabled = eq.enabled && !isExtreme
                            )

                            val span = (eq.maxLevelMb - eq.minLevelMb).coerceAtLeast(1)
                            bandHolders.forEachIndexed { idx, item ->
                                val levelMb = eq.bandLevelsMb.getOrElse(idx) { 0 }
                                item.bandSeekbar.max = span
                                item.bandSeekbar.progress = (levelMb - eq.minLevelMb).coerceIn(0, span)
                                item.bandSeekbar.isEnabled = eq.enabled && !isExtreme
                                val db = levelMb / 100f
                                item.bandDb.text = String.format("%+.1f dB", db)
                            }

                            for (i in 0 until binding.eqPresetChips.childCount) {
                                val chip = binding.eqPresetChips.getChildAt(i) as? GlassChip ?: continue
                                chip.isSelected = chip.tag == eq.activePresetId
                                chip.isEnabled = !isExtreme
                            }

                            val bassAvailable = eq.bassSupported || !eq.supported
                            binding.seekBassBoost.progress = eq.bassBoostStrength
                            binding.seekBassBoost.isEnabled = eq.enabled && !isExtreme && bassAvailable
                            binding.labelBassBoost.text = if (!bassAvailable && eq.enabled) {
                                "Refuerzo de Graves: No soportado por DSP"
                            } else {
                                "Refuerzo de Graves: ${eq.bassBoostStrength / 10}%"
                            }

                            val virtAvailable = eq.virtualizerSupported || !eq.supported
                            binding.seekVirtualizer.progress = eq.virtualizerStrength
                            binding.seekVirtualizer.isEnabled = eq.enabled && !isExtreme && virtAvailable
                            binding.labelVirtualizer.text = if (!virtAvailable && eq.enabled) {
                                "Virtualizador Espacial: No soportado por DSP"
                            } else {
                                "Virtualizador Espacial: ${eq.virtualizerStrength / 10}%"
                            }

                            binding.seekBalance.progress = ((eq.balance * 100f) + 100f).toInt().coerceIn(0, 200)
                            binding.seekBalance.isEnabled = !isExtreme
                            binding.labelBalance.text = formatBalanceLabel(eq.balance)
                            suppressListeners = false
                        }
                }
            }
        }
    }

    private fun rebuildBandSlidersIfNeeded(freqs: List<Int>, minMb: Int, maxMb: Int) {
        if (bandHolders.size == freqs.size) return
        binding.eqBandsContainer.removeAllViews()
        bandHolders.clear()
        val inflater = LayoutInflater.from(requireContext())
        val span = (maxMb - minMb).coerceAtLeast(1)
        val tier = AuroraGlassTier.fromEngineMode(viewModel.engineSpec.value.mode)
        freqs.forEachIndexed { idx, freqHz ->
            val item = ItemEqBandBinding.inflate(inflater, binding.eqBandsContainer, false)
            item.root.glassTier = tier
            item.bandFreq.text = FormatUtils.formatFrequency(freqHz)
            item.bandSeekbar.max = span
            item.bandSeekbar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && !suppressListeners) {
                        val currentMin = viewModel.eqState.value.minLevelMb
                        viewModel.setEqBandLevel(idx, currentMin + progress)
                    }
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            binding.eqBandsContainer.addView(item.root)
            bandHolders.add(item)
        }
    }

    private fun formatBalanceLabel(balance: Float): String {
        val pct = (balance * 100).toInt()
        return when {
            pct < -5 -> "Balance Estéreo: Izquierda ${-pct}%"
            pct > 5 -> "Balance Estéreo: Derecha $pct%"
            else -> "Balance Estéreo: Centro"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        bandHolders.clear()
        _binding = null
    }
}
