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
import android.graphics.Typeface
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudAuthCapabilities
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudV1Session
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator
import java.time.ZoneId
import java.util.Locale

/**
 * Shared Direction A modal flows for email OTP registration, email/password login,
 * password reset, and user-facing `/v1/auth/` error formatting.
 */
internal object VitaBridgeCloudAuthDialogs {

    suspend fun persistCloudSession(
        appContext: Context,
        prefs: VitaBridgePrefs,
        secrets: VitaBridgeSecretStore,
        session: CloudV1Session,
    ) {
        VitaBridgeSyncCoordinator.updateWebhookConfiguration {
            secrets.saveCloudV1Session(session)
            prefs.cloudServer = session.server
            prefs.cloudEnabled = true
            prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, null)
            prefs.clearCloudBackfillCheckpoint()
        }
        VitaBridgeScheduler.reschedulePeriodicSync(appContext)
        VitaBridgeHealthStore.notifyOutletsChanged(appContext)
    }

    fun formatCloudError(context: Context, error: Throwable): String {
        val api = error as? VitaBridgeCloudClient.ApiException
            ?: return context.getString(R.string.vb_cloud_operation_failed)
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
            "weak_password" -> context.getString(R.string.vb_cloud_err_weak_password)
            "email_auth_disabled" -> context.getString(R.string.vb_cloud_err_email_disabled)
            "anonymous_auth_disabled" -> context.getString(R.string.vb_cloud_err_anon_disabled)
            "invalid_credentials" -> context.getString(R.string.vb_cloud_err_bad_credentials)
            else -> when {
                api.httpCode == 429 -> context.getString(R.string.vb_cloud_rate_limited)
                api.httpCode == 401 || api.httpCode == 403 -> context.getString(R.string.vb_cloud_auth_rejected)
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

        val inviteField = buildInput(
            activity,
            label = activity.getString(
                if (capabilities.inviteCodeRequired) R.string.vb_cloud_invite_label_required
                else R.string.vb_cloud_invite_label_optional,
            ),
            hint = activity.getString(R.string.vb_cloud_invite_hint),
            inputType = InputType.TYPE_CLASS_TEXT,
            topMarginDp = 12,
        )
        form.addView(inviteField.root)

        val codeLen = capabilities.codeLength.coerceIn(4, 12)
        val otpRow = buildOtpRow(activity, codeLen = codeLen, topMarginDp = 12)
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
            if (capabilities.inviteCodeRequired && invite.isEmpty()) {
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
            if (capabilities.inviteCodeRequired && invite.isEmpty()) {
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
                        persistCloudSession(activity.applicationContext, prefs, secrets, created)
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
                        persistCloudSession(activity.applicationContext, prefs, secrets, session)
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
        val otpRow = buildOtpRow(activity, codeLen = codeLen, topMarginDp = 12)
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

    suspend fun fetchCapabilitiesQuietly(server: String): CloudAuthCapabilities {
        if (!VitaBridgeCloudClient.isValidServerUrl(server)) return CloudAuthCapabilities()
        return withContext(Dispatchers.IO) {
            try {
                VitaBridgeCloudClient(server).getAuthCapabilities()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                CloudAuthCapabilities()
            }
        }
    }

    private class SimpleField(
        val root: LinearLayout,
        val edit: AppCompatEditText,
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

    private class OtpRowField(
        val root: LinearLayout,
        val edit: AppCompatEditText,
        val sendButton: android.widget.Button,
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

    private fun buildInput(
        context: Context,
        label: String,
        hint: String,
        inputType: Int,
        initialText: String = "",
        topMarginDp: Int = 0,
    ): SimpleField {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.vb_bg_input_field)
        }
        val edit = AppCompatEditText(context).apply {
            this.hint = hint
            this.inputType = inputType
            isSingleLine = true
            setTextColor(color(context, R.color.vb_ink))
            setHintTextColor(color(context, R.color.vb_ink3))
            background = null
            textSize = 15f
            minimumHeight = dp(context, 48)
            setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
            setText(initialText)
            setSelection(text?.length ?: 0)
        }
        box.addView(edit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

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
        val field = SimpleField(root, edit, box, error)
        edit.doAfterTextChanged { field.showError(null) }
        return field
    }

    private fun buildOtpRow(context: Context, codeLen: Int, topMarginDp: Int): OtpRowField {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.vb_bg_input_field)
        }
        val edit = AppCompatEditText(context).apply {
            hint = context.getString(R.string.vb_cloud_code_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            typeface = Typeface.MONOSPACE
            isSingleLine = true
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
            addView(error, MATCH_PARENT, WRAP_CONTENT)
        }
        val field = OtpRowField(root, edit, sendBtn, box, error)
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

    private fun buildBanner(context: Context) = TextView(context).apply {
        textSize = 12f
        isVisible = false
        setLineSpacing(dp(context, 2).toFloat(), 1f)
        setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(context, 10)
        }
    }

    private fun showBanner(view: TextView, context: Context, message: String, isError: Boolean) {
        view.text = message
        view.setBackgroundResource(if (isError) R.drawable.vb_bg_pill_coral_tint else R.drawable.vb_bg_pill_teal_tint)
        view.setTextColor(color(context, if (isError) R.color.vb_coral else R.color.vb_teal_ink))
        view.isVisible = true
    }

    private fun currentLocaleTag(context: Context): String {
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
