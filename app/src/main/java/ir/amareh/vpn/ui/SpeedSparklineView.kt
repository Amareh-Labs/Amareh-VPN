package ir.amareh.vpn.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/**
 * Dual smooth live throughput sparkline (Download + Upload) inspired by TradePulse charts.
 */
class SpeedSparklineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var rxSamples: List<Float> = emptyList()
    private var txSamples: List<Float> = emptyList()

    private var rxColor = Color.parseColor("#BED754")
    private var txColor = Color.parseColor("#E3651D")
    private var gridColor = Color.parseColor("#2AFFFFFF")

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val linePath = Path()
    private val fillPath = Path()

    fun applyPalette(p: ThemePalette) {
        rxColor = p.connected
        txColor = p.accent
        gridColor = Color.argb(30, Color.red(p.textSecondary), Color.green(p.textSecondary), Color.blue(p.textSecondary))
        invalidate()
    }

    fun setSamples(rx: List<Float>, tx: List<Float>) {
        rxSamples = rx
        txSamples = tx
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return
        val density = resources.displayMetrics.density

        // Subtle baseline & midpoint guides
        gridPaint.color = gridColor
        gridPaint.strokeWidth = 1f * density
        canvas.drawLine(0f, h * 0.5f, w, h * 0.5f, gridPaint)
        canvas.drawLine(0f, h - 2f * density, w, h - 2f * density, gridPaint)

        val padTop = 6f * density
        val padBottom = 4f * density
        val usableH = (h - padTop - padBottom).coerceAtLeast(4f)
        val maxVal = max(
            1024f,
            max(rxSamples.maxOrNull() ?: 0f, txSamples.maxOrNull() ?: 0f) * 1.18f
        )

        drawSeries(canvas, txSamples, txColor, w, h - padBottom, padTop, usableH, maxVal, 1.8f * density, 38)
        drawSeries(canvas, rxSamples, rxColor, w, h - padBottom, padTop, usableH, maxVal, 2.3f * density, 65)
    }

    private fun drawSeries(
        canvas: Canvas,
        data: List<Float>,
        color: Int,
        w: Float,
        baselineY: Float,
        padTop: Float,
        usableH: Float,
        maxVal: Float,
        strokePx: Float,
        fillAlpha: Int
    ) {
        if (data.size < 2) {
            linePaint.color = Color.argb(60, Color.red(color), Color.green(color), Color.blue(color))
            linePaint.strokeWidth = strokePx
            canvas.drawLine(0f, baselineY, w, baselineY, linePaint)
            return
        }
        linePath.reset()
        fillPath.reset()
        val stepX = w / (data.size - 1).coerceAtLeast(1)
        for (i in data.indices) {
            val x = i * stepX
            val norm = (data[i] / maxVal).coerceIn(0f, 1f)
            val y = baselineY - norm * usableH
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, baselineY)
                fillPath.lineTo(x, y)
            } else {
                val prevX = (i - 1) * stepX
                val prevNorm = (data[i - 1] / maxVal).coerceIn(0f, 1f)
                val prevY = baselineY - prevNorm * usableH
                val midX = (prevX + x) * 0.5f
                linePath.cubicTo(midX, prevY, midX, y, x, y)
                fillPath.cubicTo(midX, prevY, midX, y, x, y)
            }
        }
        fillPath.lineTo(w, baselineY)
        fillPath.close()

        fillPaint.shader = LinearGradient(
            0f, padTop, 0f, baselineY,
            Color.argb(fillAlpha, Color.red(color), Color.green(color), Color.blue(color)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, fillPaint)

        linePaint.color = color
        linePaint.strokeWidth = strokePx
        canvas.drawPath(linePath, linePaint)
    }
}
