package com.example.ui.equalizer

import android.os.Bundle
import android.text.InputFilter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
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
import com.example.domain.model.EqualizerPreset
import com.example.domain.model.GamingProfile
import com.example.playback.AuroraPresets
import com.example.presentation.MainViewModel
import com.example.ui.common.AuroraHostNavigator
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.glass.AuroraGlassTier
import com.example.ui.glass.GlassChip
import com.example.ui.glass.GlassDialog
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
    private var lastCustomPresetKey: String = ""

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

        // Populate built-in GlassChip presets
        val marginEnd = GlassMotion.dp(requireContext(), 8)
        AuroraPresets.all.forEach { preset ->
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

        binding.btnEqSaveCustom.setOnClickListener { showSaveCustomPresetDialog() }
        binding.btnEqRestorePrev.setOnClickListener {
            if (viewModel.restorePreviousEqualizer()) {
                Snackbar.make(binding.root, getString(R.string.eq_feedback_restored), Snackbar.LENGTH_SHORT).show()
            }
        }
        binding.btnEqRenameCustom.setOnClickListener {
            val active = findActiveCustomPreset() ?: return@setOnClickListener
            showRenameCustomPresetDialog(active)
        }
        binding.btnEqDeleteCustom.setOnClickListener {
            val active = findActiveCustomPreset() ?: return@setOnClickListener
            showDeleteCustomPresetDialog(active)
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
                        binding.btnEqSaveCustom.glassTier = tier
                        binding.btnEqRestorePrev.glassTier = tier
                        binding.btnEqRenameCustom.glassTier = tier
                        binding.btnEqDeleteCustom.glassTier = tier
                        for (i in 0 until binding.eqPresetChips.childCount) {
                            (binding.eqPresetChips.getChildAt(i) as? GlassChip)?.glassTier = tier
                        }
                        for (i in 0 until binding.eqCustomPresetChips.childCount) {
                            (binding.eqCustomPresetChips.getChildAt(i) as? GlassChip)?.glassTier = tier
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
                        binding.btnEqSaveCustom.refreshPersonalization()
                        binding.btnEqRestorePrev.refreshPersonalization()
                        binding.btnEqRenameCustom.refreshPersonalization()
                        binding.btnEqDeleteCustom.refreshPersonalization()
                        for (i in 0 until binding.eqPresetChips.childCount) {
                            (binding.eqPresetChips.getChildAt(i) as? GlassChip)?.refreshPersonalization()
                        }
                        rebuildCustomPresetChips(prefs.customEqPresets)
                        syncCustomPresetSelection()
                    }
                }

                launch {
                    viewModel.canRestorePreviousEq.collect { canRestore ->
                        val isExtreme = viewModel.gamingConfig.value.profile == GamingProfile.EXTREME
                        binding.btnEqRestorePrev.isEnabled = canRestore && !isExtreme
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

                            binding.eqHeadroomWarning.visibility =
                                if (!isExtreme && AuroraPresets.hasClippingRisk(eq)) View.VISIBLE else View.GONE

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
                            syncCustomPresetSelection()

                            val activeCustom = findActiveCustomPreset() != null
                            binding.btnEqSaveCustom.isEnabled = !isExtreme
                            binding.btnEqRestorePrev.isEnabled = viewModel.canRestorePreviousEq.value && !isExtreme
                            binding.btnEqRenameCustom.isEnabled = activeCustom && !isExtreme
                            binding.btnEqDeleteCustom.isEnabled = activeCustom && !isExtreme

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

    private fun rebuildCustomPresetChips(customPresets: List<EqualizerPreset>) {
        val key = customPresets.joinToString("|") { "${it.id}:${it.name}" }
        if (key == lastCustomPresetKey) {
            for (i in 0 until binding.eqCustomPresetChips.childCount) {
                (binding.eqCustomPresetChips.getChildAt(i) as? GlassChip)?.refreshPersonalization()
            }
            return
        }
        lastCustomPresetKey = key
        binding.eqCustomPresetChips.removeAllViews()
        if (customPresets.isEmpty()) {
            binding.eqCustomScroll.visibility = View.GONE
            binding.eqCustomEmptyHint.visibility = View.VISIBLE
            return
        }
        binding.eqCustomScroll.visibility = View.VISIBLE
        binding.eqCustomEmptyHint.visibility = View.GONE
        val tier = AuroraGlassTier.fromEngineMode(viewModel.engineSpec.value.mode)
        val marginEnd = GlassMotion.dp(requireContext(), 8)
        customPresets.forEach { preset ->
            val chip = GlassChip(requireContext()).apply {
                setLabel(preset.name)
                tag = preset.id
                glassTier = tier
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, marginEnd, 0) }
                setOnClickListener { viewModel.selectEqPreset(preset) }
            }
            binding.eqCustomPresetChips.addView(chip)
        }
    }

    private fun syncCustomPresetSelection() {
        val activeId = viewModel.eqState.value.activePresetId
        val isExtreme = viewModel.gamingConfig.value.profile == GamingProfile.EXTREME
        for (i in 0 until binding.eqCustomPresetChips.childCount) {
            val chip = binding.eqCustomPresetChips.getChildAt(i) as? GlassChip ?: continue
            chip.isSelected = chip.tag == activeId
            chip.isEnabled = !isExtreme
        }
    }

    private fun findActiveCustomPreset(): EqualizerPreset? {
        val activeId = viewModel.eqState.value.activePresetId
        return viewModel.prefs.value.customEqPresets.firstOrNull { it.id == activeId }
    }

    private fun showSaveCustomPresetDialog() {
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.eq_dialog_name_hint)
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(28))
        }
        val pad = GlassMotion.dp(requireContext(), 16)
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        GlassDialog.builder(requireContext())
            .setTitle(getString(R.string.eq_dialog_save_title))
            .setView(container)
            .setPositiveButton(getString(R.string.action_save)) { _, _ ->
                val clean = AuroraPresets.sanitizeCustomPresetName(input.text?.toString().orEmpty())
                if (clean.isEmpty()) {
                    Snackbar.make(binding.root, getString(R.string.eq_feedback_invalid_name), Snackbar.LENGTH_SHORT).show()
                } else {
                    viewModel.saveCustomEqPreset(clean)
                    Snackbar.make(binding.root, getString(R.string.eq_feedback_saved), Snackbar.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(getString(R.string.action_cancel), null)
            .show()
    }

    private fun showRenameCustomPresetDialog(preset: EqualizerPreset) {
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.eq_dialog_name_hint)
            setText(preset.name)
            setSelection(preset.name.length)
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(28))
        }
        val pad = GlassMotion.dp(requireContext(), 16)
        val container = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        GlassDialog.builder(requireContext())
            .setTitle(getString(R.string.eq_dialog_rename_title))
            .setView(container)
            .setPositiveButton(getString(R.string.action_rename)) { _, _ ->
                val clean = AuroraPresets.sanitizeCustomPresetName(input.text?.toString().orEmpty())
                if (clean.isEmpty()) {
                    Snackbar.make(binding.root, getString(R.string.eq_feedback_invalid_name), Snackbar.LENGTH_SHORT).show()
                } else {
                    viewModel.renameCustomEqPreset(preset.id, clean)
                    Snackbar.make(binding.root, getString(R.string.eq_feedback_renamed), Snackbar.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(getString(R.string.action_cancel), null)
            .show()
    }

    private fun showDeleteCustomPresetDialog(preset: EqualizerPreset) {
        GlassDialog.builder(requireContext())
            .setTitle(getString(R.string.eq_dialog_delete_title))
            .setMessage(getString(R.string.eq_dialog_delete_msg, preset.name))
            .setPositiveButton(getString(R.string.action_delete)) { _, _ ->
                viewModel.deleteCustomEqPreset(preset.id)
                Snackbar.make(binding.root, getString(R.string.eq_feedback_deleted), Snackbar.LENGTH_SHORT).show()
            }
            .setNegativeButton(getString(R.string.action_cancel), null)
            .show()
    }

    private fun rebuildBandSlidersIfNeeded(freqs: List<Int>, minMb: Int, maxMb: Int) {
        if (bandHolders.size == freqs.size) return
        binding.eqBandsContainer.removeAllViews()
        bandHolders.clear()
        val inflater = LayoutInflater.from(requireContext())
        val span = (maxMb - minMb).coerceAtLeast(1)
        freqs.forEachIndexed { idx, freqHz ->
            val item = ItemEqBandBinding.inflate(inflater, binding.eqBandsContainer, false)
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
        lastCustomPresetKey = ""
        _binding = null
    }
}
