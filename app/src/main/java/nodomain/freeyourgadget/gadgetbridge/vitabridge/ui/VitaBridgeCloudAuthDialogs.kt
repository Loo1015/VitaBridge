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
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.PersistableBundle
import android.text.InputFilter
import android.text.InputType
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.AssistantPromptTemplate
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudAuthCapabilities
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudCreateMcpTokenResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudMcpTokenItem
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudV1Session
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncWorker
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Shared Direction A modal flows for email OTP registration, email/password login,
 * password reset, and user-facing `/v1/auth/` error formatting.
 */
internal object VitaBridgeCloudAuthDialogs {

    private val KEY_DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val KEY_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

    fun copySensitiveToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText(label, text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
    }

    suspend fun persistCloudSession(
        appContext: Context,
        prefs: VitaBridgePrefs,
        secrets: VitaBridgeSecretStore,
        session: CloudV1Session,
        enqueueOneTimeSync: Boolean = true,
    ) {
        VitaBridgeSyncCoordinator.updateWebhookConfiguration {
            secrets.saveCloudV1Session(session)
            prefs.cloudServer = session.server
            prefs.cloudEnabled = true
            prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, null)
            prefs.clearSyncStatus(VitaBridgePrefs.SINK_CLOUD)
            prefs.clearCloudBackfillCheckpoint()
        }
        VitaBridgeScheduler.reschedulePeriodicSync(appContext)
        if (enqueueOneTimeSync) {
            VitaBridgeScheduler.triggerOneTimeSync(appContext, mode = VitaBridgeSyncWorker.MODE_CLOUD)
        }
        VitaBridgeHealthStore.notifyOutletsChanged(appContext)
    }

    fun formatCloudError(context: Context, error: Throwable): String {
        val api = error as? VitaBridgeCloudClient.ApiException
        if (api == null) {
            return if (error is java.io.IOException) {
                context.getString(R.string.vb_cloud_err_network_down)
            } else {
                context.getString(R.string.vb_cloud_operation_failed)
            }
        }
        return when (api.errorCode) {
            "invalid_invite_code" -> context.getString(R.string.vb_cloud_invite_rejected)
            "email_already_registered" -> context.getString(R.string.vb_cloud_err_email_exists)
            "invalid_or_expired_code" -> context.getString(R.string.vb_cloud_err_invalid_code)
            "code_too_many_attempts" -> context.getString(R.string.vb_cloud_err_code_locked)
            "code_cooldown" -> {
                val sec = api.retryAfterSeconds ?: 60
                context.getString(R.string.vb_cloud_err_code_cooldown, sec)
            }
            "mail_delivery_failed" -> context.getString(R.string.vb_cloud_err_mail_delivery)
            "mail_daily_quota_reached" -> context.getString(R.string.vb_cloud_err_mail_daily_quota)
            "registration_capacity_reached" -> context.getString(R.string.vb_cloud_err_capacity_reached)
            "cloud_maintenance" -> api.detail.takeIf { it.isNotBlank() && !it.startsWith("Cloud API HTTP") }
                ?: context.getString(R.string.vb_cloud_err_maintenance)
            "ingest_rate_limited" -> context.getString(R.string.vb_cloud_err_ingest_rate_limited)
            "account_storage_quota_exceeded" -> context.getString(R.string.vb_cloud_err_storage_quota)
            "email_domain_blocked" -> context.getString(R.string.vb_cloud_err_domain_blocked)
            "mcp_token_limit_reached" -> context.getString(R.string.vb_cloud_err_token_limit)
            "mcp_token_not_found" -> context.getString(R.string.vb_cloud_err_token_not_found)
            "weak_password" -> context.getString(R.string.vb_cloud_err_weak_password)
            "email_auth_disabled" -> context.getString(R.string.vb_cloud_err_email_disabled)
            "anonymous_auth_disabled" -> context.getString(R.string.vb_cloud_err_anon_disabled)
            "invalid_credentials" -> context.getString(R.string.vb_cloud_err_bad_credentials)
            else -> when {
                api.httpCode == 429 -> context.getString(R.string.vb_cloud_rate_limited)
                api.httpCode == 401 || api.httpCode == 403 -> context.getString(R.string.vb_cloud_auth_rejected)
                api.httpCode in 500..599 -> context.getString(R.string.vb_cloud_err_server_down)
                else -> context.getString(R.string.vb_cloud_http_error, api.httpCode)
            }
        }
    }

    fun showEmailRegister(
        activity: AppCompatActivity,
        server: String,
        capabilities: CloudAuthCapabilities,
        prefs: VitaBridgePrefs,
        secrets: VitaBridgeSecretStore,
        initialEmail: String = "",
        enqueueOneTimeSync: Boolean = true,
        onAuthenticated: (CloudV1Session) -> Unit,
    ) {
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val emailField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_email_label),
            hint = activity.getString(R.string.vb_cloud_email_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            initialText = initialEmail,
        )
        form.addView(emailField.root)

        var inviteRequired = capabilities.inviteCodeRequired
        val inviteField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_invite_label_required),
            hint = activity.getString(R.string.vb_cloud_invite_hint),
            inputType = InputType.TYPE_CLASS_TEXT,
            topMarginDp = 12,
        )
        inviteField.root.isVisible = inviteRequired
        form.addView(inviteField.root)

        val codeLen = capabilities.codeLength.coerceIn(4, 12)
        val otpRow = buildOtpRow(activity, server = server, codeLen = codeLen, topMarginDp = 12)
        form.addView(otpRow.root)

        val minPwd = capabilities.passwordMinLength.coerceAtLeast(8)
        val passwordField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_password_label),
            hint = activity.getString(R.string.vb_cloud_password_hint, minPwd),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            topMarginDp = 12,
        )
        form.addView(passwordField.root)

        val confirmField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_password_confirm_label),
            hint = activity.getString(R.string.vb_cloud_password_confirm_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            topMarginDp = 12,
        )
        form.addView(confirmField.root)

        val banner = buildBanner(activity)
        form.addView(banner)

        var sending = false
        var submitting = false
        var countdownJob: Job? = null
        var activeRequestJob: Job? = null

        fun startCooldown(seconds: Int) {
            countdownJob?.cancel()
            countdownJob = activity.lifecycleScope.launch {
                var remaining = seconds.coerceAtLeast(1)
                while (remaining > 0) {
                    otpRow.sendButton.isEnabled = false
                    otpRow.sendButton.alpha = VitaBridgeButtons.DISABLED_ALPHA
                    otpRow.sendButton.text = activity.getString(R.string.vb_cloud_code_resend_countdown, remaining)
                    delay(1000L)
                    remaining--
                }
                otpRow.sendButton.isEnabled = !submitting
                otpRow.sendButton.alpha = if (submitting) VitaBridgeButtons.DISABLED_ALPHA else 1f
                otpRow.sendButton.text = activity.getString(R.string.vb_cloud_code_send)
            }
        }

        otpRow.sendButton.setOnClickListener {
            if (sending || submitting) return@setOnClickListener
            val email = emailField.value.trim()
            if (!VitaBridgeCloudClient.isValidEmail(email)) {
                emailField.showError(activity.getString(R.string.vb_cloud_email_invalid))
                emailField.edit.requestFocus()
                return@setOnClickListener
            }
            val invite = inviteField.value.trim()
            if (inviteRequired && invite.isEmpty()) {
                inviteField.root.isVisible = true
                inviteField.showError(activity.getString(R.string.vb_cloud_invite_required))
                inviteField.edit.requestFocus()
                return@setOnClickListener
            }
            banner.isVisible = false
            sending = true
            otpRow.sendButton.isEnabled = false
            otpRow.sendButton.alpha = VitaBridgeButtons.DISABLED_ALPHA
            otpRow.sendButton.text = activity.getString(R.string.vb_cloud_code_sending)

            activeRequestJob = activity.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        VitaBridgeCloudClient(server).sendEmailCode(
                            email = email,
                            purpose = VitaBridgeCloudClient.PURPOSE_REGISTER,
                            inviteCode = invite.takeIf { it.isNotEmpty() },
                            locale = currentLocaleTag(activity),
                        )
                    }
                }
                sending = false
                if (activity.isFinishing || activity.isDestroyed) return@launch
                res.onSuccess { sent ->
                    val mins = (sent.expiresInSeconds / 60).coerceAtLeast(1)
                    showBanner(banner, activity, activity.getString(R.string.vb_cloud_code_sent_hint, mins), isError = false)
                    startCooldown(sent.cooldownSeconds)
                    otpRow.edit.requestFocus()
                }.onFailure { err ->
                    val api = err as? VitaBridgeCloudClient.ApiException
                    if (api?.errorCode == "invalid_invite_code") {
                        inviteRequired = true
                        inviteField.root.isVisible = true
                        inviteField.showError(activity.getString(R.string.vb_cloud_invite_rejected))
                        inviteField.edit.requestFocus()
                    }
                    showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                    if (api?.errorCode == "code_cooldown" && (api.retryAfterSeconds ?: 0) > 0) {
                        startCooldown(api.retryAfterSeconds!!)
                    } else {
                        otpRow.sendButton.isEnabled = !submitting
                        otpRow.sendButton.alpha = 1f
                        otpRow.sendButton.text = activity.getString(R.string.vb_cloud_code_send)
                    }
                }
            }
        }

        val dialog = VitaBridgeDialogs.showCustomForm(
            context = activity,
            title = activity.getString(R.string.vb_cloud_email_register_title),
            subtitle = activity.getString(R.string.vb_cloud_email_register_dialog_subtitle),
            bodyView = form,
            positiveLabel = activity.getString(R.string.vb_cloud_email_register_submit),
        ) { dlg, positiveBtn ->
            if (submitting) return@showCustomForm
            val email = emailField.value.trim()
            val invite = inviteField.value.trim()
            val code = otpRow.value.trim()
            val password = passwordField.value
            val confirm = confirmField.value

            var firstBad: EditText? = null
            if (!VitaBridgeCloudClient.isValidEmail(email)) {
                emailField.showError(activity.getString(R.string.vb_cloud_email_invalid))
                firstBad = firstBad ?: emailField.edit
            }
            if (inviteRequired && invite.isEmpty()) {
                inviteField.root.isVisible = true
                inviteField.showError(activity.getString(R.string.vb_cloud_invite_required))
                firstBad = firstBad ?: inviteField.edit
            }
            if (code.length != codeLen || !code.all { it.isDigit() }) {
                otpRow.showError(activity.getString(R.string.vb_cloud_code_invalid, codeLen))
                firstBad = firstBad ?: otpRow.edit
            }
            if (password.length < minPwd) {
                passwordField.showError(activity.getString(R.string.vb_cloud_password_too_short, minPwd))
                firstBad = firstBad ?: passwordField.edit
            }
            if (confirm != password) {
                confirmField.showError(activity.getString(R.string.vb_cloud_password_mismatch))
                firstBad = firstBad ?: confirmField.edit
            }
            if (firstBad != null) {
                firstBad.requestFocus()
                return@showCustomForm
            }

            banner.isVisible = false
            submitting = true
            positiveBtn.isEnabled = false
            positiveBtn.alpha = VitaBridgeButtons.DISABLED_ALPHA
            positiveBtn.text = activity.getString(R.string.vb_cloud_submitting)

            activeRequestJob = activity.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val created = VitaBridgeCloudClient(server).registerWithEmail(
                            email = email,
                            code = code,
                            password = password,
                            timezone = ZoneId.systemDefault().id,
                            deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                            inviteCode = invite.takeIf { it.isNotEmpty() },
                        )
                        persistCloudSession(
                            activity.applicationContext,
                            prefs,
                            secrets,
                            created,
                            enqueueOneTimeSync = enqueueOneTimeSync,
                        )
                        created
                    }
                }
                submitting = false
                if (activity.isFinishing || activity.isDestroyed) return@launch
                res.onSuccess { session ->
                    countdownJob?.cancel()
                    dlg.dismiss()
                    Toast.makeText(activity, activity.getString(R.string.vb_cloud_email_register_done), Toast.LENGTH_LONG).show()
                    onAuthenticated(session)
                }.onFailure { err ->
                    val api = err as? VitaBridgeCloudClient.ApiException
                    if (api?.errorCode == "invalid_invite_code") {
                        inviteRequired = true
                        inviteField.root.isVisible = true
                        inviteField.showError(activity.getString(R.string.vb_cloud_invite_rejected))
                        inviteField.edit.requestFocus()
                    }
                    positiveBtn.isEnabled = true
                    positiveBtn.alpha = 1f
                    positiveBtn.text = activity.getString(R.string.vb_cloud_email_register_submit)
                    showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                }
            }
        }
        dialog.setOnDismissListener {
            countdownJob?.cancel()
            activeRequestJob?.cancel()
        }
        emailField.edit.requestFocus()
    }

    fun showEmailLogin(
        activity: AppCompatActivity,
        server: String,
        capabilities: CloudAuthCapabilities,
        prefs: VitaBridgePrefs,
        secrets: VitaBridgeSecretStore,
        initialEmail: String = "",
        enqueueOneTimeSync: Boolean = true,
        onAuthenticated: (CloudV1Session) -> Unit,
    ) {
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val emailField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_email_label),
            hint = activity.getString(R.string.vb_cloud_email_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            initialText = initialEmail,
        )
        form.addView(emailField.root)

        val passwordField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_password_label),
            hint = activity.getString(R.string.vb_cloud_password_login_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            topMarginDp = 12,
        )
        form.addView(passwordField.root)

        val forgotLink = TextView(activity).apply {
            text = activity.getString(R.string.vb_cloud_email_reset_action)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.vb_teal_ink))
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minimumHeight = dp(activity, 40)
            setPadding(dp(activity, 4), dp(activity, 6), dp(activity, 4), dp(activity, 2))
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                gravity = Gravity.END
                topMargin = dp(activity, 4)
            }
        }
        form.addView(forgotLink)

        val banner = buildBanner(activity)
        form.addView(banner)

        var submitting = false
        var activeRequestJob: Job? = null

        val dialog = VitaBridgeDialogs.showCustomForm(
            context = activity,
            title = activity.getString(R.string.vb_cloud_email_login_title),
            subtitle = activity.getString(R.string.vb_cloud_email_login_subtitle),
            bodyView = form,
            positiveLabel = activity.getString(R.string.vb_cloud_email_login_action),
        ) { dlg, positiveBtn ->
            if (submitting) return@showCustomForm
            val email = emailField.value.trim()
            val password = passwordField.value
            if (!VitaBridgeCloudClient.isValidEmail(email)) {
                emailField.showError(activity.getString(R.string.vb_cloud_email_invalid))
                emailField.edit.requestFocus()
                return@showCustomForm
            }
            if (password.isEmpty()) {
                passwordField.showError(activity.getString(R.string.vb_cloud_password_required))
                passwordField.edit.requestFocus()
                return@showCustomForm
            }

            banner.isVisible = false
            submitting = true
            positiveBtn.isEnabled = false
            positiveBtn.alpha = VitaBridgeButtons.DISABLED_ALPHA
            positiveBtn.text = activity.getString(R.string.vb_cloud_submitting)

            activeRequestJob = activity.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val session = VitaBridgeCloudClient(server).loginWithEmail(
                            email = email,
                            password = password,
                            deviceLabel = Build.MODEL.orEmpty().ifBlank { "Android" },
                        )
                        persistCloudSession(
                            activity.applicationContext,
                            prefs,
                            secrets,
                            session,
                            enqueueOneTimeSync = enqueueOneTimeSync,
                        )
                        session
                    }
                }
                submitting = false
                if (activity.isFinishing || activity.isDestroyed) return@launch
                res.onSuccess { session ->
                    dlg.dismiss()
                    Toast.makeText(activity, activity.getString(R.string.vb_cloud_email_login_done), Toast.LENGTH_SHORT).show()
                    onAuthenticated(session)
                }.onFailure { err ->
                    positiveBtn.isEnabled = true
                    positiveBtn.alpha = 1f
                    positiveBtn.text = activity.getString(R.string.vb_cloud_email_login_action)
                    showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                }
            }
        }
        forgotLink.setOnClickListener {
            if (submitting) return@setOnClickListener
            val typedEmail = emailField.value.trim()
            dialog.dismiss()
            showResetPassword(
                activity = activity,
                server = server,
                capabilities = capabilities,
                prefs = prefs,
                secrets = secrets,
                initialEmail = typedEmail,
                onAuthenticated = onAuthenticated,
            )
        }
        dialog.setOnDismissListener { activeRequestJob?.cancel() }
        if (initialEmail.isBlank()) emailField.edit.requestFocus() else passwordField.edit.requestFocus()
    }

    fun showResetPassword(
        activity: AppCompatActivity,
        server: String,
        capabilities: CloudAuthCapabilities,
        prefs: VitaBridgePrefs,
        secrets: VitaBridgeSecretStore,
        initialEmail: String = "",
        onAuthenticated: (CloudV1Session) -> Unit,
    ) {
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val emailField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_email_label),
            hint = activity.getString(R.string.vb_cloud_email_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            initialText = initialEmail,
        )
        form.addView(emailField.root)

        val codeLen = capabilities.codeLength.coerceIn(4, 12)
        val otpRow = buildOtpRow(activity, server = server, codeLen = codeLen, topMarginDp = 12)
        form.addView(otpRow.root)

        val minPwd = capabilities.passwordMinLength.coerceAtLeast(8)
        val newPwdField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_password_new_label),
            hint = activity.getString(R.string.vb_cloud_password_hint, minPwd),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            topMarginDp = 12,
        )
        form.addView(newPwdField.root)

        val confirmField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_password_confirm_label),
            hint = activity.getString(R.string.vb_cloud_password_confirm_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            topMarginDp = 12,
        )
        form.addView(confirmField.root)

        val banner = buildBanner(activity)
        form.addView(banner)

        var sending = false
        var submitting = false
        var countdownJob: Job? = null
        var activeRequestJob: Job? = null

        fun startCooldown(seconds: Int) {
            countdownJob?.cancel()
            countdownJob = activity.lifecycleScope.launch {
                var remaining = seconds.coerceAtLeast(1)
                while (remaining > 0) {
                    otpRow.sendButton.isEnabled = false
                    otpRow.sendButton.alpha = VitaBridgeButtons.DISABLED_ALPHA
                    otpRow.sendButton.text = activity.getString(R.string.vb_cloud_code_resend_countdown, remaining)
                    delay(1000L)
                    remaining--
                }
                otpRow.sendButton.isEnabled = !submitting
                otpRow.sendButton.alpha = if (submitting) VitaBridgeButtons.DISABLED_ALPHA else 1f
                otpRow.sendButton.text = activity.getString(R.string.vb_cloud_code_send)
            }
        }

        otpRow.sendButton.setOnClickListener {
            if (sending || submitting) return@setOnClickListener
            val email = emailField.value.trim()
            if (!VitaBridgeCloudClient.isValidEmail(email)) {
                emailField.showError(activity.getString(R.string.vb_cloud_email_invalid))
                emailField.edit.requestFocus()
                return@setOnClickListener
            }
            banner.isVisible = false
            sending = true
            otpRow.sendButton.isEnabled = false
            otpRow.sendButton.alpha = VitaBridgeButtons.DISABLED_ALPHA
            otpRow.sendButton.text = activity.getString(R.string.vb_cloud_code_sending)

            activeRequestJob = activity.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        VitaBridgeCloudClient(server).sendEmailCode(
                            email = email,
                            purpose = VitaBridgeCloudClient.PURPOSE_RESET_PASSWORD,
                            locale = currentLocaleTag(activity),
                        )
                    }
                }
                sending = false
                if (activity.isFinishing || activity.isDestroyed) return@launch
                res.onSuccess { sent ->
                    val mins = (sent.expiresInSeconds / 60).coerceAtLeast(1)
                    showBanner(banner, activity, activity.getString(R.string.vb_cloud_code_sent_reset_hint, mins), isError = false)
                    startCooldown(sent.cooldownSeconds)
                    otpRow.edit.requestFocus()
                }.onFailure { err ->
                    val api = err as? VitaBridgeCloudClient.ApiException
                    showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                    if (api?.errorCode == "code_cooldown" && (api.retryAfterSeconds ?: 0) > 0) {
                        startCooldown(api.retryAfterSeconds!!)
                    } else {
                        otpRow.sendButton.isEnabled = !submitting
                        otpRow.sendButton.alpha = 1f
                        otpRow.sendButton.text = activity.getString(R.string.vb_cloud_code_send)
                    }
                }
            }
        }

        val dialog = VitaBridgeDialogs.showCustomForm(
            context = activity,
            title = activity.getString(R.string.vb_cloud_email_reset_title),
            subtitle = activity.getString(R.string.vb_cloud_email_reset_subtitle),
            bodyView = form,
            positiveLabel = activity.getString(R.string.vb_cloud_email_reset_submit),
        ) { dlg, positiveBtn ->
            if (submitting) return@showCustomForm
            val email = emailField.value.trim()
            val code = otpRow.value.trim()
            val newPwd = newPwdField.value
            val confirm = confirmField.value

            var firstBad: EditText? = null
            if (!VitaBridgeCloudClient.isValidEmail(email)) {
                emailField.showError(activity.getString(R.string.vb_cloud_email_invalid))
                firstBad = firstBad ?: emailField.edit
            }
            if (code.length != codeLen || !code.all { it.isDigit() }) {
                otpRow.showError(activity.getString(R.string.vb_cloud_code_invalid, codeLen))
                firstBad = firstBad ?: otpRow.edit
            }
            if (newPwd.length < minPwd) {
                newPwdField.showError(activity.getString(R.string.vb_cloud_password_too_short, minPwd))
                firstBad = firstBad ?: newPwdField.edit
            }
            if (confirm != newPwd) {
                confirmField.showError(activity.getString(R.string.vb_cloud_password_mismatch))
                firstBad = firstBad ?: confirmField.edit
            }
            if (firstBad != null) {
                firstBad.requestFocus()
                return@showCustomForm
            }

            banner.isVisible = false
            submitting = true
            positiveBtn.isEnabled = false
            positiveBtn.alpha = VitaBridgeButtons.DISABLED_ALPHA
            positiveBtn.text = activity.getString(R.string.vb_cloud_submitting)

            activeRequestJob = activity.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        VitaBridgeCloudClient(server).resetPasswordWithEmail(
                            email = email,
                            code = code,
                            newPassword = newPwd,
                        )
                    }
                }
                submitting = false
                if (activity.isFinishing || activity.isDestroyed) return@launch
                res.onSuccess {
                    countdownJob?.cancel()
                    dlg.dismiss()
                    Toast.makeText(activity, activity.getString(R.string.vb_cloud_email_reset_done), Toast.LENGTH_LONG).show()
                    showEmailLogin(
                        activity = activity,
                        server = server,
                        capabilities = capabilities,
                        prefs = prefs,
                        secrets = secrets,
                        initialEmail = email,
                        onAuthenticated = onAuthenticated,
                    )
                }.onFailure { err ->
                    positiveBtn.isEnabled = true
                    positiveBtn.alpha = 1f
                    positiveBtn.text = activity.getString(R.string.vb_cloud_email_reset_submit)
                    showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                }
            }
        }
        dialog.setOnDismissListener {
            countdownJob?.cancel()
            activeRequestJob?.cancel()
        }
        if (initialEmail.isBlank()) emailField.edit.requestFocus() else otpRow.edit.requestFocus()
    }

    suspend fun fetchCapabilitiesQuietly(server: String): CloudAuthCapabilities? {
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) return null
        return withContext(Dispatchers.IO) {
            try {
                VitaBridgeCloudClient(server).getAuthCapabilities()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        }
    }

    internal class SimpleField(
        val root: LinearLayout,
        val edit: AppCompatEditText,
        private val box: View,
        private val errorView: TextView,
        val passwordToggle: AppCompatImageButton? = null,
    ) {
        val value: String get() = edit.text?.toString().orEmpty()

        fun showError(msg: String?) {
            errorView.text = msg.orEmpty()
            errorView.isVisible = !msg.isNullOrEmpty()
            box.setBackgroundResource(
                if (msg.isNullOrEmpty()) R.drawable.vb_bg_input_field else R.drawable.vb_bg_input_field_error,
            )
        }
    }

    internal class OtpRowField(
        val root: LinearLayout,
        val edit: AppCompatEditText,
        val sendButton: android.widget.Button,
        val spamHintView: TextView,
        private val box: View,
        private val errorView: TextView,
    ) {
        val value: String get() = edit.text?.toString().orEmpty()

        fun showError(msg: String?) {
            errorView.text = msg.orEmpty()
            errorView.isVisible = !msg.isNullOrEmpty()
            box.setBackgroundResource(
                if (msg.isNullOrEmpty()) R.drawable.vb_bg_input_field else R.drawable.vb_bg_input_field_error,
            )
        }
    }

    internal fun isPasswordInputType(inputType: Int): Boolean {
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return (klass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            )) || (klass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    internal fun buildInput(
        context: Context,
        label: String,
        hint: String,
        inputType: Int,
        initialText: String = "",
        topMarginDp: Int = 0,
        imeOptions: Int = EditorInfo.IME_ACTION_NEXT,
    ): SimpleField {
        val isPassword = isPasswordInputType(inputType)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setAddStatesFromChildren(true)
            setBackgroundResource(R.drawable.vb_bg_input_field)
        }
        val edit = AppCompatEditText(context).apply {
            this.hint = hint
            this.inputType = inputType
            // Use maxLines = 1 instead of isSingleLine = true: TextView.setSingleLine(true)
            // replaces PasswordTransformationMethod with SingleLineTransformationMethod (plaintext!).
            maxLines = 1
            setHorizontallyScrolling(true)
            this.imeOptions = imeOptions
            if (isPassword) {
                transformationMethod = PasswordTransformationMethod.getInstance()
            }
            setTextColor(color(context, R.color.vb_ink))
            setHintTextColor(color(context, R.color.vb_ink3))
            background = null
            textSize = 15f
            minimumHeight = dp(context, 48)
            setPadding(dp(context, 12), dp(context, 8), dp(context, if (isPassword) 4 else 12), dp(context, 8))
            setText(initialText)
            setSelection(text?.length ?: 0)
        }
        val toggleBtn = if (isPassword) {
            box.addView(edit, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            var passwordVisible = false
            AppCompatImageButton(context).apply {
                val touchPx = dp(context, 48)
                val iconPad = dp(context, 12)
                layoutParams = LinearLayout.LayoutParams(touchPx, touchPx)
                minimumWidth = touchPx
                minimumHeight = touchPx
                setPadding(iconPad, iconPad, iconPad, iconPad)
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = null
                setImageResource(R.drawable.ic_vb_eye)
                setColorFilter(color(context, R.color.vb_ink2))
                contentDescription = context.getString(R.string.vb_cloud_password_show)
                VitaBridgeUiMode.applyRippleForeground(this, 22)
                setOnClickListener {
                    passwordVisible = !passwordVisible
                    val selStart = edit.selectionStart
                    val selEnd = edit.selectionEnd
                    edit.transformationMethod = if (passwordVisible) {
                        HideReturnsTransformationMethod.getInstance()
                    } else {
                        PasswordTransformationMethod.getInstance()
                    }
                    val len = edit.text?.length ?: 0
                    if (selStart >= 0 && selEnd >= 0) {
                        edit.setSelection(selStart.coerceAtMost(len), selEnd.coerceAtMost(len))
                    }
                    setImageResource(if (passwordVisible) R.drawable.ic_vb_eye_off else R.drawable.ic_vb_eye)
                    contentDescription = context.getString(
                        if (passwordVisible) R.string.vb_cloud_password_hide else R.string.vb_cloud_password_show,
                    )
                }
            }.also { box.addView(it) }
        } else {
            box.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            null
        }

        val error = TextView(context).apply {
            textSize = 12f
            setTextColor(color(context, R.color.vb_coral))
            isVisible = false
            setPadding(dp(context, 2), dp(context, 4), 0, 0)
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (topMarginDp > 0) topMargin = dp(context, topMarginDp)
            }
            addView(fieldLabel(context, label))
            addView(box, MATCH_PARENT, WRAP_CONTENT)
            addView(error, MATCH_PARENT, WRAP_CONTENT)
        }
        val field = SimpleField(root, edit, box, error, toggleBtn)
        edit.doAfterTextChanged { field.showError(null) }
        return field
    }

    internal fun buildAmberStatusBanner(
        context: Context,
        title: String,
        body: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        horizontalMarginDp: Int = 14,
        topMarginDp: Int = 14,
        bottomMarginDp: Int = 4,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.vb_bg_box_amber_tint_r12)
        setPadding(dp(context, 14), dp(context, 11), dp(context, 14), dp(context, 11))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = dp(context, horizontalMarginDp)
            marginEnd = dp(context, horizontalMarginDp)
            topMargin = dp(context, topMarginDp)
            bottomMargin = dp(context, bottomMarginDp)
        }
        addView(TextView(context).apply {
            text = title
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(context, R.color.vb_amber_ink))
        })
        addView(TextView(context).apply {
            text = body
            textSize = 12f
            setTextColor(color(context, R.color.vb_ink2))
            setLineSpacing(dp(context, 2).toFloat(), 1f)
            setPadding(0, dp(context, 4), 0, 0)
        })
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            addView(
                VitaBridgeButtons.full(
                    context,
                    actionLabel,
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                ) { onAction() }.apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(context, 8)
                    }
                },
            )
        }
    }

    fun showWaitlistDialog(activity: AppCompatActivity, server: String) {
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val emailField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_email_label),
            hint = activity.getString(R.string.vb_cloud_email_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        )
        form.addView(emailField.root)
        val banner = buildBanner(activity)
        form.addView(banner)

        var submitting = false
        var activeJob: Job? = null
        val dialog = VitaBridgeDialogs.showCustomForm(
            context = activity,
            title = activity.getString(R.string.vb_cloud_waitlist_dialog_title),
            subtitle = activity.getString(R.string.vb_cloud_waitlist_dialog_subtitle),
            bodyView = form,
            positiveLabel = activity.getString(R.string.vb_cloud_waitlist_submit),
        ) { dlg, positiveBtn ->
            if (submitting) return@showCustomForm
            val email = emailField.value.trim()
            if (!VitaBridgeCloudClient.isValidEmail(email)) {
                emailField.showError(activity.getString(R.string.vb_cloud_email_invalid))
                emailField.edit.requestFocus()
                return@showCustomForm
            }
            banner.isVisible = false
            submitting = true
            positiveBtn.isEnabled = false
            positiveBtn.alpha = VitaBridgeButtons.DISABLED_ALPHA
            positiveBtn.text = activity.getString(R.string.vb_cloud_submitting)

            activeJob = activity.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        VitaBridgeCloudClient(server).joinWaitlist(email, currentLocaleTag(activity))
                    }
                }
                submitting = false
                if (activity.isFinishing || activity.isDestroyed) return@launch
                res.onSuccess { already ->
                    dlg.dismiss()
                    Toast.makeText(
                        activity,
                        activity.getString(if (already) R.string.vb_cloud_waitlist_already else R.string.vb_cloud_waitlist_ok),
                        Toast.LENGTH_LONG,
                    ).show()
                }.onFailure { err ->
                    positiveBtn.isEnabled = true
                    positiveBtn.alpha = 1f
                    positiveBtn.text = activity.getString(R.string.vb_cloud_waitlist_submit)
                    showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                }
            }
        }
        dialog.setOnDismissListener { activeJob?.cancel() }
        emailField.edit.requestFocus()
    }

    internal fun buildBetaPerkBanner(
        context: Context,
        horizontalMarginDp: Int = 14,
        topMarginDp: Int = 14,
        bottomMarginDp: Int = 4,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.vb_bg_box_teal_tint_r12)
        setPadding(dp(context, 14), dp(context, 11), dp(context, 14), dp(context, 11))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            marginStart = dp(context, horizontalMarginDp)
            marginEnd = dp(context, horizontalMarginDp)
            topMargin = dp(context, topMarginDp)
            bottomMargin = dp(context, bottomMarginDp)
        }
        addView(TextView(context).apply {
            text = context.getString(R.string.vb_cloud_beta_perk_title)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(context, R.color.vb_teal_ink))
        })
        addView(TextView(context).apply {
            text = context.getString(R.string.vb_cloud_beta_perk_body)
            textSize = 12f
            setTextColor(color(context, R.color.vb_ink2))
            setLineSpacing(dp(context, 2).toFloat(), 1f)
            setPadding(0, dp(context, 4), 0, 0)
        })
    }

    internal fun buildSecurityNoticeSection(
        context: Context,
        retentionDays: Int,
        horizontalMarginDp: Int = 14,
        topMarginDp: Int = 8,
        bottomMarginDp: Int = 12,
    ): LinearLayout {
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                marginStart = dp(context, horizontalMarginDp)
                marginEnd = dp(context, horizontalMarginDp)
                topMargin = dp(context, topMarginDp)
                bottomMargin = dp(context, bottomMarginDp)
            }
        }
        // Horizontal dashed divider: software layer ensures dashWidth/dashGap render on HW-accelerated canvases.
        wrap.addView(View(context).apply {
            setBackgroundResource(R.drawable.vb_divider_dashed)
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(context, 2)).apply {
                bottomMargin = dp(context, 10)
            }
        })
        val bullets = listOf(
            context.getString(R.string.vb_cloud_privacy_bullet_1, retentionDays),
            context.getString(R.string.vb_cloud_privacy_bullet_2, retentionDays),
            context.getString(R.string.vb_cloud_privacy_bullet_3),
        )
        bullets.forEachIndexed { idx, line ->
            wrap.addView(TextView(context).apply {
                text = line
                textSize = 12f
                setTextColor(color(context, R.color.vb_ink3))
                setLineSpacing(dp(context, 2).toFloat(), 1f)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = dp(context, 4)
                }
            })
        }
        return wrap
    }

    fun showPromptPreviewDialog(
        activity: AppCompatActivity,
        template: AssistantPromptTemplate,
        serverBaseUrl: String,
        mcpToken: String,
        retentionDays: Int,
    ) {
        val text = VitaBridgeCloudClient.buildAssistantPrompt(
            context = activity,
            template = template,
            serverBaseUrl = serverBaseUrl,
            mcpToken = mcpToken,
            retentionDays = retentionDays,
        )
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        box.addView(TextView(activity).apply {
            this.text = text
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(color(activity, R.color.vb_ink))
            setBackgroundResource(R.drawable.vb_bg_box_sunk_r12)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
            setLineSpacing(dp(activity, 2).toFloat(), 1f)
            setTextIsSelectable(true)
        })
        VitaBridgeDialogs.showCustomForm(
            context = activity,
            title = activity.getString(R.string.vb_cloud_preview_dialog_title),
            bodyView = box,
            positiveLabel = activity.getString(R.string.vb_cloud_copy_selected_format),
            negativeLabel = activity.getString(R.string.vb_cloud_keys_close),
        ) { dlg, _ ->
            copySensitiveToClipboard(activity, "VitaBridge AI Connect", text)
            Toast.makeText(activity, activity.getString(R.string.vb_cloud_copy_connect_ok), Toast.LENGTH_LONG).show()
            dlg.dismiss()
        }
    }

    fun showCreateApiKeyDialog(
        activity: AppCompatActivity,
        session: CloudV1Session,
        secrets: VitaBridgeSecretStore,
        forImmediateCopy: Boolean = false,
        copyTemplate: AssistantPromptTemplate = AssistantPromptTemplate.UNIVERSAL,
        onCreated: (CloudCreateMcpTokenResult) -> Unit,
    ) {
        val form = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val labelField = buildInput(
            activity,
            label = activity.getString(R.string.vb_cloud_keys_create_title),
            hint = activity.getString(R.string.vb_cloud_keys_label_hint),
            inputType = InputType.TYPE_CLASS_TEXT,
            initialText = if (forImmediateCopy) Build.MODEL.orEmpty().trim().ifEmpty {
                activity.getString(R.string.vb_cloud_keys_default_label)
            } else "",
        )
        form.addView(labelField.root)
        val banner = buildBanner(activity)
        form.addView(banner)

        var submitting = false
        var activeJob: Job? = null
        val dialog = VitaBridgeDialogs.showCustomForm(
            context = activity,
            title = activity.getString(R.string.vb_cloud_keys_create_title),
            subtitle = activity.getString(
                if (forImmediateCopy) R.string.vb_cloud_keys_create_for_copy_subtitle
                else R.string.vb_cloud_keys_create_subtitle,
            ),
            bodyView = form,
            positiveLabel = activity.getString(
                if (forImmediateCopy) R.string.vb_cloud_keys_create_and_copy_action
                else R.string.vb_cloud_keys_create_action,
            ),
        ) { dlg, positiveBtn ->
            if (submitting) return@showCustomForm
            val chosenLabel = labelField.value.trim().ifEmpty {
                activity.getString(R.string.vb_cloud_keys_default_label)
            }
            banner.isVisible = false
            submitting = true
            positiveBtn.isEnabled = false
            positiveBtn.alpha = VitaBridgeButtons.DISABLED_ALPHA
            positiveBtn.text = activity.getString(R.string.vb_cloud_submitting)

            activeJob = activity.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val client = VitaBridgeCloudClient(session.server)
                        val created = client.executeWithAutoRefresh(secrets) { access ->
                            client.createMcpToken(access, chosenLabel)
                        }
                        secrets.saveLocalMcpKey(
                            id = created.id,
                            label = created.label,
                            mcpToken = created.mcpToken,
                            mcpTokenPrefix = created.mcpTokenPrefix,
                            makeDefault = true,
                        )
                        created
                    }
                }
                submitting = false
                if (activity.isFinishing || activity.isDestroyed) return@launch
                res.onSuccess { created ->
                    dlg.dismiss()
                    if (forImmediateCopy) {
                        val prompt = VitaBridgeCloudClient.buildAssistantPrompt(
                            context = activity,
                            template = copyTemplate,
                            serverBaseUrl = session.server,
                            mcpToken = created.mcpToken,
                            retentionDays = session.retentionDays,
                        )
                        copySensitiveToClipboard(activity, "VitaBridge AI Connect", prompt)
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.vb_cloud_copy_connect_ok_labeled, created.label),
                            Toast.LENGTH_LONG,
                        ).show()
                    } else {
                        showCreatedKeyDialog(activity, session, created)
                    }
                    onCreated(created)
                }.onFailure { err ->
                    positiveBtn.isEnabled = true
                    positiveBtn.alpha = 1f
                    positiveBtn.text = activity.getString(
                        if (forImmediateCopy) R.string.vb_cloud_keys_create_and_copy_action
                        else R.string.vb_cloud_keys_create_action,
                    )
                    showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                }
            }
        }
        dialog.setOnDismissListener { activeJob?.cancel() }
        labelField.edit.requestFocus()
    }

    fun showCreatedKeyDialog(
        activity: AppCompatActivity,
        session: CloudV1Session,
        created: CloudCreateMcpTokenResult,
    ) {
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        box.addView(TextView(activity).apply {
            text = created.mcpToken
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(color(activity, R.color.vb_ink))
            setBackgroundResource(R.drawable.vb_bg_box_sunk_r12)
            setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10))
            setTextIsSelectable(true)
        })

        val copyPromptBtn = VitaBridgeButtons.full(
            activity,
            activity.getString(R.string.vb_cloud_copy_connect),
            tone = VitaBridgeButtons.Tone.PRIMARY,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(activity, 12)
            }
            setOnClickListener {
                val prompt = VitaBridgeCloudClient.buildAssistantPrompt(
                    context = activity,
                    template = AssistantPromptTemplate.UNIVERSAL,
                    serverBaseUrl = session.server,
                    mcpToken = created.mcpToken,
                    retentionDays = session.retentionDays,
                )
                copySensitiveToClipboard(activity, "VitaBridge AI Connect", prompt)
                Toast.makeText(activity, activity.getString(R.string.vb_cloud_copy_connect_ok), Toast.LENGTH_LONG).show()
            }
        }
        box.addView(copyPromptBtn)

        val secondaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(activity, 8)
            }
        }
        val copyJsonBtn = VitaBridgeButtons.full(
            activity,
            activity.getString(R.string.vb_cloud_tpl_mcp),
            tone = VitaBridgeButtons.Tone.SECONDARY,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginEnd = dp(activity, 6)
            }
            setOnClickListener {
                val json = VitaBridgeCloudClient.buildAssistantPrompt(
                    context = activity,
                    template = AssistantPromptTemplate.MCP_JSON,
                    serverBaseUrl = session.server,
                    mcpToken = created.mcpToken,
                    retentionDays = session.retentionDays,
                )
                copySensitiveToClipboard(activity, "VitaBridge MCP JSON", json)
                Toast.makeText(activity, activity.getString(R.string.vb_cloud_copy_connect_ok), Toast.LENGTH_SHORT).show()
            }
        }
        val copyRawBtn = VitaBridgeButtons.full(
            activity,
            activity.getString(R.string.vb_cloud_copy_token_only),
            tone = VitaBridgeButtons.Tone.SECONDARY,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginStart = dp(activity, 6)
            }
            setOnClickListener {
                copySensitiveToClipboard(activity, "VitaBridge API Key", created.mcpToken)
                Toast.makeText(activity, activity.getString(R.string.vb_cloud_copy_token_ok), Toast.LENGTH_SHORT).show()
            }
        }
        secondaryRow.addView(copyJsonBtn)
        secondaryRow.addView(copyRawBtn)
        box.addView(secondaryRow)

        VitaBridgeDialogs.showCustomForm(
            context = activity,
            title = activity.getString(R.string.vb_cloud_keys_created_title, created.label),
            subtitle = activity.getString(R.string.vb_cloud_keys_created_subtitle),
            bodyView = box,
            positiveLabel = activity.getString(R.string.vb_cloud_keys_close),
            negativeLabel = null,
        ) { dlg, _ -> dlg.dismiss() }
    }

    fun showApiKeyManager(
        activity: AppCompatActivity,
        session: CloudV1Session,
        secrets: VitaBridgeSecretStore,
        copyTemplate: AssistantPromptTemplate = AssistantPromptTemplate.UNIVERSAL,
        onChanged: () -> Unit,
    ) {
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val countLabel = TextView(activity).apply {
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(activity, R.color.vb_ink2))
            text = activity.getString(R.string.vb_cloud_keys_loading)
            setPadding(dp(activity, 2), 0, dp(activity, 2), dp(activity, 8))
        }
        root.addView(countLabel)

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)

        val banner = buildBanner(activity)
        root.addView(banner)

        var activeJob: Job? = null
        var mutating = false
        var currentTokens: List<CloudMcpTokenItem> = emptyList()
        var currentMaxTokens: Int = 10

        fun formatIsoDate(raw: String?): String {
            if (raw.isNullOrBlank()) return "—"
            return runCatching {
                KEY_DATE_FMT.format(Instant.parse(raw).atZone(ZoneId.systemDefault()))
            }.getOrDefault(raw.take(10))
        }

        fun formatIsoTime(raw: String?): String {
            if (raw.isNullOrBlank()) return "—"
            return runCatching {
                KEY_TIME_FMT.format(Instant.parse(raw).atZone(ZoneId.systemDefault()))
            }.getOrDefault(raw.take(16))
        }

        lateinit var reload: () -> Unit
        lateinit var renderTokens: (List<CloudMcpTokenItem>, Int) -> Unit

        fun confirmRevoke(item: CloudMcpTokenItem) {
            VitaBridgeDialogs.showConfirm(
                activity,
                title = activity.getString(R.string.vb_cloud_keys_revoke_confirm_title, item.label),
                message = activity.getString(R.string.vb_cloud_keys_revoke_confirm_message, item.tokenPrefix),
                positiveLabel = activity.getString(R.string.vb_cloud_keys_revoke_action),
                destructive = true,
            ) {
                if (mutating) return@showConfirm
                mutating = true
                banner.isVisible = false
                activeJob = activity.lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val client = VitaBridgeCloudClient(session.server)
                            client.executeWithAutoRefresh(secrets) { access ->
                                client.revokeMcpToken(access, item.id)
                            }
                            secrets.removeLocalMcpKey(item.id, item.tokenPrefix)
                        }
                    }
                    mutating = false
                    if (activity.isFinishing || activity.isDestroyed) return@launch
                    res.onSuccess {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.vb_cloud_keys_revoked_ok, item.label),
                            Toast.LENGTH_SHORT,
                        ).show()
                        onChanged()
                        reload()
                    }.onFailure { err ->
                        showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                    }
                }
            }
        }

        renderTokens = { items, maxTokens ->
            currentTokens = items
            currentMaxTokens = maxTokens
            countLabel.text = activity.getString(R.string.vb_cloud_keys_count, items.size, maxTokens)
            listBox.removeAllViews()
            if (items.isEmpty()) {
                listBox.addView(TextView(activity).apply {
                    text = activity.getString(R.string.vb_cloud_keys_empty)
                    textSize = 13f
                    setTextColor(color(activity, R.color.vb_ink3))
                    setBackgroundResource(R.drawable.vb_bg_box_sunk_r12)
                    setPadding(dp(activity, 12), dp(activity, 12), dp(activity, 12), dp(activity, 12))
                })
            } else {
                val activeSession = runCatching { secrets.cloudV1Session() }.getOrNull()
                val activePrefix = activeSession?.takeIf { !it.mcpToken.isNullOrBlank() }?.mcpTokenPrefix
                val currentTag = activity.getString(R.string.vb_cloud_keys_current_tag)
                items.forEachIndexed { idx, item ->
                    if (idx > 0) {
                        listBox.addView(View(activity).apply {
                            setBackgroundColor(color(activity, R.color.vb_hair))
                            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(activity, 1))
                        })
                    }
                    val localEntry = runCatching { secrets.findLocalMcpKey(item.id, item.tokenPrefix) }.getOrNull()
                    val isCurrent = activePrefix != null && activePrefix == item.tokenPrefix && localEntry != null
                    val createdStr = formatIsoDate(item.createdAt)
                    val meta = if (item.lastUsedAt.isNullOrBlank()) {
                        activity.getString(R.string.vb_cloud_keys_meta_never, item.tokenPrefix, createdStr)
                    } else {
                        activity.getString(
                            R.string.vb_cloud_keys_meta_used,
                            item.tokenPrefix,
                            createdStr,
                            formatIsoTime(item.lastUsedAt),
                        )
                    }
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(activity, 2), dp(activity, 10), dp(activity, 2), dp(activity, 10))
                    }
                    val textCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(activity, 8)
                        }
                    }
                    textCol.addView(TextView(activity).apply {
                        text = if (isCurrent) "${item.label} · $currentTag" else item.label
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(color(activity, if (isCurrent) R.color.vb_teal_ink else R.color.vb_ink))
                    })
                    textCol.addView(TextView(activity).apply {
                        text = meta
                        textSize = 11.5f
                        setTextColor(color(activity, R.color.vb_ink3))
                        setPadding(0, dp(activity, 2), 0, 0)
                    })
                    row.addView(textCol)
                    if (localEntry != null) {
                        row.addView(
                            VitaBridgeButtons.rowCapsule(
                                activity,
                                activity.getString(R.string.vb_cloud_keys_copy_action),
                                VitaBridgeButtons.Tone.TONAL,
                                horizontalPaddingDp = 12,
                                onClick = {
                                    runCatching { secrets.selectLocalMcpKey(localEntry, labelOverride = item.label) }
                                    val prompt = VitaBridgeCloudClient.buildAssistantPrompt(
                                        context = activity,
                                        template = copyTemplate,
                                        serverBaseUrl = session.server,
                                        mcpToken = localEntry.token,
                                        retentionDays = session.retentionDays,
                                    )
                                    copySensitiveToClipboard(activity, "VitaBridge AI Connect", prompt)
                                    Toast.makeText(
                                        activity,
                                        activity.getString(R.string.vb_cloud_copy_connect_ok_labeled, item.label),
                                        Toast.LENGTH_LONG,
                                    ).show()
                                    onChanged()
                                    renderTokens(currentTokens, currentMaxTokens)
                                },
                            ).apply {
                                layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                                    marginEnd = dp(activity, 4)
                                }
                            },
                        )
                    }
                    row.addView(
                        VitaBridgeButtons.rowCapsule(
                            activity,
                            activity.getString(R.string.vb_cloud_keys_revoke_action),
                            VitaBridgeButtons.Tone.DANGER_TONAL,
                            horizontalPaddingDp = 12,
                            onClick = { confirmRevoke(item) },
                        ),
                    )
                    listBox.addView(row)
                }
            }
        }

        reload = {
            banner.isVisible = false
            countLabel.text = activity.getString(R.string.vb_cloud_keys_loading)
            activeJob?.cancel()
            activeJob = activity.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val client = VitaBridgeCloudClient(session.server)
                        val list = client.executeWithAutoRefresh(secrets) { access ->
                            client.listMcpTokens(access)
                        }
                        runCatching { secrets.syncVaultMetadataFromServer(list.tokens) }
                        list
                    }
                }
                if (activity.isFinishing || activity.isDestroyed) return@launch
                res.onSuccess { list ->
                    onChanged()
                    renderTokens(list.tokens, list.maxTokens)
                }.onFailure { err ->
                    countLabel.text = activity.getString(R.string.vb_cloud_keys_dialog_title)
                    showBanner(banner, activity, formatCloudError(activity, err), isError = true)
                }
            }
        }

        val dialog = VitaBridgeDialogs.showCustomForm(
            context = activity,
            title = activity.getString(R.string.vb_cloud_keys_dialog_title),
            subtitle = activity.getString(R.string.vb_cloud_keys_dialog_subtitle),
            bodyView = root,
            positiveLabel = activity.getString(R.string.vb_cloud_keys_create_btn),
            negativeLabel = activity.getString(R.string.vb_cloud_keys_close),
        ) { _, _ ->
            if (mutating) return@showCustomForm
            showCreateApiKeyDialog(
                activity = activity,
                session = session,
                secrets = secrets,
                forImmediateCopy = false,
                copyTemplate = copyTemplate,
            ) {
                onChanged()
                reload()
            }
        }
        dialog.setOnDismissListener { activeJob?.cancel() }
        reload()
    }

    internal fun buildOtpRow(context: Context, server: String, codeLen: Int, topMarginDp: Int): OtpRowField {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setAddStatesFromChildren(true)
            setBackgroundResource(R.drawable.vb_bg_input_field)
        }
        val edit = AppCompatEditText(context).apply {
            hint = context.getString(R.string.vb_cloud_code_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            typeface = Typeface.MONOSPACE
            maxLines = 1
            setHorizontallyScrolling(true)
            imeOptions = EditorInfo.IME_ACTION_NEXT
            filters = arrayOf(InputFilter.LengthFilter(codeLen))
            setTextColor(color(context, R.color.vb_ink))
            setHintTextColor(color(context, R.color.vb_ink3))
            background = null
            textSize = 16f
            letterSpacing = 0.14f
            minimumHeight = dp(context, 48)
            setPadding(dp(context, 12), dp(context, 8), dp(context, 10), dp(context, 8))
        }
        box.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val sendBtn = VitaBridgeButtons.full(
            context,
            context.getString(R.string.vb_cloud_code_send),
            tone = VitaBridgeButtons.Tone.TONAL,
            horizontalPaddingDp = 12,
        )

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(box, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(sendBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = dp(context, 8)
            })
        }

        val spamHint = TextView(context).apply {
            val isOfficial = runCatching { VitaBridgeCloudClient.normalizeServer(server) }.getOrNull() ==
                VitaBridgePrefs.DEFAULT_CLOUD_SERVER
            text = context.getString(
                if (isOfficial) R.string.vb_cloud_code_spam_hint_official
                else R.string.vb_cloud_code_spam_hint_generic,
            )
            textSize = 12f
            setTextColor(color(context, R.color.vb_ink3))
            setPadding(dp(context, 2), dp(context, 4), dp(context, 2), 0)
        }
        val error = TextView(context).apply {
            textSize = 12f
            setTextColor(color(context, R.color.vb_coral))
            isVisible = false
            setPadding(dp(context, 2), dp(context, 4), 0, 0)
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (topMarginDp > 0) topMargin = dp(context, topMarginDp)
            }
            addView(fieldLabel(context, context.getString(R.string.vb_cloud_code_label)))
            addView(row, MATCH_PARENT, WRAP_CONTENT)
            addView(spamHint, MATCH_PARENT, WRAP_CONTENT)
            addView(error, MATCH_PARENT, WRAP_CONTENT)
        }
        val field = OtpRowField(root, edit, sendBtn, spamHint, box, error)
        edit.doAfterTextChanged { field.showError(null) }
        return field
    }

    private fun fieldLabel(context: Context, text: String) = TextView(context).apply {
        this.text = text
        textSize = 13f
        setTypeface(null, Typeface.BOLD)
        setTextColor(color(context, R.color.vb_ink2))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(context, 4)
        }
    }

    internal fun buildBanner(context: Context) = TextView(context).apply {
        textSize = 12f
        isVisible = false
        setLineSpacing(dp(context, 2).toFloat(), 1f)
        setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(context, 10)
        }
    }

    internal fun showBanner(view: TextView, context: Context, message: String, isError: Boolean) {
        view.text = message
        view.setBackgroundResource(if (isError) R.drawable.vb_bg_box_coral_tint_r12 else R.drawable.vb_bg_box_teal_tint_r12)
        view.setTextColor(color(context, if (isError) R.color.vb_coral else R.color.vb_teal_ink))
        view.isVisible = true
    }

    internal fun currentLocaleTag(context: Context): String {
        val locale = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            context.resources.configuration.locales[0]
        } else {
            @Suppress("DEPRECATION")
            context.resources.configuration.locale
        } ?: Locale.getDefault()
        return if (locale.language.equals("zh", ignoreCase = true)) "zh-CN" else "en"
    }

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)

    private fun color(context: Context, @ColorRes id: Int): Int = ContextCompat.getColor(context, id)
}
