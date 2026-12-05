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

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils

/**
 * Transparent documentation screen inside "About & Help" explaining every on-device algorithm
 * VitaBridge applies to raw wearable and scale data (body fat calibration & EWMA, BMR & energy
 * expenditure, resting HR & curve smoothing, sleep & naps).
 */
class VitaBridgeDataMethodologyActivity : AppCompatActivity() {

    private data class SectionSpec(
        @StringRes val titleRes: Int,
        @StringRes val bodyRes: Int,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val scaffold = VitaBridgePageScaffold.attach(this, getString(R.string.vb_methodology_title))
        val root = scaffold.content
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        root.addView(VitaBridgeSurfaces.noticeBox(this, getString(R.string.vb_methodology_intro), topMarginDp = 0))

        val sections = listOf(
            SectionSpec(R.string.vb_methodology_sec_body_fat, R.string.vb_methodology_body_fat_body),
            SectionSpec(R.string.vb_methodology_sec_energy, R.string.vb_methodology_energy_body),
            SectionSpec(R.string.vb_methodology_sec_hr, R.string.vb_methodology_hr_body),
            SectionSpec(R.string.vb_methodology_sec_sleep, R.string.vb_methodology_sleep_body),
            SectionSpec(R.string.vb_methodology_sec_open_ingest, R.string.vb_methodology_open_ingest_body),
        )

        sections.forEach { section ->
            root.addView(VitaBridgeSurfaces.sectionHeader(this, getString(section.titleRes), topPaddingDp = 16))
            val (card, body) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.SURFACE)
            body.setPadding(dp(16), dp(14), dp(16), dp(14))
            body.addView(
                TextView(this).apply {
                    text = getString(section.bodyRes)
                    textSize = 13f
                    setLineSpacing(dp(4).toFloat(), 1f)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeDataMethodologyActivity, R.color.vb_ink2))
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            root.addView(card)
        }

        root.addView(VitaBridgeSurfaces.noticeBox(this, getString(R.string.vb_methodology_footer), topMarginDp = 16))
    }
}
