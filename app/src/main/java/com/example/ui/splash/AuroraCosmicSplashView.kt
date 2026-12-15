package com.example.ui.splash

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Custom hardware-friendly Canvas view rendering Cosmic Dual-Depth Starfield,
 * Triple Aurora Borealis Curtains, Netflix-style prismatic entrance light beams,
 * orbiting cosmic particles, and warp exit streaks with zero per-frame allocations.
 */
class AuroraCosmicSplashView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private data class Star(
        val xFrac: Float,
        val yFrac: Float,
        val radiusPx: Float,
        val depth: Float,
        val phase: Float,
        val speed: Float
    )

    private data class Particle(
        val angle: Float,
        val distFrac: Float,
        val driftSpeed: Float,
        val radiusPx: Float,
        val colorIndex: Int,
        val phase: Float
    )

    private val density = context.resources.displayMetrics.density
    private val stars: Array<Star>
    private val particles: Array<Particle>

    private var accentColor: Int = Color.parseColor("#38BDF8")
    private var auroraGreen: Int = Color.parseColor("#10B981")
    private var auroraViolet: Int = Color.parseColor("#A78BFA")
    private var animPhase: Float = 0f
    private var entranceFraction: Float = 0f
    private var exitFraction: Float = 0f
    private var reducedEffects: Boolean = false

    private val ribbonPath = Path()
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ribbonPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val nebulaPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        strokeCap = Paint.Cap.ROUND
    }
    private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private var ribbonShaderPrimary: Shader? = null
    private var ribbonShaderSecondary: Shader? = null
    private var ribbonShaderTertiary: Shader? = null
    private var nebulaShader: Shader? = null
    private var cachedW = 0
    private var cachedH = 0

    private var loopAnimator: ValueAnimator? = null

    private val beamOffsets = floatArrayOf(-0.34f, -0.14f, 0f, 0.14f, 0.34f)
    private val beamColorIndices = intArrayOf(1, 0, 2, 0, 1)

    init {
        val rng = Random(202607L)
        stars = Array(58) { idx ->
            val depth = if (idx % 3 == 0) 1.35f else 0.72f
            Star(
                xFrac = rng.nextFloat(),
                yFrac = rng.nextFloat(),
                radiusPx = (0.75f + rng.nextFloat() * 1.45f) * depth * density,
                depth = depth,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                speed = 1.2f + rng.nextFloat() * 2.4f
            )
        }
        particles = Array(40) { idx ->
            Particle(
                angle = rng.nextFloat() * (2f * PI.toFloat()),
                distFrac = 0.06f + rng.nextFloat() * 0.46f,
                driftSpeed = 0.22f + rng.nextFloat() * 0.48f,
                radiusPx = (1.4f + rng.nextFloat() * 2.9f) * density,
                colorIndex = idx % 3,
                phase = rng.nextFloat() * (2f * PI.toFloat())
            )
        }
    }

    fun configurePalette(primaryAccent: Int, reduced: Boolean) {
        accentColor = primaryAccent
        reducedEffects = reduced
        cachedW = 0
        invalidate()
    }

    fun startChoreography(durationMs: Long) {
        stop()
        entranceFraction = 0f
        exitFraction = 0f
        loopAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs.coerceAtLeast(900L)
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                animPhase = f * (2f * PI.toFloat())
                entranceFraction = (f / 0.32f).coerceIn(0f, 1f)
                invalidate()
            }
            start()
        }
    }

    fun setExitBurst(progress: Float) {
        exitFraction = progress.coerceIn(0f, 1f)
        invalidate()
    }

    fun stop() {
        loopAnimator?.cancel()
        loopAnimator = null
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShaders(w, h)
    }

    private fun rebuildShaders(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        cachedW = w
        cachedH = h
        val cx = w * 0.5f
        val cy = h * 0.42f

        nebulaShader = RadialGradient(
            cx,
            cy,
            maxOf(w, h) * 0.68f,
            intArrayOf(
                withAlpha(accentColor, 112),
                withAlpha(auroraViolet, 74),
                withAlpha(auroraGreen, 38),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.34f, 0.66f, 1f),
            Shader.TileMode.CLAMP
        )

        ribbonShaderPrimary = LinearGradient(
            0f,
            h * 0.06f,
            w.toFloat(),
            h * 0.60f,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(auroraGreen, 134),
                withAlpha(accentColor, 152),
                withAlpha(auroraViolet, 108),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.22f, 0.52f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )

        ribbonShaderSecondary = LinearGradient(
            w.toFloat(),
            h * 0.14f,
            0f,
            h * 0.58f,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(auroraViolet, 122),
                withAlpha(accentColor, 126),
                withAlpha(auroraGreen, 96),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.24f, 0.54f, 0.80f, 1f),
            Shader.TileMode.CLAMP
        )

        ribbonShaderTertiary = LinearGradient(
            0f,
            h * 0.48f,
            w.toFloat(),
            h * 0.86f,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(accentColor, 82),
                withAlpha(auroraGreen, 94),
                withAlpha(auroraViolet, 72),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.26f, 0.50f, 0.76f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (cachedW != width || cachedH != height) {
            rebuildShaders(width, height)
        }

        val cx = w * 0.5f
        val cy = h * 0.43f
        val exitFade = 1f - exitFraction

        // 1. Deep Cosmic Nebula Core
        nebulaPaint.shader = nebulaShader
        nebulaPaint.alpha = (255 * (0.48f + 0.52f * entranceFraction) * exitFade).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, 0f, w, h, nebulaPaint)

        // 2. Flowing Multi-Layered Aurora Borealis Curtains
        if (!reducedEffects) {
            drawAuroraCurtain(
                canvas = canvas,
                w = w,
                baseY = h * 0.22f,
                amplitude = h * 0.095f,
                thickness = h * 0.21f,
                phaseShift = animPhase * 1.12f,
                shader = ribbonShaderPrimary,
                alphaScale = (0.32f + 0.68f * entranceFraction) * exitFade
            )
            drawAuroraCurtain(
                canvas = canvas,
                w = w,
                baseY = h * 0.33f,
                amplitude = h * 0.08f,
                thickness = h * 0.17f,
                phaseShift = -animPhase * 0.88f + 1.7f,
                shader = ribbonShaderSecondary,
                alphaScale = (0.28f + 0.64f * entranceFraction) * exitFade
            )
            drawAuroraCurtain(
                canvas = canvas,
                w = w,
                baseY = h * 0.63f,
                amplitude = h * 0.06f,
                thickness = h * 0.14f,
                phaseShift = animPhase * 0.74f + 3.1f,
                shader = ribbonShaderTertiary,
                alphaScale = (0.20f + 0.56f * entranceFraction) * exitFade
            )
        } else {
            drawAuroraCurtain(
                canvas = canvas,
                w = w,
                baseY = h * 0.28f,
                amplitude = h * 0.065f,
                thickness = h * 0.15f,
                phaseShift = animPhase * 0.9f,
                shader = ribbonShaderPrimary,
                alphaScale = (0.28f + 0.52f * entranceFraction) * exitFade
            )
        }

        // 3. Netflix-inspired Spectral Light-Beam Convergence + Harmonic Ring Entrance
        if (entranceFraction < 1f) {
            val sweepAlpha = ((1f - entranceFraction) * 205f).toInt().coerceIn(0, 210)
            val ribbonSpread = w * (0.03f + entranceFraction * 0.44f)
            for (i in beamOffsets.indices) {
                val baseColor = when (beamColorIndices[i]) {
                    0 -> accentColor
                    1 -> auroraGreen
                    else -> auroraViolet
                }
                beamPaint.color = withAlpha(baseColor, sweepAlpha)
                val xCenter = cx + beamOffsets[i] * ribbonSpread
                val barW = (6f + 14f * (1f - entranceFraction)) * density
                canvas.drawRect(
                    xCenter - barW * 0.5f,
                    h * 0.06f * entranceFraction,
                    xCenter + barW * 0.5f,
                    h - h * 0.06f * entranceFraction,
                    beamPaint
                )
            }
            ringPaint.color = withAlpha(accentColor, (sweepAlpha * 0.88f).toInt())
            ringPaint.strokeWidth = (3.4f - 1.6f * entranceFraction) * density
            canvas.drawCircle(cx, cy, maxOf(w, h) * 0.48f * entranceFraction, ringPaint)
        }

        // 4. Cosmic Warp Shockwave on Exit
        if (exitFraction > 0.01f) {
            val burstAlpha = ((1f - exitFraction) * 220f).toInt().coerceIn(0, 225)
            ringPaint.color = withAlpha(accentColor, burstAlpha)
            ringPaint.strokeWidth = (4.4f * (1f - exitFraction * 0.55f)) * density
            canvas.drawCircle(cx, cy, maxOf(w, h) * (0.12f + 0.62f * exitFraction), ringPaint)

            ringPaint.color = withAlpha(auroraViolet, (burstAlpha * 0.65f).toInt())
            ringPaint.strokeWidth = (2.6f * (1f - exitFraction * 0.5f)) * density
            canvas.drawCircle(cx, cy, maxOf(w, h) * (0.08f + 0.44f * exitFraction), ringPaint)
        }

        // 5. Dual-Depth Cosmic Starfield with Warp Streaks
        val starCount = if (reducedEffects) 22 else stars.size
        for (i in 0 until starCount) {
            val s = stars[i]
            val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(animPhase * s.speed + s.phase))
            val parallaxX = sin(animPhase * 0.5f + s.phase) * 4f * density * s.depth
            val warpScale = 1f + exitFraction * 0.42f * s.depth
            val baseX = s.xFrac * w + parallaxX
            val baseY = s.yFrac * h
            val px = cx + (baseX - cx) * warpScale
            val py = cy + (baseY - cy) * warpScale

            starPaint.color = Color.WHITE
            starPaint.alpha = (twinkle * 220f * entranceFraction * exitFade).toInt().coerceIn(0, 255)
            if (exitFraction > 0.06f && !reducedEffects) {
                val prevWarp = 1f + (exitFraction - 0.06f) * 0.42f * s.depth
                val sx = cx + (baseX - cx) * prevWarp
                val sy = cy + (baseY - cy) * prevWarp
                starPaint.strokeWidth = s.radiusPx * 1.4f
                canvas.drawLine(sx, sy, px, py, starPaint)
            } else {
                canvas.drawCircle(px, py, s.radiusPx, starPaint)
            }
        }

        // 6. Drifting & Orbiting Luminous Aurora Particles
        val pCount = if (reducedEffects) 14 else particles.size
        val baseDim = minOf(w, h)
        for (i in 0 until pCount) {
            val p = particles[i]
            val orbitAngle = p.angle + animPhase * p.driftSpeed * 0.44f
            val radialPulse = p.distFrac + 0.035f * sin(animPhase * 1.6f + p.phase) + exitFraction * 0.58f
            val dist = baseDim * radialPulse
            val px = cx + cos(orbitAngle) * dist
            val py = cy + sin(orbitAngle) * dist * 0.88f

            val baseColor = when (p.colorIndex) {
                0 -> accentColor
                1 -> auroraGreen
                else -> auroraViolet
            }
            val pAlpha = (0.48f + 0.52f * sin(animPhase * 2.1f + p.phase).coerceAtLeast(0f)) *
                entranceFraction * exitFade

            particlePaint.color = baseColor
            particlePaint.alpha = (pAlpha * 76f).toInt().coerceIn(0, 128)
            canvas.drawCircle(px, py, p.radiusPx * 2.6f, particlePaint)

            particlePaint.alpha = (pAlpha * 240f).toInt().coerceIn(0, 255)
            canvas.drawCircle(px, py, p.radiusPx, particlePaint)
        }
    }

    private fun drawAuroraCurtain(
        canvas: Canvas,
        w: Float,
        baseY: Float,
        amplitude: Float,
        thickness: Float,
        phaseShift: Float,
        shader: Shader?,
        alphaScale: Float
    ) {
        if (shader == null || alphaScale <= 0.01f) return
        ribbonPath.reset()
        val y0 = baseY + sin(phaseShift) * amplitude * 0.45f
        val yMid1 = baseY - cos(phaseShift * 1.15f) * amplitude
        val yMid2 = baseY + sin(phaseShift * 0.9f + 1.2f) * amplitude
        val yEnd = baseY - sin(phaseShift + 2.1f) * amplitude * 0.5f

        ribbonPath.moveTo(-w * 0.08f, y0)
        ribbonPath.cubicTo(w * 0.25f, yMid1, w * 0.65f, yMid2, w * 1.08f, yEnd)
        ribbonPath.lineTo(w * 1.08f, yEnd + thickness)
        ribbonPath.cubicTo(
            w * 0.65f,
            yMid2 + thickness * 0.92f,
            w * 0.25f,
            yMid1 + thickness * 1.08f,
            -w * 0.08f,
            y0 + thickness
        )
        ribbonPath.close()

        ribbonPaint.shader = shader
        ribbonPaint.alpha = (alphaScale * 228f).toInt().coerceIn(0, 240)
        canvas.drawPath(ribbonPath, ribbonPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }
}
