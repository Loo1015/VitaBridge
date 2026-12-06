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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.os.Bundle
import android.text.InputType
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractSettingsActivityV2
import java.time.Instant

/**
 * Webhook & real-time device event configuration under Settings -> External Integrations.
 */
class VitaBridgeSettingsActivity : AbstractSettingsActivityV2() {
    override fun newFragment(): PreferenceFragmentCompat = VitaBridgeSettingsFragment()

    class VitaBridgeSettingsFragment : AbstractPreferenceFragment() {
        private lateinit var prefs: VitaBridgePrefs
        private lateinit var secrets: VitaBridgeSecretStore

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences_vitabridge, rootKey)

            val ctx = requireContext()
            prefs = VitaBridgePrefs(ctx)
            secrets = VitaBridgeSecretStore(ctx)

            VitaBridgeUiHelpers.bindUnifiedHealthConnectStatus(this, prefs, lifecycleScope)
            configureWebhookSection()
            configureActionsAndStatus()
        }

        override fun onResume() {
            super.onResume()
            VitaBridgeUiHelpers.refreshHealthConnectStatus(this, lifecycleScope)
            refreshWebhookSummaries()
            refreshStatusSummary()
        }

        private fun configureWebhookSection() {
            val enabledPref = findPreference<SwitchPreferenceCompat>(VitaBridgePrefs.PREF_WEBHOOK_ENABLED)
            val urlPref = findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_URL)
            val tokenPref = findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_BEARER_TOKEN)
            val hmacPref = findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_HMAC_SECRET)
            val intervalPref = findPreference<Preference>(VitaBridgePrefs.PREF_WEBHOOK_INTERVAL_MINUTES)
            val testPref = findPreference<Preference>(VitaBridgePrefs.PREF_TEST_WEBHOOK)

            if (!BuildConfig.INTERNET_ACCESS) {
                enabledPref?.isEnabled = false
                enabledPref?.isChecked = false
                enabledPref?.setSummary(R.string.vitabridge_webhook_requires_flavor)
                return
            }

            enabledPref?.setOnPreferenceChangeListener { _, _ ->
                view?.post { VitaBridgeScheduler.reschedulePeriodicSync(requireContext()) }
                true
            }

            urlPref?.setOnBindEditTextListener { editText ->
                editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            }
            urlPref?.setOnPreferenceChangeListener { _, newValue ->
                val raw = (newValue as? String).orEmpty().trim()
                val urlError = if (raw.isNotEmpty()) VitaBridgeWebhookQuickSetup.validateEndpointUrl(raw) else null
                if (urlError != null) {
                    Toast.makeText(
                        requireContext(),
                        VitaBridgeWebhookQuickSetup.urlValidationMessage(requireContext(), urlError),
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnPreferenceChangeListener false
                }
                view?.post {
                    refreshWebhookSummaries(urlOverride = raw)
                    refreshStatusSummary()
                    VitaBridgeScheduler.reschedulePeriodicSync(requireContext())
                }
                true
            }

            configureSecretEditPref(
                pref = tokenPref,
                currentGetter = { secrets.bearerToken },
                setter = { secrets.bearerToken = it }
            )
            configureSecretEditPref(
                pref = hmacPref,
                currentGetter = { secrets.hmacSecret },
                setter = { secrets.hmacSecret = it }
            )

            intervalPref?.setOnPreferenceChangeListener { _, _ ->
                view?.post { VitaBridgeScheduler.reschedulePeriodicSync(requireContext()) }
                true
            }

            testPref?.setOnPreferenceClickListener {
                sendTestWebhookPing()
                true
            }
        }

        private fun configureSecretEditPref(
            pref: EditTextPreference?,
            currentGetter: () -> String,
            setter: (String) -> Unit
        ) {
            if (pref == null) return
            pref.setOnBindEditTextListener { editText ->
                editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                editText.setText(currentGetter())
                editText.setSelection(editText.text?.length ?: 0)
            }
            pref.setOnPreferenceChangeListener { _, newValue ->
                setter((newValue as? String).orEmpty())
                refreshWebhookSummaries()
                false // Keep secrets only inside EncryptedSharedPreferences
            }
        }

        private fun configureActionsAndStatus() {
            findPreference<Preference>(VitaBridgePrefs.PREF_SYNC_NOW)?.setOnPreferenceClickListener {
                if (prefs.webhookUrl.isBlank()) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.vitabridge_webhook_url_not_set),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnPreferenceClickListener true
                }
                VitaBridgeUiHelpers.runManualSingleSinkSync(
                    fragment = this,
                    scope = lifecycleScope,
                    runWebhook = true,
                    runSaf = false
                ) {
                    refreshStatusSummary()
                }
                true
            }
            findPreference<Preference>(PREF_RESET_CURSORS)?.setOnPreferenceClickListener {
                prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, null)
                Toast.makeText(
                    requireContext(),
                    getString(R.string.vitabridge_cursors_reset_done),
                    Toast.LENGTH_SHORT
                ).show()
                refreshStatusSummary()
                true
            }
        }

        private fun refreshWebhookSummaries(urlOverride: String? = null) {
            val url = urlOverride ?: prefs.webhookUrl
            val cloudManaged = prefs.isCloudWebhook
            if (BuildConfig.INTERNET_ACCESS) {
                listOf(VitaBridgePrefs.PREF_WEBHOOK_URL, VitaBridgePrefs.PREF_WEBHOOK_BEARER_TOKEN,
                    VitaBridgePrefs.PREF_WEBHOOK_HMAC_SECRET).forEach { key ->
                    findPreference<Preference>(key)?.isEnabled = !cloudManaged
                }
            }
            findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_URL)?.summary =
                url.ifBlank { getString(R.string.vitabridge_webhook_url_not_set) }

            findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_BEARER_TOKEN)?.summary =
                if (cloudManaged) {
                    getString(R.string.vb_outlet_cloud_managed)
                } else if (secrets.bearerToken.isNotBlank()) {
                    getString(R.string.vitabridge_secret_configured)
                } else {
                    getString(R.string.vitabridge_secret_not_set)
                }

            findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_HMAC_SECRET)?.summary =
                if (cloudManaged) {
                    getString(R.string.vb_outlet_cloud_managed)
                } else if (secrets.hmacSecret.isNotBlank()) {
                    getString(R.string.vitabridge_secret_configured)
                } else {
                    getString(R.string.vitabridge_secret_not_set)
                }
        }

        private fun refreshStatusSummary() {
            val fallback = if (prefs.webhookUrl.isBlank()) {
                getString(R.string.vitabridge_webhook_status_no_url)
            } else {
                getString(R.string.vitabridge_webhook_status_ready)
            }
            findPreference<Preference>(VitaBridgePrefs.PREF_STATUS_SUMMARY)?.summary =
                VitaBridgeUiHelpers.formatSingleSinkStatus(
                    context = requireContext(),
                    prefs = prefs,
                    sinkId = VitaBridgePrefs.SINK_WEBHOOK,
                    emptyFallback = fallback
                )
        }

        private fun sendTestWebhookPing() {
            if (prefs.webhookUrl.isBlank()) {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.vitabridge_webhook_url_not_set),
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
            lifecycleScope.launch {
                val summary = withContext(Dispatchers.IO) {
                    VitaBridgeSyncCoordinator(requireContext()).emitEvent(
                        eventType = "test_ping",
                        occurredAt = Instant.now(),
                        device = null,
                        payload = mapOf("message" to "Hello from VitaBridge"),
                        deliverWebhook = true,
                        deliverSaf = false
                    )
                }
                if (isAdded) {
                    Toast.makeText(
                        requireContext(),
                        summary.messages.joinToString("; "),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        companion object {
            private const val PREF_RESET_CURSORS = "vitabridge_reset_cursors"
        }
    }
}
