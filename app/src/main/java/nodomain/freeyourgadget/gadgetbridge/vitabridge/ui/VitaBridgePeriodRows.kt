package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import java.time.LocalDate
import java.time.format.TextStyle

/**
 * Lightweight borderless inline date stepper designed for the top-right meta slot of a
 * detail hero card (`‹ 12/26 今日 ›`). Eliminates redundant standalone pill toolbars.
 */
internal class VitaBridgeInlineDateStepper(
    context: Context,
    private val onPrevDay: () -> Unit,
    private val onNextDay: () -> Unit,
) : LinearLayout(context) {

    val prevButton: ImageButton
    val dateLabel: TextView
    val nextButton: ImageButton

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }

        prevButton = arrowButton(context, R.drawable.ic_chevron_1, context.getString(R.string.vb_r2_dtl_prev_day), dp) {
            onPrevDay()
        }
        dateLabel = TextView(context).apply {
            textSize = 12.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
            fontFeatureSettings = "tnum"
            includeFontPadding = false
            maxLines = 1
            gravity = Gravity.CENTER
            setPadding(dp(2), 0, dp(2), 0)
        }
        nextButton = arrowButton(context, R.drawable.ic_chevron_1_right, context.getString(R.string.vb_r2_dtl_next_day), dp) {
            onNextDay()
        }

        addView(prevButton, LayoutParams(dp(30), dp(32)))
        addView(dateLabel, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        addView(nextButton, LayoutParams(dp(30), dp(32)))
    }

    fun bind(date: LocalDate, today: LocalDate = LocalDate.now()) {
        dateLabel.text = formatDate(context, date, today)
        val canStepForward = date < today
        nextButton.isEnabled = canStepForward
        nextButton.alpha = if (canStepForward) 1f else 0.28f
    }

    fun detachFromParent() {
        (parent as? ViewGroup)?.removeView(this)
    }

    private fun arrowButton(
        context: Context,
        iconRes: Int,
        description: String,
        dp: (Int) -> Int,
        action: () -> Unit,
    ): ImageButton = ImageButton(context).apply {
        contentDescription = description
        background = null
        VitaBridgeUiMode.applyRippleForeground(this, 99)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(7), dp(7), dp(7), dp(7))
        setImageResource(iconRes)
        setColorFilter(ContextCompat.getColor(context, R.color.vb_ink3))
        setOnClickListener { action() }
    }

    companion object {
        internal fun formatDate(
            context: Context,
            date: LocalDate,
            today: LocalDate = LocalDate.now(),
        ): String {
            val md = "${date.monthValue}/${date.dayOfMonth}"
            if (date == today) {
                return "$md ${context.getString(R.string.vb_r2_dtl_today)}"
            }
            val locale = context.resources.configuration.locales[0]
            val weekday = if (locale.language == "zh") {
                "周${"一二三四五六日"[date.dayOfWeek.value - 1]}"
            } else {
                date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
            }
            return "$md $weekday"
        }
    }
}

internal fun vitaBridgePeriodLabels(context: Context): List<String> = listOf(
    context.getString(R.string.vb_r2_dtl_period_week),
    context.getString(R.string.vb_r2_dtl_period_month),
    context.getString(R.string.vb_r2_dtl_period_year),
)

internal fun LinearLayout.addPeriodRow(label: String, value: String) {
    val spacing = VitaBridgeUiMode.dp(context, 8)
    addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, spacing, 0, spacing)
        addView(TextView(context).apply {
            text = label
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = spacing })
        addView(TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_VitaBridge_Num)
            text = value
            textSize = 16f
            gravity = Gravity.END
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    })
}
