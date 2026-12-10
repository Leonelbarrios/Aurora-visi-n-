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
import com.example.gaming.AuroraEngineMode

/**
 * Animated Liquid Glass launch choreography for Aurora Visión.
 * Zero extra Activity overhead; adapts duration cleanly to AuroraEngineMode and Galaxy A10 2 GB RAM.
 */
class AuroraSplashController {

    private var activeAnimators: AnimatorSet? = null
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
        onComplete: () -> Unit
    ) {
        if (mode == AuroraEngineMode.GAMING_EXTREME) {
            overlay.visibility = View.GONE
            isDismissed = true
            onComplete()
            return
        }

        isDismissed = false
        overlay.visibility = View.VISIBLE
        overlay.alpha = 1f
        overlay.scaleX = 1f
        overlay.scaleY = 1f

        logoCard.alpha = 0f
        logoCard.scaleX = 0.68f
        logoCard.scaleY = 0.68f

        outerHalo.alpha = 0f
        outerHalo.scaleX = 0.72f
        outerHalo.scaleY = 0.72f

        innerHalo.alpha = 0f
        innerHalo.scaleX = 0.78f
        innerHalo.scaleY = 0.78f

        titleView.alpha = 0f
        titleView.translationY = 28f
        subtitleView.alpha = 0f
        subtitleView.translationY = 20f

        val isBalanced = mode == AuroraEngineMode.GAMING_BALANCED
        val durationScale = if (isBalanced) 0.55f else 1.0f

        val logoIn = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(logoCard, View.ALPHA, 0f, 1f),
                ObjectAnimator.ofFloat(logoCard, View.SCALE_X, 0.68f, 1f),
                ObjectAnimator.ofFloat(logoCard, View.SCALE_Y, 0.68f, 1f)
            )
            duration = (520 * durationScale).toLong()
            interpolator = OvershootInterpolator(1.25f)
        }

        val halosIn = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(outerHalo, View.ALPHA, 0f, 0.9f),
                ObjectAnimator.ofFloat(outerHalo, View.SCALE_X, 0.72f, 1.04f),
                ObjectAnimator.ofFloat(outerHalo, View.SCALE_Y, 0.72f, 1.04f),
                ObjectAnimator.ofFloat(innerHalo, View.ALPHA, 0f, 0.85f),
                ObjectAnimator.ofFloat(innerHalo, View.SCALE_X, 0.78f, 1f),
                ObjectAnimator.ofFloat(innerHalo, View.SCALE_Y, 0.78f, 1f)
            )
            duration = (620 * durationScale).toLong()
            interpolator = DecelerateInterpolator()
        }

        val outerSpin = ObjectAnimator.ofFloat(outerHalo, View.ROTATION, 0f, 360f).apply {
            duration = 6_000L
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
                ObjectAnimator.ofFloat(titleView, View.TRANSLATION_Y, 28f, 0f),
                ObjectAnimator.ofFloat(subtitleView, View.ALPHA, 0f, 1f),
                ObjectAnimator.ofFloat(subtitleView, View.TRANSLATION_Y, 20f, 0f)
            )
            startDelay = (140 * durationScale).toLong()
            duration = (460 * durationScale).toLong()
            interpolator = DecelerateInterpolator()
        }

        val barAnimators = bars.mapIndexed { idx, bar ->
            ObjectAnimator.ofFloat(bar, View.SCALE_Y, 0.42f, 1.4f, 0.55f).apply {
                duration = 720L
                startDelay = idx * 110L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = DecelerateInterpolator()
            }
        }

        val master = AnimatorSet().apply {
            playTogether(listOf(logoIn, halosIn, textIn, outerSpin, innerSpin) + barAnimators)
        }
        activeAnimators = master
        master.start()

        val dismissAction = Runnable {
            dismiss(overlay, onComplete)
        }
        dismissRunnable = dismissAction
        overlay.setOnClickListener { dismiss(overlay, onComplete) }
        val holdMs = if (isBalanced) 580L else 1150L
        overlay.postDelayed(dismissAction, holdMs)
    }

    fun dismiss(overlay: View, onComplete: () -> Unit = {}) {
        if (isDismissed) return
        isDismissed = true
        dismissRunnable?.let { overlay.removeCallbacks(it) }
        dismissRunnable = null
        overlay.setOnClickListener(null)

        overlay.animate()
            .alpha(0f)
            .scaleX(1.04f)
            .scaleY(1.04f)
            .setDuration(260L)
            .setInterpolator(DecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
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
        overlay?.animate()?.cancel()
        activeAnimators?.cancel()
        activeAnimators = null
    }
}
