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
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import java.text.Normalizer
import java.util.Locale

/** Pure, case/diacritic-insensitive substring match over the FAQ question and answer body. */
internal fun <T : FaqSearchItem> filterFaqs(items: List<T>, query: String): List<T> {
    val needle = faqSearchNormalize(query)
    if (needle.isEmpty()) return items
    return items.filter { item ->
        needle in faqSearchNormalize(item.question) || needle in faqSearchNormalize(item.answer)
    }
}

internal interface FaqSearchItem {
    val question: String
    val answer: String
}

internal fun faqSearchNormalize(text: String): String =
    Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}"), "")
        .lowercase(Locale.ROOT)

/**
 * Clean VitaBridge-styled FAQ & troubleshooting screen covering common real-world issues.
 */
class VitaBridgeFaqActivity : AppCompatActivity() {

    private data class FaqItem(
        override val question: String,
        override val answer: String,
        val actionLabel: String? = null,
        val onAction: (() -> Unit)? = null
    ) : FaqSearchItem

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        // Page skeleton (collapsing 20sp header + clipped scroll viewport) comes from the scaffold.
        val scaffold = VitaBridgePageScaffold.attach(this, getString(R.string.vb_ui_s_6c7866ab))
        val root = scaffold.content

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
            ) { startActivity(Intent(this, VitaBridgeKeepAliveActivity::class.java)) },
            FaqItem(
                question = this@VitaBridgeFaqActivity.getString(R.string.vb_faq_nfc_coexistence_q),
                answer = this@VitaBridgeFaqActivity.getString(R.string.vb_faq_nfc_coexistence_a),
            ),
        )

        val search = VitaBridgeSearchBar.create(
            this,
            getText(R.string.vb_faq_search_hint),
            bottomMarginDp = 10,
        )
        root.addView(search.card)

        val cardsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(cardsContainer)

        // Expand/collapse state is keyed by question so it survives instant filtering.
        val expanded = mutableSetOf<String>()
        expanded.add(faqs.first().question)

        fun renderFaqs(query: String) {
            cardsContainer.removeAllViews()
            val matches = filterFaqs(faqs, query)
            if (matches.isEmpty()) {
                val (card, inner) = VitaBridgeSurfaces.cardContainer(
                    this,
                    VitaBridgeSurfaces.Level.SURFACE,
                    bottomMarginDp = 10,
                )
                inner.addView(TextView(this).apply {
                    text = getString(R.string.vb_faq_no_results_title)
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_ink))
                    setPadding(dp(16), dp(16), dp(16), 0)
                })
                inner.addView(TextView(this).apply {
                    text = getString(R.string.vb_faq_no_results_subtitle)
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeFaqActivity, R.color.vb_ink2))
                    setPadding(dp(16), dp(6), dp(16), dp(12))
                })
                inner.addView(VitaBridgeButtons.full(
                    this@VitaBridgeFaqActivity,
                    getString(R.string.vb_faq_clear_search),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                    onClick = { search.input.text?.clear() },
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(16), 0, dp(16), dp(16)) }
                })
                cardsContainer.addView(card)
                return
            }

            matches.forEach { item ->
                val (card, inner) = VitaBridgeSurfaces.cardContainer(
                    this,
                    VitaBridgeSurfaces.Level.SURFACE,
                    bottomMarginDp = 10,
                )

                val answerBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    isVisible = item.question in expanded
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

                val chevron = VitaBridgeRows.chevron(this@VitaBridgeFaqActivity, tintRes = R.color.vb_ink4).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                    rotation = if (item.question in expanded) 90f else 0f
                }
                val qRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    isFocusable = true
                    VitaBridgeUiMode.applyRippleForeground(this)
                    setPadding(dp(16), dp(15), dp(14), dp(15))
                    setOnClickListener {
                        val isOpening = !answerBox.isVisible
                        if (isOpening) expanded.add(item.question) else expanded.remove(item.question)
                        answerBox.isVisible = isOpening
                        chevron.rotation = if (isOpening) 90f else 0f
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
                cardsContainer.addView(card)
            }
        }
        search.onQueryChanged { renderFaqs(it) }
        renderFaqs("")
        VitaBridgeUiMode.disableClippingRecursively(root)
    }
}
