/*  Copyright (C) 2026 VitaBridge contributors */
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.XiaomiScaleS400Protocol

enum class VitaBridgeScaleBindkeyStatus {
    MISSING,
    UNVERIFIED,
    VALID,
    INVALID,
}

/** Stores only local verification state. The bindkey itself remains in device preferences. */
object VitaBridgeScaleBindkeyState {
    private const val STATUS_SUFFIX = ".vitabridge_bindkey_status"
    private const val FAILURES_SUFFIX = ".vitabridge_bindkey_failures"
    private const val MAX_FAILURES = 2

    fun current(context: Context, address: String?): VitaBridgeScaleBindkeyStatus {
        if (address.isNullOrBlank()) return VitaBridgeScaleBindkeyStatus.MISSING
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(address)
        val raw = prefs.getString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, null)
        if (XiaomiScaleS400Protocol.normalizeBindkey(raw) == null) {
            return VitaBridgeScaleBindkeyStatus.MISSING
        }
        return runCatching {
            VitaBridgeScaleBindkeyStatus.valueOf(prefs.getString(STATUS_SUFFIX, null).orEmpty())
        }.getOrDefault(VitaBridgeScaleBindkeyStatus.UNVERIFIED)
    }

    fun markParsed(context: Context, address: String?): Boolean {
        if (current(context, address) == VitaBridgeScaleBindkeyStatus.VALID) return false
        update(context, address, VitaBridgeScaleBindkeyStatus.VALID, 0)
        return true
    }

    fun markDecryptFailure(context: Context, address: String?): Boolean {
        if (address.isNullOrBlank()) return false
        val previous = current(context, address)
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(address)
        val failures = prefs.getInt(FAILURES_SUFFIX, 0) + 1
        val status = if (failures >= MAX_FAILURES) {
            VitaBridgeScaleBindkeyStatus.INVALID
        } else {
            VitaBridgeScaleBindkeyStatus.UNVERIFIED
        }
        prefs.edit()
            .putString(STATUS_SUFFIX, status.name)
            .putInt(FAILURES_SUFFIX, failures)
            .apply()
        return previous != status
    }

    fun markKeyChanged(context: Context, address: String?): Boolean {
        if (current(context, address) == VitaBridgeScaleBindkeyStatus.UNVERIFIED) return false
        update(context, address, VitaBridgeScaleBindkeyStatus.UNVERIFIED, 0)
        return true
    }

    private fun update(
        context: Context,
        address: String?,
        status: VitaBridgeScaleBindkeyStatus,
        failures: Int,
    ) {
        if (address.isNullOrBlank()) return
        GBApplication.getDeviceSpecificSharedPrefs(address)
            .edit()
            .putString(STATUS_SUFFIX, status.name)
            .putInt(FAILURES_SUFFIX, failures)
            .apply()
    }
}
