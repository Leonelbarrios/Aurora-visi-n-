package com.example.ui.splash

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import com.example.R
import com.example.domain.model.AuroraSplashStyle
import com.example.gaming.AuroraEngineMode
import com.example.ui.common.AuroraThemeColors

/**
 * Animated Cosmic Aurora Borealis & Liquid Glass launch choreography for Aurora Music Player.
 * Adapts cleanly to AuroraEngineMode, AuroraSplashStyle, and Galaxy A10 low-RAM constraints.
 */
class AuroraSplashController {

    private var activeAnimators: AnimatorSet? = null
    private var exitAnimator: ValueAnimator? = null
    private var dismissRunnable: Runnable? = null
    private var isDismissed = false

    fun start(
        overlay: View,
        logoCard: View,
        outerHalo: View,
        innerHalo: View,
        titleView: View,
        subtitleView: View,
        bars: List<View>,
        mode: AuroraEngineMode,
        splashStyle: AuroraSplashStyle = AuroraSplashStyle.COSMIC_AURORA,
        cosmicCanvas: AuroraCosmicSplashView? = null,
        hintView: View? = null,
        onComplete: () -> Unit
    ) {
        cancel(overlay)

        if (mode == AuroraEngineMode.GAMING_EXTREME || splashStyle == AuroraSplashStyle.INSTANT) {
            cosmicCanvas?.stop()
            overlay.visibility = View.GONE
            isDismissed = true
            onComplete()
            return
        }

        isDismissed = false
        cosmicCanvas?.setExitBurst(0f)
        overlay.visibility = View.VISIBLE
        overlay.alpha = 1f
        overlay.scaleX = 1f
        overlay.scaleY = 1f

        val isBalanced = mode == AuroraEngineMode.GAMING_BALANCED || splashStyle == AuroraSplashStyle.MINIMAL_GLOW
        val holdMs = if (isBalanced) 1_300L else 2_850L
        val durationScale = if (isBalanced) 0.58f else 1.0f

        cosmicCanvas?.let { canvas ->
            val accent = AuroraThemeColors.resolve(overlay.context, R.attr.auroraColorAccent, R.color.aurora_ice_cyan)
            canvas.configurePalette(primaryAccent = accent, reduced = isBalanced)
            canvas.startChoreography(holdMs + 520L)
        }

        logoCard.alpha = 0f
        logoCard.scaleX = 0.52f
        logoCard.scaleY = 0.52f
        logoCard.rotation = -8f

        outerHalo.alpha = 0f
        outerHalo.scaleX = 0.60f
        outerHalo.scaleY = 0.60f

        innerHalo.alpha = 0f
        innerHalo.scaleX = 0.70f
        innerHalo.scaleY = 0.70f

        titleView.alpha = 0f
        titleView.translationY = 38f
        titleView.scaleX = 0.92f
        titleView.scaleY = 0.92f

        subtitleView.alpha = 0f
        subtitleView.translationY = 24f

        hintView?.alpha = 0f

        // Netflix-style delayed luminous center reveal after cosmic beam ignition
        val logoDelay = (220 * durationScale).toLong()
        val logoIn = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(logoCard, View.ALPHA, 0f, 1f),
                ObjectAnimator.ofFloat(logoCard, View.SCALE_X, 0.52f, 1.04f, 1f),
                ObjectAnimator.ofFloat(logoCard, View.SCALE_Y, 0.52f, 1.04f, 1f),
                ObjectAnimator.ofFloat(logoCard, View.ROTATION, -8f, 0f)
            )
            startDelay = logoDelay
            duration = (680 * durationScale).toLong()
            interpolator = OvershootInterpolator(1.15f)
        }

        val halosIn = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(outerHalo, View.ALPHA, 0f, 0.95f),
                ObjectAnimator.ofFloat(outerHalo, View.SCALE_X, 0.60f, 1.08f),
                ObjectAnimator.ofFloat(outerHalo, View.SCALE_Y, 0.60f, 1.08f),
                ObjectAnimator.ofFloat(innerHalo, View.ALPHA, 0f, 0.90f),
                ObjectAnimator.ofFloat(innerHalo, View.SCALE_X, 0.70f, 1f),
                ObjectAnimator.ofFloat(innerHalo, View.SCALE_Y, 0.70f, 1f)
            )
            startDelay = (140 * durationScale).toLong()
            duration = (720 * durationScale).toLong()
            interpolator = DecelerateInterpolator()
        }

        val outerSpin = ObjectAnimator.ofFloat(outerHalo, View.ROTATION, 0f, 360f).apply {
            duration = 6_400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }

        val innerSpin = ObjectAnimator.ofFloat(innerHalo, View.ROTATION, 0f, -360f).apply {
            duration = 4_200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }

        val textIn = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(titleView, View.ALPHA, 0f, 1f),
                ObjectAnimator.ofFloat(titleView, View.TRANSLATION_Y, 38f, 0f),
                ObjectAnimator.ofFloat(titleView, View.SCALE_X, 0.92f, 1f),
                ObjectAnimator.ofFloat(titleView, View.SCALE_Y, 0.92f, 1f),
                ObjectAnimator.ofFloat(subtitleView, View.ALPHA, 0f, 1f),
                ObjectAnimator.ofFloat(subtitleView, View.TRANSLATION_Y, 24f, 0f)
            )
            startDelay = (460 * durationScale).toLong()
            duration = (580 * durationScale).toLong()
            interpolator = DecelerateInterpolator()
        }

        val barAnimators = bars.mapIndexed { idx, bar ->
            ObjectAnimator.ofFloat(bar, View.SCALE_Y, 0.42f, 1.55f, 0.55f).apply {
                duration = 700L
                startDelay = (500 * durationScale).toLong() + idx * 100L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = DecelerateInterpolator()
            }
        }

        val allAnims = mutableListOf<Animator>(logoIn, halosIn, textIn, outerSpin, innerSpin).apply {
            addAll(barAnimators)
            if (hintView != null) {
                add(
                    ObjectAnimator.ofFloat(hintView, View.ALPHA, 0f, 0.72f).apply {
                        startDelay = (1050 * durationScale).toLong()
                        duration = 420L
                    }
                )
            }
        }

        val master = AnimatorSet().apply { playTogether(allAnims) }
        activeAnimators = master
        master.start()

        val dismissAction = Runnable {
            dismiss(overlay, cosmicCanvas, onComplete)
        }
        dismissRunnable = dismissAction
        overlay.setOnClickListener { dismiss(overlay, cosmicCanvas, onComplete) }
        overlay.postDelayed(dismissAction, holdMs)
    }

    fun dismiss(
        overlay: View,
        cosmicCanvas: AuroraCosmicSplashView? = null,
        onComplete: () -> Unit = {}
    ) {
        if (isDismissed) return
        isDismissed = true
        dismissRunnable?.let { overlay.removeCallbacks(it) }
        dismissRunnable = null
        overlay.setOnClickListener(null)

        exitAnimator?.cancel()
        val burstAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                cosmicCanvas?.setExitBurst(anim.animatedValue as Float)
            }
            start()
        }
        exitAnimator = burstAnim

        overlay.animate()
            .alpha(0f)
            .scaleX(1.10f)
            .scaleY(1.10f)
            .setDuration(420L)
            .setInterpolator(DecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    burstAnim.cancel()
                    if (exitAnimator === burstAnim) exitAnimator = null
                    cosmicCanvas?.stop()
                    activeAnimators?.cancel()
                    activeAnimators = null
                    overlay.visibility = View.GONE
                    overlay.alpha = 1f
                    overlay.scaleX = 1f
                    overlay.scaleY = 1f
                    onComplete()
                }
            })
            .start()
    }

    fun cancel(overlay: View?) {
        dismissRunnable?.let { overlay?.removeCallbacks(it) }
        dismissRunnable = null
        exitAnimator?.cancel()
        exitAnimator = null
        overlay?.animate()?.setListener(null)?.cancel()
        activeAnimators?.cancel()
        activeAnimators = null
    }
}
