package nodomain.freeyourgadget.gadgetbridge.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.net.toUri
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityAuthKeyBinding
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceCandidate
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.DeviceHelper
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getParcelableCompat
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.AuthKeyProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeCustomTabsHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchActivity
import java.util.Locale

class AuthKeyActivity : AbstractGBActivity() {
    private lateinit var binding: ActivityAuthKeyBinding
    private var deviceCandidate: GBDeviceCandidate? = null
    private var coordinator: DeviceCoordinator? = null
    private var secondaryAuthKeyPref: String? = null
    private var resolvedHelpUrl: String? = null
    private var resolvedGuidance: VitaBridgeAuthKeyGuideHelper.AuthKeyGuidance? = null
    private var forcedDeviceTypeName: String? = null

    private val vendorAuthKeyFetchLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val fetchedKey = result.data
                ?.getStringExtra(VitaBridgeVendorAuthKeyFetchActivity.EXTRA_FETCHED_AUTH_KEY)
                ?.trim()
                .orEmpty()
            if (fetchedKey.isEmpty()) return@registerForActivityResult
            val normalized = VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(fetchedKey) { candidate ->
                coordinator?.validateAuthKey(candidate) == true
            }
            if (coordinator?.validateAuthKey(normalized) != true) {
                binding.authKeyEditText.setText(normalized)
                binding.authKeyEditText.setSelection(normalized.length)
                binding.authKeyInputLayout.error = getString(R.string.invalid_auth_key_message)
                return@registerForActivityResult
            }
            if (resolvedGuidance?.formatKind == VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_SCALE &&
                secondaryAuthKeyPref == null
            ) {
                saveAuthKeyAndFinish(normalized)
                Toast.makeText(this, R.string.vb_ak_fetch_saved_toast, Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }
            binding.authKeyEditText.setText(normalized)
            binding.authKeyEditText.setSelection(normalized.length)
            binding.authKeyInputLayout.error = null
            Toast.makeText(this, R.string.vb_ak_fetch_filled_toast, Toast.LENGTH_SHORT).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityAuthKeyBinding.inflate(layoutInflater)
        setContentView(binding.root)

        forcedDeviceTypeName = intent.getStringExtra(EXTRA_FORCED_DEVICE_TYPE)
        val forcedDeviceType = forcedDeviceTypeName?.let { name ->
            runCatching { DeviceType.valueOf(name) }.getOrNull()
        }
        val allowSaveForLater = intent.getBooleanExtra(EXTRA_ALLOW_SAVE_FOR_LATER, false)

        deviceCandidate = intent.getParcelableCompat<GBDeviceCandidate>(EXTRA_DEVICE_CANDIDATE)

        deviceCandidate?.let { candidate ->
            if (forcedDeviceType != null) {
                DeviceHelper.getInstance().setForcedDeviceType(
                    candidate.macAddress.lowercase(Locale.ROOT),
                    forcedDeviceType,
                )
            }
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
                saveAuthKeyAndFinish(authKey, secondaryAuthKey)
            } else {
                binding.authKeyInputLayout.error = getString(R.string.invalid_auth_key_message)
            }
        }

        val guidance = resolvedGuidance
        val accepts32 = currentCoordinator.validateAuthKey("0123456789abcdef0123456789abcdef") ||
            currentCoordinator.validateAuthKey("0x0123456789abcdef0123456789abcdef")
        val showCloudFetch = VitaBridgeUiMode.isEnabled() &&
            BuildConfig.INTERNET_ACCESS &&
            guidance != null &&
            guidance.formatKind in setOf(
                VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_WEARABLE,
                VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_SCALE,
            ) &&
            accepts32
        binding.root.findViewById<View>(R.id.vb_auth_key_step1_container)?.visibility =
            if (showCloudFetch) View.VISIBLE else View.GONE
        binding.root.findViewById<View>(R.id.vb_auth_key_step2_header)?.visibility =
            if (showCloudFetch) View.VISIBLE else View.GONE

        binding.root.findViewById<Button>(R.id.vb_auth_key_cloud_fetch_button)?.apply {
            visibility = if (showCloudFetch) View.VISIBLE else View.GONE
            if (showCloudFetch) {
                text = if (guidance.formatKind == VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_SCALE) {
                    getString(R.string.vb_ak_fetch_entry_button_scale)
                } else {
                    getString(R.string.vb_ak_fetch_entry_button)
                }
                val defaultProvider = AuthKeyProvider.defaultForDevice(
                    isScale = guidance.formatKind == VitaBridgeAuthKeyGuideHelper.KeyFormatKind.HEX_32_SCALE,
                    manufacturer = currentCoordinator.manufacturer,
                )
                setOnClickListener {
                    vendorAuthKeyFetchLauncher.launch(
                        VitaBridgeVendorAuthKeyFetchActivity.newIntent(
                            context = this@AuthKeyActivity,
                            targetMac = currentCandidate.macAddress,
                            targetName = currentCandidate.name,
                            defaultProvider = defaultProvider,
                        ),
                    )
                }
            }
        }

        binding.root.findViewById<View>(R.id.vb_auth_key_save_later_divider)?.visibility =
            if (allowSaveForLater) View.VISIBLE else View.GONE
        binding.root.findViewById<View>(R.id.vb_auth_key_save_later_button)?.apply {
            visibility = if (allowSaveForLater) View.VISIBLE else View.GONE
            setOnClickListener {
                val resultIntent = Intent().apply {
                    putExtra(EXTRA_DEVICE_CANDIDATE_RESULT, deviceCandidate)
                    if (forcedDeviceTypeName != null) {
                        putExtra(EXTRA_FORCED_DEVICE_TYPE, forcedDeviceTypeName)
                    }
                    putExtra(EXTRA_SAVED_FOR_LATER, true)
                }
                setResult(RESULT_OK, resultIntent)
                finish()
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
        try {
            VitaBridgeCustomTabsHelper.launchPinned(
                context = this,
                uri = url.toUri(),
                toolbarColor = if (VitaBridgeUiMode.isEnabled()) VitaBridgeUiMode.canvasColor(this) else null,
            )
        } catch (e: Exception) {
            GB.toast(this, getString(R.string.cannot_open_help_url), Toast.LENGTH_SHORT, GB.ERROR, e)
        }
    }

    private fun saveAuthKeyAndFinish(authKey: String, secondaryAuthKey: String? = null) {
        deviceCandidate?.macAddress?.let { macAddress ->
            val sharedPrefs = GBApplication.getDeviceSpecificSharedPrefs(macAddress)
            sharedPrefs.edit { putString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, authKey) }
            if (secondaryAuthKey != null) {
                secondaryAuthKeyPref?.let { pref ->
                    sharedPrefs.edit { putString(pref, secondaryAuthKey) }
                }
            }
        }

        val resultIntent = Intent().apply {
            putExtra(EXTRA_AUTH_KEY_RESULT, authKey)
            putExtra(EXTRA_DEVICE_CANDIDATE_RESULT, deviceCandidate)
            forcedDeviceTypeName?.let { putExtra(EXTRA_FORCED_DEVICE_TYPE, it) }
            putExtra(EXTRA_SAVED_FOR_LATER, false)
        }
        setResult(RESULT_OK, resultIntent)
        finish()
    }

    companion object {
        const val EXTRA_DEVICE_CANDIDATE = "EXTRA_DEVICE_CANDIDATE_FOR_AUTH"
        const val EXTRA_AUTH_KEY_RESULT = "EXTRA_AUTH_KEY_RESULT"
        const val EXTRA_DEVICE_CANDIDATE_RESULT = "EXTRA_DEVICE_CANDIDATE_RESULT"
        const val EXTRA_FORCED_DEVICE_TYPE = "EXTRA_FORCED_DEVICE_TYPE"
        const val EXTRA_ALLOW_SAVE_FOR_LATER = "EXTRA_ALLOW_SAVE_FOR_LATER"
        const val EXTRA_SAVED_FOR_LATER = "EXTRA_SAVED_FOR_LATER"

        @JvmOverloads
        fun newIntent(
            context: Context,
            deviceCandidate: GBDeviceCandidate,
            forcedDeviceType: DeviceType? = null,
            allowSaveForLater: Boolean = false,
        ): Intent {
            return Intent(context, AuthKeyActivity::class.java).apply {
                putExtra(EXTRA_DEVICE_CANDIDATE, deviceCandidate)
                if (forcedDeviceType != null) {
                    putExtra(EXTRA_FORCED_DEVICE_TYPE, forcedDeviceType.name)
                }
                if (allowSaveForLater) {
                    putExtra(EXTRA_ALLOW_SAVE_FOR_LATER, true)
                }
            }
        }
    }
}
