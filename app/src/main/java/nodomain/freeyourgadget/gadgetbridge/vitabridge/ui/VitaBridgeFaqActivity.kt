/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils

/**
 * Clean VitaBridge-styled FAQ & troubleshooting screen covering common real-world issues.
 */
class VitaBridgeFaqActivity : AppCompatActivity() {

    private data class FaqItem(
        val question: String,
        val answer: String,
        val actionLabel: String? = null,
        val onAction: (() -> Unit)? = null
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val scroll = NestedScrollView(this).apply {
            VitaBridgeUiMode.applyPaperOrBlackBackground(this)
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = true
            clipToPadding = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }

        val header = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }
        header.addView(
            FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setBackgroundResource(R.drawable.vb_bg_round_btn)
                elevation = dp(2).toFloat()
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this, 20)
                setOnClickListener { finish() }
                addView(
                    ImageView(this@VitaBridgeFaqActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                        setImageResource(R.drawable.ic_vb_back)
                        setColorFilter(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_ink))
                    }
                )
            }
        )
        header.addView(
            TextView(this).apply {
                text = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_6c7866ab)
                textSize = 22f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_ink))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                }
            }
        )
        root.addView(header)

        val faqs = listOf(
            FaqItem(
                question = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_9ad0f46c),
                answer = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_81ff498d),
                actionLabel = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_c6052d03)
            ) { startActivity(Intent(this, VitaBridgeKeepAliveActivity::class.java)) },
            FaqItem(
                question = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_48eacccc),
                answer = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_b4dbd77a)
            ),
            FaqItem(
                question = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_fa1d8c0c),
                answer = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_c7880de7)
            ),
            FaqItem(
                question = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_704a90e7),
                answer = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_2d5d8781),
                actionLabel = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_096977ed)
            ) {
                startActivity(
                    VitaBridgeSettingsGroupActivity.createIntent(this, VitaBridgeSettingsGroupActivity.MODE_SCALE_POWER)
                )
            },
            FaqItem(
                question = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_478efd9b),
                answer = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_9d809d1d)
            ),
            FaqItem(
                question = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_a49c6781),
                answer = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_cebd88d2),
                actionLabel = this@VitaBridgeFaqActivity.getString(R.string.vb_ui_s_9480ca50)
            ) { startActivity(Intent(this, VitaBridgeKeepAliveActivity::class.java)) }
        )

        faqs.forEachIndexed { idx, item ->
            val card = MaterialCardView(this).apply {
                radius = dp(18).toFloat()
                cardElevation = dp(2).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_sheet))
                strokeWidth = 0
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

            val answerBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isVisible = idx == 0
                setPadding(dp(16), 0, dp(16), dp(16))
            }
            answerBox.addView(
                TextView(this).apply {
                    text = item.answer
                    textSize = 13f
                    setLineSpacing(dp(3).toFloat(), 1f)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_ink2))
                }
            )
            if (item.actionLabel != null && item.onAction != null) {
                answerBox.addView(
                    TextView(this).apply {
                        text = item.actionLabel
                        textSize = 12.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_teal_ink))
                        setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                        setPadding(dp(14), dp(7), dp(14), dp(7))
                        isClickable = true
                        isFocusable = true
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(12) }
                        setOnClickListener { item.onAction.invoke() }
                    }
                )
            }

            val chevron = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                rotation = if (idx == 0) 90f else 0f
                setImageResource(R.drawable.ic_vb_chev)
                setColorFilter(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_ink4))
            }
            val qRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this)
                setPadding(dp(16), dp(15), dp(14), dp(15))
                setOnClickListener {
                    val next = !answerBox.isVisible
                    answerBox.isVisible = next
                    chevron.rotation = if (next) 90f else 0f
                }
            }
            qRow.addView(
                TextView(this).apply {
                    text = item.question
                    textSize = 14.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_ink))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(10)
                    }
                }
            )
            qRow.addView(chevron)

            inner.addView(qRow)
            inner.addView(answerBox)
            card.addView(inner)
            root.addView(card)
        }

        scroll.addView(root)
        setContentView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(20), bars.top + dp(10), dp(20), bars.bottom + dp(36))
            insets
        }
        VitaBridgeUiMode.disableClippingRecursively(root)
    }
}
