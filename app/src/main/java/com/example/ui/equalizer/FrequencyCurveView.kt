package com.example.ui.equalizer

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.example.R
import com.example.ui.common.AuroraThemeColors

/**
 * Lightweight event-driven Canvas view showing the active 5-band Equalizer response curve.
 * Only redraws when [updateCurve] is invoked (zero background render loops).
 */
class FrequencyCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var levelsMb: List<Int> = listOf(0, 0, 0, 0, 0)
    private var minMb: Int = -1500
    private var maxMb: Int = 1500
    private var isDspActive: Boolean = false

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AuroraThemeColors.resolve(context, R.attr.auroraColorBorderSubtle, R.color.aurora_glass_border_subtle)
        strokeWidth = 1.5f
        style = Paint.Style.STROKE
    }

    private val zeroLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AuroraThemeColors.resolve(context, R.attr.auroraColorBorder, R.color.aurora_glass_border)
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }

    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = AuroraThemeColors.resolve(context, R.attr.auroraColorAccent, R.color.aurora_ice_cyan)
        strokeWidth = 5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val curvePath = Path()
    private val fillPath = Path()
    private var pointsX = FloatArray(16)
    private var pointsY = FloatArray(16)

    fun updateCurve(
        bandLevelsMb: List<Int>,
        minLevelMb: Int,
        maxLevelMb: Int,
        enabled: Boolean
    ) {
        levelsMb = if (bandLevelsMb.isEmpty()) listOf(0, 0, 0, 0, 0) else bandLevelsMb
        if (levelsMb.size > pointsX.size) {
            pointsX = FloatArray(levelsMb.size)
            pointsY = FloatArray(levelsMb.size)
        }
        minMb = minLevelMb
        maxMb = maxLevelMb.coerceAtLeast(minLevelMb + 1)
        isDspActive = enabled
        curvePaint.color = if (enabled) {
            AuroraThemeColors.resolve(context, R.attr.auroraColorAccent, R.color.aurora_ice_cyan)
        } else {
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (h > 0) {
            fillPaint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                AuroraThemeColors.resolve(context, R.attr.auroraColorPillActiveTop, R.color.aurora_glass_selected_top),
                0x00000000,
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padH = paddingLeft.toFloat().coerceAtLeast(16f)
        val padV = paddingTop.toFloat().coerceAtLeast(14f)
        val drawW = (w - padH * 2).coerceAtLeast(1f)
        val drawH = (h - padV * 2).coerceAtLeast(1f)
        val centerY = padV + drawH / 2f

        // Grid reference lines (-max, 0dB, +max)
        canvas.drawLine(padH, padV, w - padH, padV, gridPaint)
        canvas.drawLine(padH, centerY, w - padH, centerY, zeroLinePaint)
        canvas.drawLine(padH, h - padV, w - padH, h - padV, gridPaint)

        val count = levelsMb.size.coerceAtMost(pointsX.size)
        if (count <= 0) return
        val stepX = if (count > 1) drawW / (count - 1) else drawW
        val span = (maxMb - minMb).toFloat().coerceAtLeast(1f)

        for (i in 0 until count) {
            pointsX[i] = padH + i * stepX
            val normalized = ((levelsMb[i] - minMb) / span).coerceIn(0f, 1f)
            pointsY[i] = (padV + drawH) - normalized * drawH
        }

        curvePath.reset()
        fillPath.reset()
        curvePath.moveTo(pointsX[0], pointsY[0])
        fillPath.moveTo(pointsX[0], h - padV)
        fillPath.lineTo(pointsX[0], pointsY[0])

        for (i in 0 until count - 1) {
            val midX = (pointsX[i] + pointsX[i + 1]) / 2f
            curvePath.cubicTo(midX, pointsY[i], midX, pointsY[i + 1], pointsX[i + 1], pointsY[i + 1])
            fillPath.cubicTo(midX, pointsY[i], midX, pointsY[i + 1], pointsX[i + 1], pointsY[i + 1])
        }

        fillPath.lineTo(pointsX[count - 1], h - padV)
        fillPath.close()

        if (isDspActive) {
            canvas.drawPath(fillPath, fillPaint)
        }
        canvas.drawPath(curvePath, curvePaint)

        dotPaint.color = if (isDspActive) {
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextPrimary, R.color.aurora_soft_white)
        } else {
            AuroraThemeColors.resolve(context, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
        }
        for (i in 0 until count) {
            canvas.drawCircle(pointsX[i], pointsY[i], if (isDspActive) 7f else 5f, dotPaint)
        }
    }
}
