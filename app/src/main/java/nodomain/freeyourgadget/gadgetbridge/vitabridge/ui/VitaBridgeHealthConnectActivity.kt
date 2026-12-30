package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity.HealthConnectPreferencesFragment.HEALTH_CONNECT_ONETIME_WORK_NAME
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity.HealthConnectPreferencesFragment.HEALTH_CONNECT_SYNC_WORKER_TAG
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView.Kind
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDeviceArchiveManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHcPriorityChecker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthConnectMaintenance
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthConnectSyncGuard
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.ZoneId

class VitaBridgeHealthConnectActivity : AppCompatActivity() {
    private val prefs get() = GBApplication.getPrefs().preferences
    private val workManager by lazy { WorkManager.getInstance(applicationContext) }
    private lateinit var page: VitaBridgeSettingsPage
    private lateinit var enabledSwitch: SwitchCompat
    private lateinit var permissionStatus: TextView
    private lateinit var writeStatus: TextView
    private lateinit var deviceStatus: TextView
    private lateinit var permissionLamp: VitaBridgeStatusLampView
    private lateinit var permissionAction: android.view.View
    private var updatingSwitch = false
    private var permissionRequestPending = false
    private var enableAfterPermission = false
    private var refreshJob: Job? = null
    private var actionJob: Job? = null
    private var activeWriteStatus: String? = null
    private val writeStatusListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == GBPrefs.HEALTH_CONNECT_SYNC_STATUS) refreshWriteStatus()
    }

    private val permissionLauncher = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) { result ->
        val shouldEnable = enableAfterPermission
        enableAfterPermission = false
        permissionRequestPending = false
        lifecycleScope.launch {
            val granted = withContext(Dispatchers.IO) { readPermissions() } ?: result
            val outcome = HealthConnectPermissionManager.handlePermissionsResult(this@VitaBridgeHealthConnectActivity, granted)
            if (shouldEnable && outcome.success) prefs.edit { putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, true) }
            if (shouldEnable && !outcome.success) toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_0e6078cd))
            updateEnabledSwitch()
            refreshPermissionAction()
            refreshHealthStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)
        permissionRequestPending = savedInstanceState?.getBoolean(STATE_PERMISSION_PENDING) == true
        enableAfterPermission = savedInstanceState?.getBoolean(STATE_ENABLE_AFTER_PERMISSION) == true
        page = VitaBridgeSettingsPage(this, "Health Connect")
        addOverview()
        addWriteSection()
        addReadSection()
        addNotice()
        workManager.getWorkInfosByTagLiveData(HEALTH_CONNECT_SYNC_WORKER_TAG).observe(this) { infos ->
            val work = infos.orEmpty().firstOrNull { it.state == WorkInfo.State.RUNNING }
            activeWriteStatus = when {
                work != null -> work.progress.getString("progress") ?: this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_329884b1)
                infos.orEmpty().any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED } -> this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_250249ef)
                else -> null
            }
            refreshWriteStatus()
        }
    }

    override fun onStart() {
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(writeStatusListener)
        refreshWriteStatus()
    }

    override fun onStop() {
        prefs.unregisterOnSharedPreferenceChangeListener(writeStatusListener)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PERMISSION_PENDING, permissionRequestPending)
        outState.putBoolean(STATE_ENABLE_AFTER_PERMISSION, enableAfterPermission)
    }

    override fun onResume() {
        super.onResume()
        updateEnabledSwitch()
        refreshPermissionAction()
        refreshDeviceStatus()
        refreshHealthStatus()
    }

    private fun addOverview() {
        val card = page.section(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_18cfeb85))
        enabledSwitch = page.toggle(card, this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_94c6de76), isEnabledInApp()) { checked ->
            if (!updatingSwitch) {
                if (checked) requestPermissions(enable = true) else {
                    disableIntegration()
                    toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_7b926a5a))
                }
            }
        }
        page.divider(card)
        permissionLamp = VitaBridgeStatusLampView(this).apply {
            setLamp(Kind.IDLE, getText(R.string.vb_lamp_checking))
        }
        // Tier-2 verb capsule: one obvious tap target for the permission action. While a request
        // is pending it is disabled with an explanatory subtitle, never a dead tap target.
        permissionAction = VitaBridgeButtons.rowCapsule(
            this,
            getString(R.string.vb_ui_s_762ec4b3), // "Grant access"
            tone = VitaBridgeButtons.Tone.PRIMARY,
            onClick = { requestPermissions(enable = false) },
        )
        permissionStatus = requireNotNull(
            page.row(
                card,
                getString(R.string.vb_ui_s_ea880723),
                getString(R.string.vb_ui_s_33d3e67b),
                trailing = permissionAction,
            )
        )
        card.addView(permissionLamp.apply {
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                setMargins(page.dp(16), 0, page.dp(16), page.dp(12))
            }
        })
        page.divider(card)
        page.row(card, this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_3258af9e), this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_a4d48ca8)) {
            openSystemSettings()
        }
    }

    private fun addWriteSection() {
        val card = page.section(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_b1b8d55b))
        card.addView(VitaBridgeButtons.full(
            this@VitaBridgeHealthConnectActivity,
            getString(R.string.vb_ui_s_866e1c6e),
            tone = VitaBridgeButtons.Tone.PRIMARY,
            onClick = { enqueueWrite() },
        ).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(page.dp(16), page.dp(16), page.dp(16), page.dp(6))
            }
        })
        card.addView(page.label(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_2bfa3013), 12f, R.color.vb_ink3).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(page.dp(16), 0, page.dp(16), page.dp(8))
            }
        })
        writeStatus = page.label(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_f2afde89), 13f, R.color.vb_ink2).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(page.dp(16), 0, page.dp(16), page.dp(8))
            }
            setBackgroundResource(R.drawable.vb_bg_box_sunk_r12)
            setPadding(page.dp(14), page.dp(8), page.dp(14), page.dp(8))
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        card.addView(writeStatus)
        deviceStatus = requireNotNull(page.row(card, this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_b7e9787c), this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_041f7424)) { chooseDevices() })
        page.divider(card)
        page.row(card, this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_7a1384be), this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_b088c471)) { chooseBackfillPeriod() }
        page.divider(card)
        page.toggle(card, this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_cd2a1e65), prefs.getBoolean(GBPrefs.HEALTH_CONNECT_SYNC_ON_EVENT, false)) {
            prefs.edit { putBoolean(GBPrefs.HEALTH_CONNECT_SYNC_ON_EVENT, it) }
        }
        page.divider(card)
        page.toggle(card, this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_47969892), prefs.getBoolean(GBPrefs.HEALTH_CONNECT_DETAILED_WORKOUT_SYNC, true)) {
            prefs.edit { putBoolean(GBPrefs.HEALTH_CONNECT_DETAILED_WORKOUT_SYNC, it) }
        }
        page.divider(card)
        val rebuildBtn = VitaBridgeButtons.rowCapsule(
            this@VitaBridgeHealthConnectActivity,
            getString(R.string.vb_r2_hc_rebuild_action),
            tone = VitaBridgeButtons.Tone.DANGER_TONAL,
            onClick = { chooseRebuildScope() },
        )
        page.row(
            card,
            getString(R.string.vb_r2_hc_rebuild_title),
            getString(R.string.vb_r2_hc_rebuild_summary),
            trailing = rebuildBtn,
        ) { chooseRebuildScope() }
    }

    private fun addReadSection() {
        val card = page.section(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_688fe144))
        val pull = VitaBridgeButtons.rowCapsule(
            this@VitaBridgeHealthConnectActivity,
            getString(R.string.vb_ui_s_b38d8013),
            tone = VitaBridgeButtons.Tone.TONAL,
            onClick = { pullExternalData() },
        )
        page.row(card, this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_8e33adca), this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_5480e0ad), trailing = pull)
        page.divider(card)
        page.row(
            card,
            getString(R.string.vb_hc_recovery_entry_section),
            getString(R.string.vb_hc_recovery_entry_summary),
        ) {
            startActivity(VitaBridgeHealthConnectRecoveryActivity.createIntent(this))
        }
        page.divider(card)
        page.row(card, this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_52a69b5c)) { openSystemSettings() }
    }

    private fun addNotice() {
        page.content.addView(page.label(
            this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_c81b7260),
            13f,
            R.color.vb_ink2
        ).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = page.dp(16) }
            setPadding(page.dp(16), page.dp(13), page.dp(16), page.dp(13))
            background = GradientDrawable().apply {
                cornerRadius = page.dp(18).toFloat()
                setColor(page.color(R.color.vb_sunk))
            }
        })
    }

    private fun requestPermissions(enable: Boolean) {
        if (permissionRequestPending) return
        permissionRequestPending = true
        enableAfterPermission = enable
        updateEnabledSwitch()
        refreshPermissionAction()
        val launched = runCatching {
            checkNotNull(HealthConnectClientProvider.healthConnectInit(this))
            permissionLauncher.launch(HealthConnectPermissionManager.getRequiredHealthConnectPermissions(this))
        }
        if (launched.isFailure) {
            permissionRequestPending = false
            enableAfterPermission = false
            updateEnabledSwitch()
            refreshPermissionAction()
            toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_af4d7a21))
        }
    }

    /**
     * Keeps the single permission action honest: while the system permission sheet is open it is
     * visibly disabled and the subtitle states exactly why, so it is never a dead tap target.
     */
    private fun refreshPermissionAction() {
        if (!::permissionAction.isInitialized) return
        VitaBridgeButtons.updateRowCapsule(
            wrapper = permissionAction,
            text = getText(R.string.vb_ui_s_762ec4b3),
            tone = VitaBridgeButtons.Tone.PRIMARY,
            enabled = !permissionRequestPending,
        )
        if (permissionRequestPending) {
            // Explains why the capsule is disabled; refreshHealthStatus owns the text otherwise.
            permissionStatus?.text = getString(R.string.vb_ui_s_33d3e67b)
        }
    }

    private suspend fun readPermissions(): Set<String>? = try {
        HealthConnectClientProvider.healthConnectInit(this)?.permissionController?.getGrantedPermissions()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LOG.debug("Could not read Health Connect permissions", e)
        null
    }

    private fun refreshHealthStatus() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            val (granted, bgSupported) = withContext(Dispatchers.IO) {
                val client = HealthConnectClientProvider.healthConnectInit(this@VitaBridgeHealthConnectActivity)
                if (client == null) {
                    null to false
                } else {
                    val perms = runCatching { client.permissionController.getGrantedPermissions() }.getOrNull()
                    val bgAvail = runCatching {
                        client.features.getFeatureStatus(
                            HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
                        ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
                    }.getOrDefault(false)
                    perms to bgAvail
                }
            }
            val required = HealthConnectPermissionManager.getRequiredHealthConnectPermissions(this@VitaBridgeHealthConnectActivity)
            val backgroundRead = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
            val categories = (required - backgroundRead).groupBy {
                it.substringAfterLast('.').removePrefix("READ_").removePrefix("WRITE_")
            }
            val authorizedCount = categories.values.count { granted?.containsAll(it) == true }
            val hasAny = granted?.any { it in required } == true
            val backgroundGranted = granted?.contains(backgroundRead) == true
            val bgOk = !bgSupported || backgroundGranted
            val bgLabel = when {
                !bgSupported -> this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_19b44fb4)
                backgroundGranted -> this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_d78cde07)
                else -> this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_b9004e6f)
            }
            // Map the raw state once; the lamp always shows a concrete N/M count and the status
            // line always names the exact recovery action — no subjective words, no silent state.
            val decision = VitaBridgeHcStatusMapper.map(
                grantedCount = if (granted == null) -1 else authorizedCount,
                requiredCount = categories.size,
                available = granted != null,
            )
            val baseStatus = when (decision.statusKey) {
                VitaBridgeHcStatusMapper.StatusKey.UNAVAILABLE ->
                    getString(R.string.vb_ui_s_af4d7a21) + " · " + getString(R.string.vb_ui_s_ede20535)
                VitaBridgeHcStatusMapper.StatusKey.MISSING ->
                    getString(R.string.vb_ui_s_0e6078cd) + " · " + getString(R.string.vb_ui_s_ede20535)
                VitaBridgeHcStatusMapper.StatusKey.PARTIAL ->
                    getString(R.string.vb_ui_s_762ec4b3) + " · " + getString(R.string.vb_ui_s_ede20535)
                VitaBridgeHcStatusMapper.StatusKey.READY ->
                    getString(R.string.vb_ui_s_f2afde89) // "Ready" — concrete count appended below
                else -> getString(R.string.vb_ui_s_e6caba5d) // checking
            }
            val countSuffix = if (decision.statusKey == VitaBridgeHcStatusMapper.StatusKey.UNAVAILABLE) {
                ""
            } else {
                getString(R.string.vb_r2_hc_act_perm_suffix, decision.lampValue, bgLabel)
            }
            permissionStatus.text = baseStatus + countSuffix
            permissionLamp.setLamp(decision.kind.toViewKind(), decision.lampValue)
            if (granted != null && isEnabledInApp()) {
                HealthConnectPermissionManager.handlePermissionsResult(this@VitaBridgeHealthConnectActivity, granted)
                if (!hasAny) disableIntegration()
            }
        }
    }

    private fun VitaBridgeHcStatusMapper.LampKind.toViewKind() = when (this) {
        VitaBridgeHcStatusMapper.LampKind.OK -> Kind.OK
        VitaBridgeHcStatusMapper.LampKind.ACTIVE -> Kind.ACTIVE
        VitaBridgeHcStatusMapper.LampKind.WARN -> Kind.WARN
        VitaBridgeHcStatusMapper.LampKind.OFF -> Kind.OFF
        VitaBridgeHcStatusMapper.LampKind.IDLE -> Kind.IDLE
    }

    private fun pairedDevices() = GBApplication.app().deviceManager.devices
        .filterNot { VitaBridgeDeviceArchiveManager.isArchived(this, it.address) }
        .sortedBy { it.aliasOrName }

    private fun selectedAddresses(): Set<String> =
        prefs.getStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, emptySet()).orEmpty()

    private fun refreshDeviceStatus() {
        val addresses = selectedAddresses()
        val devices = pairedDevices()
        val selected = devices.filter { it.address in addresses }
        deviceStatus.text = when {
            devices.isEmpty() -> getString(R.string.vb_r2_hc_act_pair_device_first, getString(R.string.vb_ui_s_b25a3fa0))
            selected.isEmpty() -> getString(R.string.vb_ui_s_28685023)
            else -> getString(
                R.string.vb_r2_hc_act_selected_devices,
                selected.size,
                selected.joinToString(getString(R.string.vb_r2_hc_list_sep)) { it.aliasOrName },
            )
        }
    }

    private fun refreshWriteStatus() {
        val raw = prefs.getString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, null)
        writeStatus.text = VitaBridgeHcStatusFormatter.format(this, raw, activeWriteStatus)
    }

    private fun chooseDevices() {
        val devices = pairedDevices()
        if (devices.isEmpty()) {
            toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_b25a3fa0))
            return
        }
        val addresses = selectedAddresses()
        val checked = BooleanArray(devices.size) { devices[it].address in addresses }
        VitaBridgeDialogs.showMultiChoice(
            this, getText(R.string.vb_ui_s_b7e9787c), devices.map { VitaBridgeDialogs.ChoiceItem(it.aliasOrName) },
            checked, positiveLabel = getText(R.string.vb_ui_s_fadf24db),
        ) { chosen ->
            val selected = devices.filterIndexed { index, _ -> chosen[index] }.map { it.address }.toSet()
            prefs.edit { putStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, selected) }
            refreshDeviceStatus()
        }
    }

    private fun chooseBackfillPeriod() {
        val days = intArrayOf(7, 14, 30)
        val choices = arrayOf(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_2a0a052c), this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_f6845cc9), this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_279e4c24), this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_61aa8a61))
        VitaBridgeDialogs.showSingleChoice(
            this, getText(R.string.vb_ui_s_7a1384be), choices.map { VitaBridgeDialogs.ChoiceItem(it) },
            selectedIndex = 0, positiveLabel = getText(R.string.vb_ui_s_51b76ccf),
        ) { choice ->
            val date = days.getOrNull(choice)?.let { LocalDate.now().minusDays(it.toLong() - 1) }
            val start = date?.atStartOfDay(ZoneId.systemDefault())?.toEpochSecond()
                ?: HealthConnectSyncWorker.BACKFILL_ALL_HISTORY
            enqueueWrite(start)
        }
    }

    private fun enqueueWrite(backfillStart: Long? = null) = runWhenIdle {
        val addresses = selectedAddresses()
        if (pairedDevices().none { it.address in addresses }) {
            toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_28685023))
            return@runWhenIdle
        }
        val granted = withContext(Dispatchers.IO) { readPermissions() }
        val requiredWrite = HealthConnectPermissionManager.getRequiredHealthConnectPermissions()
        if (granted?.any { it in requiredWrite } != true) {
            toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_0e73f42c))
            return@runWhenIdle
        }
        val data = Data.Builder().putBoolean("initial_sync", backfillStart != null)
        if (backfillStart != null) data.putLong(HealthConnectSyncWorker.INPUT_BACKFILL_START_EPOCH_SECONDS, backfillStart)
        val request = OneTimeWorkRequest.Builder(HealthConnectSyncWorker::class.java)
            .setInputData(data.build())
            .addTag(HEALTH_CONNECT_SYNC_WORKER_TAG)
            .build()
        workManager.enqueueUniqueWork(HEALTH_CONNECT_ONETIME_WORK_NAME, ExistingWorkPolicy.KEEP, request)
        toast(if (backfillStart == null) this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_5e2b3c43) else this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_2184fccc))
    }

    private fun chooseRebuildScope() {
        if (!isEnabledInApp()) {
            toast(getString(R.string.vb_ui_s_c64f6048))
            return
        }
        val scopes = listOf(
            VitaBridgeHealthConnectMaintenance.RebuildScope.BODY_WEIGHT to getString(R.string.vb_r2_hc_rebuild_scope_body),
            VitaBridgeHealthConnectMaintenance.RebuildScope.SLEEP to getString(R.string.vb_r2_hc_rebuild_scope_sleep),
            VitaBridgeHealthConnectMaintenance.RebuildScope.ALL to getString(R.string.vb_r2_hc_rebuild_scope_all),
        )
        VitaBridgeDialogs.showSingleChoice(
            context = this,
            title = getString(R.string.vb_r2_hc_rebuild_title),
            subtitle = getString(R.string.vb_r2_hc_rebuild_scope_subtitle),
            items = scopes.map { VitaBridgeDialogs.ChoiceItem(it.second) },
            selectedIndex = 0,
            positiveLabel = getString(R.string.vb_r2_hc_rebuild_next),
        ) { idx ->
            val (scope, label) = scopes.getOrNull(idx) ?: return@showSingleChoice
            lifecycleScope.launch {
                val risk = withContext(Dispatchers.IO) {
                    val client = HealthConnectClientProvider.healthConnectInit(this@VitaBridgeHealthConnectActivity)
                        ?: return@withContext null
                    runCatching {
                        VitaBridgeHealthConnectMaintenance.inspectRebuildDataLossRisk(
                            context = this@VitaBridgeHealthConnectActivity,
                            healthConnectClient = client,
                            scope = scope,
                        )
                    }.getOrNull()
                }
                if (isFinishing) return@launch
                val message = if (risk != null && risk.hasDataLossRisk && risk.earliestHcDate != null) {
                    val localStr = risk.earliestLocalDate?.toString()
                        ?: getString(R.string.vb_r2_hc_rebuild_risk_local_empty)
                    getString(
                        R.string.vb_r2_hc_rebuild_risk_confirm_msg,
                        risk.earliestHcDate.toString(),
                        localStr,
                    )
                } else {
                    getString(R.string.vb_r2_hc_rebuild_confirm_msg)
                }
                VitaBridgeDialogs.showConfirm(
                    context = this@VitaBridgeHealthConnectActivity,
                    title = getString(R.string.vb_r2_hc_rebuild_confirm_title, label),
                    message = message,
                    positiveLabel = getString(R.string.vb_r2_hc_rebuild_confirm_positive),
                    destructive = true,
                ) {
                    enqueueRebuild(scope)
                }
            }
        }
    }

    private fun enqueueRebuild(scope: VitaBridgeHealthConnectMaintenance.RebuildScope) = runWhenIdle {
        val addresses = selectedAddresses()
        if (pairedDevices().none { it.address in addresses }) {
            toast(getString(R.string.vb_ui_s_28685023))
            return@runWhenIdle
        }
        val granted = withContext(Dispatchers.IO) { readPermissions() }
        val scopeWritePerms = scope.recordClasses.map { HealthPermission.getWritePermission(it) }.toSet()
        if (granted?.any { it in scopeWritePerms } != true) {
            toast(getString(R.string.vb_ui_s_0e73f42c))
            return@runWhenIdle
        }
        VitaBridgeHealthConnectMaintenance.enqueueRebuild(this, scope)
        toast(getString(R.string.vb_r2_hc_rebuild_started))
    }

    private fun pullExternalData() = runWhenIdle {
        try {
            val granted = withContext(Dispatchers.IO) { readPermissions() }
            if (granted?.any { it.startsWith("android.permission.health.READ_") &&
                    it != HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND } != true) {
                toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_38fb18ce))
                return@runWhenIdle
            }
            val result = withContext(Dispatchers.IO) {
                VitaBridgeSyncCoordinator(applicationContext).runSync(pullWithoutSinks = true)
            }
            val count = result.externalRecordCount
            toast(when {
                count != null -> resources.getQuantityString(R.plurals.vb_r2_hc_act_pulled_count, count, count)
                result.shouldRetry -> this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_9a0423ec)
                else -> this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_ee1445d6)
            })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("Could not pull Health Connect data", e)
            toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_7a10bc51))
        }
    }

    private fun runWhenIdle(action: suspend () -> Unit) {
        if (!isEnabledInApp()) {
            toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_c64f6048))
            return
        }
        if (actionJob?.isActive == true) return
        actionJob = lifecycleScope.launch {
            val reason = withContext(Dispatchers.IO) {
                VitaBridgeHealthConnectSyncGuard.checkBusyReason(applicationContext)
            }
            when {
                !isEnabledInApp() -> Unit
                reason != null -> toast(reason)
                else -> action()
            }
        }
    }

    private fun openSystemSettings() {
        if (!VitaBridgeHcPriorityChecker.openHealthConnectSettings(this, fallbackToAppPreferences = false)) {
            toast(this@VitaBridgeHealthConnectActivity.getString(R.string.vb_ui_s_1eaf2396))
        }
    }

    private fun disableIntegration() {
        prefs.edit { putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false) }
        actionJob?.cancel()
        workManager.cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG)
        updateEnabledSwitch()
    }

    private fun updateEnabledSwitch() {
        updatingSwitch = true
        enabledSwitch.isEnabled = !permissionRequestPending
        enabledSwitch.isChecked = isEnabledInApp()
        updatingSwitch = false
    }

    private fun isEnabledInApp() = prefs.getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeHealthConnectActivity::class.java)
        private const val STATE_ENABLE_AFTER_PERMISSION = "enable_after_permission"
        private const val STATE_PERMISSION_PENDING = "permission_request_pending"
    }
}
