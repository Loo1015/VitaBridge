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
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudAuthCapabilities
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudV1Session
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import java.time.ZoneId

/**
 * Dedicated full-screen Direction A authentication page for VitaBridge cloud accounts
 * (`REGISTER`, `LOGIN`, and `RESET_PASSWORD`). Replaces the cramped scrollable modal dialogs
 * with a standard collapsing-header page that adjusts smoothly above the soft keyboard.
 */
class VitaBridgeCloudAuthActivity : AppCompatActivity() {

    enum class Mode(val wire: String) {
        REGISTER("REGISTER"),
        LOGIN("LOGIN"),
        RESET_PASSWORD("RESET_PASSWORD");

        companion object {
            fun fromWire(value: String?): Mode =
                entries.firstOrNull { it.wire.equals(value, ignoreCase = true) } ?: REGISTER
        }
    }

    private lateinit var scaffold: VitaBridgePageScaffold.Scaffold
    private val prefs by lazy { VitaBridgePrefs(this) }
    private val secrets by lazy { VitaBridgeSecretStore(applicationContext) }

    internal var currentMode: Mode = Mode.REGISTER
        private set
    internal var activeServer: String = VitaBridgePrefs.DEFAULT_CLOUD_SERVER
        private set
    private var enqueueOneTimeSync: Boolean = true
    private var capabilities: CloudAuthCapabilities = CloudAuthCapabilities()
    private var probedServer: String? = null
    private var inviteRequired: Boolean = false
    private var advancedServerExpanded: Boolean = false
    private var typedEmail: String = ""
    private var sendingCode: Boolean = false
    private var submitting: Boolean = false
    internal var countdownRemaining: Int = 0
        private set
    private var countdownEndElapsedMs: Long = 0L
    private var countdownJob: Job? = null
    private var activeRequestJob: Job? = null
    private val submittingDisabledViews = mutableListOf<View>()

    // Exposed internally for deterministic Robolectric UI tests.
    internal var emailField: VitaBridgeCloudAuthDialogs.SimpleField? = null
        private set
    internal var inviteField: VitaBridgeCloudAuthDialogs.SimpleField? = null
        private set
    internal var otpField: VitaBridgeCloudAuthDialogs.OtpRowField? = null
        private set
    internal var passwordField: VitaBridgeCloudAuthDialogs.SimpleField? = null
        private set
    internal var confirmField: VitaBridgeCloudAuthDialogs.SimpleField? = null
        private set
    internal var submitButton: Button? = null
        private set
    internal var bannerView: TextView? = null
        private set
    internal var anonymousSectionVisible: Boolean = false
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        currentMode = Mode.fromWire(
            savedInstanceState?.getString(STATE_MODE) ?: intent.getStringExtra(EXTRA_MODE),
        )
        activeServer = (
            savedInstanceState?.getString(STATE_SERVER)
                ?: intent.getStringExtra(EXTRA_SERVER)
                ?: prefs.cloudServer
            ).trim().ifBlank { VitaBridgePrefs.DEFAULT_CLOUD_SERVER }
        enqueueOneTimeSync = intent.getBooleanExtra(EXTRA_ENQUEUE_ONE_TIME_SYNC, true)
        typedEmail = savedInstanceState?.getString(STATE_EMAIL)
            ?: intent.getStringExtra(EXTRA_INITIAL_EMAIL).orEmpty()
        capabilities = CloudAuthCapabilities(
            emailEnabled = savedInstanceState?.getBoolean(
                STATE_CAP_EMAIL,
                intent.getBooleanExtra(EXTRA_CAP_EMAIL_ENABLED, true),
            ) ?: intent.getBooleanExtra(EXTRA_CAP_EMAIL_ENABLED, true),
            anonymousEnabled = savedInstanceState?.getBoolean(STATE_CAP_ANON)
                ?: intent.getBooleanExtra(EXTRA_CAP_ANON_ENABLED, false),
            inviteCodeRequired = savedInstanceState?.getBoolean(STATE_CAP_INVITE)
                ?: intent.getBooleanExtra(EXTRA_CAP_INVITE_REQUIRED, false),
            passwordMinLength = (
                savedInstanceState?.getInt(
                    STATE_CAP_PWD_MIN,
                    intent.getIntExtra(EXTRA_CAP_PWD_MIN_LEN, 8),
                ) ?: intent.getIntExtra(EXTRA_CAP_PWD_MIN_LEN, 8)
                ).coerceAtLeast(8),
            codeLength = (
                savedInstanceState?.getInt(
                    STATE_CAP_CODE_LEN,
                    intent.getIntExtra(EXTRA_CAP_CODE_LEN, 6),
                ) ?: intent.getIntExtra(EXTRA_CAP_CODE_LEN, 6)
                ).coerceIn(4, 12),
        )
        inviteRequired = savedInstanceState?.getBoolean(STATE_INVITE_REQUIRED)
            ?: capabilities.inviteCodeRequired
        advancedServerExpanded = savedInstanceState?.getBoolean(STATE_SERVER_EXPANDED) ?: false

        scaffold = VitaBridgePageScaffold.attach(
            this,
            title = titleForMode(currentMode),
            avoidKeyboard = true,
        )
        render()
        val savedCountdownEndMs = savedInstanceState?.getLong(STATE_COUNTDOWN_END_MS, 0L) ?: 0L
        if (savedCountdownEndMs > 0L) {
            val left = ((savedCountdownEndMs - SystemClock.elapsedRealtime() + 999L) / 1000L).toInt()
            if (left > 0) startCooldown(left)
        }
        probeCapabilitiesIfNeeded()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        captureTypedEmail()
        outState.putString(STATE_MODE, currentMode.wire)
        outState.putString(STATE_SERVER, activeServer)
        outState.putString(STATE_EMAIL, typedEmail)
        outState.putBoolean(STATE_INVITE_REQUIRED, inviteRequired)
        outState.putBoolean(STATE_SERVER_EXPANDED, advancedServerExpanded)
        outState.putBoolean(STATE_CAP_EMAIL, capabilities.emailEnabled)
        outState.putBoolean(STATE_CAP_ANON, capabilities.anonymousEnabled)
        outState.putBoolean(STATE_CAP_INVITE, capabilities.inviteCodeRequired)
        outState.putInt(STATE_CAP_PWD_MIN, capabilities.passwordMinLength)
        outState.putInt(STATE_CAP_CODE_LEN, capabilities.codeLength)
        outState.putLong(STATE_COUNTDOWN_END_MS, if (countdownRemaining > 0) countdownEndElapsedMs else 0L)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        countdownJob?.cancel()
        activeRequestJob?.cancel()
        super.onDestroy()
    }

    internal fun switchMode(mode: Mode) {
        if (submitting || mode == currentMode) return
        captureTypedEmail()
        activeRequestJob?.cancel()
        sendingCode = false
        currentMode = mode
        render()
    }

    private fun captureTypedEmail() {
        emailField?.let { typedEmail = it.value.trim() }
    }

    private fun titleForMode(mode: Mode): String = when (mode) {
        Mode.REGISTER -> getString(R.string.vb_cloud_email_register_title)
        Mode.LOGIN -> getString(R.string.vb_cloud_email_login_title)
        Mode.RESET_PASSWORD -> getString(R.string.vb_cloud_email_reset_title)
    }

    private fun subtitleForMode(mode: Mode): String = when (mode) {
        Mode.REGISTER -> getString(R.string.vb_cloud_email_register_dialog_subtitle)
        Mode.LOGIN -> getString(R.string.vb_cloud_email_login_subtitle)
        Mode.RESET_PASSWORD -> getString(R.string.vb_cloud_email_reset_subtitle)
    }

    private fun probeCapabilitiesIfNeeded(force: Boolean = false) {
        if (!BuildConfig.INTERNET_ACCESS) return
        if (!intent.getBooleanExtra(EXTRA_PROBE_CAPABILITIES, true)) return
        val server = activeServer.trim()
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) return
        if (!force && server == probedServer) return
        probedServer = server
        lifecycleScope.launch {
            val fetched = VitaBridgeCloudAuthDialogs.fetchCapabilitiesQuietly(server) ?: return@launch
            if (isFinishing || isDestroyed || activeServer.trim() != server) return@launch
            val changed = fetched != capabilities
            capabilities = fetched
            if (fetched.inviteCodeRequired && !inviteRequired) {
                inviteRequired = true
                inviteField?.root?.isVisible = true
            }
            if (changed && !submitting && !sendingCode) {
                captureTypedEmail()
                render()
            }
        }
    }

    private fun render() {
        scaffold.titleView.text = titleForMode(currentMode)
        val content = scaffold.content
        content.removeAllViews()

        emailField = null
        inviteField = null
        otpField = null
        passwordField = null
        confirmField = null
        submitButton = null
        bannerView = null
        anonymousSectionVisible = false
        submittingDisabledViews.clear()

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }

        if (!BuildConfig.INTERNET_ACCESS) {
            val (card, rows) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.SURFACE, topMarginDp = 8)
            rows.addView(VitaBridgeRows.row(this, getString(R.string.vb_cloud_network_disabled), showChevron = false).root)
            content.addView(card)
            return
        }

        // Top segmented switcher between Sign up and Sign in (omitted on Reset password sub-flow).
        if (currentMode != Mode.RESET_PASSWORD) {
            val switcher = VitaBridgeSegmentedControl.build(
                this,
                listOf(
                    getText(R.string.vb_cloud_email_register_action),
                    getText(R.string.vb_cloud_email_login_action),
                ),
                selectedIndex = if (currentMode == Mode.REGISTER) 0 else 1,
                minSegmentHeightDp = 44,
                allowVerticalOnLargeFont = true,
                fillWidth = true,
                slideSelection = true,
            ) { idx ->
                switchMode(if (idx == 0) Mode.REGISTER else Mode.LOGIN)
            }
            switcher.root.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
            submittingDisabledViews.add(switcher.root)
            content.addView(switcher.root)
        }

        // Main form card (Direction A 20dp surface card).
        val (formCard, formOuter) = VitaBridgeSurfaces.cardContainer(
            this,
            VitaBridgeSurfaces.Level.SURFACE,
            topMarginDp = 8,
            bottomMarginDp = 4,
        )
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        form.addView(TextView(this).apply {
            text = subtitleForMode(currentMode)
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@VitaBridgeCloudAuthActivity, R.color.vb_ink3))
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        })

        val email = VitaBridgeCloudAuthDialogs.buildInput(
            this,
            label = getString(R.string.vb_cloud_email_label),
            hint = getString(R.string.vb_cloud_email_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            initialText = typedEmail,
            imeOptions = EditorInfo.IME_ACTION_NEXT,
        )
        emailField = email
        form.addView(email.root)

        val codeLen = capabilities.codeLength.coerceIn(4, 12)
        val minPwd = capabilities.passwordMinLength.coerceAtLeast(8)

        when (currentMode) {
            Mode.REGISTER -> {
                val invite = VitaBridgeCloudAuthDialogs.buildInput(
                    this,
                    label = getString(R.string.vb_cloud_invite_label_required),
                    hint = getString(R.string.vb_cloud_invite_hint),
                    inputType = InputType.TYPE_CLASS_TEXT,
                    topMarginDp = 12,
                    imeOptions = EditorInfo.IME_ACTION_NEXT,
                )
                invite.root.isVisible = inviteRequired
                inviteField = invite
                form.addView(invite.root)

                val otp = VitaBridgeCloudAuthDialogs.buildOtpRow(this, server = activeServer, codeLen = codeLen, topMarginDp = 12)
                otpField = otp
                form.addView(otp.root)
                syncSendButtonState(otp.sendButton)
                otp.sendButton.setOnClickListener { sendOtpCode(VitaBridgeCloudClient.PURPOSE_REGISTER) }

                val pwd = VitaBridgeCloudAuthDialogs.buildInput(
                    this,
                    label = getString(R.string.vb_cloud_password_label),
                    hint = getString(R.string.vb_cloud_password_hint, minPwd),
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    topMarginDp = 12,
                    imeOptions = EditorInfo.IME_ACTION_NEXT,
                )
                passwordField = pwd
                form.addView(pwd.root)

                val confirm = VitaBridgeCloudAuthDialogs.buildInput(
                    this,
                    label = getString(R.string.vb_cloud_password_confirm_label),
                    hint = getString(R.string.vb_cloud_password_confirm_hint),
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    topMarginDp = 12,
                    imeOptions = EditorInfo.IME_ACTION_DONE,
                )
                confirmField = confirm
                form.addView(confirm.root)
                confirm.edit.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        submitRegister()
                        true
                    } else false
                }
            }

            Mode.LOGIN -> {
                val pwd = VitaBridgeCloudAuthDialogs.buildInput(
                    this,
                    label = getString(R.string.vb_cloud_password_label),
                    hint = getString(R.string.vb_cloud_password_login_hint),
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    topMarginDp = 12,
                    imeOptions = EditorInfo.IME_ACTION_DONE,
                )
                passwordField = pwd
                form.addView(pwd.root)
                pwd.edit.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        submitLogin()
                        true
                    } else false
                }

                val forgotLink = TextView(this).apply {
                    text = getString(R.string.vb_cloud_email_reset_action)
                    textSize = 13f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeCloudAuthActivity, R.color.vb_teal_ink))
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(8), dp(6), dp(4), dp(6))
                    layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                        gravity = Gravity.END
                        topMargin = dp(2)
                    }
                    VitaBridgeUiMode.applyRippleForeground(this, 12)
                    setOnClickListener { switchMode(Mode.RESET_PASSWORD) }
                }
                form.addView(forgotLink)
            }

            Mode.RESET_PASSWORD -> {
                val otp = VitaBridgeCloudAuthDialogs.buildOtpRow(this, server = activeServer, codeLen = codeLen, topMarginDp = 12)
                otpField = otp
                form.addView(otp.root)
                syncSendButtonState(otp.sendButton)
                otp.sendButton.setOnClickListener { sendOtpCode(VitaBridgeCloudClient.PURPOSE_RESET_PASSWORD) }

                val newPwd = VitaBridgeCloudAuthDialogs.buildInput(
                    this,
                    label = getString(R.string.vb_cloud_password_new_label),
                    hint = getString(R.string.vb_cloud_password_hint, minPwd),
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    topMarginDp = 12,
                    imeOptions = EditorInfo.IME_ACTION_NEXT,
                )
                passwordField = newPwd
                form.addView(newPwd.root)

                val confirm = VitaBridgeCloudAuthDialogs.buildInput(
                    this,
                    label = getString(R.string.vb_cloud_password_confirm_label),
                    hint = getString(R.string.vb_cloud_password_confirm_hint),
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    topMarginDp = 12,
                    imeOptions = EditorInfo.IME_ACTION_DONE,
                )
                confirmField = confirm
                form.addView(confirm.root)
                confirm.edit.setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        submitResetPassword()
                        true
                    } else false
                }
            }
        }

        val banner = VitaBridgeCloudAuthDialogs.buildBanner(this)
        bannerView = banner
        form.addView(banner)

        val submitLabel = when (currentMode) {
            Mode.REGISTER -> getString(R.string.vb_cloud_email_register_submit)
            Mode.LOGIN -> getString(R.string.vb_cloud_email_login_action)
            Mode.RESET_PASSWORD -> getString(R.string.vb_cloud_email_reset_submit)
        }
        val submitBtn = VitaBridgeButtons.full(
            this,
            if (submitting) getString(R.string.vb_cloud_submitting) else submitLabel,
            tone = VitaBridgeButtons.Tone.PRIMARY,
            heightDp = 40,
        ).apply {
            isEnabled = !submitting
            alpha = if (submitting) VitaBridgeButtons.DISABLED_ALPHA else 1f
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(14)
            }
            setOnClickListener {
                when (currentMode) {
                    Mode.REGISTER -> submitRegister()
                    Mode.LOGIN -> submitLogin()
                    Mode.RESET_PASSWORD -> submitResetPassword()
                }
            }
        }
        submitButton = submitBtn
        form.addView(submitBtn)

        // Concise bottom mode switch link inside the card.
        val (linkText, targetMode) = when (currentMode) {
            Mode.REGISTER -> getString(R.string.vb_cloud_auth_switch_to_login) to Mode.LOGIN
            Mode.LOGIN -> getString(R.string.vb_cloud_auth_switch_to_register) to Mode.REGISTER
            Mode.RESET_PASSWORD -> getString(R.string.vb_cloud_auth_back_to_login) to Mode.LOGIN
        }
        val switchLink = TextView(this).apply {
            text = linkText
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@VitaBridgeCloudAuthActivity, R.color.vb_teal_ink))
            gravity = Gravity.CENTER
            minimumHeight = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(4)
            }
            VitaBridgeUiMode.applyRippleForeground(this, 12)
            setOnClickListener { switchMode(targetMode) }
        }
        submittingDisabledViews.add(switchLink)
        form.addView(switchLink)

        // Optional anonymous mode link ONLY when login mode and server explicitly enables it.
        if (currentMode == Mode.LOGIN && capabilities.anonymousEnabled) {
            anonymousSectionVisible = true
            form.addView(TextView(this).apply {
                text = getString(R.string.vb_cloud_auth_anon_divider)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeCloudAuthActivity, R.color.vb_ink3))
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(6)
                }
            })
            val anonRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            anonRow.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_cloud_anon_create_title),
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                    horizontalPaddingDp = 10,
                ) { promptAnonymousCreate() }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                },
            )
            anonRow.addView(
                VitaBridgeButtons.full(
                    this,
                    getString(R.string.vb_cloud_recovery_login_title),
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                    horizontalPaddingDp = 10,
                ) { promptRecoveryLogin() }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        marginStart = dp(6)
                    }
                },
            )
            submittingDisabledViews.add(anonRow)
            form.addView(anonRow)
        }

        formOuter.addView(form, MATCH_PARENT, WRAP_CONTENT)
        content.addView(formCard)

        // Optional expandable self-hosted server card (collapsed by default).
        renderServerCard(content)

        // Concise 3-line security notice with dashed horizontal divider (no pill background).
        content.addView(
            VitaBridgeCloudAuthDialogs.buildSecurityNoticeSection(
                this,
                retentionDays = 30,
                horizontalMarginDp = 6,
                topMarginDp = 14,
                bottomMarginDp = 8,
            ),
        )
        if (submitting) {
            submittingDisabledViews.forEach { setTreeEnabled(it, false) }
        }
    }

    private fun renderServerCard(content: LinearLayout) {
        val normalized = runCatching { VitaBridgeCloudClient.normalizeServer(activeServer) }.getOrNull()
        val isCustom = normalized == null || normalized != VitaBridgePrefs.DEFAULT_CLOUD_SERVER
        val (card, rows) = VitaBridgeSurfaces.cardContainer(
            this,
            VitaBridgeSurfaces.Level.SURFACE,
            topMarginDp = 10,
            bottomMarginDp = 4,
        )
        val detailsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = advancedServerExpanded
        }
        VitaBridgeSurfaces.addDivider(detailsContainer)
        detailsContainer.addView(
            VitaBridgeRows.row(
                this,
                title = getString(R.string.vb_cloud_server),
                subtitle = activeServer,
                enabled = !submitting,
            ) { editServerUrl() }.root,
        )
        if (isCustom) {
            VitaBridgeSurfaces.addDivider(detailsContainer)
            detailsContainer.addView(
                VitaBridgeRows.row(
                    this,
                    title = getString(R.string.vb_cloud_server_reset_default),
                    subtitle = getString(R.string.vb_cloud_server_reset_default_sub, VitaBridgePrefs.DEFAULT_CLOUD_SERVER),
                    showChevron = false,
                    enabled = !submitting,
                ) {
                    captureTypedEmail()
                    activeServer = VitaBridgePrefs.DEFAULT_CLOUD_SERVER
                    prefs.cloudServer = activeServer
                    probedServer = null
                    capabilities = CloudAuthCapabilities()
                    inviteRequired = false
                    Toast.makeText(this, getString(R.string.vb_cloud_server_reset_done), Toast.LENGTH_SHORT).show()
                    render()
                    probeCapabilitiesIfNeeded(force = true)
                }.root,
            )
        }
        lateinit var headerHandle: VitaBridgeRows.RowHandle
        headerHandle = VitaBridgeRows.row(
            this,
            title = getString(R.string.vb_cloud_advanced_server_title),
            subtitle = if (isCustom) {
                getString(R.string.vb_cloud_advanced_server_sub_custom, activeServer)
            } else {
                getString(R.string.vb_cloud_advanced_server_sub_default)
            },
            value = getString(if (advancedServerExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand),
            showChevron = false,
            enabled = !submitting,
        ) {
            if (submitting) return@row
            advancedServerExpanded = !advancedServerExpanded
            VitaBridgeMotion.toggleExpand(detailsContainer, advancedServerExpanded)
            headerHandle.valueView?.text = getString(
                if (advancedServerExpanded) R.string.vb_webhook_ai_collapse else R.string.vb_webhook_ai_expand,
            )
        }
        rows.addView(headerHandle.root)
        rows.addView(detailsContainer, MATCH_PARENT, WRAP_CONTENT)
        submittingDisabledViews.add(card)
        content.addView(card)
    }

    private fun editServerUrl() {
        VitaBridgeDialogs.showTextInput(
            this,
            getText(R.string.vb_cloud_server),
            VitaBridgeDialogs.InputFieldSpec(
                hint = VitaBridgePrefs.DEFAULT_CLOUD_SERVER,
                initialText = activeServer,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                validator = {
                    if (!VitaBridgeCloudClient.isValidServerUrl(it)) {
                        getText(R.string.vb_cloud_server_https_hint)
                    } else null
                },
            ),
            positiveLabel = getText(R.string.vb_ui_s_fadf24db),
        ) { entered ->
            captureTypedEmail()
            activeServer = VitaBridgeCloudClient.normalizeServer(entered)
            prefs.cloudServer = activeServer
            probedServer = null
            capabilities = CloudAuthCapabilities()
            inviteRequired = false
            render()
            probeCapabilitiesIfNeeded(force = true)
            true
        }
    }

    private fun ensureValidServer(): String? {
        val server = activeServer.trim()
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) {
            Toast.makeText(this, getString(R.string.vb_cloud_server_required_toast), Toast.LENGTH_SHORT).show()
            advancedServerExpanded = true
            render()
            editServerUrl()
            return null
        }
        return server
    }

    private fun syncSendButtonState(button: Button) {
        when {
            sendingCode -> {
                button.isEnabled = false
                button.alpha = VitaBridgeButtons.DISABLED_ALPHA
                button.text = getString(R.string.vb_cloud_code_sending)
            }
            countdownRemaining > 0 -> {
                button.isEnabled = false
                button.alpha = VitaBridgeButtons.DISABLED_ALPHA
                button.text = getString(R.string.vb_cloud_code_resend_countdown, countdownRemaining)
            }
            else -> {
                button.isEnabled = !submitting
                button.alpha = if (submitting) VitaBridgeButtons.DISABLED_ALPHA else 1f
                button.text = getString(R.string.vb_cloud_code_send)
            }
        }
    }

    internal fun startCooldown(seconds: Int) {
        countdownJob?.cancel()
        val clamped = seconds.coerceAtLeast(1)
        countdownRemaining = clamped
        countdownEndElapsedMs = SystemClock.elapsedRealtime() + clamped * 1000L
        countdownJob = lifecycleScope.launch {
            while (countdownRemaining > 0) {
                otpField?.sendButton?.let { syncSendButtonState(it) }
                delay(1000L)
                countdownRemaining--
            }
            countdownEndElapsedMs = 0L
            otpField?.sendButton?.let { syncSendButtonState(it) }
        }
    }

    private fun sendOtpCode(purpose: String) {
        if (sendingCode || submitting || countdownRemaining > 0) return
        val server = ensureValidServer() ?: return
        val email = emailField ?: return
        val otp = otpField ?: return
        val invite = inviteField
        val banner = bannerView ?: return

        val emailValue = email.value.trim()
        if (!VitaBridgeCloudClient.isValidEmail(emailValue)) {
            email.showError(getString(R.string.vb_cloud_email_invalid))
            email.edit.requestFocus()
            return
        }
        val inviteValue = invite?.value?.trim().orEmpty()
        if (purpose == VitaBridgeCloudClient.PURPOSE_REGISTER && inviteRequired && inviteValue.isEmpty()) {
            invite?.root?.isVisible = true
            invite?.showError(getString(R.string.vb_cloud_invite_required))
            invite?.edit?.requestFocus()
            return
        }

        banner.isVisible = false
        sendingCode = true
        syncSendButtonState(otp.sendButton)

        activeRequestJob = lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    VitaBridgeCloudClient(server).sendEmailCode(
                        email = emailValue,
                        purpose = purpose,
                        inviteCode = if (purpose == VitaBridgeCloudClient.PURPOSE_REGISTER) {
                            inviteValue.takeIf { it.isNotEmpty() }
                        } else null,
                        locale = VitaBridgeCloudAuthDialogs.currentLocaleTag(this@VitaBridgeCloudAuthActivity),
                    )
                }
            }
            sendingCode = false
            if (isFinishing || isDestroyed) return@launch
            val liveBanner = bannerView ?: return@launch
            res.onSuccess { sent ->
                val mins = (sent.expiresInSeconds / 60).coerceAtLeast(1)
                val hintRes = if (purpose == VitaBridgeCloudClient.PURPOSE_REGISTER) {
                    R.string.vb_cloud_code_sent_hint
                } else {
                    R.string.vb_cloud_code_sent_reset_hint
                }
                VitaBridgeCloudAuthDialogs.showBanner(
                    liveBanner,
                    this@VitaBridgeCloudAuthActivity,
                    getString(hintRes, mins),
                    isError = false,
                )
                startCooldown(sent.cooldownSeconds)
                otpField?.edit?.requestFocus()
            }.onFailure { err ->
                val api = err as? VitaBridgeCloudClient.ApiException
                if (purpose == VitaBridgeCloudClient.PURPOSE_REGISTER && api?.errorCode == "invalid_invite_code") {
                    inviteRequired = true
                    inviteField?.root?.isVisible = true
                    inviteField?.showError(getString(R.string.vb_cloud_invite_rejected))
                    inviteField?.edit?.requestFocus()
                }
                VitaBridgeCloudAuthDialogs.showBanner(
                    liveBanner,
                    this@VitaBridgeCloudAuthActivity,
                    VitaBridgeCloudAuthDialogs.formatCloudError(this@VitaBridgeCloudAuthActivity, err),
                    isError = true,
                )
                if (api?.errorCode == "code_cooldown" && (api.retryAfterSeconds ?: 0) > 0) {
                    startCooldown(api.retryAfterSeconds!!)
                } else {
                    otpField?.sendButton?.let { syncSendButtonState(it) }
                }
            }
        }
    }

    private fun setTreeEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        view.alpha = if (enabled) 1f else VitaBridgeButtons.DISABLED_ALPHA
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                setChildEnabled(view.getChildAt(i), enabled)
            }
        }
    }

    private fun setChildEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                setChildEnabled(view.getChildAt(i), enabled)
            }
        }
    }

    private fun setSubmittingState(active: Boolean, defaultLabel: String) {
        if (active) {
            activeRequestJob?.cancel()
            sendingCode = false
        }
        submitting = active
        submitButton?.apply {
            isEnabled = !active
            alpha = if (active) VitaBridgeButtons.DISABLED_ALPHA else 1f
            text = if (active) getString(R.string.vb_cloud_submitting) else defaultLabel
        }
        submittingDisabledViews.forEach { setTreeEnabled(it, !active) }
        otpField?.sendButton?.let { syncSendButtonState(it) }
    }

    private fun submitRegister() {
        if (submitting) return
        val server = ensureValidServer() ?: return
        val email = emailField ?: return
        val invite = inviteField
        val otp = otpField ?: return
        val pwd = passwordField ?: return
        val confirm = confirmField ?: return
        val banner = bannerView ?: return

        val codeLen = capabilities.codeLength.coerceIn(4, 12)
        val minPwd = capabilities.passwordMinLength.coerceAtLeast(8)
        val emailValue = email.value.trim()
        val inviteValue = invite?.value?.trim().orEmpty()
        val codeValue = otp.value.trim()
        val pwdValue = pwd.value
        val confirmValue = confirm.value

        var firstBad: EditText? = null
        if (!VitaBridgeCloudClient.isValidEmail(emailValue)) {
            email.showError(getString(R.string.vb_cloud_email_invalid))
            firstBad = firstBad ?: email.edit
        }
        if (inviteRequired && inviteValue.isEmpty()) {
            invite?.root?.isVisible = true
            invite?.showError(getString(R.string.vb_cloud_invite_required))
            firstBad = firstBad ?: invite?.edit
        }
        if (codeValue.length != codeLen || !codeValue.all { it.isDigit() }) {
            otp.showError(getString(R.string.vb_cloud_code_invalid, codeLen))
            firstBad = firstBad ?: otp.edit
        }
        if (pwdValue.length < minPwd) {
            pwd.showError(getString(R.string.vb_cloud_password_too_short, minPwd))
            firstBad = firstBad ?: pwd.edit
        }
        if (confirmValue != pwdValue) {
            confirm.showError(getString(R.string.vb_cloud_password_mismatch))
            firstBad = firstBad ?: confirm.edit
        }
        if (firstBad != null) {
            firstBad.requestFocus()
            return
        }

        banner.isVisible = false
        val submitLabel = getString(R.string.vb_cloud_email_register_submit)
        setSubmittingState(true, submitLabel)

        activeRequestJob = lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val created = VitaBridgeCloudClient(server).registerWithEmail(
                        email = emailValue,
                        code = codeValue,
                        password = pwdValue,
                        timezone = ZoneId.systemDefault().id,
                        deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                        inviteCode = inviteValue.takeIf { it.isNotEmpty() },
                    )
                    VitaBridgeCloudAuthDialogs.persistCloudSession(
                        applicationContext,
                        prefs,
                        secrets,
                        created,
                        enqueueOneTimeSync = enqueueOneTimeSync,
                    )
                    created
                }
            }
            if (isFinishing || isDestroyed) return@launch
            res.onSuccess { session ->
                countdownJob?.cancel()
                countdownRemaining = 0
                countdownEndElapsedMs = 0L
                Toast.makeText(
                    this@VitaBridgeCloudAuthActivity,
                    getString(R.string.vb_cloud_email_register_done),
                    Toast.LENGTH_LONG,
                ).show()
                finishAuthenticated(session, Mode.REGISTER)
            }.onFailure { err ->
                setSubmittingState(false, submitLabel)
                val api = err as? VitaBridgeCloudClient.ApiException
                if (api?.errorCode == "invalid_invite_code") {
                    inviteRequired = true
                    inviteField?.root?.isVisible = true
                    inviteField?.showError(getString(R.string.vb_cloud_invite_rejected))
                    inviteField?.edit?.requestFocus()
                }
                bannerView?.let {
                    VitaBridgeCloudAuthDialogs.showBanner(
                        it,
                        this@VitaBridgeCloudAuthActivity,
                        VitaBridgeCloudAuthDialogs.formatCloudError(this@VitaBridgeCloudAuthActivity, err),
                        isError = true,
                    )
                }
            }
        }
    }

    private fun submitLogin() {
        if (submitting) return
        val server = ensureValidServer() ?: return
        val email = emailField ?: return
        val pwd = passwordField ?: return
        val banner = bannerView ?: return

        val emailValue = email.value.trim()
        val pwdValue = pwd.value
        if (!VitaBridgeCloudClient.isValidEmail(emailValue)) {
            email.showError(getString(R.string.vb_cloud_email_invalid))
            email.edit.requestFocus()
            return
        }
        if (pwdValue.isEmpty()) {
            pwd.showError(getString(R.string.vb_cloud_password_required))
            pwd.edit.requestFocus()
            return
        }

        banner.isVisible = false
        val submitLabel = getString(R.string.vb_cloud_email_login_action)
        setSubmittingState(true, submitLabel)

        activeRequestJob = lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val session = VitaBridgeCloudClient(server).loginWithEmail(
                        email = emailValue,
                        password = pwdValue,
                        deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                    )
                    VitaBridgeCloudAuthDialogs.persistCloudSession(
                        applicationContext,
                        prefs,
                        secrets,
                        session,
                        enqueueOneTimeSync = enqueueOneTimeSync,
                    )
                    session
                }
            }
            if (isFinishing || isDestroyed) return@launch
            res.onSuccess { session ->
                Toast.makeText(
                    this@VitaBridgeCloudAuthActivity,
                    getString(R.string.vb_cloud_email_login_done),
                    Toast.LENGTH_SHORT,
                ).show()
                finishAuthenticated(session, Mode.LOGIN)
            }.onFailure { err ->
                setSubmittingState(false, submitLabel)
                bannerView?.let {
                    VitaBridgeCloudAuthDialogs.showBanner(
                        it,
                        this@VitaBridgeCloudAuthActivity,
                        VitaBridgeCloudAuthDialogs.formatCloudError(this@VitaBridgeCloudAuthActivity, err),
                        isError = true,
                    )
                }
            }
        }
    }

    private fun submitResetPassword() {
        if (submitting) return
        val server = ensureValidServer() ?: return
        val email = emailField ?: return
        val otp = otpField ?: return
        val newPwd = passwordField ?: return
        val confirm = confirmField ?: return
        val banner = bannerView ?: return

        val codeLen = capabilities.codeLength.coerceIn(4, 12)
        val minPwd = capabilities.passwordMinLength.coerceAtLeast(8)
        val emailValue = email.value.trim()
        val codeValue = otp.value.trim()
        val newPwdValue = newPwd.value
        val confirmValue = confirm.value

        var firstBad: EditText? = null
        if (!VitaBridgeCloudClient.isValidEmail(emailValue)) {
            email.showError(getString(R.string.vb_cloud_email_invalid))
            firstBad = firstBad ?: email.edit
        }
        if (codeValue.length != codeLen || !codeValue.all { it.isDigit() }) {
            otp.showError(getString(R.string.vb_cloud_code_invalid, codeLen))
            firstBad = firstBad ?: otp.edit
        }
        if (newPwdValue.length < minPwd) {
            newPwd.showError(getString(R.string.vb_cloud_password_too_short, minPwd))
            firstBad = firstBad ?: newPwd.edit
        }
        if (confirmValue != newPwdValue) {
            confirm.showError(getString(R.string.vb_cloud_password_mismatch))
            firstBad = firstBad ?: confirm.edit
        }
        if (firstBad != null) {
            firstBad.requestFocus()
            return
        }

        banner.isVisible = false
        val submitLabel = getString(R.string.vb_cloud_email_reset_submit)
        setSubmittingState(true, submitLabel)

        activeRequestJob = lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    VitaBridgeCloudClient(server).resetPasswordWithEmail(
                        email = emailValue,
                        code = codeValue,
                        newPassword = newPwdValue,
                    )
                }
            }
            if (isFinishing || isDestroyed) return@launch
            res.onSuccess {
                countdownJob?.cancel()
                countdownRemaining = 0
                countdownEndElapsedMs = 0L
                submitting = false
                typedEmail = emailValue
                Toast.makeText(
                    this@VitaBridgeCloudAuthActivity,
                    getString(R.string.vb_cloud_email_reset_done),
                    Toast.LENGTH_LONG,
                ).show()
                currentMode = Mode.LOGIN
                render()
                passwordField?.edit?.requestFocus()
            }.onFailure { err ->
                setSubmittingState(false, submitLabel)
                bannerView?.let {
                    VitaBridgeCloudAuthDialogs.showBanner(
                        it,
                        this@VitaBridgeCloudAuthActivity,
                        VitaBridgeCloudAuthDialogs.formatCloudError(this@VitaBridgeCloudAuthActivity, err),
                        isError = true,
                    )
                }
            }
        }
    }

    private fun promptAnonymousCreate() {
        val server = ensureValidServer() ?: return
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
            if (submitting) return@showTextInput true
            val label = getString(R.string.vb_cloud_email_login_action)
            setSubmittingState(true, label)
            activeRequestJob = lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val created = VitaBridgeCloudClient(server).register(
                            timezone = ZoneId.systemDefault().id,
                            deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                            inviteCode = invite.trim().takeIf { it.isNotEmpty() },
                        )
                        VitaBridgeCloudAuthDialogs.persistCloudSession(
                            applicationContext,
                            prefs,
                            secrets,
                            created,
                            enqueueOneTimeSync = enqueueOneTimeSync,
                        )
                        created
                    }
                }
                if (isFinishing || isDestroyed) return@launch
                res.onSuccess { created ->
                    finishAuthenticated(created, Mode.REGISTER)
                }.onFailure { err ->
                    setSubmittingState(false, label)
                    bannerView?.let {
                        VitaBridgeCloudAuthDialogs.showBanner(
                            it,
                            this@VitaBridgeCloudAuthActivity,
                            VitaBridgeCloudAuthDialogs.formatCloudError(this@VitaBridgeCloudAuthActivity, err),
                            isError = true,
                        )
                    }
                }
            }
            true
        }
    }

    private fun promptRecoveryLogin() {
        val server = ensureValidServer() ?: return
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
            if (submitting) return@showMultiTextInput true
            val label = getString(R.string.vb_cloud_email_login_action)
            setSubmittingState(true, label)
            activeRequestJob = lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val restored = VitaBridgeCloudClient(server).login(
                            accountId = values[0].trim(),
                            recoveryCode = values[1].trim(),
                            deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                        )
                        VitaBridgeCloudAuthDialogs.persistCloudSession(
                            applicationContext,
                            prefs,
                            secrets,
                            restored,
                            enqueueOneTimeSync = enqueueOneTimeSync,
                        )
                        restored
                    }
                }
                if (isFinishing || isDestroyed) return@launch
                res.onSuccess { restored ->
                    finishAuthenticated(restored, Mode.LOGIN)
                }.onFailure { err ->
                    setSubmittingState(false, label)
                    bannerView?.let {
                        VitaBridgeCloudAuthDialogs.showBanner(
                            it,
                            this@VitaBridgeCloudAuthActivity,
                            VitaBridgeCloudAuthDialogs.formatCloudError(this@VitaBridgeCloudAuthActivity, err),
                            isError = true,
                        )
                    }
                }
            }
            true
        }
    }

    private fun finishAuthenticated(session: CloudV1Session, mode: Mode) {
        val data = Intent().apply {
            putExtra(EXTRA_RESULT_AUTHENTICATED, true)
            putExtra(EXTRA_RESULT_MODE, mode.wire)
            if (!session.recoveryCode.isNullOrBlank()) {
                putExtra(EXTRA_RESULT_RECOVERY_ACCOUNT_ID, session.accountId)
                putExtra(EXTRA_RESULT_RECOVERY_CODE, session.recoveryCode)
            }
        }
        setResult(Activity.RESULT_OK, data)
        finish()
    }

    companion object {
        const val EXTRA_MODE = "vb_cloud_auth_mode"
        const val EXTRA_SERVER = "vb_cloud_auth_server"
        const val EXTRA_INITIAL_EMAIL = "vb_cloud_auth_initial_email"
        const val EXTRA_ENQUEUE_ONE_TIME_SYNC = "vb_cloud_auth_enqueue_sync"
        const val EXTRA_RESULT_AUTHENTICATED = "vb_cloud_auth_authenticated"
        const val EXTRA_RESULT_MODE = "vb_cloud_auth_result_mode"
        const val EXTRA_RESULT_RECOVERY_ACCOUNT_ID = "vb_cloud_auth_recovery_account_id"
        const val EXTRA_RESULT_RECOVERY_CODE = "vb_cloud_auth_recovery_code"

        internal const val EXTRA_CAP_EMAIL_ENABLED = "vb_cloud_auth_cap_email"
        internal const val EXTRA_CAP_ANON_ENABLED = "vb_cloud_auth_cap_anon"
        internal const val EXTRA_CAP_INVITE_REQUIRED = "vb_cloud_auth_cap_invite"
        internal const val EXTRA_CAP_PWD_MIN_LEN = "vb_cloud_auth_cap_pwd_min"
        internal const val EXTRA_CAP_CODE_LEN = "vb_cloud_auth_cap_code_len"
        internal const val EXTRA_PROBE_CAPABILITIES = "vb_cloud_auth_probe_caps"

        private const val STATE_MODE = "state_mode"
        private const val STATE_SERVER = "state_server"
        private const val STATE_EMAIL = "state_email"
        private const val STATE_INVITE_REQUIRED = "state_invite_required"
        private const val STATE_SERVER_EXPANDED = "state_server_expanded"
        private const val STATE_CAP_EMAIL = "state_cap_email"
        private const val STATE_CAP_ANON = "state_cap_anon"
        private const val STATE_CAP_INVITE = "state_cap_invite"
        private const val STATE_CAP_PWD_MIN = "state_cap_pwd_min"
        private const val STATE_CAP_CODE_LEN = "state_cap_code_len"
        private const val STATE_COUNTDOWN_END_MS = "state_countdown_end_ms"

        fun createIntent(
            context: Context,
            mode: Mode = Mode.REGISTER,
            server: String? = null,
            capabilities: CloudAuthCapabilities = CloudAuthCapabilities(),
            initialEmail: String = "",
            enqueueOneTimeSync: Boolean = true,
        ): Intent = Intent(context, VitaBridgeCloudAuthActivity::class.java).apply {
            putExtra(EXTRA_MODE, mode.wire)
            if (!server.isNullOrBlank()) putExtra(EXTRA_SERVER, server.trim())
            if (initialEmail.isNotBlank()) putExtra(EXTRA_INITIAL_EMAIL, initialEmail.trim())
            putExtra(EXTRA_ENQUEUE_ONE_TIME_SYNC, enqueueOneTimeSync)
            putExtra(EXTRA_CAP_EMAIL_ENABLED, capabilities.emailEnabled)
            putExtra(EXTRA_CAP_ANON_ENABLED, capabilities.anonymousEnabled)
            putExtra(EXTRA_CAP_INVITE_REQUIRED, capabilities.inviteCodeRequired)
            putExtra(EXTRA_CAP_PWD_MIN_LEN, capabilities.passwordMinLength)
            putExtra(EXTRA_CAP_CODE_LEN, capabilities.codeLength)
        }
    }
}
