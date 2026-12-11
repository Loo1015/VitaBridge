package nodomain.freeyourgadget.gadgetbridge.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.net.toUri
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityAuthKeyBinding
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate
import nodomain.freeyourgadget.gadgetbridge.util.DeviceHelper
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

class AuthKeyActivity : AbstractGBActivity() {
    private lateinit var binding: ActivityAuthKeyBinding
    private var deviceCandidate: GBDeviceCandidate? = null
    private var coordinator: DeviceCoordinator? = null
    private var secondaryAuthKeyPref: String? = null
    private var resolvedHelpUrl: String? = null
    private var resolvedGuidance: VitaBridgeAuthKeyGuideHelper.AuthKeyGuidance? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAuthKeyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        deviceCandidate = intent.getParcelableCompat<GBDeviceCandidate>(EXTRA_DEVICE_CANDIDATE)

        deviceCandidate?.let { candidate ->
            coordinator = DeviceHelper.getInstance().resolveDeviceType(candidate).deviceCoordinator
        }

        val currentCandidate = deviceCandidate
        val currentCoordinator = coordinator
        if (currentCandidate == null || currentCoordinator == null) {
            Toast.makeText(this, "Device info missing", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        resolvedHelpUrl = currentCoordinator.authHelp
        if (VitaBridgeUiMode.isEnabled()) {
            val deviceKind = runCatching {
                val gbDevice = DeviceHelper.getInstance().toSupportedDevice(currentCandidate)
                currentCoordinator.getDeviceKind(gbDevice)
            }.getOrDefault(DeviceCoordinator.DeviceKind.UNKNOWN)
            val guidance = VitaBridgeAuthKeyGuideHelper.resolveGuidance(
                authHelpUrl = currentCoordinator.authHelp,
                deviceKind = deviceKind,
                isChinese = VitaBridgeAuthKeyGuideHelper.isChineseLanguage(this),
                validator = { candidate -> currentCoordinator.validateAuthKey(candidate) },
            )
            resolvedGuidance = guidance
            resolvedHelpUrl = guidance.helpUrl
            VitaBridgeAuthKeyGuideHelper.bindGuideViews(binding.root, guidance, ::openHelpGuide)
        }

        title = getString(
            R.string.auth_key_activity_title_for,
            deviceCandidate?.name ?: getString(R.string.devicetype_unknown)
        )

        // Some devices need a second credential alongside the auth key - eg. Wear OS watches,
        // which will not complete the handshake without the identity of the paired phone.
        secondaryAuthKeyPref = coordinator?.secondaryAuthKeyPref
        secondaryAuthKeyPref?.let {
            binding.secondaryAuthKeyInputLayout.visibility = View.VISIBLE
            // The hint belongs on the layout, not on the edit text: that is what gives the
            // floating label, matching the auth key field above.
            coordinator?.secondaryAuthKeyHint?.takeIf { hint -> hint != 0 }?.let { hint ->
                binding.secondaryAuthKeyInputLayout.hint = getString(hint)
            }
        }

        deviceCandidate?.macAddress?.let { macAddress ->
            val sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(macAddress)
            val authKey = sharedPrefs.getString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, "")
            if (authKey?.isNotEmpty() == true) {
                binding.authKeyEditText.setText(authKey)
            }
            secondaryAuthKeyPref?.let { pref ->
                val secondary = sharedPrefs.getString(pref, "")
                if (secondary?.isNotEmpty() == true) {
                    binding.secondaryAuthKeyEditText.setText(secondary)
                }
            }
        }

        binding.submitAuthKeyButton.setOnClickListener {
            val rawAuthKey = binding.authKeyEditText.text.toString()

            if (rawAuthKey.trim().isEmpty()) {
                binding.authKeyInputLayout.error = getString(R.string.auth_key_required_message)
                return@setOnClickListener
            } else {
                // Clear error
                binding.authKeyInputLayout.error = null
            }

            val secondaryAuthKey = binding.secondaryAuthKeyEditText.text.toString().trim()

            if (secondaryAuthKeyPref != null && secondaryAuthKey.isEmpty()) {
                binding.secondaryAuthKeyInputLayout.error = getString(R.string.auth_key_required_message)
                return@setOnClickListener
            } else {
                binding.secondaryAuthKeyInputLayout.error = null
            }

            val authKey = VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(rawAuthKey) { candidate ->
                coordinator?.validateAuthKey(candidate) == true
            }

            if (coordinator?.validateAuthKey(authKey) == true) {
                // Save the normalized auth key (including auto-prepended 0x when needed by InitOperation)
                deviceCandidate?.macAddress?.let { macAddress ->
                    val sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(macAddress)
                    sharedPrefs.edit { putString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, authKey) }
                    secondaryAuthKeyPref?.let { pref ->
                        sharedPrefs.edit { putString(pref, secondaryAuthKey) }
                    }
                }

                // Return the auth key and candidate to the calling activity
                val resultIntent = Intent().apply {
                    putExtra(EXTRA_AUTH_KEY_RESULT, authKey)
                    putExtra(EXTRA_DEVICE_CANDIDATE_RESULT, deviceCandidate)
                }
                setResult(RESULT_OK, resultIntent)
                finish()
            } else {
                binding.authKeyInputLayout.error = getString(R.string.invalid_auth_key_message)
            }
        }
    }


    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_auth_key, menu)
        val helpItem = menu.findItem(R.id.auth_key_help)
        helpItem?.isVisible = resolvedGuidance?.usesVitaBridgeDocs == true || !resolvedHelpUrl.isNullOrBlank()
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.auth_key_help -> {
                openHelpGuide()
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun openHelpGuide() {
        val guidance = resolvedGuidance
        if (VitaBridgeUiMode.isEnabled() && guidance != null && guidance.usesVitaBridgeDocs) {
            VitaBridgeAuthKeyGuideHelper.showInAppGuideDialog(this, guidance, ::openHelpUrl)
            return
        }
        val url = resolvedHelpUrl
        if (!url.isNullOrBlank()) {
            openHelpUrl(url)
        } else {
            GB.toast(this, "No help URL available.", Toast.LENGTH_SHORT, GB.ERROR)
        }
    }

    private fun openHelpUrl(url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        try {
            startActivity(intent)
        } catch (e: Exception) {
            GB.toast(this, getString(R.string.cannot_open_help_url), Toast.LENGTH_SHORT, GB.ERROR, e)
        }
    }

    companion object {
        const val EXTRA_DEVICE_CANDIDATE = "EXTRA_DEVICE_CANDIDATE_FOR_AUTH"
        const val EXTRA_AUTH_KEY_RESULT = "EXTRA_AUTH_KEY_RESULT"
        const val EXTRA_DEVICE_CANDIDATE_RESULT = "EXTRA_DEVICE_CANDIDATE_RESULT"

        fun newIntent(context: Context, deviceCandidate: GBDeviceCandidate): Intent {
            return Intent(context, AuthKeyActivity::class.java).apply {
                putExtra(EXTRA_DEVICE_CANDIDATE, deviceCandidate)
            }
        }
    }
}
