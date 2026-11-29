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
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractSettingsActivityV2
import nodomain.freeyourgadget.gadgetbridge.util.UriUtils
import org.slf4j.LoggerFactory

/**
 * Automatic Health Connect JSONL export (Google Drive & Local Storage) under Settings -> Automations.
 */
class VitaBridgeSafExportSettingsActivity : AbstractSettingsActivityV2() {
    override fun newFragment(): PreferenceFragmentCompat = VitaBridgeSafExportSettingsFragment()

    class VitaBridgeSafExportSettingsFragment : AbstractPreferenceFragment() {
        private lateinit var prefs: VitaBridgePrefs
        private lateinit var safFileLauncher: ActivityResultLauncher<Intent>
        private lateinit var safDirLauncher: ActivityResultLauncher<Intent>

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences_vitabridge_saf, rootKey)

            prefs = VitaBridgePrefs(requireContext())

            safFileLauncher = registerForActivityResult(StartActivityForResult()) { result ->
                if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
                val uri = result.data?.data ?: return@registerForActivityResult
                handlePickedSafUri(uri, isTree = false)
            }
            safDirLauncher = registerForActivityResult(StartActivityForResult()) { result ->
                if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
                val uri = result.data?.data ?: return@registerForActivityResult
                handlePickedSafUri(uri, isTree = true)
            }

            VitaBridgeUiHelpers.bindUnifiedHealthConnectStatus(this, prefs, lifecycleScope)
            configureSafSection()
            configureActionsAndStatus()
        }

        override fun onResume() {
            super.onResume()
            VitaBridgeUiHelpers.refreshHealthConnectStatus(this, lifecycleScope)
            refreshSafSummary()
            refreshStatusSummary()
        }

        private fun configureSafSection() {
            findPreference<SwitchPreferenceCompat>(VitaBridgePrefs.PREF_SAF_ENABLED)?.setOnPreferenceChangeListener { _, _ ->
                view?.post {
                    VitaBridgeScheduler.reschedulePeriodicSync(requireContext())
                    refreshStatusSummary()
                }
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
                            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                safDirLauncher.launch(intent)
                true
            }
            findPreference<Preference>(VitaBridgePrefs.PREF_PICK_SAF_FILE)?.setOnPreferenceClickListener {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, DEFAULT_EXPORT_FILENAME)
                    addFlags(
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                safFileLauncher.launch(intent)
                true
            }
        }

        private fun configureActionsAndStatus() {
            findPreference<Preference>(PREF_SAF_SYNC_NOW)?.setOnPreferenceClickListener {
                if (prefs.safTreeUri.isBlank()) {
                    Toast.makeText(
                        requireContext(),
                        getString(R.string.vitabridge_saf_missing_target_toast),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnPreferenceClickListener true
                }
                VitaBridgeUiHelpers.runManualSingleSinkSync(
                    fragment = this,
                    scope = lifecycleScope,
                    runWebhook = false,
                    runSaf = true
                ) {
                    refreshStatusSummary()
                }
                true
            }
            findPreference<Preference>(PREF_SAF_RESET_CURSOR)?.setOnPreferenceClickListener {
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

        private fun handlePickedSafUri(uri: Uri, isTree: Boolean) {
            val wasUnconfigured = prefs.safTreeUri.isBlank()
            val persistedOk = persistSafUriPermission(uri)
            prefs.safTreeUri = uri.toString()
            if (wasUnconfigured && !prefs.safEnabled) {
                prefs.safEnabled = true
                findPreference<SwitchPreferenceCompat>(VitaBridgePrefs.PREF_SAF_ENABLED)?.isChecked = true
                Toast.makeText(
                    requireContext(),
                    getString(R.string.vitabridge_saf_auto_enabled_toast),
                    Toast.LENGTH_SHORT
                ).show()
            } else if (!persistedOk && uri.toString().contains("google.android.apps.docs", ignoreCase = true)) {
                Toast.makeText(
                    requireContext(),
                    "提示：Google 云盘单文件授权可能在更新/重启后过期，建议改选上方「本机文件夹」",
                    Toast.LENGTH_LONG
                ).show()
            }
            refreshSafSummary()
            refreshStatusSummary()
            VitaBridgeScheduler.reschedulePeriodicSync(requireContext())
        }

        private fun persistSafUriPermission(uri: Uri): Boolean {
            val resolver = requireContext().contentResolver
            val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            return try {
                resolver.takePersistableUriPermission(uri, rwFlags)
                true
            } catch (e: SecurityException) {
                try {
                    resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    true
                } catch (inner: SecurityException) {
                    LOG.warn("Unable to persist SAF URI permission for {}", uri, inner)
                    false
                }
            }
        }

        private fun refreshSafSummary() {
            val uriStr = prefs.safTreeUri
            val filePref = findPreference<Preference>(VitaBridgePrefs.PREF_PICK_SAF_FILE)
            val dirPref = findPreference<Preference>(VitaBridgePrefs.PREF_PICK_SAF_DIR)

            if (uriStr.isBlank()) {
                filePref?.summary = getString(R.string.vitabridge_saf_pick_file_not_set)
                dirPref?.summary = getString(R.string.vitabridge_saf_pick_dir_summary)
                return
            }

            val parsedUri = Uri.parse(uriStr)
            val display = UriUtils.resolveLocationSummary(requireContext(), uriStr)
                .takeIf { it.isNotBlank() } ?: uriStr

            if (DocumentsContract.isTreeUri(parsedUri)) {
                dirPref?.summary = "当前生效：$display（按日期分文件，永不覆盖）"
                filePref?.summary = "当前已使用上方本机文件夹模式（点此可切回单文件 JSONL）"
            } else {
                dirPref?.summary = getString(R.string.vitabridge_saf_pick_dir_summary)
                filePref?.summary = getString(R.string.vitabridge_saf_pick_file_summary_set, display)
            }
        }

        private fun refreshStatusSummary() {
            val fallback = when {
                prefs.safTreeUri.isBlank() -> getString(R.string.vitabridge_saf_status_no_target)
                !prefs.safEnabled -> getString(R.string.vitabridge_saf_status_disabled)
                else -> getString(R.string.vitabridge_saf_status_ready)
            }
            findPreference<Preference>(PREF_SAF_STATUS_SUMMARY)?.summary =
                VitaBridgeUiHelpers.formatSingleSinkStatus(
                    context = requireContext(),
                    prefs = prefs,
                    sinkId = VitaBridgePrefs.SINK_SAF,
                    emptyFallback = fallback
                )
        }

        companion object {
            private val LOG = LoggerFactory.getLogger(VitaBridgeSafExportSettingsFragment::class.java)
            private const val DEFAULT_EXPORT_FILENAME = "vitabridge-export.jsonl"
            private const val PREF_SAF_SYNC_NOW = "vitabridge_saf_sync_now"
            private const val PREF_SAF_STATUS_SUMMARY = "vitabridge_saf_status_summary"
            private const val PREF_SAF_RESET_CURSOR = "vitabridge_saf_reset_cursor"
        }
    }
}
