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
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudAuthCapabilities
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudV1Session
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudBackfillWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator
import java.time.ZoneId

/**
 * Anonymous minimal cloud account management screen for `vitabridge-server` (`/v1/`).
 * Collects zero email, phone number, or real name: creates random `account_id` + high-entropy
 * `recovery_code` and exposes strict read/write key rotation, cloud data clear, and deletion.
 */
class VitaBridgeAccountActivity : AppCompatActivity() {
    private lateinit var page: VitaBridgeSettingsPage
    private val prefs by lazy { VitaBridgePrefs(this) }
    private val secrets by lazy { VitaBridgeSecretStore(applicationContext) }
    private var busy = false
    private var capabilities = CloudAuthCapabilities()
    private var probedServer: String? = null
    private var serverUnreachable = false
    private var advancedServerExpanded = false

    private val cloudAuthLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val data = result.data ?: return@registerForActivityResult
            if (!data.getBooleanExtra(VitaBridgeCloudAuthActivity.EXTRA_RESULT_AUTHENTICATED, false)) {
                return@registerForActivityResult
            }
            val recAccountId = data.getStringExtra(VitaBridgeCloudAuthActivity.EXTRA_RESULT_RECOVERY_ACCOUNT_ID)
            val recCode = data.getStringExtra(VitaBridgeCloudAuthActivity.EXTRA_RESULT_RECOVERY_CODE)
            render()
            if (!recAccountId.isNullOrBlank() && !recCode.isNullOrBlank()) {
                showRecoverySavedDialog(this, recAccountId, recCode)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)
        page = VitaBridgeSettingsPage(this, getString(R.string.vb_cloud_account), avoidKeyboard = true)
        render()
        probeServerCapabilitiesIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        render()
        probeServerCapabilitiesIfNeeded()
    }

    private fun probeServerCapabilitiesIfNeeded(force: Boolean = false) {
        if (!BuildConfig.INTERNET_ACCESS) return
        val session = runCatching { secrets.cloudV1Session() }.getOrNull()
        if (session != null) return
        val server = prefs.cloudServer.trim()
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            if (probedServer != null) {
                probedServer = null
                capabilities = CloudAuthCapabilities()
                render()
            }
            return
        }
        if (!force && server == probedServer) return
        probedServer = server
        lifecycleScope.launch {
            val fetched = VitaBridgeCloudAuthDialogs.fetchCapabilitiesQuietly(server)
            if (isFinishing || isDestroyed || prefs.cloudServer.trim() != server) return@launch
            val unreachable = fetched == null
            val changed = unreachable != serverUnreachable || (fetched != null && fetched != capabilities)
            serverUnreachable = unreachable
            if (fetched != null) {
                capabilities = fetched
            }
            if (changed) {
                render()
            }
        }
    }

    private fun render() {
        page.content.removeAllViews()
        val sessionResult = runCatching { secrets.cloudV1Session() }
        if (sessionResult.isFailure) {
            val card = page.section()
            page.row(card, getString(R.string.vb_cloud_storage_error))
            return
        }
        if (!BuildConfig.INTERNET_ACCESS) {
            val card = page.section()
            page.row(card, getString(R.string.vb_cloud_network_disabled))
            return
        }

        val session = sessionResult.getOrNull()
        if (session != null) {
            renderSignedIn(session)
        } else {
            renderSignedOut()
        }
    }

    private fun renderSignedOut() {
        val authCard = page.section()
        val canRegister = !serverUnreachable && capabilities.registrationOpen
        when {
            serverUnreachable -> {
                authCard.addView(
                    VitaBridgeCloudAuthDialogs.buildAmberStatusBanner(
                        this,
                        title = getString(R.string.vb_cloud_outage_title),
                        body = getString(R.string.vb_cloud_outage_body),
                        actionLabel = getString(R.string.vb_cloud_outage_retry),
                        onAction = {
                            serverUnreachable = false
                            probeServerCapabilitiesIfNeeded(force = true)
                            render()
                        },
                    ),
                )
            }
            capabilities.maintenanceMode -> {
                val body = capabilities.maintenanceMessage.ifBlank {
                    getString(R.string.vb_cloud_maintenance_body)
                }
                authCard.addView(
                    VitaBridgeCloudAuthDialogs.buildAmberStatusBanner(
                        this,
                        title = getString(R.string.vb_cloud_maintenance_title),
                        body = body,
                    ),
                )
            }
            capabilities.registrationFull -> {
                authCard.addView(
                    VitaBridgeCloudAuthDialogs.buildAmberStatusBanner(
                        this,
                        title = getString(R.string.vb_cloud_capacity_full_title),
                        body = getString(R.string.vb_cloud_capacity_full_body),
                        actionLabel = if (capabilities.waitlistEnabled) {
                            getString(R.string.vb_cloud_waitlist_action)
                        } else {
                            null
                        },
                        onAction = if (capabilities.waitlistEnabled) {
                            { VitaBridgeCloudAuthDialogs.showWaitlistDialog(this, prefs.cloudServer) }
                        } else {
                            null
                        },
                    ),
                )
            }
            !prefs.isCloudServerCustomized -> {
                authCard.addView(
                    VitaBridgeCloudAuthDialogs.buildBetaPerkBanner(
                        this,
                        horizontalMarginDp = 14,
                        topMarginDp = 14,
                        bottomMarginDp = 4,
                    ),
                )
            }
        }
        if (capabilities.emailEnabled || !capabilities.anonymousEnabled) {
            if (canRegister) {
                authCard.addView(VitaBridgeRows.actionRow(
                    this,
                    title = getString(R.string.vb_cloud_email_register_title),
                    actionLabel = getString(if (busy) R.string.vb_cloud_connecting else R.string.vb_cloud_email_register_action),
                    subtitle = getString(R.string.vb_cloud_email_register_subtitle),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                    enabled = !busy,
                ) { promptEmailRegister() }.root)
                page.divider(authCard)
            }
            authCard.addView(VitaBridgeRows.actionRow(
                this,
                title = getString(R.string.vb_cloud_email_login_title),
                actionLabel = getString(R.string.vb_cloud_email_login_action),
                subtitle = getString(R.string.vb_cloud_email_login_subtitle),
                tone = VitaBridgeButtons.Tone.SECONDARY,
                enabled = !busy,
            ) { promptEmailLogin() }.root)
            page.divider(authCard)
            authCard.addView(VitaBridgeRows.actionRow(
                this,
                title = getString(R.string.vb_cloud_email_reset_title),
                actionLabel = getString(R.string.vb_cloud_email_reset_submit),
                subtitle = getString(R.string.vb_cloud_email_reset_subtitle),
                tone = VitaBridgeButtons.Tone.SECONDARY,
                enabled = !busy,
            ) { promptEmailReset() }.root)
        }

        if (capabilities.anonymousEnabled) {
            val anonCard = if (capabilities.emailEnabled) {
                page.section(getString(R.string.vb_cloud_anon_section_title))
            } else {
                authCard
            }
            if (canRegister) {
                anonCard.addView(VitaBridgeRows.actionRow(
                    this,
                    title = getString(R.string.vb_cloud_anon_create_title),
                    actionLabel = getString(if (busy) R.string.vb_cloud_connecting else R.string.vb_cloud_anon_create_action),
                    subtitle = getString(R.string.vb_cloud_anon_create_subtitle),
                    tone = if (capabilities.emailEnabled) VitaBridgeButtons.Tone.SECONDARY else VitaBridgeButtons.Tone.PRIMARY,
                    enabled = !busy,
                ) { promptCreateAnonymousAccount() }.root)
                page.divider(anonCard)
            }
            anonCard.addView(VitaBridgeRows.actionRow(
                this,
                title = getString(R.string.vb_cloud_recovery_login_title),
                actionLabel = getString(R.string.vb_cloud_recovery_login_action),
                subtitle = getString(R.string.vb_cloud_recovery_login_subtitle),
                tone = VitaBridgeButtons.Tone.SECONDARY,
                enabled = !busy,
            ) { promptRecoveryLogin() }.root)
        }

        val serverCard = page.section(topMarginDp = 12)
        val isCustom = prefs.isCloudServerCustomized
        val toggleSub = if (isCustom) {
            getString(R.string.vb_cloud_advanced_server_sub_custom, prefs.cloudServer)
        } else {
            getString(R.string.vb_cloud_advanced_server_sub_default)
        }
        serverCard.addView(VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_cloud_advanced_server_title),
            subtitle = toggleSub,
            value = getString(if (advancedServerExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand),
            showChevron = false,
            enabled = !busy,
        ) {
            advancedServerExpanded = !advancedServerExpanded
            render()
        }.root)
        if (advancedServerExpanded) {
            page.divider(serverCard)
            page.row(
                serverCard,
                getString(R.string.vb_cloud_server),
                prefs.cloudServer,
                enabled = !busy,
            ) { editServer() }
            if (isCustom) {
                page.divider(serverCard)
                page.row(
                    serverCard,
                    getString(R.string.vb_cloud_server_reset_default),
                    getString(R.string.vb_cloud_server_reset_default_sub, VitaBridgePrefs.DEFAULT_CLOUD_SERVER),
                    showChevron = false,
                    enabled = !busy,
                ) {
                    prefs.cloudServer = VitaBridgePrefs.DEFAULT_CLOUD_SERVER
                    probedServer = null
                    capabilities = CloudAuthCapabilities()
                    Toast.makeText(this, getString(R.string.vb_cloud_server_reset_done), Toast.LENGTH_SHORT).show()
                    render()
                    probeServerCapabilitiesIfNeeded(force = true)
                }
            }
        }

        page.content.addView(
            VitaBridgeCloudAuthDialogs.buildSecurityNoticeSection(
                this,
                retentionDays = 30,
                horizontalMarginDp = 6,
                topMarginDp = 12,
                bottomMarginDp = 8,
            ),
        )
    }

    private fun renderSignedIn(session: CloudV1Session) {
        val connectCard = page.section()
        page.row(
            connectCard,
            getString(R.string.vb_cloud_goto_connect_title),
            getString(R.string.vb_cloud_goto_connect_sub),
            badge = VitaBridgeRows.IconBadge(R.drawable.ic_vb_cloud, R.color.vb_teal_ink, R.color.vb_teal_tint),
            showChevron = true,
            enabled = !busy,
        ) {
            startActivity(VitaBridgeDataOutletsActivity.createIntent(this))
        }

        val infoCard = page.section(topMarginDp = 12)
        session.displayEmail?.let { email ->
            val label = getString(R.string.vb_cloud_email_row_title)
            page.row(infoCard, label, email, showChevron = false) {
                VitaBridgeCloudAuthDialogs.copySensitiveToClipboard(this, label, email)
                Toast.makeText(this, R.string.vb_cloud_email_copied, Toast.LENGTH_SHORT).show()
            }
            page.divider(infoCard)
        }
        page.row(infoCard, getString(R.string.vb_cloud_server), session.server, showChevron = false)
        page.divider(infoCard)
        page.row(
            infoCard,
            getString(R.string.vb_cloud_account_id_label),
            session.accountId,
            showChevron = false,
        ) {
            copyText(getString(R.string.vb_cloud_account_id_label), session.accountId)
            Toast.makeText(this, getString(R.string.vb_cloud_account_id_copied), Toast.LENGTH_SHORT).show()
        }
        if (!session.isEmailAccount || !session.recoveryCode.isNullOrBlank()) {
            page.divider(infoCard)
            val hasRecovery = !session.recoveryCode.isNullOrBlank()
            page.row(
                infoCard,
                getString(R.string.vb_cloud_recovery_row_title),
                getString(
                    if (hasRecovery) R.string.vb_cloud_recovery_row_available
                    else R.string.vb_cloud_recovery_row_unavailable,
                ),
                enabled = hasRecovery,
                showChevron = false,
            ) {
                val code = session.recoveryCode ?: return@row
                VitaBridgeCloudAuthDialogs.copySensitiveToClipboard(
                    this,
                    getString(R.string.vb_cloud_recovery_row_title),
                    "${session.accountId}\n$code",
                )
                Toast.makeText(this, getString(R.string.vb_cloud_recovery_copied), Toast.LENGTH_SHORT).show()
            }
        }
        page.divider(infoCard)
        val hasCachedKey = !session.mcpToken.isNullOrBlank()
        val prefix = session.mcpTokenPrefix
        val keyLabel = session.mcpTokenLabel
        val keysSub = when {
            !hasCachedKey -> getString(R.string.vb_cloud_keys_manage_sub_no_cache)
            !keyLabel.isNullOrBlank() && !prefix.isNullOrBlank() ->
                getString(R.string.vb_cloud_keys_manage_sub_labeled, keyLabel, prefix)
            !prefix.isNullOrBlank() -> getString(R.string.vb_cloud_keys_manage_sub_ready, prefix)
            else -> getString(R.string.vb_cloud_keys_manage_sub_generic)
        }
        infoCard.addView(VitaBridgeRows.actionRow(
            this,
            title = getString(R.string.vb_cloud_keys_manage_title),
            actionLabel = getString(R.string.vb_cloud_keys_manage_action),
            subtitle = keysSub,
            tone = VitaBridgeButtons.Tone.SECONDARY,
            enabled = !busy,
        ) {
            VitaBridgeCloudAuthDialogs.showApiKeyManager(this, session, secrets) {
                render()
            }
        }.root)

        if (session.server == VitaBridgePrefs.DEFAULT_CLOUD_SERVER) {
            page.divider(infoCard)
            page.row(
                infoCard,
                getString(R.string.vb_cloud_beta_perk_row_title),
                getString(R.string.vb_cloud_beta_perk_row_sub),
                showChevron = false,
            )
        }

        val manageCard = page.section(getString(R.string.vb_cloud_danger_section_title))
        manageCard.addView(VitaBridgeRows.actionRow(
            this,
            title = getString(R.string.vb_cloud_rotate_token),
            actionLabel = getString(R.string.vb_cloud_keys_revoke_action),
            subtitle = getString(R.string.vb_cloud_rotate_confirm_message),
            tone = VitaBridgeButtons.Tone.SECONDARY,
            enabled = !busy,
        ) { confirmRotateMcp(session) }.root)
        page.divider(manageCard)
        manageCard.addView(VitaBridgeRows.actionRow(
            this,
            title = getString(R.string.vb_cloud_sign_out),
            actionLabel = getString(R.string.vb_cloud_sign_out),
            subtitle = getString(R.string.vb_cloud_signed_in),
            tone = VitaBridgeButtons.Tone.SECONDARY,
            enabled = !busy,
        ) {
            VitaBridgeDialogs.showConfirm(
                this,
                getText(R.string.vb_cloud_sign_out),
                getText(R.string.vb_cloud_sign_out_v1),
                positiveLabel = getText(R.string.vb_cloud_sign_out),
            ) { signOut(session) }
        }.root)

        val dangerCard = page.section(topMarginDp = 12)
        dangerCard.addView(VitaBridgeRows.actionRow(
            this,
            title = getString(R.string.vb_cloud_clear_data_title),
            actionLabel = getString(R.string.vb_cloud_clear_data_action),
            subtitle = getString(R.string.vb_cloud_clear_data_subtitle),
            tone = VitaBridgeButtons.Tone.DANGER_TONAL,
            enabled = !busy,
        ) { confirmClearData(session) }.root)
        page.divider(dangerCard)
        dangerCard.addView(VitaBridgeRows.actionRow(
            this,
            title = getString(R.string.vb_cloud_delete_account_title),
            actionLabel = getString(R.string.vb_cloud_delete_account_action),
            subtitle = getString(R.string.vb_cloud_delete_account_subtitle),
            tone = VitaBridgeButtons.Tone.DANGER_TONAL,
            enabled = !busy,
        ) { confirmDeleteAccount(session) }.root)

        page.content.addView(
            VitaBridgeCloudAuthDialogs.buildSecurityNoticeSection(
                this,
                retentionDays = session.retentionDays,
                horizontalMarginDp = 6,
                topMarginDp = 12,
                bottomMarginDp = 8,
            ),
        )
    }

    private fun editServer() {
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
            render()
            probeServerCapabilitiesIfNeeded(force = true)
            true
        }
    }

    private fun requireConfiguredServer(): String? {
        val server = prefs.cloudServer
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            Toast.makeText(this, getString(R.string.vb_cloud_server_required_toast), Toast.LENGTH_SHORT).show()
            editServer()
            return null
        }
        return server
    }

    private fun promptEmailRegister() {
        val server = requireConfiguredServer() ?: return
        cloudAuthLauncher.launch(
            VitaBridgeCloudAuthActivity.createIntent(
                context = this,
                mode = VitaBridgeCloudAuthActivity.Mode.REGISTER,
                server = server,
                capabilities = capabilities,
                enqueueOneTimeSync = true,
            ),
        )
    }

    private fun promptEmailLogin() {
        val server = requireConfiguredServer() ?: return
        cloudAuthLauncher.launch(
            VitaBridgeCloudAuthActivity.createIntent(
                context = this,
                mode = VitaBridgeCloudAuthActivity.Mode.LOGIN,
                server = server,
                capabilities = capabilities,
                enqueueOneTimeSync = true,
            ),
        )
    }

    private fun promptEmailReset() {
        val server = requireConfiguredServer() ?: return
        cloudAuthLauncher.launch(
            VitaBridgeCloudAuthActivity.createIntent(
                context = this,
                mode = VitaBridgeCloudAuthActivity.Mode.RESET_PASSWORD,
                server = server,
                capabilities = capabilities,
                enqueueOneTimeSync = true,
            ),
        )
    }

    private fun promptCreateAnonymousAccount() {
        val server = prefs.cloudServer
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            Toast.makeText(this, getString(R.string.vb_cloud_server_required_toast), Toast.LENGTH_SHORT).show()
            editServer()
            return
        }
        VitaBridgeDialogs.showTextInput(
            this,
            title = getText(R.string.vb_cloud_invite_dialog_title),
            subtitle = getText(R.string.vb_cloud_invite_dialog_subtitle),
            field = VitaBridgeDialogs.InputFieldSpec(
                hint = getText(R.string.vb_cloud_invite_hint),
                inputType = InputType.TYPE_CLASS_TEXT,
            ),
            positiveLabel = getText(R.string.vb_cloud_anon_create_action),
        ) { invite ->
            perform {
                val created = VitaBridgeCloudClient(server).register(
                    timezone = ZoneId.systemDefault().id,
                    deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                    inviteCode = invite.trim().takeIf { it.isNotEmpty() },
                )
                VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                    secrets.saveCloudV1Session(created)
                    prefs.cloudServer = created.server
                    prefs.cloudEnabled = true
                    prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, null)
                    prefs.clearCloudBackfillCheckpoint()
                }
                VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                created
            }
            true
        }
    }

    private fun promptRecoveryLogin() {
        val server = prefs.cloudServer
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            Toast.makeText(this, getString(R.string.vb_cloud_server_required_toast), Toast.LENGTH_SHORT).show()
            editServer()
            return
        }
        val fields = listOf(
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
        )
        VitaBridgeDialogs.showMultiTextInput(
            this,
            title = getText(R.string.vb_cloud_recovery_login_title),
            subtitle = getText(R.string.vb_cloud_recovery_login_subtitle),
            fields = fields,
            positiveLabel = getText(R.string.vb_cloud_recovery_login_action),
        ) { values ->
            perform {
                val restored = VitaBridgeCloudClient(server).login(
                    accountId = values[0].trim(),
                    recoveryCode = values[1].trim(),
                    deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                )
                VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                    secrets.saveCloudV1Session(restored)
                    prefs.cloudServer = restored.server
                    prefs.cloudEnabled = true
                    prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, null)
                    prefs.clearCloudBackfillCheckpoint()
                }
                VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                null
            }
            true
        }
    }

    private fun confirmRotateMcp(session: CloudV1Session) {
        VitaBridgeDialogs.showConfirm(
            this,
            title = getText(R.string.vb_cloud_rotate_confirm_title),
            message = getText(R.string.vb_cloud_rotate_confirm_message),
            positiveLabel = getText(R.string.vb_cloud_rotate_token),
        ) {
            perform(successToast = getString(R.string.vb_cloud_rotate_done)) {
                val client = VitaBridgeCloudClient(session.server)
                val rotated = client.executeWithAutoRefresh(secrets) { access ->
                    client.rotateMcpToken(access)
                }
                secrets.replaceLocalMcpKeyVault(rotated.mcpToken, rotated.mcpTokenPrefix)
                null
            }
        }
    }

    private fun confirmClearData(session: CloudV1Session) {
        VitaBridgeDialogs.showConfirm(
            this,
            title = getText(R.string.vb_cloud_clear_data_title),
            message = getText(R.string.vb_cloud_clear_data_confirm),
            positiveLabel = getText(R.string.vb_cloud_clear_data_action),
            destructive = true,
        ) {
            perform {
                VitaBridgeCloudBackfillWorker.cancel(applicationContext)
                val client = VitaBridgeCloudClient(session.server)
                val res = VitaBridgeSyncCoordinator.withCloudDeliveryLock {
                    client.executeWithAutoRefresh(secrets, expectedSession = session) { access ->
                        client.deleteAccountData(access)
                    }.also { prefs.clearCloudHistorySyncState() }
                }
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(
                            this@VitaBridgeAccountActivity,
                            getString(R.string.vb_cloud_clear_data_done, res.deletedRecords),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
                null
            }
        }
    }

    private fun confirmDeleteAccount(session: CloudV1Session) {
        VitaBridgeDialogs.showConfirm(
            this,
            title = getText(R.string.vb_cloud_delete_account_title),
            message = getText(R.string.vb_cloud_delete_account_confirm),
            positiveLabel = getText(R.string.vb_cloud_delete_account_action),
            destructive = true,
        ) {
            perform(successToast = getString(R.string.vb_cloud_delete_account_done)) {
                VitaBridgeCloudBackfillWorker.cancel(applicationContext)
                val client = VitaBridgeCloudClient(session.server)
                client.executeWithAutoRefresh(secrets) { access ->
                    client.deleteAccount(access)
                }
                VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                    prefs.clearCloudSinkState()
                    secrets.clearCloudV1Session()
                }
                VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
                VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
                null
            }
        }
    }

    private fun signOut(session: CloudV1Session) {
        perform {
            VitaBridgeCloudBackfillWorker.cancel(applicationContext)
            runCatching {
                VitaBridgeCloudClient(session.server).logout(session.accessToken, session.refreshToken)
            }
            VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                prefs.clearCloudSinkState()
                secrets.clearCloudV1Session()
            }
            VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
            VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
            null
        }
    }

    private fun perform(
        successToast: String? = null,
        action: suspend () -> CloudV1Session?,
    ): Unit? {
        if (busy) return null
        busy = true
        render()
        lifecycleScope.launch {
            var createdSession: CloudV1Session? = null
            val error = withContext(Dispatchers.IO) {
                try {
                    createdSession = action()
                    null
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (err: Exception) {
                    err
                }
            }
            busy = false
            if (isFinishing || isDestroyed) return@launch
            render()
            if (error == null) {
                if (successToast != null) {
                    Toast.makeText(this@VitaBridgeAccountActivity, successToast, Toast.LENGTH_LONG).show()
                }
                val newSess = createdSession
                val recCode = newSess?.recoveryCode
                if (newSess != null && !recCode.isNullOrBlank()) {
                    showRecoverySavedDialog(this@VitaBridgeAccountActivity, newSess.accountId, recCode)
                }
            } else {
                val msg = formatCloudError(this@VitaBridgeAccountActivity, error)
                Toast.makeText(this@VitaBridgeAccountActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
        return Unit
    }

    private fun copyText(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    companion object {
        internal fun formatCloudError(context: Context, error: Throwable): String =
            VitaBridgeCloudAuthDialogs.formatCloudError(context, error)

        internal fun showRecoverySavedDialog(context: Context, accountId: String, recoveryCode: String) {
            VitaBridgeDialogs.showConfirm(
                context,
                title = context.getText(R.string.vb_cloud_recovery_saved_title),
                message = context.getString(R.string.vb_cloud_recovery_saved_message, accountId, recoveryCode),
                positiveLabel = context.getText(R.string.vb_cloud_recovery_copy),
                negativeLabel = context.getText(android.R.string.ok),
            ) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(
                    ClipData.newPlainText("VitaBridge Recovery Credentials", "$accountId\n$recoveryCode"),
                )
                Toast.makeText(context, context.getString(R.string.vb_cloud_recovery_copied), Toast.LENGTH_LONG).show()
            }
        }
    }
}
