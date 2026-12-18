package com.example.ui.stats

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.example.R
import com.example.stats.DailyActivityPoint
import com.example.ui.common.AuroraThemeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ultra-lightweight event-driven Canvas bar chart for daily offline listening activity.
 * Zero third-party charting libraries, zero background render loops.
 */
class DailyActivityChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var points: List<DailyActivityPoint> = emptyList()
    private val barRect = RectF()
    private val dateFmt = SimpleDateFormat("dd/MM", Locale("es"))

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    fun submitPoints(newPoints: List<DailyActivityPoint>) {
        // Keep last 14 buckets visually crisp on compact screens (Galaxy A10)
        points = newPoints.takeLast(14)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || points.isEmpty()) return

        val density = resources.displayMetrics.density
        val padH = 12f * density
        val padTop = 10f * density
        val labelSpace = 20f * density
        val chartBottom = (h - labelSpace).coerceAtLeast(padTop + 1f)
        val chartHeight = (chartBottom - padTop).coerceAtLeast(1f)
        val usableW = (w - padH * 2f).coerceAtLeast(1f)

        baselinePaint.color = AuroraThemeColors.resolve(context, R.attr.auroraColorBorderSubtle, R.color.aurora_glass_border_subtle)
        barPaint.color = AuroraThemeColors.resolve(context, R.attr.auroraColorAccent, R.color.aurora_ice_cyan)
        labelPaint.color = AuroraThemeColors.resolve(context, R.attr.auroraColorTextSecondary, R.color.aurora_muted_silver)
        labelPaint.textSize = 10.5f * resources.displayMetrics.scaledDensity

        canvas.drawLine(padH, chartBottom, w - padH, chartBottom, baselinePaint)

        val useTimeMetric = points.any { it.listenedMs > 0L }
        val maxVal = points.maxOf { if (useTimeMetric) it.listenedMs else it.startedCount.toLong() }.coerceAtLeast(1L)

        val count = points.size
        val slotW = usableW / count
        val barW = (slotW * 0.62f).coerceIn(4f * density, 26f * density)
        val radius = 4f * density
        val labelStride = when {
            count <= 7 -> 1
            count <= 10 -> 2
            else -> 3
        }

        points.forEachIndexed { idx, pt ->
            val value = if (useTimeMetric) pt.listenedMs else pt.startedCount.toLong()
            val ratio = (value.toFloat() / maxVal.toFloat()).coerceIn(0f, 1f)
            val barH = if (value > 0L) (ratio * chartHeight).coerceAtLeast(4f * density) else 2f * density
            val cx = padH + slotW * idx + slotW / 2f
            barRect.set(cx - barW / 2f, chartBottom - barH, cx + barW / 2f, chartBottom)
            barPaint.alpha = if (value > 0L) 235 else 64
            canvas.drawRoundRect(barRect, radius, radius, barPaint)

            if (idx % labelStride == 0 || idx == count - 1) {
                val label = dateFmt.format(Date(pt.dayEpoch * 86_400_000L))
                canvas.drawText(label, cx, h - 4f * density, labelPaint)
            }
        }
    }
}
