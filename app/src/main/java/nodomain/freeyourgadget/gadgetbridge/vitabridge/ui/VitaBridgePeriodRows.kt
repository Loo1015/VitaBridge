package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R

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
