package com.skydive.assistant.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

enum class BubbleState { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

/**
 * Draggable circular floating mic. Single tap starts/stops listening; double tap closes the overlay.
 * The drawing is fully custom so the bubble keeps the same look on every Android 8+ device.
 */
class MicBubbleView(
    context: Context,
    private val windowManager: WindowManager,
    private val params: WindowManager.LayoutParams,
    private val onTap: () -> Unit,
    private val onDoubleTap: () -> Unit,
    private val onDragEnd: (Int, Int) -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val micPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cradleRect = RectF()

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()

    private var state = BubbleState.IDLE
    private var normalizedRms = 0f

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var lastTapUp = 0L

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        contentDescription = "Bolla SkyDive: tocca per parlare, doppio tocco per chiudere."
    }

    fun setState(newState: BubbleState) {
        if (state != newState) {
            state = newState
            invalidate()
        }
    }

    fun setRms(rmsDb: Float) {
        normalizedRms = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
        if (state == BubbleState.LISTENING) invalidate()
    }

    fun clampToScreen() {
        val maxX = (resources.displayMetrics.widthPixels - params.width).coerceAtLeast(0)
        val maxY = (resources.displayMetrics.heightPixels - params.height).coerceAtLeast(0)
        params.x = params.x.coerceIn(0, maxX)
        params.y = params.y.coerceIn(0, maxY)
        runCatching { windowManager.updateViewLayout(this, params) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseRadius = dp(23.5f)
        val now = SystemClock.uptimeMillis()

        drawOuterEffect(canvas, cx, cy, baseRadius, now)
        drawMainCircle(canvas, cx, cy, baseRadius)
        drawMicGlyph(canvas, cx, cy)

        if (state == BubbleState.LISTENING ||
            state == BubbleState.THINKING ||
            state == BubbleState.SPEAKING
        ) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawOuterEffect(canvas: Canvas, cx: Float, cy: Float, baseRadius: Float, now: Long) {
        when (state) {
            BubbleState.LISTENING -> {
                val pulse = ((sin(now / 190.0) + 1.0) / 2.0).toFloat()
                ringPaint.strokeWidth = dp(2f)
                ringPaint.color = 0xFF38BDF8.toInt()
                ringPaint.alpha = (155 * (1f - pulse * 0.65f)).toInt().coerceIn(0, 255)
                canvas.drawCircle(
                    cx,
                    cy,
                    baseRadius + dp(2.5f) + dp(4f) * pulse + dp(3f) * normalizedRms,
                    ringPaint
                )
                ringPaint.alpha = (70 + 90 * normalizedRms).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, baseRadius + dp(2f), ringPaint)
            }

            BubbleState.THINKING -> {
                for (i in 0 until 3) {
                    val angle = now / 260.0 + i * 2.0 * PI / 3.0
                    val radius = baseRadius + dp(7f)
                    dotPaint.color = when (i) {
                        0 -> 0xFFFF8A3D.toInt()
                        1 -> 0xFF2DD4BF.toInt()
                        else -> Color.WHITE
                    }
                    val wave = (sin(now / 180.0 + i * 1.4) + 1.0) / 2.0
                    dotPaint.alpha = (150 + 100 * wave).toInt().coerceIn(0, 255)
                    canvas.drawCircle(
                        cx + (cos(angle) * radius).toFloat(),
                        cy + (sin(angle) * radius).toFloat(),
                        dp(2.5f),
                        dotPaint
                    )
                }
            }

            BubbleState.SPEAKING -> {
                val pulse = ((sin(now / 230.0) + 1.0) / 2.0).toFloat()
                ringPaint.strokeWidth = dp(2.2f)
                ringPaint.color = 0xFF34D399.toInt()
                ringPaint.alpha = (140 * (1f - pulse * 0.65f)).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, baseRadius + dp(2.5f) + dp(5f) * pulse, ringPaint)
            }

            BubbleState.ERROR -> {
                ringPaint.strokeWidth = dp(1.8f)
                ringPaint.color = 0xFFF87171.toInt()
                ringPaint.alpha = 190
                canvas.drawCircle(cx, cy, baseRadius + dp(3f), ringPaint)
            }

            BubbleState.IDLE -> {
                ringPaint.strokeWidth = dp(1.5f)
                ringPaint.color = 0xFF38BDF8.toInt()
                ringPaint.alpha = 70
                canvas.drawCircle(cx, cy, baseRadius + dp(3f), ringPaint)
            }
        }
        ringPaint.alpha = 255
    }

    private fun drawMainCircle(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val colors = when (state) {
            BubbleState.IDLE -> intArrayOf(0xFF2DD4BF.toInt(), 0xFF0EA5E9.toInt())
            BubbleState.LISTENING -> intArrayOf(0xFF38BDF8.toInt(), 0xFF2563EB.toInt())
            BubbleState.THINKING -> intArrayOf(0xFF8B5CF6.toInt(), 0xFF4F46E5.toInt())
            BubbleState.SPEAKING -> intArrayOf(0xFF34D399.toInt(), 0xFF0D9488.toInt())
            BubbleState.ERROR -> intArrayOf(0xFFEF4444.toInt(), 0xFF991B1B.toInt())
        }
        fillPaint.style = Paint.Style.FILL
        fillPaint.shader = LinearGradient(
            cx - radius, cy - radius, cx + radius, cy + radius,
            colors, null, Shader.TileMode.CLAMP
        )
        fillPaint.setShadowLayer(dp(6f), 0f, dp(3f), 0x99000000.toInt())
        canvas.drawCircle(cx, cy, radius, fillPaint)
        fillPaint.clearShadowLayer()
        fillPaint.shader = null

        ringPaint.color = 0x40FFFFFF.toInt()
        ringPaint.alpha = 255
        ringPaint.strokeWidth = dp(1f)
        canvas.drawCircle(cx, cy, radius - dp(0.8f), ringPaint)
    }

    private fun drawMicGlyph(canvas: Canvas, cx: Float, cy: Float) {
        val s = dp(0.98f)
        val capWidth = 10.5f * s
        val capHeight = 18f * s
        val capTop = cy - 12.5f * s

        micPaint.style = Paint.Style.FILL
        micPaint.color = Color.WHITE
        canvas.drawRoundRect(
            cx - capWidth / 2f,
            capTop,
            cx + capWidth / 2f,
            capTop + capHeight,
            capWidth / 2f,
            capWidth / 2f,
            micPaint
        )

        micPaint.style = Paint.Style.STROKE
        micPaint.strokeWidth = 2.3f * s
        micPaint.strokeCap = Paint.Cap.ROUND
        micPaint.strokeJoin = Paint.Join.ROUND
        cradleRect.set(cx - 8.5f * s, cy - 5f * s, cx + 8.5f * s, cy + 9f * s)
        canvas.drawArc(cradleRect, 0f, 180f, false, micPaint)
        canvas.drawLine(cx, cy + 9f * s, cx, cy + 13f * s, micPaint)
        canvas.drawLine(cx - 5.5f * s, cy + 13f * s, cx + 5.5f * s, cy + 13f * s, micPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y
                dragging = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                    dragging = true
                }
                if (dragging) {
                    val maxX = (resources.displayMetrics.widthPixels - params.width).coerceAtLeast(0)
                    val maxY = (resources.displayMetrics.heightPixels - params.height).coerceAtLeast(0)
                    params.x = (startX + dx.toInt()).coerceIn(0, maxX)
                    params.y = (startY + dy.toInt()).coerceIn(0, maxY)
                    runCatching { windowManager.updateViewLayout(this, params) }
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    dragging = false
                    onDragEnd(params.x, params.y)
                    return true
                }
                val now = SystemClock.uptimeMillis()
                if (now - lastTapUp <= doubleTapTimeout) {
                    lastTapUp = 0L
                    performClick()
                    onDoubleTap()
                } else {
                    lastTapUp = now
                    onTap()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
