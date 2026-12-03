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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AboutActivity
import nodomain.freeyourgadget.gadgetbridge.activities.welcome.VitaBridgeWelcomeDelegate
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.licenses.LicensesActivity
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils

/**
 * Dual-tab About screen clearly separating:
 * - Tab 1: 关于 VitaBridge (brand identity, build info, supported devices directory, FAQ, licenses)
 * - Tab 2: 关于 Gadgetbridge (upstream attribution, links, and 1-tap access to the original AboutActivity)
 */
class VitaBridgeAboutActivity : AppCompatActivity() {

    private var activeTab = 0 // 0 = VitaBridge, 1 = Gadgetbridge
    private lateinit var tabVb: TextView
    private lateinit var tabGb: TextView
    private lateinit var contentBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        // Page skeleton (collapsing 20sp header + clipped scroll viewport) comes from the scaffold.
        val scaffold = VitaBridgePageScaffold.attach(this, getString(R.string.vb_ui_s_599ad7e6))
        val root = scaffold.content

        // 2-tab segmented switcher: 关于 VitaBridge | 关于 Gadgetbridge
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply { bottomMargin = dp(16) }
        }
        tabVb = buildTab(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_4b571bdb)) {
            activeTab = 0
            renderContent()
        }
        tabGb = buildTab(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_419cc973)) {
            activeTab = 1
            renderContent()
        }
        tabBar.addView(tabVb)
        tabBar.addView(tabGb)
        root.addView(tabBar)

        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        root.addView(contentBox)

        renderContent()
    }

    private fun buildTab(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 13.5f
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setOnClickListener { onClick() }
        }
    }

    private fun styleTab(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setBackgroundResource(R.drawable.vb_bg_sheet_card_16)
            tv.setTextColor(ContextCompat.getColor(this, R.color.vb_ink))
            tv.setTypeface(null, Typeface.BOLD)
            tv.elevation = VitaBridgeUiMode.dp(this, 1).toFloat()
        } else {
            tv.setBackgroundColor(Color.TRANSPARENT)
            tv.setTextColor(ContextCompat.getColor(this, R.color.vb_ink3))
            tv.setTypeface(null, Typeface.NORMAL)
            tv.elevation = 0f
        }
    }

    private fun renderContent() {
        styleTab(tabVb, activeTab == 0)
        styleTab(tabGb, activeTab == 1)
        contentBox.removeAllViews()
        if (activeTab == 0) {
            renderVitaBridgeTab()
        } else {
            renderGadgetbridgeTab()
        }
        VitaBridgeUiMode.disableClippingRecursively(contentBox)
    }

    private fun renderVitaBridgeTab() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val versionStr = "${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_HASH_SHORT}${BuildConfig.GIT_DIRTY_STATUS})"

        // Brand hero card (Level.SURFACE: 20dp radius, 2dp elevation)
        val hero = VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE, bottomMarginDp = 14)
        val heroInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(22), dp(20), dp(20))
        }
        heroInner.addView(
            // INTENTIONAL STANDALONE: 64x64 app-icon squircle frame (18dp radius), not a content
            // surface. Allowlisted in VitaBridgeDesignSystemGuardTest.noScreenHandRollsMaterialCardView.
            MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
                radius = dp(18).toFloat()
                cardElevation = dp(2).toFloat()
                strokeWidth = 0
                addView(
                    ImageView(this@VitaBridgeAboutActivity).apply {
                        layoutParams = ViewGroup.LayoutParams(dp(64), dp(64))
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageResource(R.mipmap.ic_launcher)
                    }
                )
            }
        )
        heroInner.addView(
            TextView(this).apply {
                text = "VitaBridge"
                textSize = 21f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_ink))
                setPadding(0, dp(12), 0, dp(4))
            }
        )
        heroInner.addView(
            TextView(this).apply {
                text = "版本 $versionStr · 点击复制"
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_teal_ink))
                setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                setPadding(dp(12), dp(5), dp(12), dp(5))
                isClickable = true
                isFocusable = true
                setOnClickListener { copyBuildInfo() }
            }
        )
        heroInner.addView(
            TextView(this).apply {
                text = this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_f746c038)
                textSize = 13f
                gravity = Gravity.CENTER
                setLineSpacing(dp(3).toFloat(), 1f)
                setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_ink2))
                setPadding(0, dp(14), 0, 0)
            }
        )
        hero.addView(heroInner)
        contentBox.addView(hero)

        // Resources & Help card
        addActionCard(
            listOf(
                Triple(getString(R.string.vb_welcome_preview), getString(R.string.vb_welcome_preview_description)) {
                    startActivity(VitaBridgeWelcomeDelegate.previewIntent(this))
                },
                Triple(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_20502e27), this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_c3a17b0e)) {
                    startActivity(Intent(this, VitaBridgeSupportedDevicesActivity::class.java))
                },
                Triple(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_45a0172d), this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_9e153042)) {
                    startActivity(Intent(this, VitaBridgeFaqActivity::class.java))
                },
                Triple(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_d50afe85), "https://github.com/Loo1015/VitaBridge") {
                    openUrl("https://github.com/Loo1015/VitaBridge")
                },
                Triple(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_759d5c05), this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_7d76faa4)) {
                    startActivity(Intent(this, LicensesActivity::class.java))
                }
            )
        )
    }

    private fun renderGadgetbridgeTab() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        val card = VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE, bottomMarginDp = 14)
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        inner.addView(
            TextView(this).apply {
                text = this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_31605c2c)
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_ink))
            }
        )
        inner.addView(
            TextView(this).apply {
                text = this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_01757b08)
                textSize = 13f
                setLineSpacing(dp(3).toFloat(), 1f)
                setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_ink2))
                setPadding(0, dp(8), 0, 0)
            }
        )
        card.addView(inner)
        contentBox.addView(card)

        addActionCard(
            listOf(
                Triple(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_27ad6641), this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_13e97dce)) {
                    startActivity(Intent(this, AboutActivity::class.java))
                },
                Triple(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_0e4b4316), "https://gadgetbridge.org") {
                    openUrl("https://gadgetbridge.org")
                },
                Triple(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_2450e30b), "https://codeberg.org/Freeyourgadget/Gadgetbridge") {
                    openUrl("https://codeberg.org/Freeyourgadget/Gadgetbridge")
                },
                Triple(this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_e4092773), this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_c18aacae)) {
                    openUrl("https://gadgetbridge.org/contribute/donations/")
                }
            )
        )
    }

    private fun addActionCard(rows: List<Triple<String, String, () -> Unit>>) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val card = VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { idx, (title, subtitle, onClick) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this)
                setPadding(dp(16), dp(14), dp(14), dp(14))
                setOnClickListener { onClick() }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
                addView(
                    TextView(this@VitaBridgeAboutActivity).apply {
                        text = title
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_ink))
                    }
                )
                addView(
                    TextView(this@VitaBridgeAboutActivity).apply {
                        text = subtitle
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_ink3))
                        setPadding(0, dp(2), 0, 0)
                    }
                )
            }
            row.addView(col)
            row.addView(
                ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                    setImageResource(R.drawable.ic_vb_chev)
                    setColorFilter(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_ink4))
                }
            )
            box.addView(row)
            if (idx < rows.lastIndex) {
                VitaBridgeSurfaces.addDivider(box)
            }
        }
        card.addView(box)
        contentBox.addView(card)
    }

    private fun copyBuildInfo() {
        val text = "App: VitaBridge\nVersion: ${BuildConfig.VERSION_NAME}\nCommit: ${BuildConfig.GIT_HASH_SHORT}${BuildConfig.GIT_DIRTY_STATUS}\nFlavor: ${BuildConfig.FLAVOR}"
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("VitaBridge Build Info", text))
        Toast.makeText(this, this@VitaBridgeAboutActivity.getString(R.string.vb_ui_s_2df05316), Toast.LENGTH_SHORT).show()
    }

    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
}
