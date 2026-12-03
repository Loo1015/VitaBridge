package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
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

    private fun Context.pill(text: CharSequence, @DrawableRes background: Int, @ColorRes ink: Int) =
        label(text, 12.5f, ink, bold = true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            minimumHeight = dp(32)
            setBackgroundResource(background)
            setPadding(dp(14), dp(5), dp(14), dp(5))
        }

    fun Context.grantedPill(text: CharSequence) = pill(text, R.drawable.vb_bg_pill_leaf_tint, R.color.vb_leaf_ink)

    fun Context.actionPill(
        text: CharSequence,
        @DrawableRes background: Int = R.drawable.vb_bg_pill_teal_tint,
        @ColorRes ink: Int = R.color.vb_teal_ink,
        action: () -> Unit,
    ): FrameLayout = object : FrameLayout(this) {
        override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
    }.apply {
        minimumHeight = dp(48)
        minimumWidth = dp(48)
        isFocusable = true
        contentDescription = text
        addView(context.pill(text, background, ink).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
        VitaBridgeUiMode.applyRippleForeground(this, 24)
        setOnClickListener { action() }
    }

    fun Context.primaryButton(label: CharSequence, action: () -> Unit) =
        AppCompatButton(this, null, 0).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_welcome_on_teal))
            setBackgroundResource(R.drawable.vb_bg_pill_teal_solid)
            (background.mutate() as GradientDrawable).cornerRadius = dp(22).toFloat()
            minimumHeight = dp(44)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            VitaBridgeUiMode.applyRippleForeground(this, 22)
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
        private val title = context.getText(VitaBridgePermissionCatalog.titleFor(permission))
        private val grantedPill = context.grantedPill(context.getText(R.string.vb_permissions_granted))
        private val requestButton = context.actionPill(context.getText(R.string.vb_permissions_grant), action = request)

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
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
