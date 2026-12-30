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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeImportedHistorySync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ExportVendor
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.HcRecoveryRawData
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.HealthConnectHistoryRecoveryEngine
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.HealthConnectRecoveryPreview
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.HealthConnectRecoveryScope
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportBatchSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Recovers historical health records from Android Health Connect into the standalone
 * [VitaBridgeImportedHistoryDb] store under [ExportVendor.HEALTH_CONNECT].
 *
 * Uses the standard Direction A [VitaBridgeSettingsPage] skeleton. All local hardware records
 * take priority automatically via [nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryArbiter],
 * and any recovered batch can be undone cleanly without affecting paired device databases.
 */
class VitaBridgeHealthConnectRecoveryActivity : AppCompatActivity() {

    private sealed class UiState {
        data object Idle : UiState()
        data object Scanning : UiState()
        data class PreviewReady(val preview: HealthConnectRecoveryPreview) : UiState()
        data object Recovering : UiState()
        data class Succeeded(val summary: ImportBatchSummary) : UiState()
        data class Error(val message: String) : UiState()
    }

    private lateinit var page: VitaBridgeSettingsPage
    private lateinit var scopeContainer: LinearLayout
    private lateinit var stateContainer: LinearLayout
    private lateinit var batchesContainer: LinearLayout

    private val db: VitaBridgeImportedHistoryDb by lazy {
        VitaBridgeImportedHistoryDb.getInstance(applicationContext)
    }
    private val importedAtFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private var selectedScope: HealthConnectRecoveryScope = HealthConnectRecoveryScope.OWN_APP_ONLY
    private var uiState: UiState = UiState.Idle
    private var cachedRaw: HcRecoveryRawData? = null
    private var activeJob: Job? = null
    private var hasMissingPermissions: Boolean = false
    private var hcUnavailable: Boolean = false

    private val permissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) {
        checkPermissionsAndRefresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        page = VitaBridgeSettingsPage(this, getString(R.string.vb_hc_recovery_title))

        scopeContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        stateContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        batchesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.content.addView(scopeContainer)
        page.content.addView(stateContainer)
        page.content.addView(batchesContainer)

        renderScopeSection()
        renderState()
        checkPermissionsAndRefresh()
        refreshBatches()
    }

    override fun onDestroy() {
        activeJob?.cancel()
        cachedRaw = null
        super.onDestroy()
    }

    private fun checkPermissionsAndRefresh() {
        lifecycleScope.launch {
            val (unavailable, missing) = withContext(Dispatchers.IO) {
                val client = HealthConnectClientProvider.healthConnectInit(this@VitaBridgeHealthConnectRecoveryActivity)
                    ?: return@withContext true to false
                val granted = runCatching { client.permissionController.getGrantedPermissions() }
                    .getOrDefault(emptySet())
                val anyRead = HealthConnectHistoryRecoveryEngine.RECOVERY_RECORD_CLASSES.any {
                    HealthPermission.getReadPermission(it) in granted
                }
                false to !anyRead
            }
            if (isFinishing) return@launch
            hcUnavailable = unavailable
            hasMissingPermissions = missing
            renderScopeSection()
        }
    }

    private fun renderScopeSection() {
        scopeContainer.removeAllViews()
        val host = VitaBridgeSettingsPage(this, scopeContainer)
        val dp = host::dp
        val card = host.section(getString(R.string.vb_hc_recovery_scope_section))

        val introWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        introWrap.addView(
            host.label(getString(R.string.vb_hc_recovery_intro_desc), 12.5f, R.color.vb_ink2).apply {
                setLineSpacing(dp(2).toFloat(), 1f)
            }
        )
        card.addView(introWrap)
        host.divider(card)

        addRadioOption(
            card = card,
            selected = selectedScope == HealthConnectRecoveryScope.OWN_APP_ONLY,
            title = getString(R.string.vb_hc_recovery_scope_own_title),
            subtitle = getString(R.string.vb_hc_recovery_scope_own_desc),
            dp = dp,
        ) {
            if (selectedScope != HealthConnectRecoveryScope.OWN_APP_ONLY) {
                selectedScope = HealthConnectRecoveryScope.OWN_APP_ONLY
                cachedRaw = null
                uiState = UiState.Idle
                renderScopeSection()
                renderState()
            }
        }
        host.divider(card)
        addRadioOption(
            card = card,
            selected = selectedScope == HealthConnectRecoveryScope.ALL_SOURCES,
            title = getString(R.string.vb_hc_recovery_scope_all_title),
            subtitle = getString(R.string.vb_hc_recovery_scope_all_desc),
            dp = dp,
        ) {
            if (selectedScope != HealthConnectRecoveryScope.ALL_SOURCES) {
                selectedScope = HealthConnectRecoveryScope.ALL_SOURCES
                cachedRaw = null
                uiState = UiState.Idle
                renderScopeSection()
                renderState()
            }
        }

        val actionWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(14))
        }
        if (hcUnavailable) {
            actionWrap.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_hc_recovery_unavailable),
                    topMarginDp = 0,
                )
            )
        } else if (hasMissingPermissions) {
            actionWrap.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_hc_recovery_permission_missing),
                    topMarginDp = 0,
                )
            )
            actionWrap.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_hc_recovery_grant_permission),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                ) {
                    runCatching {
                        permissionLauncher.launch(
                            HealthConnectPermissionManager.getRequiredHealthConnectPermissions(this)
                        )
                    }.onFailure {
                        Toast.makeText(this, R.string.vb_hc_recovery_unavailable, Toast.LENGTH_SHORT).show()
                    }
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) },
            )
        } else {
            actionWrap.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_hc_recovery_scan_button),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                ) {
                    startScan()
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }
        card.addView(actionWrap)
    }

    private fun addRadioOption(
        card: LinearLayout,
        selected: Boolean,
        title: String,
        subtitle: String,
        dp: (Int) -> Int,
        onClick: () -> Unit,
    ) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            VitaBridgeUiMode.applyRippleForeground(this)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onClick() }
        }
        val dotOuter = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) }
            setBackgroundResource(
                if (selected) R.drawable.vb_bg_pill_teal_solid else R.drawable.vb_bg_pill_sunk_outline
            )
            if (selected) {
                addView(
                    View(this@VitaBridgeHealthConnectRecoveryActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER)
                        setBackgroundResource(R.drawable.vb_bg_dot)
                        background?.mutate()?.setTint(ContextCompat.getColor(context, R.color.vb_button_primary_ink))
                    }
                )
            }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        col.addView(
            TextView(this).apply {
                text = title
                textSize = 14.5f
                setTextColor(
                    ContextCompat.getColor(
                        this@VitaBridgeHealthConnectRecoveryActivity,
                        if (selected) R.color.vb_teal_ink else R.color.vb_ink,
                    )
                )
                setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }
        )
        col.addView(
            TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeHealthConnectRecoveryActivity, R.color.vb_ink3))
                setPadding(0, dp(2), 0, 0)
            }
        )
        item.addView(dotOuter)
        item.addView(col)
        card.addView(item)
    }

    private fun startScan() {
        activeJob?.cancel()
        val scope = selectedScope
        uiState = UiState.Scanning
        cachedRaw = null
        renderState()

        activeJob = lifecycleScope.launch {
            try {
                val (raw, preview) = withContext(Dispatchers.IO) {
                    val client = HealthConnectClientProvider.healthConnectInit(this@VitaBridgeHealthConnectRecoveryActivity)
                        ?: error(getString(R.string.vb_hc_recovery_unavailable))
                    val rawData = HealthConnectHistoryRecoveryEngine.readFromHealthConnect(
                        context = this@VitaBridgeHealthConnectRecoveryActivity,
                        client = client,
                        scope = scope,
                    )
                    val existing = runCatching { db.listBatches() }.getOrDefault(emptyList())
                    val prev = HealthConnectHistoryRecoveryEngine.buildPreview(rawData, existing, scope)
                    rawData to prev
                }
                if (isFinishing) return@launch
                cachedRaw = raw
                uiState = UiState.PreviewReady(preview)
                renderState()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                if (isFinishing) return@launch
                uiState = UiState.Error(t.message ?: t.javaClass.simpleName)
                renderState()
            }
        }
    }

    private fun startCommit() {
        val raw = cachedRaw ?: return
        val scope = selectedScope
        activeJob?.cancel()
        uiState = UiState.Recovering
        renderState()

        activeJob = lifecycleScope.launch {
            try {
                val summary = withContext(Dispatchers.IO) {
                    HealthConnectHistoryRecoveryEngine.commitRecovery(
                        context = applicationContext,
                        db = db,
                        raw = raw,
                        scope = scope,
                    )
                }
                if (isFinishing) return@launch
                cachedRaw = null
                uiState = UiState.Succeeded(summary)
                renderState()
                refreshBatches()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                if (isFinishing) return@launch
                uiState = UiState.Error(t.message ?: t.javaClass.simpleName)
                renderState()
            }
        }
    }

    private fun renderState() {
        stateContainer.removeAllViews()
        val host = VitaBridgeSettingsPage(this, stateContainer)
        val dp = host::dp

        when (val state = uiState) {
            UiState.Idle -> Unit
            UiState.Scanning -> renderProgress(host, getString(R.string.vb_hc_recovery_scanning))
            UiState.Recovering -> renderProgress(host, getString(R.string.vb_hc_recovery_recovering))
            is UiState.PreviewReady -> renderPreview(host, state.preview, dp)
            is UiState.Succeeded -> renderSuccess(host, state.summary, dp)
            is UiState.Error -> renderError(host, state.message, dp)
        }
    }

    private fun renderProgress(host: VitaBridgeSettingsPage, message: String) {
        val dp = host::dp
        val card = host.section(topMarginDp = 12)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        row.addView(ProgressBar(this).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) }
        })
        row.addView(host.label(message, 14f, R.color.vb_ink, bold = true))
        card.addView(row)
    }

    private fun renderPreview(
        host: VitaBridgeSettingsPage,
        preview: HealthConnectRecoveryPreview,
        dp: (Int) -> Int,
    ) {
        val card = host.section(getString(R.string.vb_hc_recovery_preview_section))
        val dateRange = if (preview.dateMin != null && preview.dateMax != null) {
            getString(R.string.vb_migration_preview_date_range_fmt, preview.dateMin, preview.dateMax)
        } else {
            getString(R.string.vb_migration_preview_date_unknown)
        }
        host.row(card, getString(R.string.vb_migration_preview_date_range), subtitle = dateRange, showChevron = false)
        host.divider(card)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(14))
        }
        addStat(body, getString(R.string.vb_migration_preview_activity), getString(R.string.vb_migration_preview_count_fmt, preview.dailyActivityCount), dp)
        addStat(body, getString(R.string.vb_migration_preview_sleep), getString(R.string.vb_migration_preview_count_fmt, preview.sleepCount), dp)
        addStat(body, getString(R.string.vb_migration_preview_vitals), getString(R.string.vb_migration_preview_vitals_fmt, preview.vitalDailyCount, preview.vitalPointCount), dp)
        addStat(body, getString(R.string.vb_migration_preview_weights), getString(R.string.vb_migration_preview_count_fmt, preview.weightCount), dp)
        addStat(body, getString(R.string.vb_migration_preview_workouts), getString(R.string.vb_migration_preview_count_fmt, preview.workoutCount), dp)

        body.addView(
            VitaBridgeSurfaces.noticeBox(
                this,
                getString(R.string.vb_hc_recovery_preview_note),
                topMarginDp = 10,
            )
        )
        if (preview.existingBatchId != null) {
            body.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_hc_recovery_replace_notice),
                    topMarginDp = 8,
                )
            )
        }
        if (preview.skippedPermissionTypes.isNotEmpty()) {
            body.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(
                        R.string.vb_hc_recovery_skipped_permissions_fmt,
                        preview.skippedPermissionTypes.joinToString(", "),
                    ),
                    topMarginDp = 8,
                )
            )
        }
        if (preview.warnings.isNotEmpty()) {
            body.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    preview.warnings.joinToString("\n"),
                    topMarginDp = 8,
                )
            )
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        val hasRecords = preview.totalRecordCount > 0
        btnRow.addView(
            VitaBridgeButtons.full(
                this,
                getString(R.string.vb_migration_cancel_preview),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) {
                cachedRaw = null
                uiState = UiState.Idle
                renderState()
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (hasRecords) marginEnd = dp(8)
            },
        )
        if (hasRecords) {
            btnRow.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_hc_recovery_confirm_button),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                ) {
                    startCommit()
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
        } else {
            body.addView(
                VitaBridgeSurfaces.noticeBox(
                    this,
                    getString(R.string.vb_hc_recovery_empty_notice),
                    topMarginDp = 8,
                )
            )
        }
        body.addView(btnRow)
        card.addView(body)
    }

    private fun renderSuccess(host: VitaBridgeSettingsPage, summary: ImportBatchSummary, dp: (Int) -> Int) {
        val card = host.section(getString(R.string.vb_hc_recovery_success_section))
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        body.addView(host.label(getString(R.string.vb_hc_recovery_success_title, summary.totalRecordCount), 15f, R.color.vb_teal_ink, bold = true))
        body.addView(host.label(getString(R.string.vb_hc_recovery_success_subtitle), 12.5f, R.color.vb_ink2).apply {
            setPadding(0, dp(6), 0, dp(12))
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        body.addView(
            VitaBridgeButtons.full(
                this,
                getString(R.string.vb_hc_recovery_done_button),
                tone = VitaBridgeButtons.Tone.PRIMARY,
            ) {
                finish()
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        card.addView(body)
    }

    private fun renderError(host: VitaBridgeSettingsPage, message: String, dp: (Int) -> Int) {
        val card = host.section(getString(R.string.vb_migration_error_section))
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        body.addView(host.label(getString(R.string.vb_hc_recovery_error_fmt, message), 13f, R.color.vb_ink2))
        body.addView(
            VitaBridgeButtons.full(
                this,
                getString(R.string.vb_hc_recovery_scan_button),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) {
                startScan()
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) },
        )
        card.addView(body)
    }

    private fun refreshBatches() {
        lifecycleScope.launch {
            val batches = withContext(Dispatchers.IO) {
                runCatching {
                    db.listBatches().filter { it.vendor == ExportVendor.HEALTH_CONNECT }
                }.getOrDefault(emptyList())
            }
            if (isFinishing) return@launch
            renderBatches(batches)
        }
    }

    private fun renderBatches(batches: List<ImportBatchSummary>) {
        batchesContainer.removeAllViews()
        val host = VitaBridgeSettingsPage(this, batchesContainer)
        val dp = host::dp
        val card = host.section(getString(R.string.vb_hc_recovery_batches_section))

        if (batches.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
            }
            emptyBox.addView(host.label(getString(R.string.vb_hc_recovery_batches_empty), 13f, R.color.vb_ink3))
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
            val importedAt = Instant.ofEpochMilli(batch.importedAtMs).atZone(zone).format(importedAtFmt)
            val title = getString(R.string.vb_migration_vendor_health_connect)
            val subtitle = buildString {
                append(getString(R.string.vb_migration_batch_meta_fmt, batch.fileName, dateRange, batch.totalRecordCount))
                append('\n')
                append(getString(R.string.vb_hc_recovery_batch_time_fmt, importedAt))
            }
            host.actionRow(
                parent = card,
                title = title,
                actionLabel = getString(R.string.vb_migration_batch_undo),
                subtitle = subtitle,
                iconRes = R.drawable.ic_vb_db,
                danger = true,
            ) {
                confirmUndo(batch)
            }
        }
    }

    private fun confirmUndo(batch: ImportBatchSummary) {
        VitaBridgeDialogs.showConfirm(
            context = this,
            title = getString(R.string.vb_migration_undo_confirm_title),
            message = getString(R.string.vb_migration_undo_confirm_msg, batch.totalRecordCount, batch.fileName),
            positiveLabel = getString(R.string.vb_migration_batch_undo),
            destructive = true,
        ) {
            lifecycleScope.launch {
                val removed = withContext(Dispatchers.IO) {
                    val ok = db.deleteBatch(batch.batchId) != null
                    if (ok) VitaBridgeImportedHistorySync.invalidateAllCaches(applicationContext)
                    ok
                }
                if (removed && !isFinishing) {
                    Toast.makeText(this@VitaBridgeHealthConnectRecoveryActivity, R.string.vb_migration_undo_done_toast, Toast.LENGTH_SHORT).show()
                    refreshBatches()
                }
            }
        }
    }

    private fun addStat(container: LinearLayout, label: String, value: String, dp: (Int) -> Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@VitaBridgeHealthConnectRecoveryActivity, R.color.vb_ink2))
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = value
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@VitaBridgeHealthConnectRecoveryActivity, R.color.vb_ink))
        })
        container.addView(row)
    }

    companion object {
        @JvmStatic
        fun createIntent(context: Context): Intent =
            Intent(context, VitaBridgeHealthConnectRecoveryActivity::class.java)
    }
}
