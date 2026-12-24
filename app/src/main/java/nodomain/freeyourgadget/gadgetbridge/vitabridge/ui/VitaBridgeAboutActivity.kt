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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeAppUpdater
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs

/**
 * Dual-tab About screen clearly separating:
 * - Tab 1: 关于 VitaBridge (brand identity, build info, supported devices directory, FAQ, licenses)
 * - Tab 2: 关于 Gadgetbridge (upstream attribution, links, and 1-tap access to the original AboutActivity)
 */
class VitaBridgeAboutActivity : AppCompatActivity() {

    private var activeTab = 0 // 0 = VitaBridge, 1 = Gadgetbridge
    private lateinit var tabs: VitaBridgeSegmentedControl.Handle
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
        tabs = VitaBridgeSegmentedControl.build(
            this,
            listOf(
                getString(R.string.vb_ui_s_4b571bdb),
                getString(R.string.vb_ui_s_419cc973),
            ),
            selectedIndex = activeTab,
            minSegmentHeightDp = 42,
            fillWidth = true,
        ) { index ->
            if (index != activeTab) {
                activeTab = index
                renderContent()
            }
        }
        tabs.root.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(16) }
        root.addView(tabs.root)

        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        root.addView(contentBox)

        renderContent()
    }

    private fun renderContent() {
        tabs.setSelectedIndex(activeTab)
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
                setCardBackgroundColor(android.graphics.Color.WHITE)
                radius = dp(18).toFloat()
                cardElevation = dp(2).toFloat()
                strokeWidth = dp(1).coerceAtLeast(1)
                strokeColor = ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_hair)
                preventCornerOverlap = true
                clipToOutline = true
                addView(
                    ImageView(this@VitaBridgeAboutActivity).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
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
                text = getString(R.string.vb_r2_hc_about_version_copy, versionStr)
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_button_tonal_ink))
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

        if (BuildConfig.INTERNET_ACCESS) {
            renderUpdatesCard()
        }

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
                Triple(getString(R.string.vb_methodology_title), getString(R.string.vb_methodology_about_subtitle)) {
                    startActivity(Intent(this, VitaBridgeDataMethodologyActivity::class.java))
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

    private fun renderUpdatesCard() {
        val prefs = VitaBridgePrefs(this)
        val cachedTag = VitaBridgeAppUpdater.hasCachedNewerUpdate(this)
        val card = VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE, bottomMarginDp = 14)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val checkSub = if (cachedTag != null) {
            getString(R.string.vb_update_check_sub_available, cachedTag)
        } else {
            getString(R.string.vb_update_check_sub_current, BuildConfig.VERSION_NAME)
        }
        val checkRow = VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_update_check_title),
            subtitle = checkSub,
            showChevron = true,
        ) {
            VitaBridgeUpdateUi.checkManually(this) {
                if (!isFinishing && !isDestroyed && activeTab == 0) {
                    renderContent()
                }
            }
        }
        if (cachedTag != null) {
            checkRow.subtitleView?.setTextColor(ContextCompat.getColor(this, R.color.vb_teal_ink))
            checkRow.subtitleView?.setTypeface(null, Typeface.BOLD)
        }
        box.addView(checkRow.root)
        VitaBridgeSurfaces.addDivider(box)
        box.addView(
            VitaBridgeRows.switchRow(
                this,
                title = getString(R.string.vb_update_auto_title),
                subtitle = getString(R.string.vb_update_auto_sub),
                checked = prefs.autoCheckUpdatesEnabled,
            ) { enabled ->
                prefs.autoCheckUpdatesEnabled = enabled
                if (!enabled) {
                    VitaBridgeUpdateUi.onUpdatePreferencesChanged()
                }
            }.root,
        )
        VitaBridgeSurfaces.addDivider(box)
        val defaultBeta = VitaBridgeAppUpdater.defaultIncludePrerelease()
        box.addView(
            VitaBridgeRows.switchRow(
                this,
                title = getString(R.string.vb_update_beta_title),
                subtitle = getString(R.string.vb_update_beta_sub),
                checked = prefs.includePrereleaseUpdates(defaultBeta),
            ) { includeBeta ->
                prefs.setIncludePrereleaseUpdates(includeBeta)
                prefs.availableUpdateTag = null
                VitaBridgeUpdateUi.onUpdatePreferencesChanged()
                checkRow.subtitleView?.apply {
                    text = getString(R.string.vb_update_check_sub_current, BuildConfig.VERSION_NAME)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeAboutActivity, R.color.vb_ink3))
                    setTypeface(null, Typeface.NORMAL)
                }
            }.root,
        )
        card.addView(box)
        contentBox.addView(card)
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
        val card = VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { idx, (title, subtitle, onClick) ->
            box.addView(
                VitaBridgeRows.row(
                    this,
                    title,
                    subtitle = subtitle,
                    showChevron = false,
                    onClick = onClick,
                ).root.apply {
                    // Links read a touch quieter than in-app navigation: the chevron uses ink4.
                    addView(VitaBridgeRows.chevron(this@VitaBridgeAboutActivity, tintRes = R.color.vb_ink4))
                },
            )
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
