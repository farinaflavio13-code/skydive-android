package com.skydive.assistant.overlay

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The compact floating HUD at the top of the screen, inspired by ChatGPT Skydive's top bar:
 * brand, active mode, live status/transcript, Stop button and inline safety confirmation.
 */
class HudView(context: Context) : LinearLayout(context) {

    var onStop: (() -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    var onConfirm: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(value: Float) = value * density

    private val normalRow: LinearLayout
    private val confirmRow: LinearLayout
    private val statusDot: View
    private val titleText: TextView
    private val captionText: TextView
    private val confirmText: TextView

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(24f)
            setColor(Color.parseColor("#F20D1F2D"))
            setStroke(dp(1f).toInt(), Color.parseColor("#334155"))
        }
        elevation = dp(8f)
        setPadding(dp(12f).toInt(), dp(9f).toInt(), dp(10f).toInt(), dp(9f).toInt())

        normalRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val logo = ImageView(context).apply {
            setImageResource(com.skydive.assistant.R.drawable.ic_stat_skydive)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#2DD4BF"), Color.parseColor("#0EA5E9"))
            ).apply { cornerRadius = dp(10f) }
            setPadding(dp(7f).toInt(), dp(7f).toInt(), dp(7f).toInt(), dp(7f).toInt())
            layoutParams = LayoutParams(dp(34f).toInt(), dp(34f).toInt())
        }

        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10f).toInt()
                marginEnd = dp(8f).toInt()
            }
        }

        val headerRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(context).apply {
            layoutParams = LayoutParams(dp(8f).toInt(), dp(8f).toInt())
            background = ovalDrawable(COLOR_IDLE)
        }
        titleText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD))
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            text = "SkyDive · Drive · Pronto"
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6f).toInt()
            }
        }
        headerRow.addView(statusDot)
        headerRow.addView(titleText)

        captionText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#F8FAFC"))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.05f)
            text = "Tocca la bolla e parla. Doppio tocco per chiudere."
        }
        column.addView(headerRow)
        column.addView(captionText)

        val stopButton = TextView(context).apply {
            text = "Stop"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD))
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(18f)
                setColor(Color.parseColor("#9C241E"))
            }
            setPadding(dp(13f).toInt(), dp(8f).toInt(), dp(13f).toInt(), dp(8f).toInt())
            isClickable = true
            isFocusable = true
            contentDescription = "Ferma il comando corrente"
            setOnClickListener { onStop?.invoke() }
        }
        normalRow.addView(logo)
        normalRow.addView(column)
        normalRow.addView(stopButton)

        confirmRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = GONE
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        confirmText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.WHITE)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val cancelButton = pillButton("Annulla", "#1E293B", "#475569", false).apply {
            setOnClickListener { onCancel?.invoke() }
        }
        val confirmButton = pillButton("Esegui", "#0B6B5E", "#0B6B5E", true).apply {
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

    fun showStatus(mode: String, status: String, caption: String? = null, accent: Int = COLOR_IDLE) {
        statusDot.background = ovalDrawable(accent)
        titleText.text = "SkyDive · $mode · $status"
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

    private fun pillButton(label: String, fill: String, stroke: String, primary: Boolean): TextView =
        TextView(context).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD))
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(18f)
                setColor(Color.parseColor(fill))
                setStroke(dp(if (primary) 0f else 1f).toInt(), Color.parseColor(stroke))
            }
            setPadding(dp(13f).toInt(), dp(8f).toInt(), dp(13f).toInt(), dp(8f).toInt())
            isClickable = true
            isFocusable = true
        }

    private fun ovalDrawable(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    companion object {
        val COLOR_IDLE = 0xFF2DD4BF.toInt()
        val COLOR_LISTENING = 0xFF38BDF8.toInt()
        val COLOR_THINKING = 0xFFFF8A3D.toInt()
        val COLOR_SPEAKING = 0xFF34D399.toInt()
        val COLOR_ERROR = 0xFFF87171.toInt()
    }
}
