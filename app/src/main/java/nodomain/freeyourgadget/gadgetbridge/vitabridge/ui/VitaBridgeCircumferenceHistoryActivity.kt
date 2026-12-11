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

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibrationResync
import java.time.LocalDate

/**
 * Direction A 2nd-level screen for managing daily tape-circumference calibration records.
 *
 * Uses [VitaBridgeSettingsPage] (collapsing AppBar + clipped NestedScrollView + 20dp white cards).
 * Supports toggling segmented calibration on/off without losing logged records, adding a record for
 * any date (same-day overwrites), editing existing entries, and deleting entries with confirmation.
 */
class VitaBridgeCircumferenceHistoryActivity : AppCompatActivity() {

    private lateinit var page: VitaBridgeSettingsPage

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        page = VitaBridgeSettingsPage(this, getString(R.string.vb_body_cal_history_title))
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::page.isInitialized) {
            render()
        }
    }

    internal fun render() {
        page.content.removeAllViews()
        val stored = VitaBridgeBodyCalibration.load(this)
        val records = stored.records.sortedWith(
            compareByDescending<VitaBridgeBodyCalibration.CircumferenceRecord> { it.recordedAtMs }
                .thenByDescending { it.updatedAtMs }
        )

        // Section 1: Master switch + quick add action
        val switchCard = page.section(getString(R.string.vb_body_cal_history_section_switch))
        page.toggle(
            parent = switchCard,
            title = getString(R.string.vb_body_cal_title),
            checked = stored.enabled,
            subtitle = getString(R.string.vb_body_cal_strength_hint),
        ) { checked ->
            val updated = VitaBridgeBodyCalibration.setEnabled(this, checked)
            if (updated.records.isNotEmpty()) {
                VitaBridgeBodyCalibrationResync.onCalibrationChanged(this)
            }
            render()
        }
        page.divider(switchCard)
        page.actionRow(
            parent = switchCard,
            title = getString(R.string.vb_body_cal_add_record),
            actionLabel = getString(R.string.vb_body_cal_add_action),
            subtitle = VitaBridgeBodyCalibrationDialog.subtitleForProfile(this),
            primary = true,
        ) {
            VitaBridgeBodyCalibrationDialog.showRecordEditor(
                context = this,
                scope = lifecycleScope,
                existingRecord = null,
                initialDate = LocalDate.now(),
            ) {
                render()
            }
        }

        // Section 2: Chronological (newest-first) circumference history
        val historyCard = page.section(getString(R.string.vb_body_cal_history_section_records_fmt, records.size))
        if (records.isEmpty()) {
            historyCard.addView(
                TextView(this).apply {
                    text = getString(R.string.vb_body_cal_history_empty)
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeCircumferenceHistoryActivity, R.color.vb_ink3))
                    setPadding(page.dp(16), page.dp(18), page.dp(16), page.dp(18))
                }
            )
            return
        }

        records.forEachIndexed { index, record ->
            val summary = buildRecordSubtitle(record)
            val displayDate = record.localDate.ifBlank { getString(R.string.vb_body_cal_legacy_baseline_label) }
            val deletePill = VitaBridgeButtons.rowCapsule(
                this,
                getString(R.string.vb_body_cal_delete_record),
                tone = VitaBridgeButtons.Tone.DANGER_TONAL,
                onClick = { confirmDelete(record) },
            )
            page.row(
                parent = historyCard,
                title = displayDate,
                subtitle = summary,
                trailing = deletePill,
                showChevron = false,
            ) {
                val parsedDate = runCatching { LocalDate.parse(record.localDate) }.getOrElse { LocalDate.now() }
                VitaBridgeBodyCalibrationDialog.showRecordEditor(
                    context = this,
                    scope = lifecycleScope,
                    existingRecord = record,
                    initialDate = parsedDate,
                ) {
                    render()
                }
            }
            if (index < records.lastIndex) {
                page.divider(historyCard)
            }
        }
    }

    private fun buildRecordSubtitle(record: VitaBridgeBodyCalibration.CircumferenceRecord): String {
        val parts = mutableListOf(
            getString(R.string.vb_body_cal_item_waist_fmt, VitaBridgeBodyCalibrationDialog.formatCm(record.waistCm))
        )
        record.neckCm?.takeIf { it.isFinite() }?.let {
            parts.add(getString(R.string.vb_body_cal_item_neck_fmt, VitaBridgeBodyCalibrationDialog.formatCm(it)))
        }
        record.hipCm?.takeIf { it.isFinite() }?.let {
            parts.add(getString(R.string.vb_body_cal_item_hip_fmt, VitaBridgeBodyCalibrationDialog.formatCm(it)))
        }
        return parts.joinToString(" · ")
    }

    private fun confirmDelete(record: VitaBridgeBodyCalibration.CircumferenceRecord) {
        val displayDate = record.localDate.ifBlank { getString(R.string.vb_body_cal_legacy_baseline_label) }
        VitaBridgeDialogs.showConfirm(
            context = this,
            title = getString(R.string.vb_body_cal_delete_confirm_title),
            message = getString(R.string.vb_body_cal_delete_confirm_msg, displayDate),
            positiveLabel = getString(R.string.vb_body_cal_delete_record),
            destructive = true,
        ) {
            VitaBridgeBodyCalibration.deleteRecord(this, record.id)
            VitaBridgeBodyCalibrationResync.onCalibrationChanged(this)
            GB.toast(this, getString(R.string.vb_body_cal_deleted_toast), Toast.LENGTH_SHORT, GB.INFO)
            render()
        }
    }

    companion object {
        @JvmStatic
        fun createIntent(context: Context): Intent =
            Intent(context, VitaBridgeCircumferenceHistoryActivity::class.java)
    }
}
