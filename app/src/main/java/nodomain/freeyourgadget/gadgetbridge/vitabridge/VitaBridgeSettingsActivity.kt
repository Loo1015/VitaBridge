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

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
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
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import nodomain.freeyourgadget.gadgetbridge.util.UriUtils
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import org.slf4j.LoggerFactory
import java.time.Instant
import java.util.Date

class VitaBridgeSettingsActivity : AbstractSettingsActivityV2() {
    override fun newFragment(): PreferenceFragmentCompat = VitaBridgeSettingsFragment()

    class VitaBridgeSettingsFragment : AbstractPreferenceFragment() {
        private lateinit var prefs: VitaBridgePrefs
        private lateinit var secrets: VitaBridgeSecretStore

        private lateinit var permissionLauncher: ActivityResultLauncher<Set<String>>
        private lateinit var safDirLauncher: ActivityResultLauncher<Intent>
        private var pendingPermissions: Set<String> = emptySet()

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences_vitabridge, rootKey)

            val ctx = requireContext()
            prefs = VitaBridgePrefs(ctx)
            secrets = VitaBridgeSecretStore(ctx)

            permissionLauncher = registerForActivityResult(
                PermissionController.createRequestPermissionResultContract()
            ) {
                refreshHealthConnectStatus()
            }

            safDirLauncher = registerForActivityResult(StartActivityForResult()) { result ->
                if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
                val uri = result.data?.data ?: return@registerForActivityResult
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                try {
                    requireContext().contentResolver.takePersistableUriPermission(uri, flags)
                } catch (e: SecurityException) {
                    LOG.warn("Unable to persist SAF URI permission", e)
                }
                prefs.safTreeUri = uri.toString()
                refreshSafSummary()
                VitaBridgeScheduler.reschedulePeriodicSync(requireContext())
            }

            configureHealthConnectSection()
            configureWebhookSection()
            configureSafSection()
            configureActionsAndStatus()
        }

        override fun onResume() {
            super.onResume()
            refreshHealthConnectStatus()
            refreshWebhookSummaries()
            refreshSafSummary()
            refreshStatusSummary()
        }

        private fun configureHealthConnectSection() {
            findPreference<Preference>(VitaBridgePrefs.PREF_GRANT_HC_READ)?.setOnPreferenceClickListener {
                launchPermissionRequest()
                true
            }
            findPreference<EditTextPreference>(VitaBridgePrefs.PREF_INITIAL_LOOKBACK_DAYS)?.let { lookbackPref ->
                lookbackPref.setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_NUMBER }
                lookbackPref.summary = getString(
                    R.string.vitabridge_sync_lookback_summary,
                    prefs.initialLookbackDays.toString()
                )
                lookbackPref.setOnPreferenceChangeListener { pref, newVal ->
                    val parsed = (newVal as? String)?.toIntOrNull()?.coerceIn(1, 30) ?: 7
                    pref.summary = getString(R.string.vitabridge_sync_lookback_summary, parsed.toString())
                    true
                }
            }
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
                if (raw.isNotEmpty() && !VitaBridgeWebhookClient.isValidWebhookUrl(raw)) {
                    Toast.makeText(
                        requireContext(),
                        "Webhook URL must start with https:// or http://",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnPreferenceChangeListener false
                }
                view?.post {
                    refreshWebhookSummaries(urlOverride = raw)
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
                false // Never persist secrets into default plaintext SharedPreferences
            }
        }

        private fun configureSafSection() {
            findPreference<SwitchPreferenceCompat>(VitaBridgePrefs.PREF_SAF_ENABLED)?.setOnPreferenceChangeListener { _, _ ->
                view?.post { VitaBridgeScheduler.reschedulePeriodicSync(requireContext()) }
                true
            }
            findPreference<Preference>(VitaBridgePrefs.PREF_SAF_INTERVAL_MINUTES)?.setOnPreferenceChangeListener { _, _ ->
                view?.post { VitaBridgeScheduler.reschedulePeriodicSync(requireContext()) }
                true
            }
            findPreference<Preference>(VitaBridgePrefs.PREF_PICK_SAF_DIR)?.setOnPreferenceClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    )
                }
                safDirLauncher.launch(intent)
                true
            }
        }

        private fun configureActionsAndStatus() {
            findPreference<Preference>(VitaBridgePrefs.PREF_SYNC_NOW)?.setOnPreferenceClickListener {
                runManualSyncNow()
                true
            }
            findPreference<Preference>(PREF_RESET_CURSORS)?.setOnPreferenceClickListener {
                prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, null)
                prefs.setChangesToken(VitaBridgePrefs.SINK_SAF, null)
                Toast.makeText(
                    requireContext(),
                    getString(R.string.vitabridge_cursors_reset_done),
                    Toast.LENGTH_SHORT
                ).show()
                refreshStatusSummary()
                true
            }
        }

        private fun launchPermissionRequest() {
            lifecycleScope.launch {
                val client = HealthConnectClientProvider.healthConnectInit(requireContext())
                if (client == null) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.vitabridge_hc_unavailable),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }
                val bgSupported = runCatching {
                    client.features.getFeatureStatus(
                        HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
                    ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
                }.getOrDefault(false)
                pendingPermissions = VitaBridgeHealthReader.getRequiredReadPermissions(
                    includeBackgroundRead = bgSupported
                )
                permissionLauncher.launch(pendingPermissions)
            }
        }

        private fun refreshHealthConnectStatus() {
            val pref = findPreference<Preference>(VitaBridgePrefs.PREF_GRANT_HC_READ) ?: return
            lifecycleScope.launch {
                val summary = withContext(Dispatchers.IO) {
                    val client = HealthConnectClientProvider.healthConnectInit(requireContext())
                        ?: return@withContext getString(R.string.vitabridge_hc_unavailable)

                    val granted = runCatching {
                        client.permissionController.getGrantedPermissions()
                    }.getOrDefault(emptySet())

                    val totalTypes = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size
                    val grantedTypes = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count {
                        HealthPermission.getReadPermission(it) in granted
                    }
                    val bgSupported = runCatching {
                        client.features.getFeatureStatus(
                            HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
                        ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
                    }.getOrDefault(false)

                    val bgLabel = when {
                        !bgSupported -> getString(R.string.vitabridge_bg_supported_na)
                        HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted ->
                            getString(R.string.vitabridge_bg_supported_yes)
                        else -> getString(R.string.vitabridge_bg_supported_no)
                    }
                    getString(R.string.vitabridge_grant_hc_read_status, grantedTypes, totalTypes, bgLabel)
                }
                if (isAdded) {
                    pref.summary = summary
                }
            }
        }

        private fun refreshWebhookSummaries(urlOverride: String? = null) {
            val url = urlOverride ?: prefs.webhookUrl
            findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_URL)?.summary =
                url.ifBlank { getString(R.string.vitabridge_webhook_url_not_set) }

            findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_BEARER_TOKEN)?.summary =
                if (secrets.bearerToken.isNotBlank()) {
                    getString(R.string.vitabridge_secret_configured)
                } else {
                    getString(R.string.vitabridge_secret_not_set)
                }

            findPreference<EditTextPreference>(VitaBridgePrefs.PREF_WEBHOOK_HMAC_SECRET)?.summary =
                if (secrets.hmacSecret.isNotBlank()) {
                    getString(R.string.vitabridge_secret_configured)
                } else {
                    getString(R.string.vitabridge_secret_not_set)
                }
        }

        private fun refreshSafSummary() {
            val uriStr = prefs.safTreeUri
            val summary = if (uriStr.isBlank()) {
                getString(R.string.vitabridge_saf_pick_not_set)
            } else {
                UriUtils.resolveLocationSummary(requireContext(), uriStr)
                    .takeIf { it.isNotBlank() } ?: uriStr
            }
            findPreference<Preference>(VitaBridgePrefs.PREF_PICK_SAF_DIR)?.summary = summary
        }

        private fun refreshStatusSummary() {
            val statusPref = findPreference<Preference>(VitaBridgePrefs.PREF_STATUS_SUMMARY) ?: return
            val parts = buildList {
                val whMs = prefs.getLastSyncTimeMillis(VitaBridgePrefs.SINK_WEBHOOK)
                val whMsg = prefs.getLastSyncStatus(VitaBridgePrefs.SINK_WEBHOOK)
                if (whMs > 0 || whMsg.isNotBlank()) {
                    val t = if (whMs > 0) DateTimeUtils.formatDateTime(Date(whMs)) else "-"
                    add("Webhook [$t]: $whMsg")
                }
                val safMs = prefs.getLastSyncTimeMillis(VitaBridgePrefs.SINK_SAF)
                val safMsg = prefs.getLastSyncStatus(VitaBridgePrefs.SINK_SAF)
                if (safMs > 0 || safMsg.isNotBlank()) {
                    val t = if (safMs > 0) DateTimeUtils.formatDateTime(Date(safMs)) else "-"
                    add("SAF [$t]: $safMsg")
                }
            }
            statusPref.summary = if (parts.isEmpty()) {
                getString(R.string.vitabridge_status_idle)
            } else {
                parts.joinToString("\n")
            }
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

        private fun runManualSyncNow() {
            lifecycleScope.launch {
                val summary = withContext(Dispatchers.IO) {
                    VitaBridgeSyncCoordinator(requireContext()).runSync()
                }
                if (isAdded) {
                    refreshStatusSummary()
                    Toast.makeText(
                        requireContext(),
                        summary.messages.joinToString("\n"),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        companion object {
            private val LOG = LoggerFactory.getLogger(VitaBridgeSettingsFragment::class.java)
            private const val PREF_RESET_CURSORS = "vitabridge_reset_cursors"
        }
    }
}
