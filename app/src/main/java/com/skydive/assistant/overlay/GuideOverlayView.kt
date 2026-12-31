package com.skydive.assistant.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Full-screen, touch-through overlay that draws SkyDive's own pointer, tap ripples and
 * Skydive-style annotations (highlight circle + arrow + label) on top of any app.
 */
class GuideOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density
    private fun sp(value: Float) = value * resources.displayMetrics.scaledDensity

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = sp(14f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val pointerPaintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val arrowPath = Path()
    private val pointerPath = Path()
    private val labelRect = RectF()

    private val annotations = ArrayList<InkAnnotation>()

    private var pointerVisible = false
    private var pointerX = 0f
    private var pointerY = 0f
    private var pointerAnimator: ValueAnimator? = null

    private var rippleStart = 0L
    private var rippleX = 0f
    private var rippleY = 0f

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun addAnnotations(items: List<InkAnnotation>) {
        if (items.isEmpty()) return
        annotations.addAll(items)
        while (annotations.size > MAX_ANNOTATIONS) {
            annotations.removeAt(0)
        }
        invalidate()
    }

    fun clearAnnotations() {
        if (annotations.isEmpty()) return
        annotations.clear()
        invalidate()
    }

    fun showRipple(x: Float, y: Float) {
        rippleX = x
        rippleY = y
        rippleStart = SystemClock.uptimeMillis()
        postInvalidateOnAnimation()
    }

    fun clearTransientEffects() {
        pointerAnimator?.cancel()
        pointerAnimator = null
        pointerVisible = false
        rippleStart = 0L
        invalidate()
    }

    /** Glides the SkyDive pointer from its current position to (targetX, targetY). */
    suspend fun movePointerTo(targetX: Float, targetY: Float, durationMs: Long) {
        val startX = if (pointerVisible) pointerX else {
            val w = width.toFloat()
            if (w > 0f) w / 2f else targetX
        }
        val startY = if (pointerVisible) pointerY else dp(96f)
        pointerVisible = true

        if (durationMs <= 0L || (kotlin.math.abs(startX - targetX) < 1f && kotlin.math.abs(startY - targetY) < 1f)) {
            pointerAnimator?.cancel()
            pointerAnimator = null
            pointerX = targetX
            pointerY = targetY
            invalidate()
            return
        }

        withContext(Dispatchers.Main.immediate) {
            pointerAnimator?.cancel()
            suspendCancellableCoroutine { continuation ->
                val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = durationMs
                    interpolator = DecelerateInterpolator(1.6f)
                    addUpdateListener { anim ->
                        val fraction = anim.animatedValue as Float
                        pointerX = startX + (targetX - startX) * fraction
                        pointerY = startY + (targetY - startY) * fraction
                        invalidate()
                    }
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (continuation.isActive) continuation.resume(Unit)
                        }
                    })
                }
                pointerAnimator = animator
                continuation.invokeOnCancellation { animator.cancel() }
                animator.start()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (annotation in annotations) {
            drawAnnotation(canvas, annotation)
        }
        drawRipple(canvas)
        drawPointer(canvas)
    }

    private fun drawAnnotation(canvas: Canvas, annotation: InkAnnotation) {
        val cx = annotation.x
        val cy = annotation.y
        if (cx < -dp(80f) || cy < -dp(80f) || (width > 0 && cx > width + dp(80f)) || (height > 0 && cy > height + dp(80f))) {
            return
        }
        val radius = dp(34f)
        val viewWidth = width.toFloat().takeIf { it > 0f } ?: (cx + radius + dp(90f))
        val viewHeight = height.toFloat().takeIf { it > 0f } ?: (cy + radius + dp(120f))

        // SkyDive blue highlight circle.
        fillPaint.color = 0x382F8BF0.toInt()
        canvas.drawCircle(cx, cy, radius, fillPaint)
        strokePaint.color = 0xFF2F8BF0.toInt()
        strokePaint.strokeWidth = dp(3.5f)
        canvas.drawCircle(cx, cy, radius, strokePaint)
        strokePaint.color = 0xCCFFFFFF.toInt()
        strokePaint.strokeWidth = dp(1.3f)
        canvas.drawCircle(cx, cy, radius + dp(5f), strokePaint)

        // Arrow from the nearest free corner toward the target.
        val side = if (cx > viewWidth * 0.62f) -1f else 1f
        val startX = (cx + side * dp(66f)).coerceIn(dp(10f), max(dp(10f), viewWidth - dp(10f)))
        val startY = (cy - dp(66f)).coerceIn(dp(10f), max(dp(10f), viewHeight - dp(10f)))
        val toTargetX = cx - startX
        val toTargetY = cy - startY
        val distanceToTarget = hypot(toTargetX.toDouble(), toTargetY.toDouble()).toFloat().coerceAtLeast(1f)
        val endX = cx - (toTargetX / distanceToTarget) * (radius + dp(7f))
        val endY = cy - (toTargetY / distanceToTarget) * (radius + dp(7f))
        val dx = endX - startX
        val dy = endY - startY
        val length = hypot(dx.toDouble(), dy.toDouble()).toFloat().coerceAtLeast(1f)
        val ux = dx / length
        val uy = dy / length

        strokePaint.color = 0xCCFFFFFF.toInt()
        strokePaint.strokeWidth = dp(6f)
        canvas.drawLine(startX, startY, endX, endY, strokePaint)
        strokePaint.color = 0xFF2F8BF0.toInt()
        strokePaint.strokeWidth = dp(3f)
        canvas.drawLine(startX, startY, endX - ux * dp(4f), endY - uy * dp(4f), strokePaint)

        val baseX = endX - ux * dp(15f)
        val baseY = endY - uy * dp(15f)
        val perpX = -uy
        val perpY = ux
        val halfWidth = dp(7.5f)
        arrowPath.reset()
        arrowPath.moveTo(endX, endY)
        arrowPath.lineTo(baseX + perpX * halfWidth, baseY + perpY * halfWidth)
        arrowPath.lineTo(baseX - perpX * halfWidth, baseY - perpY * halfWidth)
        arrowPath.close()
        fillPaint.color = 0xFF2F8BF0.toInt()
        canvas.drawPath(arrowPath, fillPaint)
        strokePaint.color = 0xCCFFFFFF.toInt()
        strokePaint.strokeWidth = dp(1.5f)
        canvas.drawPath(arrowPath, strokePaint)

        // Label bubble, kept inside the screen and truncated if needed.
        val rawLabel = annotation.label.trim().ifBlank { "Tocca qui" }
        val maxLabelWidth = (min(viewWidth, dp(380f)) - dp(44f)).coerceAtLeast(dp(110f))
        var label = rawLabel
        while (label.length > 4 && textPaint.measureText(label) > maxLabelWidth) {
            label = label.dropLast(1)
        }
        if (label != rawLabel) label = label.trimEnd() + "…"

        val padH = dp(12f)
        val labelHeight = dp(32f)
        val labelWidth = textPaint.measureText(label) + padH * 2f
        val labelX = (cx - labelWidth / 2f).coerceIn(dp(8f), max(dp(8f), viewWidth - labelWidth - dp(8f)))
        var labelY = cy - radius - dp(16f) - labelHeight
        if (labelY < dp(8f)) labelY = cy + radius + dp(16f)
        if (labelY + labelHeight > viewHeight - dp(8f)) {
            labelY = max(dp(8f), viewHeight - labelHeight - dp(8f))
        }

        labelRect.set(labelX, labelY, labelX + labelWidth, labelY + labelHeight)
        fillPaint.color = 0xF20B1730.toInt()
        canvas.drawRoundRect(labelRect, dp(16f), dp(16f), fillPaint)
        strokePaint.color = 0xFF2F8BF0.toInt()
        strokePaint.strokeWidth = dp(1.5f)
        canvas.drawRoundRect(labelRect, dp(16f), dp(16f), strokePaint)
        val baseline = labelY + labelHeight / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(label, labelX + padH, baseline, textPaint)
    }

    private fun drawRipple(canvas: Canvas) {
        if (rippleStart <= 0L) return
        val elapsed = SystemClock.uptimeMillis() - rippleStart
        val duration = 460L
        if (elapsed < 0L || elapsed > duration) {
            rippleStart = 0L
            return
        }
        val fraction = elapsed.toFloat() / duration.toFloat()
        val radius = dp(9f) + dp(27f) * fraction
        val alpha = ((1f - fraction) * 210f).toInt().coerceIn(0, 255)

        ringPaint().apply {
            strokeWidth = dp(3f)
            color = 0xFF2F8BF0.toInt()
            this.alpha = alpha
        }.also { canvas.drawCircle(rippleX, rippleY, radius, it) }

        ringPaint().apply {
            strokeWidth = dp(1.5f)
            color = Color.WHITE
            this.alpha = (alpha * 0.8f).toInt().coerceIn(0, 255)
        }.also { canvas.drawCircle(rippleX, rippleY, radius + dp(3f), it) }

        postInvalidateOnAnimation()
    }

    private fun ringPaint(): Paint = strokePaint

    private fun drawPointer(canvas: Canvas) {
        if (!pointerVisible) return
        val u = dp(0.8f)
        pointerPath.reset()
        pointerPath.moveTo(pointerX, pointerY)
        pointerPath.lineTo(pointerX, pointerY + 21f * u)
        pointerPath.lineTo(pointerX + 5.2f * u, pointerY + 16.4f * u)
        pointerPath.lineTo(pointerX + 8.8f * u, pointerY + 24f * u)
        pointerPath.lineTo(pointerX + 12.4f * u, pointerY + 22.3f * u)
        pointerPath.lineTo(pointerX + 8.8f * u, pointerY + 14.9f * u)
        pointerPath.lineTo(pointerX + 15.4f * u, pointerY + 14.5f * u)
        pointerPath.close()

        fillPaint.color = 0xFF0B2A6B.toInt()
        fillPaint.style = Paint.Style.FILL
        pointerPaintStroke.color = Color.WHITE
        pointerPaintStroke.strokeWidth = dp(2.2f)
        canvas.drawPath(pointerPath, pointerPaintStroke)
        canvas.drawPath(pointerPath, fillPaint)
    }

    companion object {
        private const val MAX_ANNOTATIONS = 5
    }
}
