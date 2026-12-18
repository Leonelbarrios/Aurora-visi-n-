package com.example.ui.glass

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.TextViewCompat
import com.example.R
import com.example.core.DeviceTierHelper
import com.example.gaming.AuroraEngineMode
import com.example.ui.common.AuroraPersonalizationRuntime
import com.example.ui.common.AuroraThemeColors
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

/**
 * Progressive Liquid Glass degradation levels tailored for Galaxy A10 (Mali-G71 MP2).
 */
enum class AuroraGlassTier {
    PREMIUM,
    GAMING_BALANCED,
    GAMING_EXTREME;

    companion object {
        fun fromEngineMode(mode: AuroraEngineMode): AuroraGlassTier = when (mode) {
            AuroraEngineMode.PREMIUM_MODE -> PREMIUM
            AuroraEngineMode.GAMING_BALANCED -> GAMING_BALANCED
            AuroraEngineMode.GAMING_EXTREME -> GAMING_EXTREME
        }
    }
}

enum class GlassVisualState {
    NORMAL,
    PRESSED,
    SELECTED,
    DISABLED,
    LOADING,
    ERROR
}

object GlassMotion {
    /**
     * Zero-overhead press feedback: relies on hardware-composited XML RippleDrawable states
     * with zero ViewPropertyAnimator or OnTouchListener allocations.
     */
    fun attachPressFeedback(view: View, isEnabledAnimated: () -> Boolean) {
        // Intentionally no-op: XML <ripple> handles tactile feedback at zero CPU cost.
    }

    fun applySelectiveBlurIfSupported(view: View, tier: AuroraGlassTier, blurAllowed: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.setRenderEffect(null)
        }
    }

    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}

/**
 * Reusable Liquid Glass container card supporting Normal, Pressed, Selected, Disabled, Loading, and Error states.
 */
open class GlassCard @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            if (field != value) {
                field = value
                applyVisualState()
            }
        }

    var visualState: GlassVisualState = GlassVisualState.NORMAL
        set(value) {
            if (field != value) {
                field = value
                applyVisualState()
            }
        }

    var glassCompact: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                applyVisualState()
            }
        }

    init {
        if (attrs != null) {
            val oriTa = context.obtainStyledAttributes(attrs, intArrayOf(android.R.attr.orientation))
            orientation = oriTa.getInt(0, VERTICAL)
            oriTa.recycle()
            val ta = context.obtainStyledAttributes(attrs, R.styleable.AuroraGlassView)
            glassCompact = ta.getBoolean(R.styleable.AuroraGlassView_glassCompact, false)
            ta.recycle()
        } else {
            orientation = VERTICAL
        }
        applyVisualState()
        GlassMotion.attachPressFeedback(this) {
            isClickable && glassTier == AuroraGlassTier.PREMIUM
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        visualState = if (enabled) {
            if (isSelected) GlassVisualState.SELECTED else GlassVisualState.NORMAL
        } else {
            GlassVisualState.DISABLED
        }
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        if (isEnabled) {
            visualState = if (selected) GlassVisualState.SELECTED else GlassVisualState.NORMAL
        }
    }

    fun setErrorState(hasError: Boolean) {
        visualState = if (hasError) GlassVisualState.ERROR
        else if (!isEnabled) GlassVisualState.DISABLED
        else if (isSelected) GlassVisualState.SELECTED
        else GlassVisualState.NORMAL
    }

    private val basePadLeft = paddingLeft
    private val basePadTop = paddingTop
    private val basePadRight = paddingRight
    private val basePadBottom = paddingBottom
    private var lastAppliedPadTop = basePadTop
    private var appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (appliedPersonalizationVersion != AuroraPersonalizationRuntime.personalizationVersion) {
            applyVisualState()
        }
    }

    private fun applyVisualState() {
        appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion
        val bgRes = when {
            visualState == GlassVisualState.ERROR -> R.drawable.bg_glass_error
            visualState == GlassVisualState.DISABLED -> R.drawable.bg_glass_disabled
            glassTier == AuroraGlassTier.GAMING_EXTREME ->
                if (visualState == GlassVisualState.SELECTED) R.drawable.bg_liquid_glass_accent
                else if (glassCompact) R.drawable.bg_glass_row_normal
                else R.drawable.bg_liquid_glass_solid
            glassTier == AuroraGlassTier.GAMING_BALANCED ->
                if (visualState == GlassVisualState.SELECTED) R.drawable.bg_glass_selected
                else if (glassCompact) R.drawable.bg_glass_row_normal
                else R.drawable.bg_glass_balanced
            visualState == GlassVisualState.SELECTED -> R.drawable.bg_glass_selected
            visualState == GlassVisualState.PRESSED -> R.drawable.bg_glass_pressed
            glassCompact -> R.drawable.bg_glass_row_normal
            else -> R.drawable.bg_liquid_glass_card
        }
        val radiusDp = AuroraPersonalizationRuntime.cardCornerRadiusDp(compact = glassCompact)
        val alphaScale = if (glassTier == AuroraGlassTier.PREMIUM) AuroraPersonalizationRuntime.glassSurfaceAlpha else null
        val applySpecular = !glassCompact &&
            glassTier != AuroraGlassTier.GAMING_EXTREME &&
            visualState != GlassVisualState.ERROR &&
            visualState != GlassVisualState.DISABLED &&
            visualState != GlassVisualState.SELECTED
        AuroraPersonalizationRuntime.applyGlassBackground(
            view = this,
            bgRes = bgRes,
            radiusDp = radiusDp,
            alphaScale = alphaScale,
            applySpecularBorder = applySpecular,
            specularHighlight = glassTier == AuroraGlassTier.PREMIUM
        )
        if (!glassCompact && basePadTop > 0 && paddingTop == lastAppliedPadTop) {
            val s = AuroraPersonalizationRuntime.densityScale()
            val newTop = (basePadTop * s).toInt().coerceAtLeast(GlassMotion.dp(context, 8))
            val newBottom = (basePadBottom * s).toInt().coerceAtLeast(GlassMotion.dp(context, 8))
            val newLeft = (basePadLeft * s).toInt().coerceAtLeast(GlassMotion.dp(context, 10))
            val newRight = (basePadRight * s).toInt().coerceAtLeast(GlassMotion.dp(context, 10))
            lastAppliedPadTop = newTop
            setPadding(newLeft, newTop, newRight, newBottom)
        }
        alpha = if (visualState == GlassVisualState.DISABLED) 0.55f else 1f
    }

    fun refreshPersonalization() {
        applyVisualState()
    }
}

/**
 * Reusable Liquid Glass pill CTA button with icon, loading spinner, selected, disabled, and error states.
 */
open class GlassButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Style { PRIMARY, SECONDARY }

    private val iconView = ImageView(context)
    private val progressView = ProgressBar(context, null, android.R.attr.progressBarStyleSmall)
    private val labelView = TextView(context)

    var buttonStyle: Style = Style.PRIMARY
        set(value) {
            field = value
            applyVisualState()
        }

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            field = value
            applyVisualState()
        }

    var visualState: GlassVisualState = GlassVisualState.NORMAL
        set(value) {
            field = value
            applyVisualState()
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        minimumHeight = GlassMotion.dp(context, 48)
        val padH = GlassMotion.dp(context, 12)
        val padV = GlassMotion.dp(context, 8)
        setPadding(padH, padV, padH, padV)

        val iconSize = GlassMotion.dp(context, 18)
        iconView.layoutParams = LayoutParams(iconSize, iconSize).apply {
            marginEnd = GlassMotion.dp(context, 6)
        }
        iconView.visibility = View.GONE

        progressView.layoutParams = LayoutParams(iconSize, iconSize).apply {
            marginEnd = GlassMotion.dp(context, 6)
        }
        progressView.indeterminateTintList = ColorStateList.valueOf(
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        )
        progressView.visibility = View.GONE

        TextViewCompat.setTextAppearance(labelView, R.style.TextAppearance_Aurora_Body)
        labelView.setTextColor(
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        )
        labelView.textSize = 13.5f
        labelView.isSingleLine = true
        labelView.ellipsize = android.text.TextUtils.TruncateAt.END
        labelView.setTypeface(labelView.typeface, android.graphics.Typeface.BOLD)

        addView(progressView)
        addView(iconView)
        addView(labelView)

        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.AuroraGlassView)
            ta.getString(R.styleable.AuroraGlassView_glassText)?.let { labelView.text = it }
            val iconRes = ta.getResourceId(R.styleable.AuroraGlassView_glassIcon, 0)
            if (iconRes != 0) setIcon(iconRes)
            val variant = ta.getInt(R.styleable.AuroraGlassView_glassVariant, 1)
            buttonStyle = if (variant == 0) Style.SECONDARY else Style.PRIMARY
            isSelected = ta.getBoolean(R.styleable.AuroraGlassView_glassSelected, false)
            ta.recycle()
        }

        GlassMotion.attachPressFeedback(this) { glassTier == AuroraGlassTier.PREMIUM }
        applyVisualState()
    }

    fun setText(text: CharSequence) {
        labelView.text = text
        if (contentDescription.isNullOrBlank()) contentDescription = text
    }

    fun setIcon(@DrawableRes iconRes: Int) {
        if (iconRes == 0) {
            iconView.visibility = View.GONE
        } else {
            iconView.setImageResource(iconRes)
            applyForegroundColors()
            iconView.visibility = if (visualState == GlassVisualState.LOADING) View.GONE else View.VISIBLE
        }
    }

    fun setLoading(loading: Boolean) {
        visualState = if (loading) GlassVisualState.LOADING
        else if (!isEnabled) GlassVisualState.DISABLED
        else if (isSelected) GlassVisualState.SELECTED
        else GlassVisualState.NORMAL
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        visualState = if (enabled) GlassVisualState.NORMAL else GlassVisualState.DISABLED
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        if (isEnabled && visualState != GlassVisualState.LOADING) {
            visualState = if (selected) GlassVisualState.SELECTED else GlassVisualState.NORMAL
        }
    }

    private fun applyForegroundColors() {
        val fgColor = if (buttonStyle == Style.PRIMARY && visualState != GlassVisualState.DISABLED) {
            ContextCompat.getColor(context, R.color.aurora_soft_white)
        } else {
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        }
        labelView.setTextColor(fgColor)
        iconView.setColorFilter(fgColor)
        progressView.indeterminateTintList = ColorStateList.valueOf(fgColor)
    }

    private var appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (appliedPersonalizationVersion != AuroraPersonalizationRuntime.personalizationVersion) {
            applyVisualState()
        }
    }

    private fun applyVisualState() {
        appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion
        val loading = visualState == GlassVisualState.LOADING
        progressView.visibility = if (loading) View.VISIBLE else View.GONE
        if (loading) iconView.visibility = View.GONE

        val bgRes = when {
            visualState == GlassVisualState.ERROR -> R.drawable.bg_glass_error
            visualState == GlassVisualState.DISABLED -> R.drawable.bg_glass_disabled
            glassTier == AuroraGlassTier.GAMING_EXTREME ->
                if (buttonStyle == Style.PRIMARY) R.drawable.bg_liquid_glass_accent
                else R.drawable.bg_liquid_glass_solid
            visualState == GlassVisualState.SELECTED -> R.drawable.bg_glass_selected
            buttonStyle == Style.PRIMARY -> R.drawable.bg_glass_button_primary
            else -> R.drawable.bg_glass_button_secondary
        }
        AuroraPersonalizationRuntime.applyGlassBackground(
            view = this,
            bgRes = bgRes,
            radiusDp = AuroraPersonalizationRuntime.buttonCornerRadiusDp(),
            applySpecularBorder = buttonStyle == Style.SECONDARY &&
                glassTier != AuroraGlassTier.GAMING_EXTREME &&
                visualState == GlassVisualState.NORMAL,
            specularHighlight = false
        )
        applyForegroundColors()
        alpha = if (visualState == GlassVisualState.DISABLED) 0.5f else 1f
    }

    fun refreshPersonalization() {
        applyVisualState()
    }
}

/**
 * Reusable 48dp+ circular Liquid Glass icon button supporting Normal, Pressed, Selected, Disabled, Loading, Error.
 */
open class GlassIconButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageButton(context, attrs, defStyleAttr) {

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            field = value
            applyVisualState()
        }

    var visualState: GlassVisualState = GlassVisualState.NORMAL
        set(value) {
            field = value
            applyVisualState()
        }

    init {
        val minSize = GlassMotion.dp(context, 48)
        minimumWidth = minSize
        minimumHeight = minSize
        scaleType = ScaleType.CENTER_INSIDE
        isClickable = true
        isFocusable = true
        GlassMotion.attachPressFeedback(this) { glassTier == AuroraGlassTier.PREMIUM }
        applyVisualState()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        visualState = if (enabled) {
            if (isSelected) GlassVisualState.SELECTED else GlassVisualState.NORMAL
        } else {
            GlassVisualState.DISABLED
        }
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        if (isEnabled) {
            visualState = if (selected) GlassVisualState.SELECTED else GlassVisualState.NORMAL
        }
    }

    private var appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (appliedPersonalizationVersion != AuroraPersonalizationRuntime.personalizationVersion) {
            applyVisualState()
        }
    }

    private fun applyVisualState() {
        appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion
        val bg = when {
            visualState == GlassVisualState.ERROR -> R.drawable.bg_glass_error
            visualState == GlassVisualState.DISABLED -> R.drawable.bg_glass_disabled
            visualState == GlassVisualState.SELECTED -> R.drawable.bg_circle_primary
            glassTier == AuroraGlassTier.GAMING_EXTREME -> R.drawable.bg_liquid_glass_solid
            else -> R.drawable.bg_circle_glass
        }
        AuroraPersonalizationRuntime.applyGlassBackground(
            view = this,
            bgRes = bg,
            radiusDp = null,
            applySpecularBorder = visualState == GlassVisualState.NORMAL && glassTier != AuroraGlassTier.GAMING_EXTREME,
            specularHighlight = false
        )
        val tintColor = when {
            visualState == GlassVisualState.ERROR -> ContextCompat.getColor(context, R.color.aurora_error_coral)
            visualState == GlassVisualState.DISABLED ->
                AuroraThemeColors.resolve(context, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
            visualState == GlassVisualState.SELECTED -> ContextCompat.getColor(context, R.color.aurora_soft_white)
            else -> AuroraThemeColors.resolve(context, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        }
        setColorFilter(tintColor)
        alpha = if (visualState == GlassVisualState.DISABLED) 0.5f else 1f
    }

    fun refreshPersonalization() {
        applyVisualState()
    }
}

/**
 * Reusable Liquid Glass pill chip / segmented tab item.
 */
open class GlassChip @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val iconView = ImageView(context)
    private val labelView = TextView(context)

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            field = value
            applyVisualState()
        }

    var visualState: GlassVisualState = GlassVisualState.NORMAL
        set(value) {
            field = value
            applyVisualState()
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        val minTouch = GlassMotion.dp(context, 48)
        minimumHeight = minTouch
        minimumWidth = minTouch
        val padH = GlassMotion.dp(context, 12)
        val padV = GlassMotion.dp(context, 8)
        setPadding(padH, padV, padH, padV)

        val iconSize = GlassMotion.dp(context, 16)
        iconView.layoutParams = LayoutParams(iconSize, iconSize).apply {
            marginEnd = GlassMotion.dp(context, 6)
        }
        iconView.visibility = View.GONE

        TextViewCompat.setTextAppearance(labelView, R.style.TextAppearance_Aurora_Caption)
        labelView.textSize = 13f
        labelView.isSingleLine = true
        labelView.ellipsize = android.text.TextUtils.TruncateAt.END

        addView(iconView)
        addView(labelView)

        if (attrs != null) {
            val ta = context.obtainStyledAttributes(attrs, R.styleable.AuroraGlassView)
            ta.getString(R.styleable.AuroraGlassView_glassText)?.let { labelView.text = it }
            val iconRes = ta.getResourceId(R.styleable.AuroraGlassView_glassIcon, 0)
            if (iconRes != 0) setIcon(iconRes)
            isSelected = ta.getBoolean(R.styleable.AuroraGlassView_glassSelected, false)
            ta.recycle()
        }

        GlassMotion.attachPressFeedback(this) { glassTier == AuroraGlassTier.PREMIUM }
        applyVisualState()
    }

    fun setLabel(text: CharSequence) {
        labelView.text = text
        contentDescription = text
    }

    fun getLabel(): CharSequence = labelView.text

    fun setIcon(@DrawableRes iconRes: Int) {
        if (iconRes == 0) {
            iconView.visibility = View.GONE
        } else {
            iconView.setImageResource(iconRes)
            iconView.visibility = View.VISIBLE
        }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        visualState = if (enabled) {
            if (isSelected) GlassVisualState.SELECTED else GlassVisualState.NORMAL
        } else {
            GlassVisualState.DISABLED
        }
    }

    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        if (isEnabled) {
            visualState = if (selected) GlassVisualState.SELECTED else GlassVisualState.NORMAL
        }
    }

    private var appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (appliedPersonalizationVersion != AuroraPersonalizationRuntime.personalizationVersion) {
            applyVisualState()
        }
    }

    private fun applyVisualState() {
        appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion
        val selected = visualState == GlassVisualState.SELECTED
        val bgRes = when {
            visualState == GlassVisualState.ERROR -> R.drawable.bg_glass_error
            visualState == GlassVisualState.DISABLED -> R.drawable.bg_glass_disabled
            selected -> R.drawable.bg_glass_selected
            glassTier == AuroraGlassTier.GAMING_EXTREME -> R.drawable.bg_liquid_glass_solid
            glassTier == AuroraGlassTier.GAMING_BALANCED -> R.drawable.bg_glass_balanced
            else -> R.drawable.bg_glass_button_secondary
        }
        AuroraPersonalizationRuntime.applyGlassBackground(
            view = this,
            bgRes = bgRes,
            radiusDp = AuroraPersonalizationRuntime.chipCornerRadiusDp(),
            applySpecularBorder = !selected &&
                glassTier != AuroraGlassTier.GAMING_EXTREME &&
                visualState == GlassVisualState.NORMAL,
            specularHighlight = false
        )
        val textColor = AuroraThemeColors.resolve(
            context,
            if (selected) R.attr.auroraColorTextPrimary else R.attr.auroraColorTextSecondary,
            if (selected) R.color.aurora_soft_white else R.color.aurora_muted_silver
        )
        labelView.setTextColor(textColor)
        labelView.setTypeface(
            labelView.typeface,
            if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
        )
        iconView.setColorFilter(
            AuroraThemeColors.resolve(
                context,
                if (selected) R.attr.auroraColorAccent else R.attr.auroraColorTextSecondary,
                if (selected) R.color.aurora_ice_cyan else R.color.aurora_muted_silver
            )
        )
        alpha = if (visualState == GlassVisualState.DISABLED) 0.5f else 1f
    }

    fun refreshPersonalization() {
        applyVisualState()
    }
}

open class GlassTab @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : GlassChip(context, attrs, defStyleAttr)

/**
 * Reusable Liquid Glass slider wrapping AppCompatSeekBar with clean state colors.
 */
open class GlassSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    init {
        minimumHeight = GlassMotion.dp(context, 48)
        val accent = AuroraThemeColors.resolve(context, R.attr.auroraColorAccent, R.color.aurora_electric_blue)
        progressTintList = ColorStateList.valueOf(accent)
        progressBackgroundTintList = ColorStateList.valueOf(
            AuroraThemeColors.resolve(context, R.attr.auroraColorBorder, R.color.aurora_glass_border)
        )
        thumbTintList = ColorStateList.valueOf(
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        )
    }

    fun applyAccentColor(colorRes: Int) {
        progressTintList = ColorStateList.valueOf(ContextCompat.getColor(context, colorRes))
    }

    fun applyDynamicTint(
        @ColorInt accentColor: Int,
        @ColorInt thumbColor: Int? = null,
        @ColorInt trackBgColor: Int? = null
    ) {
        progressTintList = ColorStateList.valueOf(accentColor)
        thumbColor?.let { thumbTintList = ColorStateList.valueOf(it) }
        trackBgColor?.let { progressBackgroundTintList = ColorStateList.valueOf(it) }
    }

    fun resetThemeTint() {
        val accent = AuroraThemeColors.resolve(context, R.attr.auroraColorAccent, R.color.aurora_electric_blue)
        progressTintList = ColorStateList.valueOf(accent)
        progressBackgroundTintList = ColorStateList.valueOf(
            AuroraThemeColors.resolve(context, R.attr.auroraColorBorder, R.color.aurora_glass_border)
        )
        thumbTintList = ColorStateList.valueOf(
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        )
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.45f
    }
}

/**
 * Reusable Liquid Glass toggle switch styled for Aurora dark/light glass panels.
 */
open class GlassSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : MaterialSwitch(context, attrs) {

    init {
        val accent = AuroraThemeColors.resolve(context, R.attr.auroraColorAccent, R.color.aurora_electric_blue)
        trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(
                accent,
                AuroraThemeColors.resolve(context, R.attr.auroraColorCardElevated, R.color.aurora_graphite_elevated)
            )
        )
        thumbTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.aurora_soft_white))
    }
}

/**
 * Floating iOS 26 Liquid Glass Navigation Bar container with progressive degradation.
 */
open class GlassNavigationBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            field = value
            refreshPersonalization()
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        refreshPersonalization()
    }

    private var appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (appliedPersonalizationVersion != AuroraPersonalizationRuntime.personalizationVersion) {
            refreshPersonalization()
        }
    }

    fun refreshPersonalization() {
        appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion
        val bgRes = when (glassTier) {
            AuroraGlassTier.PREMIUM -> R.drawable.bg_liquid_glass_nav
            AuroraGlassTier.GAMING_BALANCED -> R.drawable.bg_glass_balanced
            AuroraGlassTier.GAMING_EXTREME -> R.drawable.bg_liquid_glass_solid
        }
        AuroraPersonalizationRuntime.applyGlassBackground(
            view = this,
            bgRes = bgRes,
            radiusDp = AuroraPersonalizationRuntime.navCornerRadiusDp(),
            alphaScale = if (glassTier == AuroraGlassTier.PREMIUM) AuroraPersonalizationRuntime.glassSurfaceAlpha else null,
            applySpecularBorder = glassTier != AuroraGlassTier.GAMING_EXTREME,
            specularHighlight = glassTier == AuroraGlassTier.PREMIUM
        )
    }
}

/**
 * Floating Liquid Glass MiniPlayer container supporting swipe gestures and progressive glass tiers.
 */
open class GlassMiniPlayer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var glassTier: AuroraGlassTier = AuroraGlassTier.PREMIUM
        set(value) {
            field = value
            refreshPersonalization()
        }

    init {
        orientation = VERTICAL
        isClickable = true
        isFocusable = true
        refreshPersonalization()
    }

    private var appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (appliedPersonalizationVersion != AuroraPersonalizationRuntime.personalizationVersion) {
            refreshPersonalization()
        }
    }

    fun refreshPersonalization() {
        appliedPersonalizationVersion = AuroraPersonalizationRuntime.personalizationVersion
        val bgRes = when (glassTier) {
            AuroraGlassTier.PREMIUM -> R.drawable.bg_liquid_glass_card
            AuroraGlassTier.GAMING_BALANCED -> R.drawable.bg_glass_balanced
            AuroraGlassTier.GAMING_EXTREME -> R.drawable.bg_liquid_glass_solid
        }
        elevation = when (glassTier) {
            AuroraGlassTier.PREMIUM -> resources.getDimension(R.dimen.aurora_elevation_chrome)
            AuroraGlassTier.GAMING_BALANCED -> resources.getDimension(R.dimen.aurora_elevation_hero)
            AuroraGlassTier.GAMING_EXTREME -> resources.getDimension(R.dimen.aurora_elevation_flat)
        }
        AuroraPersonalizationRuntime.applyGlassBackground(
            view = this,
            bgRes = bgRes,
            radiusDp = AuroraPersonalizationRuntime.cardCornerRadiusDp(compact = false),
            alphaScale = if (glassTier == AuroraGlassTier.PREMIUM) AuroraPersonalizationRuntime.glassSurfaceAlpha else null,
            applySpecularBorder = glassTier != AuroraGlassTier.GAMING_EXTREME,
            specularHighlight = glassTier == AuroraGlassTier.PREMIUM
        )
    }
}

/**
 * Helper to create consistently styled Aurora Liquid Glass AlertDialogs.
 */
object GlassDialog {
    fun builder(context: Context): MaterialAlertDialogBuilder {
        return MaterialAlertDialogBuilder(context)
    }
}

/**
 * Base BottomSheetDialogFragment applying Aurora Liquid Glass sheet surface & dimmed backdrop.
 */
abstract class GlassSheet : BottomSheetDialogFragment() {

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setDimAmount(0.68f)
            findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.let { sheet ->
                sheet.setBackgroundResource(R.drawable.bg_glass_sheet)
                sheet.layoutParams?.width = ViewGroup.LayoutParams.MATCH_PARENT
            }
        }
        (dialog as? BottomSheetDialog)?.behavior?.apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.setBackgroundColor(Color.TRANSPARENT)
        val initialLeft = view.paddingLeft
        val initialTop = view.paddingTop
        val initialRight = view.paddingRight
        val initialBottom = view.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val sysBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            v.setPadding(initialLeft, initialTop, initialRight, initialBottom + sysBottom)
            insets
        }
        ViewCompat.requestApplyInsets(view)
    }
}
