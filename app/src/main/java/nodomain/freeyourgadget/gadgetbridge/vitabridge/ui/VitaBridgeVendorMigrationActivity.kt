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
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeImportedHistorySync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ExportVendor
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportBatchSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorMigrationViewModel.ErrorKind
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorMigrationViewModel.UiState
import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Direction A screen for offline, brand-neutral migration of historical health data from
 * official vendor export packages (Zepp Life, Mi Fitness, Huawei / Honor Health).
 */
class VitaBridgeVendorMigrationActivity : AppCompatActivity() {

    private lateinit var viewModel: VitaBridgeVendorMigrationViewModel
    private lateinit var page: VitaBridgeSettingsPage
    private lateinit var stateContainer: LinearLayout
    private lateinit var batchesContainer: LinearLayout

    private var passwordDialog: AlertDialog? = null
    private var shownPasswordRequestId: Long = -1L

    private val importedAtFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    private val zipPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            viewModel.onArchiveSelected(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        viewModel = ViewModelProvider(this)[VitaBridgeVendorMigrationViewModel::class.java]
        page = VitaBridgeSettingsPage(this, getString(R.string.vb_migration_title))

        buildGuideSection()

        stateContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        page.content.addView(stateContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        batchesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        page.content.addView(batchesContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { renderState(it) }
                }
                launch {
                    viewModel.batches.collect { renderBatches(it) }
                }
            }
        }
    }

    override fun onDestroy() {
        passwordDialog?.dismiss()
        passwordDialog = null
        super.onDestroy()
    }

    private fun buildGuideSection() {
        val card = page.section(getString(R.string.vb_migration_intro_section))
        val dp = page::dp

        val introWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        introWrap.addView(page.label(getString(R.string.vb_migration_intro_desc), 12.5f, R.color.vb_ink2).apply {
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        card.addView(introWrap)
        page.divider(card)

        page.row(
            card,
            title = getString(R.string.vb_migration_vendor_zepp_life),
            subtitle = getString(R.string.vb_migration_guide_zepp_life),
            badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_file, R.color.vb_teal_ink, R.color.vb_teal_tint),
            showChevron = false,
        )
        page.divider(card)

        page.row(
            card,
            title = getString(R.string.vb_migration_vendor_mi_fitness),
            subtitle = getString(R.string.vb_migration_guide_mi_fitness),
            badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_file, R.color.vb_teal_ink, R.color.vb_teal_tint),
            showChevron = false,
        )
        page.divider(card)

        val huaweiTitle = "${getString(R.string.vb_migration_vendor_huawei_health)} · ${getString(R.string.vb_migration_vendor_experimental_badge)}"
        page.row(
            card,
            title = huaweiTitle,
            subtitle = getString(R.string.vb_migration_guide_huawei_health),
            badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_key, R.color.vb_ink2, R.color.vb_sunk),
            showChevron = false,
        )
        page.divider(card)

        val actionWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(14))
        }
        actionWrap.addView(
            VitaBridgeButtons.full(
                this,
                getString(R.string.vb_migration_select_zip_button),
                tone = VitaBridgeButtons.Tone.PRIMARY,
            ) {
                launchZipPicker()
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        card.addView(actionWrap)
    }

    private fun launchZipPicker() {
        zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
    }

    private fun renderState(state: UiState) {
        if (state !is UiState.PasswordRequired) {
            passwordDialog?.dismiss()
            passwordDialog = null
            shownPasswordRequestId = -1L
        }

        stateContainer.removeAllViews()
        val host = VitaBridgeSettingsPage(this, stateContainer)
        val dp = host::dp

        when (state) {
            UiState.Idle -> Unit

            UiState.Staging -> renderProgressCard(host, getString(R.string.vb_migration_status_staging), null)

            is UiState.Previewing -> renderProgressCard(host, getString(R.string.vb_migration_status_previewing), state.fileName)

            is UiState.Importing -> renderProgressCard(host, getString(R.string.vb_migration_status_importing), state.fileName)

            is UiState.PasswordRequired -> {
                renderProgressCard(host, getString(R.string.vb_migration_password_title), state.fileName)
                if (shownPasswordRequestId != state.requestId || passwordDialog?.isShowing != true) {
                    shownPasswordRequestId = state.requestId
                    showPasswordDialog(state)
                }
            }

            is UiState.PreviewReady -> renderPreviewCard(host, state, dp)

            is UiState.ImportSucceeded -> renderSuccessCard(host, state, dp)

            is UiState.Error -> renderErrorCard(host, state, dp)
        }
    }

    private fun renderProgressCard(host: VitaBridgeSettingsPage, message: String, fileName: String?) {
        val dp = host::dp
        val card = host.section(topMarginDp = 12)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        row.addView(ProgressBar(this).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginEnd = dp(14)
            }
        })
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        textCol.addView(host.label(message, 14.5f, R.color.vb_ink, bold = true))
        if (!fileName.isNullOrBlank()) {
            textCol.addView(host.label(fileName, 12.5f, R.color.vb_ink3).apply {
                setPadding(0, dp(3), 0, 0)
            })
        }
        row.addView(textCol)
        card.addView(row)
    }

    private fun renderPreviewCard(host: VitaBridgeSettingsPage, state: UiState.PreviewReady, dp: (Int) -> Int) {
        val preview = state.preview
        val card = host.section(getString(R.string.vb_migration_preview_section))

        val vendorTitle = vendorLabelWithBadge(preview.vendor)
        val dateRangeText = if (preview.dateMin != null && preview.dateMax != null) {
            getString(R.string.vb_migration_preview_date_range_fmt, preview.dateMin, preview.dateMax)
        } else {
            getString(R.string.vb_migration_preview_date_unknown)
        }

        host.row(card, getString(R.string.vb_migration_preview_file), subtitle = state.fileName, showChevron = false)
        host.divider(card)
        host.row(card, getString(R.string.vb_migration_preview_vendor), subtitle = vendorTitle, showChevron = false)
        host.divider(card)
        host.row(card, getString(R.string.vb_migration_preview_date_range), subtitle = dateRangeText, showChevron = false)
        host.divider(card)

        val statsBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
        }
        addPreviewStatLine(statsBlock, getString(R.string.vb_migration_preview_weights), getString(R.string.vb_migration_preview_count_fmt, preview.weightCount), dp)
        addPreviewStatLine(statsBlock, getString(R.string.vb_migration_preview_activity), getString(R.string.vb_migration_preview_count_fmt, preview.dailyActivityCount), dp)
        addPreviewStatLine(statsBlock, getString(R.string.vb_migration_preview_sleep), getString(R.string.vb_migration_preview_count_fmt, preview.sleepCount), dp)
        addPreviewStatLine(
            statsBlock,
            getString(R.string.vb_migration_preview_vitals),
            getString(R.string.vb_migration_preview_vitals_fmt, preview.vitalDailyCount, preview.vitalPointCount),
            dp,
        )
        addPreviewStatLine(
            statsBlock,
            getString(R.string.vb_migration_preview_workouts),
            getString(R.string.vb_migration_preview_count_fmt, preview.workoutCount),
            dp,
        )

        if (preview.skippedSubUserWeights > 0) {
            statsBlock.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_migration_preview_subuser_filtered, preview.skippedSubUserWeights),
                    topMarginDp = 10,
                )
            )
        }
        if (preview.overlappingBatches.isNotEmpty()) {
            statsBlock.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_migration_preview_overlap_notice, preview.overlappingBatches.size),
                    topMarginDp = 10,
                )
            )
        }
        val extraWarnings = if (preview.skippedSubUserWeights > 0) {
            preview.warnings.filterNot { it.contains("subUser", ignoreCase = true) }
        } else {
            preview.warnings
        }
        if (extraWarnings.isNotEmpty()) {
            statsBlock.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    extraWarnings.joinToString("\n"),
                    topMarginDp = 10,
                )
            )
        }

        val isEmpty = preview.totalRecordCount <= 0
        val isUpgrade = preview.alreadyImportedBatchId != null && preview.existingBatchCanUpgrade
        val isBlockedDuplicate = preview.alreadyImportedBatchId != null && !preview.existingBatchCanUpgrade
        if (isEmpty) {
            statsBlock.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_migration_preview_empty_notice),
                    topMarginDp = 10,
                )
            )
        } else if (isUpgrade) {
            statsBlock.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_migration_preview_upgrade_notice),
                    topMarginDp = 10,
                )
            )
        } else if (isBlockedDuplicate) {
            statsBlock.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_migration_preview_duplicate_notice),
                    topMarginDp = 10,
                )
            )
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        }
        val canProceed = !isEmpty && !isBlockedDuplicate
        btnRow.addView(
            VitaBridgeButtons.full(
                this,
                getString(R.string.vb_migration_cancel_preview),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) {
                viewModel.cancelPreview()
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (canProceed) marginEnd = dp(8)
            },
        )
        if (canProceed) {
            btnRow.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(if (isUpgrade) R.string.vb_migration_confirm_update else R.string.vb_migration_confirm_import),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                ) {
                    viewModel.confirmImport()
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
        }
        statsBlock.addView(btnRow)
        card.addView(statsBlock)
    }

    private fun renderSuccessCard(host: VitaBridgeSettingsPage, state: UiState.ImportSucceeded, dp: (Int) -> Int) {
        val card = host.section(getString(R.string.vb_migration_success_section))
        host.row(
            card,
            title = getString(R.string.vb_migration_success_title, state.summary.totalRecordCount),
            subtitle = getString(R.string.vb_migration_success_subtitle),
            badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_check, R.color.vb_teal_ink, R.color.vb_teal_tint),
            showChevron = false,
        )
        if (state.showCloudBackfillCta) {
            host.divider(card)
            val cloudWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(14))
            }
            cloudWrap.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_migration_cloud_prompt),
                    topMarginDp = 0,
                )
            )
            cloudWrap.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_migration_cloud_open_button),
                    tone = VitaBridgeButtons.Tone.TONAL,
                ) {
                    startActivity(VitaBridgeDataOutletsActivity.createIntent(this))
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(10)
                },
            )
            card.addView(cloudWrap)
        }
    }

    private fun renderErrorCard(host: VitaBridgeSettingsPage, state: UiState.Error, dp: (Int) -> Int) {
        val card = host.section(getString(R.string.vb_migration_error_section))
        val message = when (state.kind) {
            ErrorKind.UNRECOGNIZED_VENDOR -> getString(R.string.vb_migration_error_unrecognized)
            ErrorKind.INVALID_ARCHIVE -> getString(R.string.vb_migration_error_invalid)
            ErrorKind.LIMIT_EXCEEDED -> getString(R.string.vb_migration_error_limit)
            ErrorKind.INSUFFICIENT_SPACE -> getString(R.string.vb_migration_error_space)
            ErrorKind.EMPTY_IMPORT -> getString(R.string.vb_migration_error_empty)
            ErrorKind.DUPLICATE_IMPORT -> getString(R.string.vb_migration_error_duplicate)
            ErrorKind.GENERIC -> getString(
                R.string.vb_migration_error_generic,
                state.detailMessage ?: getString(R.string.vb_migration_error_invalid),
            )
        }
        host.row(
            card,
            title = getString(R.string.vb_migration_error_section),
            subtitle = message,
            badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_info, R.color.vb_coral, R.color.vb_coral_tint),
            showChevron = false,
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(14))
        }
        if (state.canExportDiagnostic) {
            body.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_migration_diag_hint),
                    topMarginDp = 4,
                )
            )
            val diagRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(10)
                }
            }
            diagRow.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_migration_diag_share),
                    tone = VitaBridgeButtons.Tone.TONAL,
                ) {
                    shareDiagnosticFile()
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) },
            )
            diagRow.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_migration_diag_copy),
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                ) {
                    copyDiagnosticToClipboard()
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            body.addView(diagRow)
        }
        body.addView(
            VitaBridgeButtons.full(
                this,
                getString(R.string.vb_migration_choose_another_zip),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) {
                launchZipPicker()
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        card.addView(body)
    }

    private fun renderBatches(batches: List<ImportBatchSummary>) {
        batchesContainer.removeAllViews()
        val host = VitaBridgeSettingsPage(this, batchesContainer)
        val dp = host::dp
        val card = host.section(getString(R.string.vb_migration_batches_section))

        if (batches.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
            emptyBox.addView(host.label(getString(R.string.vb_migration_batches_empty), 13f, R.color.vb_ink3))
            card.addView(emptyBox)
            return
        }

        val zone = ZoneId.systemDefault()
        batches.forEachIndexed { idx, batch ->
            if (idx > 0) host.divider(card)
            val dateRange = if (batch.dateMin != null && batch.dateMax != null) {
                getString(R.string.vb_migration_preview_date_range_fmt, batch.dateMin, batch.dateMax)
            } else {
                getString(R.string.vb_migration_preview_date_unknown)
            }
            val importedTime = Instant.ofEpochMilli(batch.importedAtMs).atZone(zone).format(importedAtFmt)
            val title = vendorLabelWithBadge(batch.vendor)
            val subtitle = buildString {
                append(getString(R.string.vb_migration_batch_meta_fmt, batch.fileName, dateRange, batch.totalRecordCount))
                append('\n')
                append(getString(R.string.vb_migration_batch_imported_fmt, importedTime, batchRecordBreakdown(batch)))
            }
            host.actionRow(
                parent = card,
                title = title,
                actionLabel = getString(R.string.vb_migration_batch_undo),
                subtitle = subtitle,
                iconRes = R.drawable.ic_vb_db,
                danger = true,
            ) {
                confirmUndoBatch(batch)
            }
        }
    }

    private fun confirmUndoBatch(batch: ImportBatchSummary) {
        VitaBridgeDialogs.showConfirm(
            context = this,
            title = getString(R.string.vb_migration_undo_confirm_title),
            message = getString(R.string.vb_migration_undo_confirm_msg, batch.totalRecordCount, batch.fileName),
            positiveLabel = getString(R.string.vb_migration_batch_undo),
            destructive = true,
        ) {
            viewModel.deleteBatch(batch.batchId) { removed ->
                if (removed && !isFinishing) {
                    Toast.makeText(this, R.string.vb_migration_undo_done_toast, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun showPasswordDialog(state: UiState.PasswordRequired) {
        passwordDialog?.dismiss()
        val field = VitaBridgeDialogs.createInputField(
            context = this,
            spec = VitaBridgeDialogs.InputFieldSpec(
                label = getString(R.string.vb_migration_password_label),
                hint = getString(R.string.vb_migration_password_hint),
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ),
            allowAutofill = false,
        )
        if (state.wrongPassword) {
            field.showError(getString(R.string.vb_migration_password_wrong))
        }
        var handled = false
        val dialog = VitaBridgeDialogs.showCustomForm(
            context = this,
            title = getString(R.string.vb_migration_password_title),
            subtitle = getString(R.string.vb_migration_password_subtitle),
            bodyView = field.root,
            positiveLabel = getString(R.string.vb_migration_password_confirm),
            negativeLabel = getString(android.R.string.cancel),
            onCancel = {
                if (!handled) {
                    handled = true
                    field.edit.text?.clear()
                    viewModel.cancelPasswordPrompt()
                }
            },
            onPositive = { dlg, _ ->
                val editable = field.edit.text
                if (editable.isNullOrEmpty()) {
                    field.showError(getString(R.string.vb_migration_password_empty))
                    return@showCustomForm
                }
                val chars = CharArray(editable.length)
                TextUtils.getChars(editable, 0, editable.length, chars, 0)
                editable.clear()
                handled = true
                dlg.dismiss()
                viewModel.submitPassword(chars)
            },
        )
        dialog.setOnCancelListener {
            if (!handled) {
                handled = true
                field.edit.text?.clear()
                viewModel.cancelPasswordPrompt()
            }
        }
        dialog.setOnDismissListener {
            field.edit.text?.clear()
            if (passwordDialog === dialog) {
                passwordDialog = null
            }
        }
        passwordDialog = dialog
    }

    private fun shareDiagnosticFile() {
        lifecycleScope.launch {
            val result = viewModel.buildDiagnosticJson()
            val json = result.getOrNull()
            if (json == null) {
                Toast.makeText(this@VitaBridgeVendorMigrationActivity, R.string.vb_migration_diag_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val rawDir = File(cacheDir, "raw")
                    rawDir.mkdirs()
                    rawDir.listFiles()?.forEach { existing ->
                        if (existing.isFile && existing.name.startsWith(DIAG_FILE_PREFIX) && existing.name.endsWith(".json")) {
                            existing.delete()
                        }
                    }
                    val target = File(rawDir, "${DIAG_FILE_PREFIX}${System.currentTimeMillis()}.json")
                    target.writeText(json, StandardCharsets.UTF_8)
                    target
                }.getOrNull()
            }
            if (file == null) {
                Toast.makeText(this@VitaBridgeVendorMigrationActivity, R.string.vb_migration_diag_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            runCatching {
                val uri = FileProvider.getUriForFile(
                    this@VitaBridgeVendorMigrationActivity,
                    "${packageName}.screenshot_provider",
                    file,
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    clipData = ClipData.newRawUri(file.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(shareIntent, getString(R.string.vb_migration_diag_share_chooser)))
            }.onFailure {
                Toast.makeText(this@VitaBridgeVendorMigrationActivity, R.string.vb_migration_diag_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun copyDiagnosticToClipboard() {
        lifecycleScope.launch {
            val result = viewModel.buildDiagnosticJson()
            val json = result.getOrNull()
            if (json == null) {
                Toast.makeText(this@VitaBridgeVendorMigrationActivity, R.string.vb_migration_diag_failed, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (json.length > MAX_CLIPBOARD_DIAG_CHARS) {
                Toast.makeText(
                    this@VitaBridgeVendorMigrationActivity,
                    R.string.vb_migration_diag_too_large_clipboard,
                    Toast.LENGTH_LONG,
                ).show()
                return@launch
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("vb_migration_diagnostic.json", json))
            Toast.makeText(this@VitaBridgeVendorMigrationActivity, R.string.vb_migration_diag_copied, Toast.LENGTH_SHORT).show()
        }
    }

    private fun addPreviewStatLine(parent: LinearLayout, label: String, value: String, dp: (Int) -> Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = value
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
        })
        parent.addView(row)
    }

    private fun vendorLabelWithBadge(vendor: ExportVendor): String {
        val base = VitaBridgeImportedHistorySync.vendorDisplayName(this, vendor)
        return if (vendor.experimental) {
            "$base (${getString(R.string.vb_migration_vendor_experimental_badge)})"
        } else {
            base
        }
    }

    private fun batchRecordBreakdown(batch: ImportBatchSummary): String {
        val parts = mutableListOf<String>()
        if (batch.weightCount > 0) parts.add("${getString(R.string.vb_migration_preview_weights)} ${batch.weightCount}")
        if (batch.dailyActivityCount > 0) parts.add("${getString(R.string.vb_migration_preview_activity)} ${batch.dailyActivityCount}")
        if (batch.sleepCount > 0) parts.add("${getString(R.string.vb_migration_preview_sleep)} ${batch.sleepCount}")
        val vitals = batch.vitalDailyCount + batch.vitalPointCount
        if (vitals > 0) parts.add("${getString(R.string.vb_migration_preview_vitals)} $vitals")
        if (batch.workoutCount > 0) parts.add("${getString(R.string.vb_migration_preview_workouts)} ${batch.workoutCount}")
        return parts.joinToString(" · ")
    }

    companion object {
        private const val DIAG_FILE_PREFIX = "vb-migration-diagnostic-"
        private const val MAX_CLIPBOARD_DIAG_CHARS = 200_000

        @JvmStatic
        fun createIntent(context: Context): Intent =
            Intent(context, VitaBridgeVendorMigrationActivity::class.java)
    }
}
