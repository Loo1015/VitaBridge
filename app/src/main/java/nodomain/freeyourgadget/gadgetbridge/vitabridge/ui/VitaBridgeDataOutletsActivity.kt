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

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBackendClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudSession
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEventWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSafExporter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWebhookClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView.Kind
import java.time.Instant

/**
 * Unified single-scroll page for the three data-outlet concerns: Health Connect read status,
 * file export (SAF), Webhook push, instant-trigger events and advanced options.
 */
class VitaBridgeDataOutletsActivity : AppCompatActivity() {

    private lateinit var contentBox: LinearLayout
    private lateinit var outletPanel: LinearLayout
    private var selectedOutlet = Outlet.SETUP
    private var configuringCloud = false
    private val cloudSecrets by lazy { VitaBridgeSecretStore(applicationContext) }

    internal enum class Outlet(val section: String, val label: Int) {
        SETUP("setup", R.string.vb_outlet_setup),
        WEBHOOK(SECTION_WEBHOOK, R.string.vb_outlet_webhook),
        FILE(SECTION_FILE, R.string.vb_outlet_file);

        companion object {
            fun fromSection(section: String?): Outlet = entries.firstOrNull { it.section == section } ?: SETUP
        }
    }

    private val safDirLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val uri = result.data?.data ?: return@registerForActivityResult
            handlePickedSafUri(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        // Page skeleton (collapsing 20sp header + clipped scroll viewport) comes from the scaffold.
        val scaffold = VitaBridgePageScaffold.attach(this, getString(R.string.vb_ui_s_e2296972))
        contentBox = scaffold.content

        selectedOutlet = Outlet.fromSection(
            savedInstanceState?.getString(STATE_OUTLET) ?: intent.getStringExtra(EXTRA_FOCUS_SECTION),
        )
    }

    override fun onResume() {
        super.onResume()
        renderAll()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_OUTLET, selectedOutlet.section)
        super.onSaveInstanceState(outState)
    }

    private fun renderAll() {
        contentBox.removeAllViews()
        renderAccountEntry()
        renderTopStatusCard()
        renderOutletSelector()
        outletPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        contentBox.addView(outletPanel)
        renderOutletPanel()
        addSectionTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d7723063), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c8d43d05))
        renderEventsCard()
        addSectionTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_378a5408))
        renderAdvancedCard()
        VitaBridgeUiMode.disableClippingRecursively(contentBox)
    }

    private fun renderAccountEntry() {
        val session = runCatching { cloudSecrets.cloudSession() }
        val subtitle = if (session.isFailure) getText(R.string.vb_cloud_storage_error)
        else session.getOrNull()?.account ?: getText(R.string.vb_cloud_settings_summary)
        val card = newCard()
        card.addView(VitaBridgeRows.row(this, getText(R.string.vb_cloud_account), subtitle) {
            openCloudAccount()
        }.root)
        contentBox.addView(card)
    }

    private fun renderOutletSelector() {
        val selector = VitaBridgeSegmentedControl.build(
            this,
            Outlet.entries.map { getText(it.label) },
            selectedOutlet.ordinal,
            minSegmentHeightDp = VitaBridgeButtons.TOUCH_TARGET_DP,
            allowVerticalOnLargeFont = true,
            fillWidth = true,
            slideSelection = true,
            stackVertically = resources.configuration.screenWidthDp < 340,
        ) { index ->
            val outlet = Outlet.entries[index]
            if (outlet != selectedOutlet) {
                selectedOutlet = outlet
                renderOutletPanel()
            }
        }
        contentBox.addView(selector.root)
    }

    private fun renderOutletPanel() {
        outletPanel.removeAllViews()
        when (selectedOutlet) {
            Outlet.SETUP -> renderSetupCard()
            Outlet.FILE -> {
                addSectionTitle(getString(R.string.vb_ui_s_7f6a75bc), getString(R.string.vb_ui_s_b49944b8), outletPanel)
                renderFileCard()
            }
            Outlet.WEBHOOK -> {
                addSectionTitle(getString(R.string.vb_ui_s_a2e8d1cf), getString(R.string.vb_ui_s_eca9e255), outletPanel)
                renderWebhookCard()
            }
        }
    }

    private fun renderSetupCard() {
        val session = runCatching { cloudSecrets.cloudSession() }.getOrNull()
        val prefs = VitaBridgePrefs(this)
        val page = VitaBridgeSettingsPage(this, outletPanel)
        val rows = page.section(topMarginDp = 4)
        val status = when {
            !BuildConfig.INTERNET_ACCESS -> R.string.vb_cloud_network_disabled
            session == null -> R.string.vb_cloud_settings_summary
            configuringCloud -> R.string.vb_cloud_connecting
            prefs.isCloudWebhook && prefs.webhookEnabled -> R.string.vb_outlet_setup_active
            else -> R.string.vb_outlet_setup_description
        }
        if (!BuildConfig.INTERNET_ACCESS || configuringCloud) {
            page.row(rows, getString(status))
        } else {
            page.actionRow(rows, getString(R.string.vb_outlet_setup_title),
                getString(if (session == null) R.string.vb_cloud_coming_soon_title else R.string.vb_outlet_apply),
                getString(status)) {
                if (session == null) openCloudAccount() else confirmCloudSetup(session)
            }
        }
    }

    private fun openCloudAccount() {
        VitaBridgeAccountActivity.showComingSoon(this)
    }

    private fun confirmCloudSetup(session: VitaBridgeCloudSession) {
        val prefs = VitaBridgePrefs(this)
        if (!prefs.isCloudWebhook && prefs.webhookUrl.isNotBlank()) {
            VitaBridgeDialogs.showConfirm(
                this, getText(R.string.vb_outlet_replace_title), getText(R.string.vb_outlet_replace_message),
                positiveLabel = getText(R.string.vb_outlet_apply),
            ) { applyCloudSetup(session) }
        } else {
            applyCloudSetup(session)
        }
    }

    private fun applyCloudSetup(session: VitaBridgeCloudSession) {
        if (configuringCloud) return
        val prefs = VitaBridgePrefs(applicationContext)
        val initialUrl = prefs.webhookUrl
        val initiallyManaged = prefs.isCloudWebhook
        configuringCloud = true
        renderOutletPanel()
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    val config = VitaBridgeBackendClient(session.server).fetchPushConfig(session.token)
                    VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                        val current = cloudSecrets.cloudSession()
                        check(current != null && current.token == session.token && current.server == session.server)
                        check(prefs.webhookUrl == initialUrl && prefs.isCloudWebhook == initiallyManaged)
                        cloudSecrets.saveCloudPushConfig(config)
                        prefs.enableCloudWebhook(config.url)
                    }
                    VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                    VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                    null
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    failure
                }
            }
            configuringCloud = false
            val status = (error as? VitaBridgeBackendClient.HttpError)?.status
            val message = when {
                error == null -> getString(R.string.vb_outlet_setup_active)
                status == 401 || status == 403 -> getString(R.string.vb_cloud_session_expired)
                status != null -> getString(R.string.vb_cloud_http_error, status)
                else -> getString(R.string.vb_cloud_operation_failed)
            }
            Toast.makeText(this@VitaBridgeDataOutletsActivity, message, Toast.LENGTH_LONG).show()
            renderOutletPanel()
        }
    }

    // ---------- Top: Health Connect read permission traffic-light ----------

    private fun renderTopStatusCard() {
        val card = newCard(bottomMarginDp = 10)
        val lamp = VitaBridgeStatusLampView(this).apply {
            setLamp(Kind.IDLE, getText(R.string.vb_lamp_checking))
        }
        val row = VitaBridgeRows.row(
            this,
            title = getText(R.string.vb_ui_s_e6caba5d),
            subtitle = getText(R.string.vb_ui_s_d13d8ef9),
            trailing = lamp,
            showChevron = true,
        ) { startActivity(Intent(this, VitaBridgeHealthConnectActivity::class.java)) }
        card.addView(row.root)
        contentBox.addView(card)

        lifecycleScope.launch {
            val ctx = this@VitaBridgeDataOutletsActivity
            val status = withContext(Dispatchers.IO) {
                runCatching {
                    val client = HealthConnectClientProvider.healthConnectInit(ctx)
                        ?: return@runCatching Triple(-2, 0, false)
                    val granted = client.permissionController.getGrantedPermissions()
                    val total = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size
                    val grantedCount = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count { type ->
                        HealthPermission.getReadPermission(type) in granted
                    }
                    val bgSupported = runCatching {
                        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
                            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
                    }.getOrDefault(false)
                    val bgOk = !bgSupported || HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted
                    Triple(total, grantedCount, bgOk)
                }.getOrDefault(Triple(-1, 0, false))
            }
            if (isFinishing || isDestroyed) return@launch
            val (total, grantedCount, bgOk) = status
            val title = row.titleView
            val subtitle = requireNotNull(row.subtitleView)
            if (total == -2) {
                lamp.setLamp(Kind.WARN, getText(R.string.vb_lamp_unavailable))
                title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_01ec3505)
                subtitle.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_152ab2bf)
                return@launch
            }
            if (total <= 0) {
                lamp.setLamp(Kind.WARN, getText(R.string.vb_lamp_unavailable))
                title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b4182a9e)
                subtitle.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_ede20535)
                return@launch
            }
            when {
                grantedCount >= total && bgOk -> {
                    lamp.setLamp(Kind.OK, "$grantedCount/$total")
                    title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_4fc0f1f5)
                    subtitle.text = getString(R.string.vb_r2_hc_outlet_hc_ready_sub, grantedCount, total)
                }
                grantedCount > 0 -> {
                    lamp.setLamp(Kind.WARN, "$grantedCount/$total")
                    title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b8b28031)
                    val bgText = getString(if (bgOk) R.string.vb_ui_s_d78cde07 else R.string.vb_ui_s_b9004e6f)
                    subtitle.text = getString(R.string.vb_r2_hc_outlet_hc_partial_sub, grantedCount, total, bgText)
                }
                else -> {
                    lamp.setLamp(Kind.WARN, "$grantedCount/$total")
                    title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_0bf18f83)
                    subtitle.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_0b18f8b1)
                }
            }
        }
    }

    // ---------- Group 1: file export ----------

    private fun renderFileCard() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val prefs = VitaBridgePrefs(this)
        val health = VitaBridgeHealthStore(this).getSinkHealth(VitaBridgePrefs.SINK_SAF)
        val card = newCard()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val statusContainer = FrameLayout(this)
        fun refreshStatus(enabled: Boolean) {
            statusContainer.removeAllViews()
            statusContainer.addView(statusRow(health, isWebhook = false, enabled = enabled))
        }
        refreshStatus(prefs.safEnabled)

        box.addView(VitaBridgeRows.switchRow(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_1747e21b),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b52e1225),
            checked = prefs.safEnabled
        ) { checked ->
            prefs.safEnabled = checked
            VitaBridgeScheduler.reschedulePeriodicSync(this)
            VitaBridgeHealthStore.notifyOutletsChanged(this)
            refreshStatus(checked)
        }.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_7b248d32),
            subtitle = if (prefs.safTreeUri.isBlank()) {
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e21f8a35)
            } else {
                VitaBridgeSafExporter.formatLocationSummary(this, prefs.safTreeUri)
            }
        ) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            safDirLauncher.launch(intent)
        }.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_ce8d402d),
            subtitle = getString(
                R.string.vb_r2_hc_outlet_saf_interval_sub,
                VitaBridgeUiMode.formatIntervalMinutes(this, prefs.safIntervalMinutes),
            )
        ) {
            val options = listOf(
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_cfc1d0a5) to 15, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f83df1e0) to 30, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c8fb1c7a) to 60,
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_bfdad727) to 180, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_43499b16) to 360, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_a43b0a5b) to 720
            )
            showSingleChoice(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_ce8d402d), options.map { it.first },
                options.indexOfFirst { it.second == prefs.safIntervalMinutes }.coerceAtLeast(0)) { idx ->
                prefs.safIntervalMinutes = options[idx].second
                VitaBridgeScheduler.reschedulePeriodicSync(this)
                renderAll()
            }
        }.root)

        box.addView(statusContainer)

        box.addView(buttonBar(
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_6ca53cdd), VitaBridgeButtons.Tone.PRIMARY) {
                if (prefs.safTreeUri.isBlank()) {
                    Toast.makeText(this, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e860d951), Toast.LENGTH_SHORT).show()
                } else {
                    lifecycleScope.launch {
                        val summary = withContext(Dispatchers.IO) {
                            VitaBridgeEventWorker.refreshSourcesBestEffort(applicationContext)
                            VitaBridgeSyncCoordinator(applicationContext)
                                .runSync(runWebhook = false, runSaf = true)
                        }
                        if (!isFinishing && !isDestroyed) {
                            GB.toast(this@VitaBridgeDataOutletsActivity,
                                summary.messages.joinToString("; ").ifBlank { this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_2715df8c) },
                                Toast.LENGTH_LONG, GB.INFO)
                            renderAll()
                        }
                    }
                }
            },
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_673cf911), VitaBridgeButtons.Tone.SECONDARY) {
                VitaBridgeDeliveryLogSheet.show(this, VitaBridgePrefs.SINK_SAF)
            }
        ))

        card.addView(box)
        outletPanel.addView(card)
    }

    private fun handlePickedSafUri(uri: Uri) {
        val prefs = VitaBridgePrefs(this)
        val wasUnconfigured = prefs.safTreeUri.isBlank()
        val resolver = contentResolver
        val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(uri, rwFlags) }
            .onFailure { runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
        prefs.safTreeUri = uri.toString()
        if (wasUnconfigured && !prefs.safEnabled) {
            prefs.safEnabled = true
        }
        VitaBridgeHealthStore.notifyOutletsChanged(this)
        if (uri.toString().contains("google.android.apps.docs", ignoreCase = true)) {
            VitaBridgeDialogs.showConfirm(
                this, getText(R.string.vb_ui_s_a917552e), getText(R.string.vb_ui_s_256c284e),
                getText(R.string.vb_ui_s_6a7a6365), negativeLabel = getText(R.string.vb_ui_s_63ee9e17),
                onCancel = {
                    VitaBridgeScheduler.reschedulePeriodicSync(this)
                    renderAll()
                },
            ) {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                safDirLauncher.launch(intent)
            }
            return
        }
        VitaBridgeScheduler.reschedulePeriodicSync(this)
        renderAll()
    }

    // ---------- Group 2: Webhook ----------

    private fun renderWebhookCard() {
        val prefs = VitaBridgePrefs(this)
        val secrets = VitaBridgeSecretStore(this)
        val health = VitaBridgeHealthStore(this).getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
        val card = newCard()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val statusContainer = FrameLayout(this)
        fun refreshStatus(enabled: Boolean) {
            statusContainer.removeAllViews()
            statusContainer.addView(statusRow(health, isWebhook = true, enabled = enabled))
        }
        refreshStatus(prefs.webhookEnabled && BuildConfig.INTERNET_ACCESS)

        val sw = VitaBridgeRows.switchRow(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e22826d7),
            subtitle = if (BuildConfig.INTERNET_ACCESS) {
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_eca9e255)
            } else {
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f3a169b9)
            },
            checked = prefs.webhookEnabled && BuildConfig.INTERNET_ACCESS,
            enabled = BuildConfig.INTERNET_ACCESS
        ) { checked ->
            prefs.webhookEnabled = checked
            VitaBridgeScheduler.reschedulePeriodicSync(this)
            VitaBridgeHealthStore.notifyOutletsChanged(this)
            refreshStatus(checked && BuildConfig.INTERNET_ACCESS)
        }
        box.addView(sw.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_eefe7b0b),
            subtitle = prefs.webhookUrl.ifBlank { this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d98b5fcc) }
        ) {
            val field = VitaBridgeDialogs.InputFieldSpec(
                hint = "https://",
                initialText = prefs.webhookUrl,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            ) { value ->
                val url = value.trim()
                if (url.isNotEmpty() && !VitaBridgeWebhookClient.isValidWebhookUrl(url)) {
                    getText(R.string.vb_ui_s_12907f1d)
                } else null
            }
            VitaBridgeDialogs.showTextInput(
                this, getText(R.string.vb_ui_s_d0adcf93), field,
                positiveLabel = getText(R.string.vb_ui_s_fadf24db),
            ) { value ->
                val url = value.trim()
                if (url == prefs.webhookUrl) return@showTextInput true
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                            prefs.clearCloudWebhook()
                            prefs.webhookUrl = url
                        }
                        VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                        VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                    }
                    renderAll()
                }
                true
            }
        }.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_32831e23),
            subtitle = if (prefs.isCloudWebhook) getString(R.string.vb_outlet_cloud_managed)
            else if (secrets.bearerToken.isNotBlank()) getString(R.string.vb_ui_s_232447bf) else getString(R.string.vb_ui_s_328dc32c),
            enabled = !prefs.isCloudWebhook,
        ) {
            showSecretDialog("Bearer Token", secrets.bearerToken) { value ->
                secrets.bearerToken = value
                renderAll()
            }
        }.root)
        VitaBridgeSurfaces.addDivider(box)
        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c12d0c10),
            subtitle = if (prefs.isCloudWebhook) getString(R.string.vb_outlet_cloud_managed)
            else if (secrets.hmacSecret.isNotBlank()) getString(R.string.vb_ui_s_232447bf) else getString(R.string.vb_ui_s_928d5201),
            enabled = !prefs.isCloudWebhook,
        ) {
            showSecretDialog(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_a10a811c), secrets.hmacSecret) { value ->
                secrets.hmacSecret = value
                renderAll()
            }
        }.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_16351e58),
            subtitle = getString(
                R.string.vb_r2_hc_outlet_webhook_interval_sub,
                VitaBridgeUiMode.formatIntervalMinutes(this, prefs.webhookIntervalMinutes),
            )
        ) {
            val options = listOf(
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_cfc1d0a5) to 15, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f83df1e0) to 30, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c8fb1c7a) to 60,
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_bfdad727) to 180, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_43499b16) to 360, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_a43b0a5b) to 720
            )
            showSingleChoice(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_16351e58), options.map { it.first },
                options.indexOfFirst { it.second == prefs.webhookIntervalMinutes }.coerceAtLeast(0)) { idx ->
                prefs.webhookIntervalMinutes = options[idx].second
                VitaBridgeScheduler.reschedulePeriodicSync(this)
                renderAll()
            }
        }.root)

        box.addView(statusContainer)

        box.addView(buttonBar(
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_26c11506), VitaBridgeButtons.Tone.SECONDARY) {
                if (prefs.webhookUrl.isBlank()) {
                    Toast.makeText(this, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d2d8c37b), Toast.LENGTH_SHORT).show()
                } else {
                    lifecycleScope.launch {
                        val summary = withContext(Dispatchers.IO) {
                            VitaBridgeSyncCoordinator(applicationContext).emitEvent(
                                eventType = "test_ping",
                                occurredAt = Instant.now(),
                                device = null,
                                payload = mapOf("message" to "VitaBridge webhook test"),
                                deliverWebhook = true,
                                deliverSaf = false
                            )
                        }
                        if (!isFinishing && !isDestroyed) {
                            GB.toast(this@VitaBridgeDataOutletsActivity,
                                summary.messages.joinToString("; ").ifBlank { this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_6f0ccaf5) },
                                Toast.LENGTH_LONG, GB.INFO)
                            renderAll()
                        }
                    }
                }
            },
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_4d904865), VitaBridgeButtons.Tone.PRIMARY) {
                if (prefs.webhookUrl.isBlank()) {
                    Toast.makeText(this, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d2d8c37b), Toast.LENGTH_SHORT).show()
                } else {
                    lifecycleScope.launch {
                        val summary = withContext(Dispatchers.IO) {
                            VitaBridgeEventWorker.refreshSourcesBestEffort(applicationContext)
                            VitaBridgeSyncCoordinator(applicationContext)
                                .runSync(runWebhook = true, runSaf = false)
                        }
                        if (!isFinishing && !isDestroyed) {
                            GB.toast(this@VitaBridgeDataOutletsActivity,
                                summary.messages.joinToString("; ").ifBlank { this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_ef169fbe) },
                                Toast.LENGTH_LONG, GB.INFO)
                            renderAll()
                        }
                    }
                }
            },
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b923b26d), VitaBridgeButtons.Tone.SECONDARY) {
                VitaBridgeDeliveryLogSheet.show(this, VitaBridgePrefs.SINK_WEBHOOK)
            }
        ))

        card.addView(box)
        outletPanel.addView(card)
    }

    private fun showSecretDialog(title: String, current: String, onSave: (String) -> Unit) {
        val field = VitaBridgeDialogs.InputFieldSpec(
            hint = title,
            initialText = current,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        VitaBridgeDialogs.showTextInput(this, title, field, positiveLabel = getText(R.string.vb_ui_s_fadf24db)) {
            onSave(it)
            true
        }
    }

    // ---------- Group 3: instant events ----------

    private fun renderEventsCard() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val prefs = VitaBridgePrefs(this)
        val card = newCard()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(VitaBridgeRows.switchRow(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_168b0e32),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_473bc210),
            checked = prefs.eventScaleWeighedEnabled
        ) { checked -> prefs.eventScaleWeighedEnabled = checked }.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.switchRow(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_975b4549),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_12795351),
            checked = prefs.eventMorningWakeupEnabled
        ) { checked -> prefs.eventMorningWakeupEnabled = checked }.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e0a6999c),
            subtitle = VitaBridgeScalePowerManager.formatMinute(prefs.morningWakeupStartMinute)
        ) {
            VitaBridgeDialogs.showTimePicker(
                this,
                getString(R.string.vb_ui_s_39ff3442),
                prefs.morningWakeupStartMinute / 60,
                prefs.morningWakeupStartMinute % 60,
            ) { hour, minute ->
                prefs.morningWakeupStartMinute = hour * 60 + minute
                renderAll()
            }
        }.root)
        VitaBridgeSurfaces.addDivider(box)
        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_21131b73),
            subtitle = VitaBridgeScalePowerManager.formatMinute(prefs.morningWakeupEndMinute)
        ) {
            VitaBridgeDialogs.showTimePicker(
                this,
                getString(R.string.vb_ui_s_6b9d7653),
                prefs.morningWakeupEndMinute / 60,
                prefs.morningWakeupEndMinute % 60,
            ) { hour, minute ->
                prefs.morningWakeupEndMinute = hour * 60 + minute
                renderAll()
            }
        }.root)

        card.addView(box)
        contentBox.addView(card)
    }

    // ---------- Group 4: advanced ----------

    private fun renderAdvancedCard() {
        val prefs = VitaBridgePrefs(this)
        val card = newCard()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(VitaBridgeRows.row(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_2a919e33),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_def77a2c)
        ) {
            val labels = arrayOf(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_2a0a052c), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f6845cc9), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_279e4c24))
            val values = listOf(7, 14, 30)
            showSingleChoice(
                getString(R.string.vb_ui_s_34fe38b7), labels.toList(), values.indexOf(prefs.initialLookbackDays).coerceAtLeast(0),
            ) { index ->
                val days = values[index]
                prefs.initialLookbackDays = days
                prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, null)
                prefs.setChangesToken(VitaBridgePrefs.SINK_SAF, null)
                VitaBridgeScheduler.triggerOneTimeSync(this, delaySeconds = 0)
                Toast.makeText(this, getString(R.string.vb_r2_hc_outlet_backfill_started, days), Toast.LENGTH_LONG).show()
            }
        }.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.switchRow(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d0416dde),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b190e658),
            checked = prefs.eventDeviceSyncedEnabled
        ) { checked -> prefs.eventDeviceSyncedEnabled = checked }.root)

        card.addView(box)
        contentBox.addView(card)
    }

    // ---------- Shared builders ----------

    private fun newCard(bottomMarginDp: Int = 8): MaterialCardView =
        VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE, bottomMarginDp = bottomMarginDp)

    private fun addSectionTitle(title: String, subtitle: String? = null, parent: LinearLayout = contentBox) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(VitaBridgeSurfaces.sectionHeader(this, title, topPaddingDp = 14, bottomPaddingDp = 2))
        if (subtitle != null) {
            wrap.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
                setPadding(dp(2), 0, 0, dp(8))
            })
        }
        parent.addView(wrap)
    }

    private fun statusRow(
        health: nodomain.freeyourgadget.gadgetbridge.vitabridge.SinkHealth,
        isWebhook: Boolean,
        enabled: Boolean,
    ): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val timeFmt = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")
        val kind = resolveOutletStatusKind(enabled, health)
        val statusText = when {
            !enabled -> getString(R.string.vb_lamp_disabled)
            health.needsAttention -> {
                val msg = health.lastMessage.ifBlank { if (isWebhook) this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_eb6e8f87) else this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_67533812) }
                val prefix = health.httpCode?.takeIf { !msg.contains("HTTP $it") }?.let { "HTTP $it · " }.orEmpty()
                "$prefix$msg"
            }
            health.lastSuccessMs > 0L -> {
                val t = timeFmt.format(Instant.ofEpochMilli(health.lastSuccessMs).atZone(java.time.ZoneId.systemDefault()))
                val countText = resources.getQuantityString(
                    R.plurals.vb_r2_hc_record_count,
                    health.lastRecordCount,
                    health.lastRecordCount,
                )
                getString(
                    if (isWebhook) R.string.vb_r2_hc_outlet_last_pushed else R.string.vb_r2_hc_outlet_last_exported,
                    t,
                    countText,
                )
            }
            else -> this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b796f2d4)
        }
        val (dotColorRes, textColorRes) = when (kind) {
            Kind.WARN -> R.color.vb_amber to R.color.vb_amber_ink
            Kind.OK -> R.color.vb_leaf to R.color.vb_leaf_ink
            Kind.IDLE, Kind.OFF, Kind.ACTIVE -> R.color.vb_ink4 to R.color.vb_ink3
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
                topMargin = dp(4)
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            addView(View(this@VitaBridgeDataOutletsActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(9) }
                setBackgroundResource(R.drawable.vb_bg_dot)
                background?.mutate()?.setTint(
                    ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, dotColorRes)
                )
            })
            addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                text = statusText
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, textColorRes))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
    }

    /** Capsule action bar; each entry is (label, tone, onClick). 2-3 equal-width tier-2 capsules. */
    private fun buttonBar(vararg buttons: Triple<String, VitaBridgeButtons.Tone, () -> Unit>): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            buttons.forEachIndexed { idx, (label, tone, onClick) ->
                addView(VitaBridgeButtons.rowCapsule(this@VitaBridgeDataOutletsActivity, label, tone, onClick = onClick).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx > 0) marginStart = dp(8)
                    }
                })
            }
        }
    }

    private fun showSingleChoice(title: String, labels: List<String>, checkedIdx: Int, onPick: (Int) -> Unit) {
        VitaBridgeDialogs.showSingleChoice(
            this, title, labels.map { VitaBridgeDialogs.ChoiceItem(it) }, checkedIdx, onSelect = onPick,
        )
    }

    companion object {
        const val SECTION_FILE = "file"
        const val SECTION_WEBHOOK = "webhook"
        private const val EXTRA_FOCUS_SECTION = "vb_outlets_focus_section"
        private const val STATE_OUTLET = "outlet"

        internal fun resolveOutletStatusKind(
            enabled: Boolean,
            health: nodomain.freeyourgadget.gadgetbridge.vitabridge.SinkHealth,
        ): Kind = when {
            !enabled -> Kind.OFF
            health.needsAttention -> Kind.WARN
            health.lastSuccessMs > 0L -> Kind.OK
            else -> Kind.IDLE
        }

        fun createIntent(context: Context, section: String? = null): Intent =
            Intent(context, VitaBridgeDataOutletsActivity::class.java).apply {
                if (section != null) putExtra(EXTRA_FOCUS_SECTION, section)
            }
    }
}
