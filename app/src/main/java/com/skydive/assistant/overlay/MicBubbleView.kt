package com.skydive.assistant.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
 * Draggable floating SkyDive button: the white-blue cloud mark with the dark blue pointer.
 * Single tap starts/stops listening; double tap closes the overlay. The drawing is fully custom
 * so the bubble keeps the same look on every Android 8+ device.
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

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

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
        val baseRadius = dp(25f)
        val now = SystemClock.uptimeMillis()

        drawBackdrop(canvas, cx, cy, baseRadius)
        drawOuterEffect(canvas, cx, cy, baseRadius, now)
        SkyDiveArt.drawCloudLogo(canvas, cx, cy, baseRadius * 0.98f)

        if (state == BubbleState.LISTENING ||
            state == BubbleState.THINKING ||
            state == BubbleState.SPEAKING
        ) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawBackdrop(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        glowPaint.style = Paint.Style.FILL
        glowPaint.color = Color.WHITE
        glowPaint.setShadowLayer(dp(7f), 0f, dp(3f), 0x550B2A6B.toInt())
        canvas.drawCircle(cx, cy, radius * 0.86f, glowPaint)
        glowPaint.clearShadowLayer()
    }

    private fun drawOuterEffect(canvas: Canvas, cx: Float, cy: Float, baseRadius: Float, now: Long) {
        when (state) {
            BubbleState.LISTENING -> {
                val pulse = ((sin(now / 190.0) + 1.0) / 2.0).toFloat()
                ringPaint.strokeWidth = dp(2.5f)
                ringPaint.color = 0xFF2F8BF0.toInt()
                ringPaint.alpha = (170 * (1f - pulse * 0.65f)).toInt().coerceIn(0, 255)
                canvas.drawCircle(
                    cx,
                    cy,
                    baseRadius + dp(4f) + dp(4f) * pulse + dp(3f) * normalizedRms,
                    ringPaint
                )
                ringPaint.alpha = (80 + 110 * normalizedRms).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, baseRadius + dp(4f), ringPaint)
            }

            BubbleState.THINKING -> {
                for (i in 0 until 3) {
                    val angle = now / 300.0 + i * 2.0 * PI / 3.0
                    val radius = baseRadius + dp(7f)
                    dotPaint.color = if (i == 0) 0xFF0B2A6B.toInt() else 0xFF2F8BF0.toInt()
                    val wave = (sin(now / 180.0 + i * 1.4) + 1.0) / 2.0
                    dotPaint.alpha = (130 + 125 * wave).toInt().coerceIn(0, 255)
                    canvas.drawCircle(
                        cx + (cos(angle) * radius).toFloat(),
                        cy + (sin(angle) * radius).toFloat(),
                        dp(2.8f),
                        dotPaint
                    )
                }
            }

            BubbleState.SPEAKING -> {
                val pulse = ((sin(now / 230.0) + 1.0) / 2.0).toFloat()
                ringPaint.strokeWidth = dp(2.5f)
                ringPaint.color = 0xFF2F8BF0.toInt()
                ringPaint.alpha = (150 * (1f - pulse * 0.65f)).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, baseRadius + dp(4f) + dp(5f) * pulse, ringPaint)
            }

            BubbleState.ERROR -> {
                ringPaint.strokeWidth = dp(2.2f)
                ringPaint.color = 0xFFDC2626.toInt()
                ringPaint.alpha = 210
                canvas.drawCircle(cx, cy, baseRadius + dp(4f), ringPaint)
            }

            BubbleState.IDLE -> {
                ringPaint.strokeWidth = dp(1.5f)
                ringPaint.color = 0xFF2F8BF0.toInt()
                ringPaint.alpha = 60
                canvas.drawCircle(cx, cy, baseRadius + dp(4f), ringPaint)
            }
        }
        ringPaint.alpha = 255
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
