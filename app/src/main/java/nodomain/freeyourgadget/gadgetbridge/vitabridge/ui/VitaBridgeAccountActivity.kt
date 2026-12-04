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
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBackendClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator

class VitaBridgeAccountActivity : AppCompatActivity() {
    private lateinit var page: VitaBridgeSettingsPage
    private val prefs by lazy { VitaBridgePrefs(this) }
    private val secrets by lazy { VitaBridgeSecretStore(applicationContext) }
    private var register = false
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)
        register = savedInstanceState?.getBoolean(STATE_REGISTER) ?: false
        page = VitaBridgeSettingsPage(this, getString(R.string.vb_cloud_account), avoidKeyboard = true)
        render()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_REGISTER, register)
        super.onSaveInstanceState(outState)
    }

    private fun render() {
        page.content.removeAllViews()
        val account = runCatching { secrets.cloudSession() }
        val session = account.getOrNull()
        val serverCard = page.section()
        if (session != null) {
            page.row(serverCard, getString(R.string.vb_cloud_server), session.server)
            page.divider(serverCard)
            page.actionRow(serverCard, session.account, getString(R.string.vb_cloud_sign_out),
                getString(R.string.vb_cloud_signed_in)) {
                VitaBridgeDialogs.showConfirm(
                    this, getText(R.string.vb_cloud_sign_out),
                    if (prefs.isCloudWebhook) getText(R.string.vb_cloud_sign_out_push) else null,
                    positiveLabel = getText(R.string.vb_cloud_sign_out),
                ) { signOut() }
            }
            return
        }
        if (account.isFailure) {
            page.row(serverCard, getString(R.string.vb_cloud_storage_error))
            return
        }
        if (!BuildConfig.INTERNET_ACCESS) {
            page.row(serverCard, getString(R.string.vb_cloud_network_disabled))
            return
        }
        page.row(serverCard, getString(R.string.vb_cloud_server),
            prefs.cloudServer.ifBlank { getString(R.string.vb_cloud_server_required) }) {
            if (!busy) editServer()
        }
        renderForm()
    }

    private fun editServer() {
        VitaBridgeDialogs.showTextInput(
            this, getText(R.string.vb_cloud_server),
            VitaBridgeDialogs.InputFieldSpec(
                hint = "https://",
                initialText = prefs.cloudServer,
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
                validator = {
                    if (runCatching { VitaBridgeBackendClient.normalizeServer(it) }.isFailure)
                        getText(R.string.vb_cloud_server_invalid) else null
                },
            ),
            positiveLabel = getText(R.string.vb_ui_s_fadf24db),
        ) {
            prefs.cloudServer = VitaBridgeBackendClient.normalizeServer(it)
            render()
            true
        }
    }

    private fun renderForm() {
        val form = page.section(topMarginDp = 12).apply {
            setPadding(page.dp(16), page.dp(12), page.dp(16), page.dp(12))
            isFocusableInTouchMode = true
        }
        val modes = listOf(getText(R.string.vb_cloud_login), getText(R.string.vb_cloud_register))
        val identity = addInput(form, R.string.vb_cloud_identity, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        val password = addInput(form, R.string.vb_cloud_password, InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val submit = VitaBridgeButtons.full(this, modes[if (register) 1 else 0]).apply {
            foreground = VitaBridgeButtons.quietFeedback(context, VitaBridgeButtons.PILL_CORNER_DP)
        }
        val tabs = VitaBridgeSegmentedControl.build(this, modes, if (register) 1 else 0,
            minSegmentHeightDp = 48, allowVerticalOnLargeFont = true, fillWidth = true,
            slideSelection = true) { index ->
            if (register == (index == 1)) return@build
            register = index == 1
            submit.text = modes[index]
            password.text?.clear()
        }
        form.addView(tabs.root, 0)
        form.addView(submit, fieldLayout())
        submit.setOnClickListener {
            val server = prefs.cloudServer
            val name = identity.text.toString().trim()
            val passwordValue = password.text.toString()
            when {
                server.isBlank() -> editServer()
                name.isBlank() -> identity.error = getText(R.string.vb_cloud_identity_required)
                passwordValue.isBlank() -> password.error = getText(R.string.vb_cloud_password_required)
                else -> {
                    val registerMode = register
                    submit.isEnabled = false
                    tabs.segments.forEach { it.isEnabled = false }
                    identity.isEnabled = false
                    password.isEnabled = false
                    submit.setText(R.string.vb_cloud_connecting)
                    perform(
                        onFailure = {
                            submit.isEnabled = true
                            submit.text = modes[if (registerMode) 1 else 0]
                            tabs.segments.forEach { tab -> tab.isEnabled = true }
                            identity.isEnabled = true
                            password.isEnabled = true
                        },
                    ) {
                        val session = VitaBridgeBackendClient(server).authenticate(name, passwordValue, registerMode)
                        VitaBridgeSyncCoordinator.updateWebhookConfiguration {
                            if (secrets.cloudSession() == null) secrets.saveCloudSession(session)
                        }
                    }
                }
            }
        }
    }

    private fun addInput(parent: LinearLayout, label: Int, variation: Int): AppCompatEditText {
        val field = AppCompatEditText(this).apply {
            id = View.generateViewId()
            isSaveEnabled = false
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or variation
            setBackgroundResource(R.drawable.vb_bg_input_field)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            setPaddingRelative(page.dp(12), 0, page.dp(12), 0)
            minHeight = page.dp(48)
            textSize = 15f
        }
        parent.addView(page.label(getString(label), 13f, R.color.vb_ink2).apply {
            labelFor = field.id
        }, fieldLayout())
        parent.addView(field)
        return field
    }

    private fun fieldLayout() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = page.dp(12) }

    private fun signOut() = perform {
        VitaBridgeSyncCoordinator.updateWebhookConfiguration {
            prefs.clearCloudWebhook()
            secrets.clearCloudSession()
        }
        VitaBridgeScheduler.reschedulePeriodicSync(applicationContext)
        VitaBridgeHealthStore.notifyOutletsChanged(applicationContext)
    }

    private fun perform(onFailure: () -> Unit = {}, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    action()
                    null
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    failure
                }
            }
            busy = false
            if (error == null) {
                render()
            } else {
                onFailure()
                val status = (error as? VitaBridgeBackendClient.HttpError)?.status
                val message = when (status) {
                    401, 403 -> getString(R.string.vb_cloud_auth_rejected)
                    409 -> getString(R.string.vb_cloud_account_exists)
                    null -> getString(R.string.vb_cloud_operation_failed)
                    else -> getString(R.string.vb_cloud_http_error, status)
                }
                Toast.makeText(this@VitaBridgeAccountActivity, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val STATE_REGISTER = "register"

        internal fun showComingSoon(context: Context) {
            VitaBridgeDialogs.showConfirm(
                context,
                context.getText(R.string.vb_cloud_coming_soon_title),
                context.getText(R.string.vb_cloud_coming_soon_message),
                positiveLabel = context.getText(android.R.string.ok),
                negativeLabel = null,
            ) {}
        }
    }
}
