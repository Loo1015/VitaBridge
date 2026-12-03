package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission

internal object VitaBridgePermissionViews {
    fun Context.dp(value: Int) = VitaBridgeUiMode.dp(this, value)

    fun Context.label(text: CharSequence, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(ContextCompat.getColor(context, color))
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    fun Context.heading(text: CharSequence, size: Float = 15f) =
        label(text, size, R.color.vb_ink, bold = true).apply {
            ViewCompat.setAccessibilityHeading(this, true)
        }

    fun Context.column() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    fun Context.card(content: View) = MaterialCardView(this).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12) }
        radius = dp(20).toFloat()
        cardElevation = dp(2).toFloat()
        setCardBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
        strokeWidth = if (VitaBridgeUiMode.isContrastingSurfaces(context)) dp(1) else 0
        strokeColor = ContextCompat.getColor(context, R.color.vb_hair)
        addView(content, MATCH_PARENT, WRAP_CONTENT)
    }

    fun Context.grantedPill(text: CharSequence) = label(text, 12f, R.color.vb_leaf_ink, bold = true).apply {
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.vb_bg_pill_leaf_tint)
        setPadding(dp(12), dp(6), dp(12), dp(6))
    }

    fun Context.button(label: CharSequence, solid: Boolean = true, action: () -> Unit) =
        AppCompatButton(this, null, 0).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, if (solid) android.R.color.white else R.color.vb_teal_ink))
            setBackgroundResource(if (solid) R.drawable.vb_bg_pill_teal_solid else R.drawable.vb_bg_pill_sunk_outline)
            minimumHeight = dp(48)
            minimumWidth = dp(48)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            VitaBridgeUiMode.applyRippleForeground(this, 20)
            setOnClickListener { action() }
        }

    fun LinearLayout.addPrimaryButton(button: AppCompatButton) {
        addView(button, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = context.dp(12)
        })
    }

    fun Context.permissionRow(permission: GBPermission, request: () -> Unit) = PermissionRow(this, permission, request)

    class PermissionRow(context: Context, permission: GBPermission, request: () -> Unit) :
        LinearLayout(context) {
        private val title = context.getText(permission.title)
        private val grantedPill = context.grantedPill(context.getText(R.string.vb_permissions_granted))
        private val requestButton = context.button(context.getText(R.string.vb_permissions_grant), action = request)

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(context.column().apply {
                addView(context.label(title, 15f, R.color.vb_ink, bold = true))
                addView(context.label(context.getText(VitaBridgePermissionCatalog.rationaleFor(permission)), 13f, R.color.vb_ink2))
            }, LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
            requestButton.contentDescription = context.getString(R.string.vb_permissions_grant_named, title)
            addView(grantedPill)
            addView(requestButton)
            update(permission.isGranted(context))
        }

        fun update(granted: Boolean) {
            grantedPill.visibility = if (granted) VISIBLE else GONE
            requestButton.visibility = if (granted) GONE else VISIBLE
        }

        private fun dp(value: Int) = VitaBridgeUiMode.dp(context, value)
    }
}
