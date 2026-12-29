package ir.amareh.vpn.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Custom animated VPN Hero Power Core inspired by FastDrop's RadarPulseView.
 * Renders radiating rings, rotating handshake arc, ambient glow, and central shield-power glyph.
 */
class VpnShieldPulseView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class VisualState { IDLE, CONNECTING, CONNECTED, ERROR }

    private var state: VisualState = VisualState.IDLE
    private var phase = 0f
    private var pressScale = 1f

    private var accentColor = Color.parseColor("#E3651D")
    private var accentDeepColor = Color.parseColor("#750E21")
    private var connectedColor = Color.parseColor("#BED754")
    private var dangerColor = Color.parseColor("#F87171")
    private var coreBgColor = Color.parseColor("#211A1B")

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val outerTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 7f
    }
    private val coreFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val coreStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 9f
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        strokeCap = Paint.Cap.ROUND
    }

    private val arcRect = RectF()
    private val powerArcRect = RectF()
    private val shieldPath = Path()

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2800L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun applyPalette(p: ThemePalette) {
        accentColor = p.accent
        accentDeepColor = p.accentDeep
        connectedColor = p.connected
        dangerColor = p.danger
        coreBgColor = p.card
        rebuildShader()
        invalidate()
    }

    fun setVisualState(newState: VisualState) {
        if (state == newState) return
        state = newState
        animator.duration = when (newState) {
            VisualState.CONNECTING -> 1350L
            VisualState.CONNECTED -> 2600L
            VisualState.IDLE -> 3400L
            VisualState.ERROR -> 2200L
        }
        rebuildShader()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animate().scaleX(0.94f).scaleY(0.94f).setDuration(90L).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildShader()
    }

    private fun activeColor(): Int = when (state) {
        VisualState.CONNECTED -> connectedColor
        VisualState.ERROR -> dangerColor
        VisualState.CONNECTING, VisualState.IDLE -> accentColor
    }

    private fun rebuildShader() {
        if (width == 0 || height == 0) return
        val cx = width / 2f
        val cy = height / 2f
        val maxR = (min(width, height) / 2f).coerceAtLeast(10f)
        val main = activeColor()
        val glowCenter = if (state == VisualState.CONNECTED) {
            Color.argb(110, Color.red(main), Color.green(main), Color.blue(main))
        } else {
            Color.argb(105, Color.red(accentDeepColor), Color.green(accentDeepColor), Color.blue(accentDeepColor))
        }
        val glowMid = Color.argb(42, Color.red(main), Color.green(main), Color.blue(main))
        glowPaint.shader = RadialGradient(
            cx, cy, maxR,
            intArrayOf(glowCenter, glowMid, Color.TRANSPARENT),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP
        )
        coreFillPaint.shader = RadialGradient(
            cx, cy - maxR * 0.12f, maxR * 0.52f,
            intArrayOf(blend(coreBgColor, main, 0.22f), coreBgColor),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        val inv = 1f - ratio
        return Color.rgb(
            (Color.red(a) * inv + Color.red(b) * ratio).toInt(),
            (Color.green(a) * inv + Color.green(b) * ratio).toInt(),
            (Color.blue(a) * inv + Color.blue(b) * ratio).toInt()
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxR = min(cx, cy) - 10f
        val coreR = maxR * 0.44f
        val main = activeColor()
        val density = resources.displayMetrics.density

        // Ambient radial aura
        canvas.drawCircle(cx, cy, maxR, glowPaint)

        // Subtle radar tick marks around perimeter
        val tickInner = maxR * 0.87f
        val tickOuter = maxR * 0.92f
        tickPaint.strokeWidth = 1.5f * density
        for (i in 0 until 24) {
            val angle = Math.toRadians(i * 15.0)
            tickPaint.color = main
            tickPaint.alpha = if (i % 6 == 0) 115 else 42
            canvas.drawLine(
                cx + (cos(angle) * tickInner).toFloat(),
                cy + (sin(angle) * tickInner).toFloat(),
                cx + (cos(angle) * tickOuter).toFloat(),
                cy + (sin(angle) * tickOuter).toFloat(),
                tickPaint
            )
        }

        // Expanding radar pulse rings
        val ringCount = if (state == VisualState.CONNECTED || state == VisualState.CONNECTING) 3 else 2
        ringPaint.strokeWidth = 2.0f * density
        for (i in 0 until ringCount) {
            val t = (phase + i.toFloat() / ringCount) % 1f
            val r = coreR + (maxR * 0.88f - coreR) * t
            val maxAlpha = when (state) {
                VisualState.CONNECTED -> 185f
                VisualState.CONNECTING -> 160f
                VisualState.ERROR -> 140f
                VisualState.IDLE -> 95f
            }
            val alpha = (maxAlpha * (1f - t).pow(1.45f)).toInt().coerceIn(0, 255)
            ringPaint.color = if (state == VisualState.CONNECTED && i == 1) accentColor else main
            ringPaint.alpha = alpha
            canvas.drawCircle(cx, cy, r, ringPaint)
        }

        // Crisp track ring surrounding button
        val arcR = coreR + 12f * density
        arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR)
        outerTrackPaint.color = main
        outerTrackPaint.alpha = 55
        outerTrackPaint.strokeWidth = 2.2f * density
        canvas.drawOval(arcRect, outerTrackPaint)

        // Rotating sweep arc for Connecting / Glowing ring for Connected
        arcPaint.strokeWidth = 3.6f * density
        when (state) {
            VisualState.CONNECTING -> {
                arcPaint.color = main
                arcPaint.alpha = 255
                val startDeg = phase * 360f
                canvas.drawArc(arcRect, startDeg, 110f, false, arcPaint)
                arcPaint.alpha = 110
                canvas.drawArc(arcRect, startDeg + 180f, 55f, false, arcPaint)
            }
            VisualState.CONNECTED -> {
                val breathe = (0.72f + 0.28f * sin(phase * 2f * Math.PI).toFloat())
                arcPaint.color = connectedColor
                arcPaint.alpha = (255 * breathe).toInt()
                canvas.drawArc(arcRect, -90f, 360f, false, arcPaint)
            }
            VisualState.ERROR -> {
                arcPaint.color = dangerColor
                arcPaint.alpha = 210
                canvas.drawArc(arcRect, -45f, 90f, false, arcPaint)
                canvas.drawArc(arcRect, 135f, 90f, false, arcPaint)
            }
            VisualState.IDLE -> {
                arcPaint.color = accentColor
                arcPaint.alpha = 165
                canvas.drawArc(arcRect, -120f, 60f, false, arcPaint)
            }
        }

        // Core tactile button circle
        canvas.drawCircle(cx, cy, coreR, coreFillPaint)
        coreStrokePaint.color = main
        coreStrokePaint.alpha = if (state == VisualState.CONNECTED) 255 else 210
        coreStrokePaint.strokeWidth = 2.6f * density
        canvas.drawCircle(cx, cy, coreR, coreStrokePaint)

        // Classic iconic Power Glyph centered inside core
        val iconR = coreR * 0.34f
        powerArcRect.set(cx - iconR, cy - iconR + iconR * 0.06f, cx + iconR, cy + iconR + iconR * 0.06f)
        iconPaint.strokeWidth = 4.6f * density
        iconPaint.color = if (state == VisualState.CONNECTED) connectedColor else Color.WHITE
        canvas.drawArc(powerArcRect, -55f, 290f, false, iconPaint)
        canvas.drawLine(cx, cy - iconR * 1.15f, cx, cy - iconR * 0.12f, iconPaint)
    }
}
