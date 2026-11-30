package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint

internal class VitaBridgeSettingsPage(private val activity: AppCompatActivity, title: String) {
    val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val theme = ThemeEntryPoint.themeRepository(activity).themeSettings.value
    val isDark = theme.isDark(activity.resources.configuration)

    init {
        val header = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
            addView(FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                contentDescription = "返回"
                setOnClickListener { activity.finish() }
                isFocusable = true
                foreground = ripple()
                addView(ImageView(activity).apply {
                    setBackgroundResource(R.drawable.vb_bg_round_btn)
                    setImageResource(R.drawable.ic_vb_back)
                    setColorFilter(color(R.color.vb_ink))
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    layoutParams = FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER)
                })
            })
            addView(label(title, 22f, R.color.vb_ink, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    marginStart = dp(8)
                }
                ViewCompat.setAccessibilityHeading(this, true)
            })
        }
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(36))
            addView(header)
            addView(content)
        }
        val scroll = NestedScrollView(activity).apply {
            if (isDark && theme.amoledBlack) {
                setBackgroundColor(Color.BLACK)
            } else {
                setBackgroundResource(R.drawable.vb_bg_paper_canvas)
            }
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            this.clipToPadding = false
            addView(root)
        }
        activity.setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(dp(20) + bars.left, dp(10) + bars.top, dp(20) + bars.right, dp(36) + bars.bottom)
            insets
        }
        VitaBridgeUiMode.disableClippingRecursively(root)
    }

    fun dp(value: Int): Int = VitaBridgeUiMode.dp(activity, value)
    fun color(res: Int): Int = ContextCompat.getColor(activity, res)

    fun label(text: String, size: Float, colorRes: Int, bold: Boolean = false) = TextView(activity).apply {
        this.text = text
        textSize = size
        setTextColor(color(colorRes))
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    fun section(title: String): LinearLayout {
        content.addView(label(title, 13f, R.color.vb_ink2, bold = true).apply {
            setPadding(dp(2), dp(14), 0, dp(8))
            ViewCompat.setAccessibilityHeading(this, true)
        })
        val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        content.addView(MaterialCardView(activity).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            strokeWidth = if (theme.areContrastingSurfacesEnabled(isDark)) dp(1) else 0
            setStrokeColor(color(R.color.vb_hair))
            setCardBackgroundColor(color(R.color.vb_sheet))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) }
            addView(rows)
        })
        return rows
    }

    fun divider(parent: LinearLayout) {
        parent.addView(View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            }
            setBackgroundColor(color(R.color.vb_hair))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
    }

    fun row(
        parent: LinearLayout,
        title: String,
        subtitle: String? = null,
        trailing: View? = null,
        onClick: (() -> Unit)? = null
    ): TextView? {
        val subtitleView = subtitle?.let { label(it, 12f, R.color.vb_ink2) }
        val line = LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(16), dp(12), dp(14), dp(12))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10) }
                addView(label(title, 15f, R.color.vb_ink, bold = true))
                subtitleView?.let {
                    it.setPadding(0, dp(3), 0, 0)
                    addView(it)
                }
            })
            if (trailing != null) addView(trailing)
            if (onClick != null) {
                setOnClickListener { onClick() }
                isFocusable = true
                foreground = ripple()
                addView(ImageView(activity).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        if (trailing != null) marginStart = dp(10)
                    }
                    setImageResource(R.drawable.ic_vb_chev)
                    setColorFilter(color(R.color.vb_ink3))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }
        }
        parent.addView(line)
        return subtitleView
    }

    fun toggle(
        parent: LinearLayout,
        title: String,
        checked: Boolean,
        subtitle: String? = null,
        onChange: (Boolean) -> Unit
    ): MaterialSwitch {
        val control = MaterialSwitch(activity).apply {
            isChecked = checked
            minimumHeight = dp(48)
            contentDescription = title
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        row(parent, title, subtitle, control)
        return control
    }

    fun pill(text: String, primary: Boolean, onClick: () -> Unit) = AppCompatButton(activity).apply {
        this.text = text
        isAllCaps = false
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setTextColor(if (primary) Color.rgb(15, 34, 48) else color(R.color.vb_ink))
        setPadding(dp(14), 0, dp(14), 0)
        minimumHeight = dp(48)
        minWidth = 0
        minimumWidth = 0
        supportBackgroundTintList = null
        val fill = ContextCompat.getDrawable(
            activity,
            if (primary) R.drawable.vb_bg_pill_teal_solid else R.drawable.vb_bg_pill_sunk
        )
        background = RippleDrawable(ColorStateList.valueOf(color(R.color.vb_hair)), fill, null)
        setOnClickListener { onClick() }
    }

    fun dot(colorRes: Int) = View(activity).apply {
        layoutParams = LinearLayout.LayoutParams(dp(10), dp(10))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color(colorRes))
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun ripple() = RippleDrawable(
        ColorStateList.valueOf(color(R.color.vb_hair)),
        null,
        GradientDrawable().apply { setColor(Color.WHITE) }
    )
}
