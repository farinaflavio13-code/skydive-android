package com.skydive.assistant.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The floating SkyDive bar at the top of the screen, modelled on the OpenAI Skydive bar:
 * white pill with the SkyDive cloud logo, the request/transcript text, the round microphone
 * button, the Stop button and the X button to close the overlay. A second row shows the inline
 * confirmation for sensitive actions.
 */
class HudView(context: Context) : LinearLayout(context) {

    var onStop: (() -> Unit)? = null
    var onMic: (() -> Unit)? = null
    var onClose: (() -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    var onConfirm: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val normalRow: LinearLayout
    private val confirmRow: LinearLayout
    private val statusDot: View
    private val titleText: TextView
    private val captionText: TextView
    private val micButton: LogoButton
    private val column: LinearLayout
    private val confirmText: TextView
    private val stopButton: TextView
    private val closeButton: TextView
    private val cancelButton: TextView
    private val confirmButton: TextView

    init {
        orientation = VERTICAL
        minimumWidth = dp(160f).toInt()
        background = GradientDrawable().apply {
            cornerRadius = dp(28f)
            setColor(COLOR_SURFACE)
            setStroke(dp(1f).toInt(), COLOR_STROKE)
        }
        elevation = dp(10f)
        setPadding(dp(7f).toInt(), dp(6f).toInt(), dp(7f).toInt(), dp(6f).toInt())

        normalRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }

        micButton = LogoButton(context).apply {
            layoutParams = LayoutParams(dp(40f).toInt(), dp(40f).toInt())
            contentDescription = "Parla con SkyDive o ferma l'ascolto"
            setOnClickListener { onMic?.invoke() }
        }

        column = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(10f).toInt()
                marginEnd = dp(8f).toInt()
            }
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(context).apply {
            layoutParams = LayoutParams(dp(7f).toInt(), dp(7f).toInt())
            background = ovalDrawable(COLOR_IDLE)
        }
        titleText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD))
            setTextColor(COLOR_MUTED)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "Skydive · Drive · Pronto"
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6f).toInt()
            }
        }
        headerRow.addView(statusDot)
        headerRow.addView(titleText)

        captionText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(COLOR_TEXT)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.05f)
            text = "Chiedi a Skydive: tocca il microfono e parla."
        }
        column.addView(headerRow)
        column.addView(captionText)

        stopButton = TextView(context).apply {
            text = "Stop"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD))
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(20f)
                setColor(COLOR_DARK)
            }
            setPadding(dp(12f).toInt(), dp(7f).toInt(), dp(12f).toInt(), dp(7f).toInt())
            isClickable = true
            isFocusable = true
            contentDescription = "Ferma il comando corrente"
            setOnClickListener { onStop?.invoke() }
        }

        closeButton = TextView(context).apply {
            text = "✕"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(COLOR_MUTED)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_SOFT)
            }
            layoutParams = LayoutParams(dp(32f).toInt(), dp(32f).toInt()).apply {
                marginStart = dp(6f).toInt()
            }
            isClickable = true
            isFocusable = true
            contentDescription = "Chiudi l'overlay di SkyDive"
            setOnClickListener { onClose?.invoke() }
        }

        normalRow.addView(micButton)
        normalRow.addView(column)
        normalRow.addView(stopButton)
        normalRow.addView(closeButton)

        confirmRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = GONE
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(6f).toInt(), dp(8f).toInt(), dp(6f).toInt(), dp(2f).toInt())
            }
        }
        confirmText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(COLOR_TEXT)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }
        cancelButton = pillButton("Annulla", COLOR_SOFT, COLOR_TEXT).apply {
            setOnClickListener { onCancel?.invoke() }
        }
        confirmButton = pillButton("Esegui", COLOR_BLUE, Color.WHITE).apply {
            setOnClickListener { onConfirm?.invoke() }
        }
        confirmRow.addView(confirmText)
        confirmRow.addView(cancelButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8f).toInt()
        })
        confirmRow.addView(confirmButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6f).toInt()
        })

        addView(normalRow)
        addView(confirmRow)
    }

    /**
     * Adaptive width: the bar follows its content and never gets wider than the screen
     * (leaving a small margin on both sides), so it fits small and large phones.
     */
    fun fitToScreen(screenWidthPx: Int) {
        val sideMargin = dp(8f).toInt()
        stopButton.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        val rowChrome = paddingLeft + paddingRight +
            micButton.layoutParams.width +
            (column.layoutParams as MarginLayoutParams).marginStart +
            (column.layoutParams as MarginLayoutParams).marginEnd +
            stopButton.measuredWidth +
            (closeButton.layoutParams as MarginLayoutParams).marginStart +
            closeButton.layoutParams.width
        val maxBarWidth = dp(220f).toInt()
        val maxRowText = (minOf(screenWidthPx - sideMargin * 2, maxBarWidth) - rowChrome).coerceAtLeast(dp(100f).toInt())
        titleText.maxWidth = maxRowText
        captionText.maxWidth = maxRowText
        cancelButton.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        confirmButton.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        val confirmChrome = paddingLeft + paddingRight + dp(12f).toInt() + dp(8f).toInt() + dp(6f).toInt() +
            cancelButton.measuredWidth + confirmButton.measuredWidth
        val maxConfirmText = (minOf(screenWidthPx - sideMargin * 2, maxBarWidth) - confirmChrome).coerceAtLeast(dp(100f).toInt())
        confirmText.maxWidth = maxConfirmText
        requestLayout()
    }

    fun showStatus(mode: String, status: String, caption: String? = null, accent: Int = COLOR_IDLE) {
        statusDot.background = ovalDrawable(accent)
        titleText.text = "Skydive · $mode · $status"
        micButton.setActive(accent == COLOR_LISTENING)
        if (caption != null) {
            captionText.text = caption
        }
        captionText.visibility = if (captionText.text.isNullOrBlank()) GONE else VISIBLE
    }

    fun setCaption(caption: String) {
        captionText.text = caption
        captionText.visibility = if (caption.isBlank()) GONE else VISIBLE
    }

    fun showConfirmation(prompt: String) {
        confirmText.text = prompt
        normalRow.visibility = GONE
        confirmRow.visibility = VISIBLE
    }

    fun hideConfirmation() {
        confirmRow.visibility = GONE
        normalRow.visibility = VISIBLE
    }

    private fun pillButton(label: String, fill: Int, textColor: Int): TextView =
        TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD))
            setTextColor(textColor)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(20f)
                setColor(fill)
            }
            setPadding(dp(15f).toInt(), dp(9f).toInt(), dp(15f).toInt(), dp(9f).toInt())
            isClickable = true
            isFocusable = true
        }

    private fun ovalDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    /** Round button with the SkyDive cloud logo; it shows a blue ring while listening. */
    private inner class LogoButton(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private var active = false

        fun setActive(value: Boolean) {
            if (active != value) {
                active = value
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = minOf(width, height) / 2f
            fill.style = Paint.Style.FILL
            fill.color = if (active) COLOR_BLUE else COLOR_SOFT
            canvas.drawCircle(cx, cy, r - dp(1.5f), fill)
            if (active) {
                ring.color = COLOR_BLUE
                ring.alpha = 110
                ring.strokeWidth = dp(2f)
                canvas.drawCircle(cx, cy, r - dp(0.5f), ring)
                ring.alpha = 255
            }
            SkyDiveArt.drawCloudLogo(canvas, cx, cy, r * 0.62f)
        }
    }

    companion object {
        const val COLOR_SURFACE = 0xFFFFFFFF.toInt()
        const val COLOR_STROKE = 0xFFE3E8EF.toInt()
        const val COLOR_TEXT = 0xFF0D0D0D.toInt()
        const val COLOR_MUTED = 0xFF6B7280.toInt()
        const val COLOR_SOFT = 0xFFEFF3F8.toInt()
        const val COLOR_DARK = 0xFF0D0D0D.toInt()
        const val COLOR_BLUE = 0xFF2F8BF0.toInt()
        val COLOR_IDLE = COLOR_BLUE
        val COLOR_LISTENING = 0xFF1D7DF2.toInt()
        val COLOR_THINKING = 0xFF0B2A6B.toInt()
        val COLOR_SPEAKING = 0xFF16A34A.toInt()
        val COLOR_ERROR = 0xFFDC2626.toInt()
    }
}

/** Shared drawing of the SkyDive mark (white-blue cloud with the dark blue pointer). */
object SkyDiveArt {
    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pointerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val pointerPath = Path()

    /** Lobes of the SkyDive cloud: angle (degrees), distance from center, lobe radius (in logo radius units). */
    private val LOBES = floatArrayOf(
        0f, 0.34f, 0.42f,
        51f, 0.34f, 0.42f,
        103f, 0.34f, 0.42f,
        154f, 0.34f, 0.42f,
        206f, 0.34f, 0.42f,
        257f, 0.34f, 0.42f,
        309f, 0.34f, 0.42f
    )

    fun drawCloudLogo(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        // Soft blue rim.
        cloudPaint.shader = null
        cloudPaint.color = 0xFFB9DBFF.toInt()
        drawLobes(canvas, cx, cy, radius * 1.06f)
        canvas.drawCircle(cx, cy, radius * 0.78f, cloudPaint)
        // White-blue body.
        cloudPaint.shader = RadialGradient(
            cx, cy + radius * 0.2f, radius * 1.05f,
            intArrayOf(0xFFB9E2FF.toInt(), 0xFFEAF6FF.toInt(), 0xFFFFFFFF.toInt()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        drawLobes(canvas, cx, cy, radius)
        canvas.drawCircle(cx, cy, radius * 0.74f, cloudPaint)
        cloudPaint.shader = null

        // Dark blue pointer, pointing down-left like in the OpenAI Skydive mark.
        pointerPath.reset()
        pointerPath.moveTo(cx - radius * 0.10f, cy - radius * 0.34f)
        pointerPath.cubicTo(
            cx + radius * 0.10f, cy - radius * 0.36f,
            cx + radius * 0.34f, cy - radius * 0.18f,
            cx + radius * 0.22f, cy + radius * 0.02f
        )
        pointerPath.cubicTo(
            cx + radius * 0.16f, cy + radius * 0.12f,
            cx + radius * 0.02f, cy + radius * 0.30f,
            cx - radius * 0.10f, cy + radius * 0.46f
        )
        pointerPath.cubicTo(
            cx - radius * 0.18f, cy + radius * 0.34f,
            cx - radius * 0.26f, cy + radius * 0.02f,
            cx - radius * 0.22f, cy - radius * 0.16f
        )
        pointerPath.close()
        pointerPaint.color = 0xFF0B2A6B.toInt()
        pointerPaint.strokeWidth = radius * 0.16f
        canvas.drawPath(pointerPath, pointerPaint)
    }

    private fun drawLobes(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        var i = 0
        while (i < LOBES.size) {
            val angle = Math.toRadians(LOBES[i].toDouble())
            val distance = radius * LOBES[i + 1]
            val lobe = radius * LOBES[i + 2]
            canvas.drawCircle(
                cx + (Math.cos(angle) * distance).toFloat(),
                cy + (Math.sin(angle) * distance).toFloat(),
                lobe,
                cloudPaint
            )
            i += 3
        }
    }
}
