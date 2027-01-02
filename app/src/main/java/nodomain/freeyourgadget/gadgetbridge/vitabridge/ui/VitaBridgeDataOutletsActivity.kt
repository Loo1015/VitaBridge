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
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.AssistantPromptTemplate
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudAuthCapabilities
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudV1Session
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudBackfillWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEventWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSafExporter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWebhookQuickSetup
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView.Kind
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Unified single-scroll page for the three data-outlet concerns: Health Connect read status,
 * file export (SAF), Webhook push, instant-trigger events and advanced options.
 */
class VitaBridgeDataOutletsActivity : AppCompatActivity() {

    private lateinit var contentBox: LinearLayout
    private lateinit var outletPanel: LinearLayout
    private var selectedOutlet = Outlet.SETUP
    private var configuringCloud = false
    private var cloudCapabilities = CloudAuthCapabilities()
    private var probedCloudServer: String? = null
    private var cloudServerUnreachable = false
    private var syncingCloud = false
    private var initialCloudSyncing = false
    private var advancedServerExpanded = false
    private var moreFormatsExpanded = false
    private var syncAdvancedExpanded = false
    private var backfillExpanded = false
    private var selectedPromptTemplate = AssistantPromptTemplate.UNIVERSAL
    private var latestBackfillWorkInfo: WorkInfo? = null
    private var lastObservedBackfillRunning = false
    private var backfillProgressContainer: FrameLayout? = null
    private var aiGuideExpanded: Boolean? = null
    private var advancedWebhookExpanded = false
    private var promptCopiedThisSession = false
    private var testingWebhook = false
    private val cloudSecrets by lazy { VitaBridgeSecretStore(applicationContext) }

    internal enum class Outlet(val section: String, val label: Int) {
        SETUP("setup", R.string.vb_outlet_setup),
        FILE(SECTION_FILE, R.string.vb_outlet_file),
        WEBHOOK(SECTION_WEBHOOK, R.string.vb_outlet_webhook);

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

    private val cloudAuthLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val data = result.data ?: return@registerForActivityResult
            if (!data.getBooleanExtra(VitaBridgeCloudAuthActivity.EXTRA_RESULT_AUTHENTICATED, false)) {
                return@registerForActivityResult
            }
            val recAccountId = data.getStringExtra(VitaBridgeCloudAuthActivity.EXTRA_RESULT_RECOVERY_ACCOUNT_ID)
            val recCode = data.getStringExtra(VitaBridgeCloudAuthActivity.EXTRA_RESULT_RECOVERY_CODE)
            renderAll()
            if (!recAccountId.isNullOrBlank() && !recCode.isNullOrBlank()) {
                VitaBridgeAccountActivity.showRecoverySavedDialog(this, recAccountId, recCode)
            }
            startCloudSyncNow(silentInitial = true)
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
        if (savedInstanceState != null) {
            if (savedInstanceState.containsKey(STATE_AI_GUIDE_EXPANDED)) {
                aiGuideExpanded = savedInstanceState.getBoolean(STATE_AI_GUIDE_EXPANDED)
            }
            advancedWebhookExpanded = savedInstanceState.getBoolean(STATE_ADVANCED_WEBHOOK_EXPANDED, false)
            moreFormatsExpanded = savedInstanceState.getBoolean(STATE_MORE_FORMATS_EXPANDED, false)
            promptCopiedThisSession = savedInstanceState.getBoolean(STATE_PROMPT_COPIED, false)
            val tplOrd = savedInstanceState.getInt(STATE_PROMPT_TEMPLATE, 0)
            selectedPromptTemplate = AssistantPromptTemplate.entries.getOrElse(tplOrd) { AssistantPromptTemplate.UNIVERSAL }
        }

        WorkManager.getInstance(applicationContext)
            .getWorkInfosForUniqueWorkLiveData(VitaBridgeCloudBackfillWorker.UNIQUE_WORK_NAME)
            .observe(this) { infos ->
                val info = infos?.firstOrNull()
                latestBackfillWorkInfo = info
                val isRunningNow = info?.state == WorkInfo.State.RUNNING || info?.state == WorkInfo.State.ENQUEUED
                val transitioned = isRunningNow != lastObservedBackfillRunning
                lastObservedBackfillRunning = isRunningNow
                if (!::outletPanel.isInitialized || selectedOutlet != Outlet.SETUP) return@observe
                if (transitioned) {
                    renderOutletPanel()
                } else {
                    bindBackfillProgressBox()
                }
            }
    }

    override fun onResume() {
        super.onResume()
        renderAll()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_OUTLET, selectedOutlet.section)
        aiGuideExpanded?.let { outState.putBoolean(STATE_AI_GUIDE_EXPANDED, it) }
        outState.putBoolean(STATE_ADVANCED_WEBHOOK_EXPANDED, advancedWebhookExpanded)
        outState.putBoolean(STATE_MORE_FORMATS_EXPANDED, moreFormatsExpanded)
        outState.putBoolean(STATE_PROMPT_COPIED, promptCopiedThisSession)
        outState.putInt(STATE_PROMPT_TEMPLATE, selectedPromptTemplate.ordinal)
        super.onSaveInstanceState(outState)
    }

    private fun renderAll() {
        contentBox.removeAllViews()
        renderAccountEntry()
        renderTopStatusCard()
        renderOutletSelector()
        outletPanel = VitaBridgeSurfaces.cardColumn(this)
        contentBox.addView(outletPanel)
        renderOutletPanel()
        addSectionTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d7723063), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c8d43d05))
        renderEventsCard()
        addSectionTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_378a5408))
        renderAdvancedCard()
        VitaBridgeUiMode.disableClippingRecursively(contentBox)
    }

    private fun renderAccountEntry() {
        val session = runCatching { cloudSecrets.cloudV1Session() }
        val subtitle = when {
            session.isFailure -> getText(R.string.vb_cloud_storage_error)
            session.getOrNull() != null -> getString(
                R.string.vb_cloud_settings_summary_signed_in,
                session.getOrNull()!!.displayLabel,
            )
            else -> getText(R.string.vb_cloud_settings_summary_ready)
        }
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
                renderWebhookAiQuickSetupSection()
            }
        }
    }

    private fun renderSetupCard() {
        backfillProgressContainer = null
        val prefs = VitaBridgePrefs(this)
        val sessionResult = runCatching { cloudSecrets.cloudV1Session() }
        val session = sessionResult.getOrNull()
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        addSectionTitle(
            getString(R.string.vb_cloud_section_title),
            getString(R.string.vb_cloud_section_subtitle),
            outletPanel,
        )

        if (!BuildConfig.INTERNET_ACCESS) {
            val card = newCard()
            card.addView(VitaBridgeRows.row(this, getString(R.string.vb_cloud_network_disabled), showChevron = false).root)
            outletPanel.addView(card)
            return
        }
        if (sessionResult.isFailure) {
            val card = newCard()
            card.addView(VitaBridgeRows.row(this, getString(R.string.vb_cloud_storage_error), showChevron = false).root)
            outletPanel.addView(card)
            return
        }

        if (session == null) {
            probeCloudCapabilitiesIfNeeded(prefs)
            val card = newCard()
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val canRegister = !cloudServerUnreachable && cloudCapabilities.registrationOpen
            when {
                cloudServerUnreachable -> {
                    box.addView(
                        VitaBridgeCloudAuthDialogs.buildAmberStatusBanner(
                            this,
                            title = getString(R.string.vb_cloud_outage_title),
                            body = getString(R.string.vb_cloud_outage_body),
                            actionLabel = getString(R.string.vb_cloud_outage_retry),
                            onAction = {
                                cloudServerUnreachable = false
                                probeCloudCapabilitiesIfNeeded(prefs, force = true)
                                renderOutletPanel()
                            },
                        ),
                    )
                }
                cloudCapabilities.maintenanceMode -> {
                    val body = cloudCapabilities.maintenanceMessage.ifBlank {
                        getString(R.string.vb_cloud_maintenance_body)
                    }
                    box.addView(
                        VitaBridgeCloudAuthDialogs.buildAmberStatusBanner(
                            this,
                            title = getString(R.string.vb_cloud_maintenance_title),
                            body = body,
                        ),
                    )
                }
                cloudCapabilities.registrationFull -> {
                    box.addView(
                        VitaBridgeCloudAuthDialogs.buildAmberStatusBanner(
                            this,
                            title = getString(R.string.vb_cloud_capacity_full_title),
                            body = getString(R.string.vb_cloud_capacity_full_body),
                            actionLabel = if (cloudCapabilities.waitlistEnabled) {
                                getString(R.string.vb_cloud_waitlist_action)
                            } else {
                                null
                            },
                            onAction = if (cloudCapabilities.waitlistEnabled) {
                                { VitaBridgeCloudAuthDialogs.showWaitlistDialog(this, prefs.cloudServer) }
                            } else {
                                null
                            },
                        ),
                    )
                }
                !prefs.isCloudServerCustomized -> {
                    box.addView(
                        VitaBridgeCloudAuthDialogs.buildBetaPerkBanner(
                            this,
                            horizontalMarginDp = 14,
                            topMarginDp = 14,
                            bottomMarginDp = 4,
                        ),
                    )
                }
            }
            if (cloudCapabilities.emailEnabled || !cloudCapabilities.anonymousEnabled) {
                if (canRegister) {
                    box.addView(VitaBridgeRows.actionRow(
                        this,
                        title = getString(R.string.vb_cloud_email_register_title),
                        actionLabel = getString(if (configuringCloud) R.string.vb_cloud_connecting else R.string.vb_cloud_email_register_action),
                        subtitle = getString(R.string.vb_cloud_email_register_subtitle),
                        badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_cloud, R.color.vb_teal_ink, R.color.vb_teal_tint),
                        tone = VitaBridgeButtons.Tone.PRIMARY,
                        enabled = !configuringCloud,
                    ) { promptQuickEmailRegister(prefs) }.root)
                    VitaBridgeSurfaces.addDivider(box)
                }
                box.addView(VitaBridgeRows.actionRow(
                    this,
                    title = getString(R.string.vb_cloud_email_login_title),
                    actionLabel = getString(R.string.vb_cloud_email_login_action),
                    subtitle = getString(R.string.vb_cloud_email_login_subtitle),
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                    enabled = !configuringCloud,
                ) { promptQuickEmailLogin(prefs) }.root)
            }
            if (cloudCapabilities.anonymousEnabled) {
                if (cloudCapabilities.emailEnabled) VitaBridgeSurfaces.addDivider(box)
                if (canRegister) {
                    box.addView(VitaBridgeRows.actionRow(
                        this,
                        title = getString(R.string.vb_cloud_anon_create_title),
                        actionLabel = getString(if (configuringCloud) R.string.vb_cloud_connecting else R.string.vb_cloud_anon_create_action),
                        subtitle = getString(R.string.vb_cloud_anon_create_subtitle),
                        tone = if (cloudCapabilities.emailEnabled) VitaBridgeButtons.Tone.SECONDARY else VitaBridgeButtons.Tone.PRIMARY,
                        enabled = !configuringCloud,
                    ) { promptQuickAnonymousRegister(prefs) }.root)
                    VitaBridgeSurfaces.addDivider(box)
                }
                box.addView(VitaBridgeRows.actionRow(
                    this,
                    title = getString(R.string.vb_cloud_recovery_login_title),
                    actionLabel = getString(R.string.vb_cloud_recovery_login_action),
                    subtitle = getString(R.string.vb_cloud_recovery_login_subtitle),
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                    enabled = !configuringCloud,
                ) { promptQuickRecoveryLogin(prefs) }.root)
            }
            VitaBridgeSurfaces.addDivider(box)
            val isCustomServer = prefs.isCloudServerCustomized
            box.addView(VitaBridgeRows.row(
                this,
                title = getString(R.string.vb_cloud_advanced_server_title),
                subtitle = if (isCustomServer) {
                    getString(R.string.vb_cloud_advanced_server_sub_custom, prefs.cloudServer)
                } else {
                    getString(R.string.vb_cloud_advanced_server_sub_default)
                },
                value = getString(if (advancedServerExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand),
                showChevron = false,
                enabled = !configuringCloud,
            ) {
                advancedServerExpanded = !advancedServerExpanded
                renderOutletPanel()
            }.root)
            if (advancedServerExpanded) {
                VitaBridgeSurfaces.addDivider(box)
                box.addView(VitaBridgeRows.row(
                    this,
                    title = getString(R.string.vb_cloud_server),
                    subtitle = prefs.cloudServer,
                    enabled = !configuringCloud,
                ) { editCloudServerUrl(prefs) }.root)
                if (isCustomServer) {
                    VitaBridgeSurfaces.addDivider(box)
                    box.addView(VitaBridgeRows.row(
                        this,
                        title = getString(R.string.vb_cloud_server_reset_default),
                        subtitle = getString(R.string.vb_cloud_server_reset_default_sub, VitaBridgePrefs.DEFAULT_CLOUD_SERVER),
                        showChevron = false,
                        enabled = !configuringCloud,
                    ) {
                        prefs.cloudServer = VitaBridgePrefs.DEFAULT_CLOUD_SERVER
                        probedCloudServer = null
                        cloudCapabilities = CloudAuthCapabilities()
                        Toast.makeText(this, getString(R.string.vb_cloud_server_reset_done), Toast.LENGTH_SHORT).show()
                        renderOutletPanel()
                        probeCloudCapabilitiesIfNeeded(prefs, force = true)
                    }.root)
                }
            }
            box.addView(
                VitaBridgeCloudAuthDialogs.buildSecurityNoticeSection(
                    this,
                    retentionDays = 30,
                    horizontalMarginDp = 16,
                    topMarginDp = 6,
                    bottomMarginDp = 14,
                ),
            )
            card.addView(box)
            outletPanel.addView(card)
            return
        }

        val health = VitaBridgeHealthStore(this).getSinkHealth(VitaBridgePrefs.SINK_CLOUD)

        // ---- Card 1 (TOP): One-line AI assistant connect + multi-key API manager ----
        val aiCard = newCard()
        val aiBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // Concise live readiness strip (shows foreground 30-day upload progress immediately after sign-up).
        val readyStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(
                if (initialCloudSyncing || syncingCloud) R.drawable.vb_bg_box_teal_tint_r12
                else R.drawable.vb_bg_box_sunk_r12,
            )
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
                topMargin = dp(14)
                bottomMargin = dp(6)
            }
        }
        if (initialCloudSyncing || syncingCloud) {
            readyStrip.addView(ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                    marginEnd = dp(8)
                }
            })
        }
        val readyText = when {
            initialCloudSyncing || syncingCloud -> getString(R.string.vb_cloud_initial_sync_banner)
            health.lastSuccessMs > 0L -> {
                val t = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
                    .format(Instant.ofEpochMilli(health.lastSuccessMs).atZone(ZoneId.systemDefault()))
                getString(R.string.vb_cloud_ready_banner_synced, t)
            }
            else -> getString(R.string.vb_cloud_ready_banner_pending)
        }
        readyStrip.addView(TextView(this).apply {
            text = readyText
            textSize = 12.5f
            setTextColor(
                ContextCompat.getColor(
                    this@VitaBridgeDataOutletsActivity,
                    if (initialCloudSyncing || syncingCloud) R.color.vb_teal_ink else R.color.vb_ink2,
                ),
            )
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        aiBox.addView(readyStrip)

        // Primary action: copy the universal one-line setup prompt with the active cached key
        // (or create one automatically if this phone has no cached plaintext yet).
        val hasCachedKey = !session.mcpToken.isNullOrBlank()
        val ctaBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(6), dp(14), dp(10))
        }
        ctaBox.addView(
            VitaBridgeButtons.full(
                this,
                getString(R.string.vb_cloud_copy_connect),
                tone = VitaBridgeButtons.Tone.PRIMARY,
            ) {
                copyOrCreatePromptForTemplate(session, AssistantPromptTemplate.UNIVERSAL)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            },
        )
        if (hasCachedKey) {
            ctaBox.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_cloud_keys_create_new_for_agent),
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                ) {
                    VitaBridgeCloudAuthDialogs.showCreateApiKeyDialog(
                        activity = this,
                        session = session,
                        secrets = cloudSecrets,
                        forImmediateCopy = true,
                        copyTemplate = AssistantPromptTemplate.UNIVERSAL,
                    ) { renderOutletPanel() }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(4) }
                },
            )
        }
        aiBox.addView(ctaBox)

        VitaBridgeSurfaces.addDivider(aiBox)
        val prefix = session.mcpTokenPrefix
        val keyLabel = session.mcpTokenLabel
        val keysSub = when {
            !hasCachedKey -> getString(R.string.vb_cloud_keys_manage_sub_no_cache)
            !keyLabel.isNullOrBlank() && !prefix.isNullOrBlank() ->
                getString(R.string.vb_cloud_keys_manage_sub_labeled, keyLabel, prefix)
            !prefix.isNullOrBlank() -> getString(R.string.vb_cloud_keys_manage_sub_ready, prefix)
            else -> getString(R.string.vb_cloud_keys_manage_sub_generic)
        }
        aiBox.addView(VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_cloud_keys_manage_title),
            subtitle = keysSub,
            badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_key, R.color.vb_teal_ink, R.color.vb_teal_tint),
            showChevron = true,
            enabled = !configuringCloud,
        ) {
            VitaBridgeCloudAuthDialogs.showApiKeyManager(
                activity = this,
                session = session,
                secrets = cloudSecrets,
                copyTemplate = if (moreFormatsExpanded) selectedPromptTemplate else AssistantPromptTemplate.UNIVERSAL,
            ) {
                renderOutletPanel()
            }
        }.root)

        VitaBridgeSurfaces.addDivider(aiBox)
        aiBox.addView(VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_cloud_more_formats_title),
            subtitle = getString(R.string.vb_cloud_more_formats_sub),
            value = getString(if (moreFormatsExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand),
            showChevron = false,
        ) {
            moreFormatsExpanded = !moreFormatsExpanded
            renderOutletPanel()
        }.root)

        if (moreFormatsExpanded) {
            val previewTextView = TextView(this).apply {
                text = buildInlinePromptPreview(this@VitaBridgeDataOutletsActivity, session, selectedPromptTemplate)
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setLineSpacing(dp(2).toFloat(), 1f)
                setTextIsSelectable(true)
            }
            val maxPreviewHeightPx = dp(188)
            val previewScroll = object : NestedScrollView(this) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val mode = MeasureSpec.getMode(heightMeasureSpec)
                    val capped = if (mode == MeasureSpec.UNSPECIFIED) {
                        maxPreviewHeightPx
                    } else {
                        minOf(maxPreviewHeightPx, MeasureSpec.getSize(heightMeasureSpec))
                    }
                    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST))
                }
            }.apply {
                setBackgroundResource(R.drawable.vb_bg_box_sunk_r12)
                outlineProvider = ViewOutlineProvider.BACKGROUND
                clipToOutline = true
                clipChildren = true
                clipToPadding = true
                isVerticalScrollBarEnabled = true
                isScrollbarFadingEnabled = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginStart = dp(14)
                    marginEnd = dp(14)
                    topMargin = dp(8)
                    bottomMargin = dp(2)
                }
                setOnTouchListener { v, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                            val scrollable = v.canScrollVertically(1) || v.canScrollVertically(-1)
                            if (scrollable) {
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                addView(
                    previewTextView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }

            val tplControl = VitaBridgeSegmentedControl.build(
                this,
                listOf(
                    getText(R.string.vb_cloud_tpl_universal),
                    getText(R.string.vb_cloud_tpl_mcp),
                    getText(R.string.vb_cloud_tpl_rest),
                ),
                selectedPromptTemplate.ordinal,
                minSegmentHeightDp = 40,
                fillWidth = true,
            ) { idx ->
                selectedPromptTemplate = AssistantPromptTemplate.entries[idx]
                previewTextView.text = buildInlinePromptPreview(
                    this@VitaBridgeDataOutletsActivity,
                    session,
                    selectedPromptTemplate,
                )
                previewScroll.scrollTo(0, 0)
            }
            tplControl.root.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
                topMargin = dp(4)
                bottomMargin = dp(2)
            }
            aiBox.addView(tplControl.root)
            aiBox.addView(previewScroll)
            if (session.mcpToken.isNullOrBlank()) {
                aiBox.addView(TextView(this).apply {
                    text = getString(R.string.vb_cloud_preview_token_hint)
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
                    setLineSpacing(dp(2).toFloat(), 1f)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = dp(16)
                        marginEnd = dp(16)
                        topMargin = dp(6)
                    }
                })
            }
            aiBox.addView(buttonBar(
                Triple(getString(R.string.vb_cloud_copy_selected_format), VitaBridgeButtons.Tone.SECONDARY) {
                    copyOrCreatePromptForTemplate(session, selectedPromptTemplate)
                },
                Triple(getString(R.string.vb_cloud_preview_connect), VitaBridgeButtons.Tone.SECONDARY) {
                    val rawTok = session.mcpToken
                    if (rawTok.isNullOrBlank()) {
                        VitaBridgeCloudAuthDialogs.showCreateApiKeyDialog(
                            activity = this,
                            session = session,
                            secrets = cloudSecrets,
                            forImmediateCopy = false,
                        ) { renderOutletPanel() }
                    } else {
                        VitaBridgeCloudAuthDialogs.showPromptPreviewDialog(
                            activity = this,
                            template = selectedPromptTemplate,
                            serverBaseUrl = session.server,
                            mcpToken = rawTok,
                            retentionDays = session.retentionDays,
                        )
                    }
                },
            ))
        }
        aiCard.addView(aiBox)
        outletPanel.addView(aiCard)

        // ---- Card 2: Minimal live sync status (advanced frequency/notes/logs collapsed) ----
        addSectionTitle(getString(R.string.vb_cloud_sync_section_title), null, outletPanel)
        val syncCard = newCard()
        val syncBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val statusContainer = FrameLayout(this)
        fun refreshCloudStatus(enabled: Boolean) {
            statusContainer.removeAllViews()
            statusContainer.addView(statusRow(health, isWebhook = true, enabled = enabled))
        }
        refreshCloudStatus(prefs.cloudEnabled)

        syncBox.addView(VitaBridgeRows.switchRow(
            this,
            title = getString(R.string.vb_cloud_enable_title),
            subtitle = getString(R.string.vb_cloud_enable_subtitle, session.retentionDays),
            checked = prefs.cloudEnabled,
        ) { checked ->
            prefs.cloudEnabled = checked
            VitaBridgeScheduler.reschedulePeriodicSync(this)
            VitaBridgeHealthStore.notifyOutletsChanged(this)
            refreshCloudStatus(checked)
        }.root)

        syncBox.addView(statusContainer)
        syncBox.addView(buttonBar(
            Triple(
                getString(if (syncingCloud) R.string.vb_cloud_connecting else R.string.vb_cloud_sync_now),
                VitaBridgeButtons.Tone.SECONDARY,
            ) {
                startCloudSyncNow(silentInitial = false)
            },
        ))

        VitaBridgeSurfaces.addDivider(syncBox)
        val intervalLabel = VitaBridgeUiMode.formatIntervalMinutes(this, prefs.cloudIntervalMinutes)
        fun formatAdvancedSummary(): String {
            val notesLabel = getString(
                if (prefs.cloudSyncWorkoutNotes) R.string.vb_cloud_sync_notes_on else R.string.vb_cloud_sync_notes_off,
            )
            val routesLabel = getString(
                if (prefs.cloudSyncWorkoutRoutes) R.string.vb_cloud_sync_notes_on else R.string.vb_cloud_sync_notes_off,
            )
            return getString(R.string.vb_cloud_sync_advanced_sub, intervalLabel, notesLabel, routesLabel)
        }
        val syncAdvancedRow = VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_cloud_sync_advanced_title),
            subtitle = formatAdvancedSummary(),
            value = getString(if (syncAdvancedExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand),
            showChevron = false,
        ) {
            syncAdvancedExpanded = !syncAdvancedExpanded
            renderOutletPanel()
        }
        syncBox.addView(syncAdvancedRow.root)

        if (syncAdvancedExpanded) {
            VitaBridgeSurfaces.addDivider(syncBox)
            syncBox.addView(VitaBridgeRows.row(
                this,
                title = getString(R.string.vb_cloud_interval_title),
                subtitle = getString(R.string.vb_cloud_interval_subtitle, intervalLabel),
            ) {
                val options = listOf(
                    getString(R.string.vb_ui_s_cfc1d0a5) to 15,
                    getString(R.string.vb_ui_s_f83df1e0) to 30,
                    getString(R.string.vb_ui_s_c8fb1c7a) to 60,
                    getString(R.string.vb_ui_s_bfdad727) to 180,
                    getString(R.string.vb_ui_s_43499b16) to 360,
                    getString(R.string.vb_ui_s_a43b0a5b) to 720,
                )
                showSingleChoice(
                    getString(R.string.vb_cloud_interval_title),
                    options.map { it.first },
                    options.indexOfFirst { it.second == prefs.cloudIntervalMinutes }.coerceAtLeast(0),
                ) { idx ->
                    prefs.cloudIntervalMinutes = options[idx].second
                    VitaBridgeScheduler.reschedulePeriodicSync(this)
                    renderOutletPanel()
                }
            }.root)
            VitaBridgeSurfaces.addDivider(syncBox)
            syncBox.addView(VitaBridgeRows.switchRow(
                this,
                title = getString(R.string.vb_cloud_notes_title),
                subtitle = getString(R.string.vb_cloud_notes_subtitle),
                checked = prefs.cloudSyncWorkoutNotes,
            ) { checked ->
                prefs.cloudSyncWorkoutNotes = checked
                syncAdvancedRow.subtitleView?.text = formatAdvancedSummary()
            }.root)
            VitaBridgeSurfaces.addDivider(syncBox)
            syncBox.addView(VitaBridgeRows.switchRow(
                this,
                title = getString(R.string.vb_cloud_routes_title),
                subtitle = getString(R.string.vb_cloud_routes_subtitle),
                checked = prefs.cloudSyncWorkoutRoutes,
            ) { checked ->
                prefs.cloudSyncWorkoutRoutes = checked
                renderOutletPanel()
            }.root)
            if (prefs.cloudSyncWorkoutRoutes) {
                VitaBridgeSurfaces.addDivider(syncBox)
                syncBox.addView(VitaBridgeRows.switchRow(
                    this,
                    title = getString(R.string.vb_cloud_routes_trim_title),
                    subtitle = getString(R.string.vb_cloud_routes_trim_subtitle),
                    checked = prefs.cloudHideRouteEndpoints,
                ) { checked ->
                    prefs.cloudHideRouteEndpoints = checked
                }.root)
            }
            VitaBridgeSurfaces.addDivider(syncBox)
            syncBox.addView(VitaBridgeRows.row(
                this,
                title = getString(R.string.vb_ui_s_b923b26d),
                showChevron = true,
            ) {
                VitaBridgeDeliveryLogSheet.show(this, VitaBridgePrefs.SINK_CLOUD)
            }.root)
        }
        syncCard.addView(syncBox)
        outletPanel.addView(syncCard)

        // ---- Card 3 (collapsed unless running/resumable): On-demand historical backfill ----
        val bfCard = newCard().apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        val bfBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val isBackfillRunning = latestBackfillWorkInfo?.state == WorkInfo.State.RUNNING ||
            latestBackfillWorkInfo?.state == WorkInfo.State.ENQUEUED
        val hasResumable = !isBackfillRunning &&
            prefs.cloudBackfillResumeCursorDate.isNotBlank() &&
            prefs.cloudBackfillResumeRange.isNotBlank()
        val showBackfillBody = backfillExpanded || isBackfillRunning || hasResumable

        bfBox.addView(VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_cloud_backfill_section_title),
            subtitle = getString(R.string.vb_cloud_backfill_toggle_sub, session.backfillRetentionDays),
            value = getString(if (showBackfillBody) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand),
            showChevron = false,
        ) {
            backfillExpanded = !showBackfillBody
            renderOutletPanel()
        }.root)

        if (showBackfillBody) {
            VitaBridgeSurfaces.addDivider(bfBox)
            bfBox.addView(buttonBar(
                Triple(getString(R.string.vb_cloud_backfill_90d), VitaBridgeButtons.Tone.SECONDARY) {
                    if (!isBackfillRunning) confirmStartBackfill(VitaBridgeCloudBackfillWorker.RANGE_90D, session.backfillRetentionDays)
                },
                Triple(getString(R.string.vb_cloud_backfill_1y), VitaBridgeButtons.Tone.SECONDARY) {
                    if (!isBackfillRunning) confirmStartBackfill(VitaBridgeCloudBackfillWorker.RANGE_1Y, session.backfillRetentionDays)
                },
                Triple(getString(R.string.vb_cloud_backfill_all), VitaBridgeButtons.Tone.SECONDARY) {
                    if (!isBackfillRunning) confirmStartBackfill(VitaBridgeCloudBackfillWorker.RANGE_ALL, session.backfillRetentionDays)
                },
            ))

            if (hasResumable) {
                VitaBridgeSurfaces.addDivider(bfBox)
                val rangeLabel = formatBackfillRangeLabel(prefs.cloudBackfillResumeRange)
                bfBox.addView(VitaBridgeRows.actionRow(
                    this,
                    title = getString(R.string.vb_cloud_backfill_resume_title, rangeLabel),
                    actionLabel = getString(R.string.vb_cloud_backfill_resume_action),
                    subtitle = getString(
                        R.string.vb_cloud_backfill_resume_sub,
                        prefs.cloudBackfillResumeUploaded,
                        prefs.cloudBackfillResumeTotal,
                    ),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                ) {
                    VitaBridgeCloudBackfillWorker.enqueue(this, prefs.cloudBackfillResumeRange, resume = true)
                }.root)
            }

            val progressSlot = FrameLayout(this)
            backfillProgressContainer = progressSlot
            bfBox.addView(progressSlot)
            bindBackfillProgressBox()

            bfBox.addView(TextView(this).apply {
                text = getString(R.string.vb_cloud_backfill_notice, session.backfillRetentionDays)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
                setPadding(dp(16), dp(4), dp(16), dp(14))
                setLineSpacing(dp(2).toFloat(), 1f)
            })
        }
        bfCard.addView(bfBox)
        outletPanel.addView(bfCard)
    }

    private fun copyOrCreatePromptForTemplate(session: CloudV1Session, template: AssistantPromptTemplate) {
        val rawTok = session.mcpToken
        if (rawTok.isNullOrBlank()) {
            VitaBridgeCloudAuthDialogs.showCreateApiKeyDialog(
                activity = this,
                session = session,
                secrets = cloudSecrets,
                forImmediateCopy = true,
                copyTemplate = template,
            ) { renderOutletPanel() }
            return
        }
        val text = VitaBridgeCloudClient.buildAssistantPrompt(
            context = this,
            template = template,
            serverBaseUrl = session.server,
            mcpToken = rawTok,
            retentionDays = session.retentionDays,
        )
        VitaBridgeCloudAuthDialogs.copySensitiveToClipboard(this, "VitaBridge AI Connect", text)
        val label = session.mcpTokenLabel?.takeIf { it.isNotBlank() }
        val toastMsg = if (label != null) {
            getString(R.string.vb_cloud_copy_connect_ok_labeled, label)
        } else {
            getString(R.string.vb_cloud_copy_connect_ok)
        }
        Toast.makeText(this, toastMsg, Toast.LENGTH_LONG).show()
    }

    private fun startCloudSyncNow(silentInitial: Boolean) {
        if (syncingCloud) return
        syncingCloud = true
        if (silentInitial) initialCloudSyncing = true
        renderOutletPanel()
        lifecycleScope.launch {
            val summary = withContext(Dispatchers.IO) {
                runCatching {
                    VitaBridgeEventWorker.refreshSourcesBestEffort(applicationContext)
                    VitaBridgeSyncCoordinator(applicationContext).runSync(
                        runWebhook = false,
                        runSaf = false,
                        runCloud = true,
                    )
                }.getOrNull()
            }
            syncingCloud = false
            initialCloudSyncing = false
            if (summary == null || summary.shouldRetry) {
                VitaBridgeScheduler.triggerOneTimeSync(applicationContext, mode = VitaBridgeSyncWorker.MODE_CLOUD)
            }
            if (!isFinishing && !isDestroyed) {
                if (!silentInitial && summary != null) {
                    GB.toast(
                        this@VitaBridgeDataOutletsActivity,
                        summary.messages.joinToString("; ").ifBlank { getString(R.string.vb_cloud_sync_done) },
                        Toast.LENGTH_LONG,
                        GB.INFO,
                    )
                }
                renderAll()
            }
        }
    }

    private fun bindBackfillProgressBox() {
        val container = backfillProgressContainer ?: return
        container.removeAllViews()
        val info = latestBackfillWorkInfo ?: return
        val data = when (info.state) {
            WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED -> info.progress
            WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> info.outputData
            else -> return
        }
        val state = data.getString(VitaBridgeCloudBackfillWorker.KEY_STATE).orEmpty()
        val isActive = info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED
        if (!isActive && state.isEmpty()) return

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val range = data.getString(VitaBridgeCloudBackfillWorker.KEY_RANGE).orEmpty()
        val uploaded = data.getInt(VitaBridgeCloudBackfillWorker.KEY_UPLOADED, 0)
        val total = data.getInt(VitaBridgeCloudBackfillWorker.KEY_TOTAL, 0)
        val pct = data.getInt(
            VitaBridgeCloudBackfillWorker.KEY_PERCENT,
            if (info.state == WorkInfo.State.SUCCEEDED) 100 else 0,
        ).coerceIn(0, 100)
        val currentMonth = data.getString(VitaBridgeCloudBackfillWorker.KEY_CURRENT_MONTH).orEmpty().ifBlank { "—" }
        val earliest = data.getString(VitaBridgeCloudBackfillWorker.KEY_EARLIEST_DATE).orEmpty().ifBlank { "—" }
        val errMsg = data.getString(VitaBridgeCloudBackfillWorker.KEY_ERROR_MESSAGE).orEmpty()
        val isCounting = isActive && (state.isEmpty() || state == VitaBridgeCloudBackfillWorker.STATE_COUNTING)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.vb_bg_box_sunk_r12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
        }

        val topLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusText = when {
            isCounting -> getString(R.string.vb_cloud_backfill_counting, formatBackfillRangeLabel(range))
            isActive -> getString(R.string.vb_cloud_backfill_uploading, uploaded, total, currentMonth)
            info.state == WorkInfo.State.SUCCEEDED -> getString(R.string.vb_cloud_backfill_done, uploaded, total, earliest)
            info.state == WorkInfo.State.CANCELLED || state == VitaBridgeCloudBackfillWorker.STATE_CANCELLED ->
                getString(R.string.vb_cloud_backfill_cancelled, uploaded, total)
            else -> getString(R.string.vb_cloud_backfill_failed, uploaded, total, errMsg.ifBlank { getString(R.string.vb_cloud_operation_failed) })
        }
        val textColorRes = when {
            info.state == WorkInfo.State.SUCCEEDED -> R.color.vb_leaf_ink
            info.state == WorkInfo.State.FAILED -> R.color.vb_amber_ink
            else -> R.color.vb_ink
        }
        topLine.addView(TextView(this).apply {
            text = statusText
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, textColorRes))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (!isCounting) {
            topLine.addView(TextView(this).apply {
                text = "$pct%"
                textSize = 14f
                typeface = ResourcesCompat.getFont(this@VitaBridgeDataOutletsActivity, R.font.vb_num)
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_teal_ink))
                setPaddingRelative(dp(8), 0, 0, 0)
            })
        }
        panel.addView(topLine)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply {
                topMargin = dp(8)
            }
            max = 100
            isIndeterminate = isCounting
            progressDrawable = ContextCompat.getDrawable(this@VitaBridgeDataOutletsActivity, R.drawable.vb_bg_cloud_progress)
            progress = pct
        }
        panel.addView(bar)

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        footer.addView(TextView(this).apply {
            text = if (earliest != "—") getString(R.string.vb_cloud_backfill_earliest, earliest) else ""
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (isActive) {
            footer.addView(
                VitaBridgeButtons.inline(
                    this,
                    getString(R.string.vb_cloud_backfill_cancel),
                    VitaBridgeButtons.Tone.SECONDARY,
                ) {
                    VitaBridgeCloudBackfillWorker.cancel(this)
                },
            )
        }
        if (earliest != "—" || isActive) {
            panel.addView(footer)
        }
        container.addView(panel)
    }

    private fun formatBackfillRangeLabel(range: String): String = when (range) {
        VitaBridgeCloudBackfillWorker.RANGE_1Y -> getString(R.string.vb_cloud_backfill_1y)
        VitaBridgeCloudBackfillWorker.RANGE_ALL -> getString(R.string.vb_cloud_backfill_all)
        else -> getString(R.string.vb_cloud_backfill_90d)
    }

    private fun confirmStartBackfill(range: String, backfillRetentionDays: Int) {
        VitaBridgeDialogs.showConfirm(
            this,
            title = getText(R.string.vb_cloud_backfill_confirm_title),
            message = getString(
                R.string.vb_cloud_backfill_confirm_message,
                formatBackfillRangeLabel(range),
                backfillRetentionDays,
            ),
            positiveLabel = getText(R.string.vb_cloud_backfill_start),
        ) {
            VitaBridgeCloudBackfillWorker.enqueue(this, range, resume = false)
        }
    }

    private fun editCloudServerUrl(prefs: VitaBridgePrefs) {
        VitaBridgeDialogs.showTextInput(
            this,
            getText(R.string.vb_cloud_server),
            VitaBridgeDialogs.InputFieldSpec(
                hint = VitaBridgePrefs.DEFAULT_CLOUD_SERVER,
                initialText = prefs.cloudServer,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                validator = {
                    if (!VitaBridgeCloudClient.isValidServerUrl(it)) {
                        getText(R.string.vb_cloud_server_https_hint)
                    } else null
                },
            ),
            positiveLabel = getText(R.string.vb_ui_s_fadf24db),
        ) {
            prefs.cloudServer = VitaBridgeCloudClient.normalizeServer(it)
            probedCloudServer = null
            cloudCapabilities = CloudAuthCapabilities()
            renderOutletPanel()
            probeCloudCapabilitiesIfNeeded(prefs, force = true)
            true
        }
    }

    private fun probeCloudCapabilitiesIfNeeded(prefs: VitaBridgePrefs, force: Boolean = false) {
        if (!BuildConfig.INTERNET_ACCESS) return
        val server = prefs.cloudServer.trim()
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            probedCloudServer = null
            cloudCapabilities = CloudAuthCapabilities()
            return
        }
        if (!force && server == probedCloudServer) return
        probedCloudServer = server
        lifecycleScope.launch {
            val fetched = VitaBridgeCloudAuthDialogs.fetchCapabilitiesQuietly(server)
            if (isFinishing || isDestroyed || prefs.cloudServer.trim() != server) return@launch
            val unreachable = fetched == null
            val changed = unreachable != cloudServerUnreachable || (fetched != null && fetched != cloudCapabilities)
            cloudServerUnreachable = unreachable
            if (fetched != null) {
                cloudCapabilities = fetched
            }
            if (changed) {
                renderOutletPanel()
            }
        }
    }

    private fun promptQuickEmailRegister(prefs: VitaBridgePrefs) {
        val server = prefs.cloudServer
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            Toast.makeText(this, getString(R.string.vb_cloud_server_required_toast), Toast.LENGTH_SHORT).show()
            editCloudServerUrl(prefs)
            return
        }
        cloudAuthLauncher.launch(
            VitaBridgeCloudAuthActivity.createIntent(
                context = this,
                mode = VitaBridgeCloudAuthActivity.Mode.REGISTER,
                server = server,
                capabilities = cloudCapabilities,
                enqueueOneTimeSync = false,
            ),
        )
    }

    private fun promptQuickEmailLogin(prefs: VitaBridgePrefs) {
        val server = prefs.cloudServer
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            Toast.makeText(this, getString(R.string.vb_cloud_server_required_toast), Toast.LENGTH_SHORT).show()
            editCloudServerUrl(prefs)
            return
        }
        cloudAuthLauncher.launch(
            VitaBridgeCloudAuthActivity.createIntent(
                context = this,
                mode = VitaBridgeCloudAuthActivity.Mode.LOGIN,
                server = server,
                capabilities = cloudCapabilities,
                enqueueOneTimeSync = false,
            ),
        )
    }

    private fun promptQuickAnonymousRegister(prefs: VitaBridgePrefs) {
        val server = prefs.cloudServer
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            Toast.makeText(this, getString(R.string.vb_cloud_server_required_toast), Toast.LENGTH_SHORT).show()
            editCloudServerUrl(prefs)
            return
        }
        VitaBridgeDialogs.showTextInput(
            this,
            title = getText(R.string.vb_cloud_invite_dialog_title),
            subtitle = getText(R.string.vb_cloud_invite_dialog_subtitle),
            field = VitaBridgeDialogs.InputFieldSpec(hint = getText(R.string.vb_cloud_invite_hint)),
            positiveLabel = getText(R.string.vb_cloud_anon_create_action),
        ) { invite ->
            if (configuringCloud) return@showTextInput true
            configuringCloud = true
            renderOutletPanel()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val created = VitaBridgeCloudClient(server).register(
                            timezone = ZoneId.systemDefault().id,
                            deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                            inviteCode = invite.trim().takeIf { it.isNotEmpty() },
                        )
                        VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                            cloudSecrets.saveCloudV1Session(created)
                            prefs.cloudServer = created.server
                            prefs.cloudEnabled = true
                            prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, null)
                            prefs.clearCloudBackfillCheckpoint()
                        }
                        VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                        VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                        created
                    }
                }
                configuringCloud = false
                if (isFinishing || isDestroyed) return@launch
                renderAll()
                result.onSuccess { created ->
                    val rec = created.recoveryCode
                    if (!rec.isNullOrBlank()) {
                        VitaBridgeAccountActivity.showRecoverySavedDialog(
                            this@VitaBridgeDataOutletsActivity,
                            created.accountId,
                            rec,
                        )
                    }
                }.onFailure { err ->
                    Toast.makeText(
                        this@VitaBridgeDataOutletsActivity,
                        VitaBridgeAccountActivity.formatCloudError(this@VitaBridgeDataOutletsActivity, err),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
            true
        }
    }

    private fun promptQuickRecoveryLogin(prefs: VitaBridgePrefs) {
        val server = prefs.cloudServer
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            Toast.makeText(this, getString(R.string.vb_cloud_server_required_toast), Toast.LENGTH_SHORT).show()
            editCloudServerUrl(prefs)
            return
        }
        VitaBridgeDialogs.showMultiTextInput(
            this,
            title = getText(R.string.vb_cloud_recovery_login_title),
            subtitle = getText(R.string.vb_cloud_recovery_login_subtitle),
            fields = listOf(
                VitaBridgeDialogs.InputFieldSpec(
                    label = getText(R.string.vb_cloud_account_id_label),
                    hint = getText(R.string.vb_cloud_account_id_hint),
                    monospace = true,
                    validator = { if (it.isBlank()) getText(R.string.vb_cloud_account_id_required) else null },
                ),
                VitaBridgeDialogs.InputFieldSpec(
                    label = getText(R.string.vb_cloud_recovery_code_label),
                    hint = getText(R.string.vb_cloud_recovery_code_hint),
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    monospace = true,
                    validator = { if (it.isBlank()) getText(R.string.vb_cloud_recovery_code_required) else null },
                ),
            ),
            positiveLabel = getText(R.string.vb_cloud_recovery_login_action),
        ) { values ->
            if (configuringCloud) return@showMultiTextInput true
            configuringCloud = true
            renderOutletPanel()
            lifecycleScope.launch {
                val err = withContext(Dispatchers.IO) {
                    try {
                        val restored = VitaBridgeCloudClient(server).login(
                            accountId = values[0].trim(),
                            recoveryCode = values[1].trim(),
                            deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                        )
                        VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                            cloudSecrets.saveCloudV1Session(restored)
                            prefs.cloudServer = restored.server
                            prefs.cloudEnabled = true
                            prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, null)
                            prefs.clearCloudBackfillCheckpoint()
                        }
                        VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                        VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                        null
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        e
                    }
                }
                configuringCloud = false
                if (isFinishing || isDestroyed) return@launch
                if (err != null) {
                    Toast.makeText(
                        this@VitaBridgeDataOutletsActivity,
                        VitaBridgeAccountActivity.formatCloudError(this@VitaBridgeDataOutletsActivity, err),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                renderAll()
            }
            true
        }
    }

    private fun rotateCloudMcpToken(session: CloudV1Session) {
        if (configuringCloud) return
        configuringCloud = true
        renderOutletPanel()
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) {
                try {
                    val client = VitaBridgeCloudClient(session.server)
                    val rotated = client.executeWithAutoRefresh(cloudSecrets) { access ->
                        client.rotateMcpToken(access)
                    }
                    cloudSecrets.replaceLocalMcpKeyVault(rotated.mcpToken, rotated.mcpTokenPrefix)
                    null
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    e
                }
            }
            configuringCloud = false
            if (isFinishing || isDestroyed) return@launch
            Toast.makeText(
                this@VitaBridgeDataOutletsActivity,
                if (err == null) getString(R.string.vb_cloud_rotate_done)
                else VitaBridgeAccountActivity.formatCloudError(this@VitaBridgeDataOutletsActivity, err),
                Toast.LENGTH_LONG,
            ).show()
            renderOutletPanel()
        }
    }

    private fun performClearCloudData(session: CloudV1Session) {
        if (configuringCloud) return
        configuringCloud = true
        renderOutletPanel()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    VitaBridgeCloudBackfillWorker.cancel(applicationContext)
                    val client = VitaBridgeCloudClient(session.server)
                    VitaBridgeSyncCoordinator.withCloudDeliveryLock {
                        client.executeWithAutoRefresh(cloudSecrets, expectedSession = session) { access ->
                            client.deleteAccountData(access)
                        }.also { VitaBridgePrefs(applicationContext).clearCloudHistorySyncState() }
                    }
                }
            }
            configuringCloud = false
            if (isFinishing || isDestroyed) return@launch
            result.onSuccess { res ->
                Toast.makeText(
                    this@VitaBridgeDataOutletsActivity,
                    getString(R.string.vb_cloud_clear_data_done, res.deletedRecords),
                    Toast.LENGTH_LONG,
                ).show()
            }.onFailure { err ->
                Toast.makeText(
                    this@VitaBridgeDataOutletsActivity,
                    VitaBridgeAccountActivity.formatCloudError(this@VitaBridgeDataOutletsActivity, err),
                    Toast.LENGTH_LONG,
                ).show()
            }
            renderAll()
        }
    }

    private fun performDeleteCloudAccount(session: CloudV1Session) {
        if (configuringCloud) return
        configuringCloud = true
        renderOutletPanel()
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) {
                try {
                    VitaBridgeCloudBackfillWorker.cancel(applicationContext)
                    val client = VitaBridgeCloudClient(session.server)
                    client.executeWithAutoRefresh(cloudSecrets) { access ->
                        client.deleteAccount(access)
                    }
                    VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                        VitaBridgePrefs(applicationContext).clearCloudSinkState()
                        cloudSecrets.clearCloudV1Session()
                    }
                    VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                    VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                    null
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    e
                }
            }
            configuringCloud = false
            if (isFinishing || isDestroyed) return@launch
            Toast.makeText(
                this@VitaBridgeDataOutletsActivity,
                if (err == null) getString(R.string.vb_cloud_delete_account_done)
                else VitaBridgeAccountActivity.formatCloudError(this@VitaBridgeDataOutletsActivity, err),
                Toast.LENGTH_LONG,
            ).show()
            renderAll()
        }
    }

    private fun openCloudAccount() {
        startActivity(Intent(this, VitaBridgeAccountActivity::class.java))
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

    private fun renderWebhookAiQuickSetupSection() {
        val prefs = VitaBridgePrefs(this)
        val health = VitaBridgeHealthStore(this).getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
        val hasUrl = prefs.webhookUrl.isNotBlank()
        val expanded = aiGuideExpanded ?: false
        val netEnabled = BuildConfig.INTERNET_ACCESS

        addSectionTitle(
            getString(R.string.vb_webhook_ai_section_title),
            if (expanded) getString(R.string.vb_webhook_ai_section_subtitle) else null,
            outletPanel,
        )

        val card = newCard()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tealBadge = { iconRes: Int ->
            VitaBridgeRows.IconBadge(iconRes, R.color.vb_teal_ink, R.color.vb_teal_tint)
        }

        val aiArrow = VitaBridgeRows.chevron(this, marginStartDp = 6).apply {
            rotation = if (expanded) 270f else 90f
        }
        val aiBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = expanded
        }
        lateinit var aiHeader: VitaBridgeRows.RowHandle
        aiHeader = VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_webhook_ai_toggle_title),
            subtitle = getString(
                if (expanded) R.string.vb_webhook_ai_toggle_subtitle_expanded
                else R.string.vb_webhook_ai_toggle_subtitle_collapsed,
            ),
            badge = tealBadge(R.drawable.ic_vb_code),
            value = getString(if (expanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand),
            trailing = aiArrow,
            showChevron = false,
        ) {
            val nextExpanded = !(aiGuideExpanded ?: false)
            aiGuideExpanded = nextExpanded
            aiHeader.subtitleView?.text = getString(
                if (nextExpanded) R.string.vb_webhook_ai_toggle_subtitle_expanded
                else R.string.vb_webhook_ai_toggle_subtitle_collapsed,
            )
            aiHeader.valueView?.text = getString(
                if (nextExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand,
            )
            VitaBridgeMotion.toggleExpand(aiBody, nextExpanded, aiArrow)
        }
        box.addView(aiHeader.root)

        run {
            VitaBridgeSurfaces.addDivider(aiBody)

            val step1Tone = if (!hasUrl && !promptCopiedThisSession) {
                VitaBridgeButtons.Tone.PRIMARY
            } else {
                VitaBridgeButtons.Tone.TONAL
            }
            aiBody.addView(VitaBridgeRows.actionRow(
                this,
                title = getString(R.string.vb_webhook_ai_step1_title),
                actionLabel = getString(R.string.vb_webhook_ai_step1_action),
                subtitle = getString(R.string.vb_webhook_ai_step1_subtitle),
                badge = tealBadge(R.drawable.ic_vb_code),
                tone = step1Tone,
            ) {
                copyOnboardingPrompt()
            }.root)
            VitaBridgeSurfaces.addDivider(aiBody)

            val step2Tone = if (!hasUrl && promptCopiedThisSession) {
                VitaBridgeButtons.Tone.PRIMARY
            } else {
                VitaBridgeButtons.Tone.TONAL
            }
            aiBody.addView(VitaBridgeRows.actionRow(
                this,
                title = getString(R.string.vb_webhook_ai_step2_title),
                actionLabel = getString(R.string.vb_webhook_ai_step2_action),
                subtitle = getString(R.string.vb_webhook_ai_step2_subtitle),
                badge = tealBadge(R.drawable.ic_vb_link),
                tone = step2Tone,
                enabled = netEnabled,
            ) {
                showPasteWebhookConfigDialog()
            }.root)
            VitaBridgeSurfaces.addDivider(aiBody)

            val canTest = hasUrl && netEnabled && !testingWebhook
            val step3Tone = if (canTest && health.lastSuccessMs == 0L) {
                VitaBridgeButtons.Tone.PRIMARY
            } else {
                VitaBridgeButtons.Tone.SECONDARY
            }
            aiBody.addView(VitaBridgeRows.actionRow(
                this,
                title = getString(R.string.vb_webhook_ai_step3_title),
                actionLabel = getString(if (testingWebhook) R.string.vb_webhook_testing else R.string.vb_webhook_ai_step3_action),
                subtitle = getString(
                    if (hasUrl) R.string.vb_webhook_ai_step3_subtitle_ready
                    else R.string.vb_webhook_ai_step3_subtitle_locked,
                ),
                badge = tealBadge(R.drawable.ic_vb_send),
                tone = step3Tone,
                enabled = canTest,
            ) {
                runWebhookTestPing(showDialog = true)
            }.root)
            VitaBridgeSurfaces.addDivider(aiBody)

            aiBody.addView(VitaBridgeRows.row(
                this,
                title = getString(R.string.vb_webhook_ai_preview_title),
                subtitle = getString(R.string.vb_webhook_ai_preview_subtitle),
                showChevron = true,
            ) {
                showPreviewOnboardingPromptDialog()
            }.root)
        }
        box.addView(aiBody)

        card.addView(box)
        outletPanel.addView(card)
    }

    private fun copyOnboardingPrompt() {
        val prompt = VitaBridgeWebhookQuickSetup.buildOnboardingPrompt(this)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(getString(R.string.vb_webhook_ai_prompt_clip_label), prompt))
        promptCopiedThisSession = true
        Toast.makeText(this, getString(R.string.vb_webhook_ai_prompt_copied), Toast.LENGTH_LONG).show()
        renderOutletPanel()
    }

    private fun showPreviewOnboardingPromptDialog() {
        val prompt = VitaBridgeWebhookQuickSetup.buildOnboardingPrompt(this)
        VitaBridgeDialogs.showConfirm(
            this,
            title = getString(R.string.vb_webhook_ai_preview_dialog_title),
            message = prompt,
            positiveLabel = getString(R.string.vb_webhook_ai_preview_copy),
            negativeLabel = getText(android.R.string.cancel),
        ) {
            copyOnboardingPrompt()
        }
    }

    private fun readPrefillableWebhookClipboard(): String {
        val text = runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = cm?.primaryClip ?: return@runCatching ""
            if (clip.itemCount <= 0) return@runCatching ""
            clip.getItemAt(0).coerceToText(this)?.toString().orEmpty().trim()
        }.getOrDefault("")
        if (text.isEmpty() || text.length > MAX_CLIPBOARD_PREFILL_CHARS) return ""
        if (text == VitaBridgeWebhookQuickSetup.buildOnboardingPrompt(this).trim()) return ""
        return if (VitaBridgeWebhookQuickSetup.parseConfig(text) is VitaBridgeWebhookQuickSetup.ParseResult.Success) {
            text
        } else {
            ""
        }
    }

    private fun showPasteWebhookConfigDialog() {
        val prefilled = readPrefillableWebhookClipboard()
        val subtitle = getString(
            if (prefilled.isNotEmpty()) R.string.vb_webhook_paste_dialog_subtitle_prefilled
            else R.string.vb_webhook_paste_dialog_subtitle,
        )
        val field = VitaBridgeDialogs.InputFieldSpec(
            hint = getString(R.string.vb_webhook_paste_dialog_hint),
            initialText = prefilled,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            monospace = true,
        ) { value ->
            when (val result = VitaBridgeWebhookQuickSetup.parseConfig(value)) {
                is VitaBridgeWebhookQuickSetup.ParseResult.Success -> null
                is VitaBridgeWebhookQuickSetup.ParseResult.Failure ->
                    VitaBridgeWebhookQuickSetup.parseFailureMessage(this, result.reason)
            }
        }
        VitaBridgeDialogs.showTextInput(
            this,
            title = getString(R.string.vb_webhook_paste_dialog_title),
            field = field,
            subtitle = subtitle,
            infoText = getString(R.string.vb_webhook_paste_dialog_info),
            positiveLabel = getString(R.string.vb_webhook_paste_dialog_next),
        ) { value ->
            val result = VitaBridgeWebhookQuickSetup.parseConfig(value)
            if (result is VitaBridgeWebhookQuickSetup.ParseResult.Success) {
                showConfirmImportedWebhookDialog(result.config)
                true
            } else {
                false
            }
        }
    }

    private fun showConfirmImportedWebhookDialog(config: VitaBridgeWebhookQuickSetup.ParsedWebhookConfig) {
        val prefs = VitaBridgePrefs(this)
        val hasExisting = prefs.webhookUrl.isNotBlank() || prefs.isCloudWebhook
        val intervalText = VitaBridgeUiMode.formatIntervalMinutes(this, config.intervalMinutes)
        val lines = mutableListOf(
            getString(R.string.vb_webhook_confirm_host, config.hostDisplay),
            getString(R.string.vb_webhook_confirm_url, config.url),
            if (config.bearerToken.isNotEmpty()) {
                getString(R.string.vb_webhook_confirm_token_set, VitaBridgeWebhookQuickSetup.maskSecret(config.bearerToken))
            } else {
                getString(R.string.vb_webhook_confirm_token_empty)
            },
            if (config.hmacSecret.isNotEmpty()) {
                getString(R.string.vb_webhook_confirm_hmac_set, VitaBridgeWebhookQuickSetup.maskSecret(config.hmacSecret))
            } else {
                getString(R.string.vb_webhook_confirm_hmac_empty)
            },
            if (config.isIntervalSnapped && config.rawIntervalMinutes != null) {
                getString(R.string.vb_webhook_confirm_interval_snapped, intervalText, config.rawIntervalMinutes)
            } else {
                getString(R.string.vb_webhook_confirm_interval, intervalText)
            },
        )
        if (config.isCleartextHttp) {
            lines += ""
            lines += getString(R.string.vb_webhook_confirm_http_warn)
        }
        if (hasExisting) {
            lines += ""
            lines += getString(R.string.vb_webhook_confirm_replace_warn)
        }
        lines += ""
        lines += getString(R.string.vb_webhook_confirm_auto_enable)

        VitaBridgeDialogs.showConfirm(
            this,
            title = getString(R.string.vb_webhook_confirm_title),
            message = lines.joinToString("\n"),
            positiveLabel = getString(R.string.vb_webhook_confirm_action),
            negativeLabel = getText(android.R.string.cancel),
        ) {
            applyImportedWebhookAndTest(config)
        }
    }

    private fun applyImportedWebhookAndTest(config: VitaBridgeWebhookQuickSetup.ParsedWebhookConfig) {
        lifecycleScope.launch {
            val appCtx = applicationContext
            withContext(Dispatchers.IO) {
                val prefs = VitaBridgePrefs(appCtx)
                val secrets = VitaBridgeSecretStore(appCtx)
                VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                    val destinationChanged = prefs.webhookUrl != config.url || prefs.isCloudWebhook
                    prefs.clearCloudWebhook()
                    prefs.webhookUrl = config.url
                    prefs.webhookIntervalMinutes = config.intervalMinutes
                    prefs.webhookEnabled = true
                    if (destinationChanged) {
                        prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, null)
                    }
                    secrets.bearerToken = config.bearerToken
                    secrets.hmacSecret = config.hmacSecret
                }
                VitaBridgeScheduler.reschedulePeriodicSync(appCtx)
                VitaBridgeHealthStore.notifyOutletsChanged(appCtx)
            }
            if (isFinishing || isDestroyed) return@launch
            renderAll()
            runWebhookTestPing(showDialog = true)
        }
    }

    private fun runWebhookTestPing(showDialog: Boolean) {
        val prefs = VitaBridgePrefs(this)
        if (prefs.webhookUrl.isBlank()) {
            Toast.makeText(this, getString(R.string.vb_ui_s_d2d8c37b), Toast.LENGTH_SHORT).show()
            return
        }
        if (testingWebhook) return
        testingWebhook = true
        renderOutletPanel()

        lifecycleScope.launch {
            val appCtx = applicationContext
            val (summary, health) = withContext(Dispatchers.IO) {
                val res = VitaBridgeSyncCoordinator(appCtx).emitEvent(
                    eventType = "test_ping",
                    occurredAt = Instant.now(),
                    device = null,
                    payload = mapOf("message" to "VitaBridge webhook test"),
                    deliverWebhook = true,
                    deliverSaf = false,
                )
                val updatedHealth = VitaBridgeHealthStore(appCtx).getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
                res to updatedHealth
            }
            testingWebhook = false
            if (isFinishing || isDestroyed) return@launch

            val rawMessage = summary.messages.joinToString("; ")
                .ifBlank { getString(R.string.vb_ui_s_6f0ccaf5) }
            val succeeded = !health.needsAttention &&
                health.lastSuccessMs > 0L &&
                health.lastSuccessMs == health.lastAttemptMs
            val displayMessage = if (succeeded) {
                rawMessage
            } else {
                VitaBridgeWebhookQuickSetup.formatFriendlyFailure(this@VitaBridgeDataOutletsActivity, health, rawMessage)
            }

            if (succeeded && showDialog) {
                aiGuideExpanded = false
            }
            renderAll()

            if (showDialog) {
                val intervalText = VitaBridgeUiMode.formatIntervalMinutes(
                    this@VitaBridgeDataOutletsActivity,
                    VitaBridgePrefs(this@VitaBridgeDataOutletsActivity).webhookIntervalMinutes,
                )
                VitaBridgeDialogs.showConfirm(
                    this@VitaBridgeDataOutletsActivity,
                    title = getString(if (succeeded) R.string.vb_webhook_test_ok_title else R.string.vb_webhook_test_fail_title),
                    message = if (succeeded) {
                        getString(R.string.vb_webhook_test_ok_message, displayMessage, intervalText)
                    } else {
                        getString(R.string.vb_webhook_test_fail_message, displayMessage)
                    },
                    positiveLabel = getText(android.R.string.ok),
                    negativeLabel = null,
                ) {}
            } else {
                GB.toast(this@VitaBridgeDataOutletsActivity, displayMessage, Toast.LENGTH_LONG, GB.INFO)
            }
        }
    }

    private fun webhookRecordTypeLabel(typeKey: String): String = when (typeKey) {
        "active_calories_burned" -> getString(R.string.vb_webhook_type_active_calories)
        "total_calories_burned" -> getString(R.string.vb_webhook_type_total_calories)
        "steps" -> getString(R.string.vb_webhook_type_steps)
        "distance" -> getString(R.string.vb_webhook_type_distance)
        "heart_rate" -> getString(R.string.vb_webhook_type_heart_rate)
        "speed" -> getString(R.string.vb_webhook_type_speed)
        "elevation_gained" -> getString(R.string.vb_webhook_type_elevation)
        "hydration" -> getString(R.string.vb_webhook_type_hydration)
        else -> typeKey
    }

    private fun buildWebhookAdvancedSummary(prefs: VitaBridgePrefs, secrets: VitaBridgeSecretStore): String {
        val interval = VitaBridgeUiMode.formatIntervalMinutes(this, prefs.webhookIntervalMinutes)
        if (prefs.isCloudWebhook) {
            return getString(R.string.vb_webhook_advanced_summary_cloud, interval)
        }
        val hasToken = secrets.bearerToken.isNotBlank()
        val hasHmac = secrets.hmacSecret.isNotBlank()
        val resId = when {
            hasToken && hasHmac -> R.string.vb_webhook_advanced_summary_both
            hasToken -> R.string.vb_webhook_advanced_summary_token
            hasHmac -> R.string.vb_webhook_advanced_summary_hmac
            else -> R.string.vb_webhook_advanced_summary_none
        }
        val base = getString(resId, interval)
        return when {
            prefs.webhookPayloadMode == VitaBridgePrefs.WEBHOOK_MODE_SUMMARY ->
                "$base · ${getString(R.string.vb_webhook_payload_mode_summary_short)}"
            prefs.webhookExcludedRecordTypes.isNotEmpty() ->
                "$base · ${getString(R.string.vb_webhook_excluded_types_short, prefs.webhookExcludedRecordTypes.size)}"
            else -> base
        }
    }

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
                if (url.isNotEmpty()) {
                    VitaBridgeWebhookQuickSetup.validateEndpointUrl(url)
                        ?.let { VitaBridgeWebhookQuickSetup.urlValidationMessage(this, it) }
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
                            prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, null)
                        }
                        VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                        VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                    }
                    if (!isFinishing && !isDestroyed) renderAll()
                }
                true
            }
        }.root)
        VitaBridgeSurfaces.addDivider(box)

        val advArrow = VitaBridgeRows.chevron(this, marginStartDp = 6).apply {
            rotation = if (advancedWebhookExpanded) 270f else 90f
        }
        val advBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = advancedWebhookExpanded
        }
        lateinit var advHeader: VitaBridgeRows.RowHandle
        advHeader = VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_webhook_advanced_title),
            subtitle = buildWebhookAdvancedSummary(prefs, secrets),
            value = getString(if (advancedWebhookExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_advanced_edit),
            trailing = advArrow,
            showChevron = false,
        ) {
            advancedWebhookExpanded = !advancedWebhookExpanded
            advHeader.valueView?.text = getString(
                if (advancedWebhookExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_advanced_edit,
            )
            VitaBridgeMotion.toggleExpand(advBody, advancedWebhookExpanded, advArrow)
        }
        box.addView(advHeader.root)

        run {
            VitaBridgeSurfaces.addDivider(advBody)
            advBody.addView(VitaBridgeRows.row(this,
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
            VitaBridgeSurfaces.addDivider(advBody)
            advBody.addView(VitaBridgeRows.row(this,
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
            VitaBridgeSurfaces.addDivider(advBody)

            advBody.addView(VitaBridgeRows.row(this,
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

            if (!prefs.isCloudWebhook) {
                VitaBridgeSurfaces.addDivider(advBody)
                val isSummary = prefs.webhookPayloadMode == VitaBridgePrefs.WEBHOOK_MODE_SUMMARY
                advBody.addView(VitaBridgeRows.row(
                    this,
                    title = getString(R.string.vb_webhook_payload_mode_title),
                    subtitle = getString(
                        if (isSummary) R.string.vb_webhook_payload_mode_summary_desc
                        else R.string.vb_webhook_payload_mode_raw_desc,
                    ),
                    value = getString(
                        if (isSummary) R.string.vb_webhook_payload_mode_summary_short
                        else R.string.vb_webhook_payload_mode_raw_short,
                    ),
                ) {
                    val modeOptions = listOf(
                        Triple(
                            getString(R.string.vb_webhook_payload_mode_raw),
                            getString(R.string.vb_webhook_payload_mode_raw_desc),
                            VitaBridgePrefs.WEBHOOK_MODE_RAW,
                        ),
                        Triple(
                            getString(R.string.vb_webhook_payload_mode_summary),
                            getString(R.string.vb_webhook_payload_mode_summary_desc),
                            VitaBridgePrefs.WEBHOOK_MODE_SUMMARY,
                        ),
                    )
                    VitaBridgeDialogs.showSingleChoice(
                        context = this,
                        title = getString(R.string.vb_webhook_payload_mode_title),
                        items = modeOptions.map { VitaBridgeDialogs.ChoiceItem(it.first, it.second) },
                        selectedIndex = if (isSummary) 1 else 0,
                    ) { idx ->
                        prefs.webhookPayloadMode = modeOptions[idx].third
                        renderOutletPanel()
                    }
                }.root)

                if (!isSummary) {
                    VitaBridgeSurfaces.addDivider(advBody)
                    val filterable = VitaBridgePrefs.WEBHOOK_FILTERABLE_RECORD_TYPES
                    val excluded = prefs.webhookExcludedRecordTypes.intersect(filterable.toSet())
                    val excludedSub = if (excluded.isEmpty()) {
                        getString(R.string.vb_webhook_excluded_types_none)
                    } else {
                        getString(
                            R.string.vb_webhook_excluded_types_count,
                            excluded.size,
                            filterable.filter { it in excluded }.joinToString(" · ") { webhookRecordTypeLabel(it) },
                        )
                    }
                    advBody.addView(VitaBridgeRows.row(
                        this,
                        title = getString(R.string.vb_webhook_excluded_types_title),
                        subtitle = excludedSub,
                    ) {
                        val checked = BooleanArray(filterable.size) { filterable[it] in excluded }
                        VitaBridgeDialogs.showMultiChoice(
                            this,
                            getText(R.string.vb_webhook_excluded_types_title),
                            filterable.map { VitaBridgeDialogs.ChoiceItem(webhookRecordTypeLabel(it)) },
                            checked,
                            positiveLabel = getText(R.string.vb_ui_s_fadf24db),
                        ) { chosen ->
                            val next = filterable.filterIndexed { i, _ -> chosen[i] }.toSet()
                            prefs.webhookExcludedRecordTypes = next
                            renderOutletPanel()
                        }
                    }.root)
                }
            }
        }
        box.addView(advBody)

        box.addView(statusContainer)

        box.addView(buttonBar(
            Triple(
                getString(if (testingWebhook) R.string.vb_webhook_testing else R.string.vb_ui_s_26c11506),
                VitaBridgeButtons.Tone.SECONDARY,
            ) {
                runWebhookTestPing(showDialog = false)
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
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val card = newCard()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val labels = listOf(
            this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_2a0a052c),
            this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f6845cc9),
            this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_279e4c24),
        )
        val values = listOf(7, 14, 30)
        val lookbackBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(14))
            addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_2a919e33)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink))
            })
            addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_def77a2c)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
                setPadding(0, dp(3), 0, 0)
            })
            val track = VitaBridgeSegmentedControl.build(
                this@VitaBridgeDataOutletsActivity,
                labels,
                selectedIndex = values.indexOf(prefs.initialLookbackDays).coerceAtLeast(0),
                allowVerticalOnLargeFont = false,
                fillWidth = true,
                slideSelection = true,
            ) { index ->
                val days = values[index]
                if (days != prefs.initialLookbackDays) {
                    prefs.initialLookbackDays = days
                    prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, null)
                    prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, null)
                    prefs.setChangesToken(VitaBridgePrefs.SINK_SAF, null)
                    VitaBridgeScheduler.triggerOneTimeSync(this@VitaBridgeDataOutletsActivity, delaySeconds = 0)
                    Toast.makeText(
                        this@VitaBridgeDataOutletsActivity,
                        getString(R.string.vb_r2_hc_outlet_backfill_started, days),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }.root
            addView(track, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) })
        }
        box.addView(lookbackBlock)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.switchRow(this,
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d0416dde),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b190e658),
            checked = prefs.eventDeviceSyncedEnabled
        ) { checked -> prefs.eventDeviceSyncedEnabled = checked }.root)
        VitaBridgeSurfaces.addDivider(box)

        box.addView(VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_settings_outlets_automations_title),
            subtitle = getString(R.string.vb_settings_outlets_automations_sub),
            showChevron = true,
        ) {
            startActivity(
                Intent(
                    this,
                    nodomain.freeyourgadget.gadgetbridge.activities.automations.AutomationsSettingsActivity::class.java,
                ),
            )
        }.root)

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
                val rawStatus = "$prefix$msg"
                if (isWebhook) {
                    VitaBridgeWebhookQuickSetup.formatFriendlyFailure(this, health, rawStatus)
                } else {
                    rawStatus
                }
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
            setBackgroundResource(R.drawable.vb_bg_box_sunk_r12)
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
        private const val STATE_AI_GUIDE_EXPANDED = "ai_guide_expanded"
        private const val STATE_ADVANCED_WEBHOOK_EXPANDED = "advanced_webhook_expanded"
        private const val STATE_MORE_FORMATS_EXPANDED = "more_formats_expanded"
        private const val STATE_PROMPT_COPIED = "prompt_copied"
        private const val STATE_PROMPT_TEMPLATE = "prompt_template"
        private const val MAX_CLIPBOARD_PREFILL_CHARS = 16_384

        internal fun buildInlinePromptPreview(
            context: Context,
            session: CloudV1Session,
            template: AssistantPromptTemplate,
        ): String {
            val token = session.mcpToken?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.vb_cloud_preview_token_placeholder)
            return VitaBridgeCloudClient.buildAssistantPrompt(
                context = context,
                template = template,
                serverBaseUrl = session.server,
                mcpToken = token,
                retentionDays = session.retentionDays,
            )
        }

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
