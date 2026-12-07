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

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils

/**
 * Transparent documentation screen inside "About & Help" explaining every on-device algorithm
 * VitaBridge applies to raw wearable and scale data using scannable Direction A cards.
 */
class VitaBridgeDataMethodologyActivity : AppCompatActivity() {

    internal data class ItemSpec(
        @StringRes val titleRes: Int,
        @StringRes val tagRes: Int,
        @StringRes val descRes: Int,
        @StringRes val formulaRes: Int? = null,
    )

    internal data class SectionSpec(
        @StringRes val titleRes: Int,
        @ColorRes val accentColorRes: Int,
        val items: List<ItemSpec>,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val scaffold = VitaBridgePageScaffold.attach(this, getString(R.string.vb_methodology_title))
        val root = scaffold.content

        root.addView(VitaBridgeSurfaces.noticeBox(this, getString(R.string.vb_methodology_intro), topMarginDp = 0))
        root.addView(buildPrinciplesRow())

        sections().forEach { section ->
            root.addView(VitaBridgeSurfaces.sectionHeader(this, getString(section.titleRes), topPaddingDp = 16, bottomPaddingDp = 8))
            val (card, body) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.SURFACE)
            section.items.forEachIndexed { index, item ->
                if (index > 0) VitaBridgeSurfaces.addDivider(body)
                body.addView(buildItemRow(item, section.accentColorRes))
            }
            root.addView(card)
        }

        root.addView(VitaBridgeSurfaces.noticeBox(this, getString(R.string.vb_methodology_footer), topMarginDp = 16))
    }

    private fun buildPrinciplesRow(): View {
        val labels = listOf(
            R.string.vb_methodology_pill_local,
            R.string.vb_methodology_pill_raw,
            R.string.vb_methodology_pill_open,
        )
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
            labels.forEachIndexed { index, resId ->
                addView(
                    TextView(this@VitaBridgeDataMethodologyActivity).apply {
                        text = getString(resId)
                        textSize = 12f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(color(R.color.vb_teal_ink))
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                    },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        if (index > 0) marginStart = dp(8)
                    },
                )
            }
        }
    }

    private fun buildItemRow(item: ItemSpec, @ColorRes accentColorRes: Int): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color(accentColorRes))
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) },
        )
        header.addView(
            TextView(this).apply {
                text = getString(item.titleRes)
                textSize = 14.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(color(R.color.vb_ink))
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
        )
        header.addView(
            TextView(this).apply {
                text = getString(item.tagRes)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(color(R.color.vb_ink2))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(99).toFloat()
                    setColor(color(R.color.vb_sunk))
                    setStroke(dp(1).coerceAtLeast(1), color(R.color.vb_hair))
                }
                setPadding(dp(9), dp(3), dp(9), dp(3))
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        container.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        container.addView(
            TextView(this).apply {
                text = getString(item.descRes)
                textSize = 12.5f
                setLineSpacing(dp(3).toFloat(), 1f)
                setTextColor(color(R.color.vb_ink2))
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(6)
                marginStart = dp(15)
            },
        )

        item.formulaRes?.let { formulaId ->
            container.addView(
                TextView(this).apply {
                    text = getString(formulaId)
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setTextColor(color(R.color.vb_ink))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(10).toFloat()
                        setColor(color(R.color.vb_sunk))
                    }
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(8)
                    marginStart = dp(15)
                },
            )
        }
        return container
    }

    private fun dp(value: Int): Int = VitaBridgeUiMode.dp(this, value)

    private fun color(@ColorRes res: Int): Int = ContextCompat.getColor(this, res)

    companion object {
        internal fun sections(): List<SectionSpec> = listOf(
            SectionSpec(
                titleRes = R.string.vb_methodology_sec_body_fat,
                accentColorRes = R.color.vb_teal,
                items = listOf(
                    ItemSpec(R.string.vb_methodology_bf_default_title, R.string.vb_methodology_bf_default_tag, R.string.vb_methodology_bf_default_desc),
                    ItemSpec(R.string.vb_methodology_bf_cal_title, R.string.vb_methodology_bf_cal_tag, R.string.vb_methodology_bf_cal_desc, R.string.vb_methodology_bf_cal_formula),
                    ItemSpec(R.string.vb_methodology_bf_ewma_title, R.string.vb_methodology_bf_ewma_tag, R.string.vb_methodology_bf_ewma_desc, R.string.vb_methodology_bf_ewma_formula),
                    ItemSpec(R.string.vb_methodology_bf_skip_title, R.string.vb_methodology_bf_skip_tag, R.string.vb_methodology_bf_skip_desc),
                ),
            ),
            SectionSpec(
                titleRes = R.string.vb_methodology_sec_energy,
                accentColorRes = R.color.vb_orange,
                items = listOf(
                    ItemSpec(R.string.vb_methodology_en_bmr_title, R.string.vb_methodology_en_bmr_tag, R.string.vb_methodology_en_bmr_desc, R.string.vb_methodology_en_bmr_formula),
                    ItemSpec(R.string.vb_methodology_en_neat_title, R.string.vb_methodology_en_neat_tag, R.string.vb_methodology_en_neat_desc),
                    ItemSpec(R.string.vb_methodology_en_eat_title, R.string.vb_methodology_en_eat_tag, R.string.vb_methodology_en_eat_desc, R.string.vb_methodology_en_eat_formula),
                ),
            ),
            SectionSpec(
                titleRes = R.string.vb_methodology_sec_hr,
                accentColorRes = R.color.vb_coral,
                items = listOf(
                    ItemSpec(R.string.vb_methodology_hr_rest_title, R.string.vb_methodology_hr_rest_tag, R.string.vb_methodology_hr_rest_desc),
                    ItemSpec(R.string.vb_methodology_hr_smooth_title, R.string.vb_methodology_hr_smooth_tag, R.string.vb_methodology_hr_smooth_desc),
                ),
            ),
            SectionSpec(
                titleRes = R.string.vb_methodology_sec_sleep,
                accentColorRes = R.color.vb_deep,
                items = listOf(
                    ItemSpec(R.string.vb_methodology_slp_main_title, R.string.vb_methodology_slp_main_tag, R.string.vb_methodology_slp_main_desc),
                    ItemSpec(R.string.vb_methodology_slp_nap_title, R.string.vb_methodology_slp_nap_tag, R.string.vb_methodology_slp_nap_desc),
                ),
            ),
            SectionSpec(
                titleRes = R.string.vb_methodology_sec_open_ingest,
                accentColorRes = R.color.vb_sky,
                items = listOf(
                    ItemSpec(R.string.vb_methodology_ing_import_title, R.string.vb_methodology_ing_import_tag, R.string.vb_methodology_ing_import_desc),
                    ItemSpec(R.string.vb_methodology_ing_merge_title, R.string.vb_methodology_ing_merge_tag, R.string.vb_methodology_ing_merge_desc),
                    ItemSpec(R.string.vb_methodology_ing_fallback_title, R.string.vb_methodology_ing_fallback_tag, R.string.vb_methodology_ing_fallback_desc),
                ),
            ),
        )
    }
}
