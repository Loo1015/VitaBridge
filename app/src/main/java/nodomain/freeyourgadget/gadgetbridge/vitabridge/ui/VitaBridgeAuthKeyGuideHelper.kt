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
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.core.os.ConfigurationCompat
import androidx.core.view.isVisible
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import java.util.Locale

/**
 * Pure-logic auth key normalizer and brand-neutral Direction A guide router for
 * [nodomain.freeyourgadget.gadgetbridge.activities.AuthKeyActivity].
 */
object VitaBridgeAuthKeyGuideHelper {
    const val PAIRING_KEY_DOC_URL_ZH = "https://vitabridge.org/docs/pairing-key/"
    const val PAIRING_KEY_DOC_URL_EN = "https://vitabridge.org/en/docs/pairing-key/"

    enum class KeyFormatKind {
        HEX_32_WEARABLE,
        HEX_32_SCALE,
        HEX_24_CLOUD_TOKEN,
        HEX_64_SCOOTER,
        SPECIAL_UPSTREAM,
    }

    data class AuthKeyGuidance(
        val formatKind: KeyFormatKind,
        val helpUrl: String?,
        val usesVitaBridgeDocs: Boolean,
    )

    @JvmStatic
    fun vitabridgePairingKeyUrl(isChinese: Boolean): String =
        if (isChinese) PAIRING_KEY_DOC_URL_ZH else PAIRING_KEY_DOC_URL_EN

    @JvmStatic
    fun isChineseLanguage(context: Context): Boolean {
        val locale = ConfigurationCompat.getLocales(context.resources.configuration)[0] ?: Locale.getDefault()
        return locale.language == "zh"
    }

    /**
     * Normalizes pasted auth keys without corrupting plaintext numeric User IDs, 24-char cloud
     * tokens, 64-char scooter keys, or test credentials:
     * 1. Trims whitespace and folds uppercase `0X` prefix to `0x`.
     * 2. If [validator] already accepts that value, returns it unchanged.
     * 3. Otherwise strips whitespace/colons/hyphens from hex inputs and, for 32-hex inputs missing
     *    `0x`, tries adding `0x` so `InitOperation` decodes the 16-byte key instead of reading ASCII.
     */
    @JvmStatic
    fun normalizeAuthKey(rawInput: String, validator: (String) -> Boolean): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""

        val normalizedPrefix = foldHexPrefix(trimmed)
        val hasSeparators = normalizedPrefix.any { it.isWhitespace() || it == ':' || it == '-' }
        if (normalizedPrefix.startsWith("0x") && hasSeparators) {
            val noSeparators = foldHexPrefix(normalizedPrefix.replace(Regex("[\\s:-]+"), ""))
            val hexBody = noSeparators.substring(2)
            val isHexLen = hexBody.length in setOf(24, 32, 64) && hexBody.all {
                it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
            }
            if (isHexLen && validator(noSeparators)) {
                return noSeparators
            }
        }
        if (validator(normalizedPrefix)) {
            return normalizedPrefix
        }

        val noSeparators = foldHexPrefix(normalizedPrefix.replace(Regex("[\\s:-]+"), ""))
        val hasPrefix = noSeparators.startsWith("0x")
        val hexBody = if (hasPrefix) noSeparators.substring(2) else noSeparators
        val isHexBody = hexBody.isNotEmpty() && hexBody.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }
        if (isHexBody) {
            if (validator(noSeparators)) {
                return noSeparators
            }
            if (!hasPrefix && hexBody.length == 32) {
                val withPrefix = "0x$hexBody"
                if (validator(withPrefix)) {
                    return withPrefix
                }
            }
        }

        return normalizedPrefix
    }

    @JvmStatic
    fun resolveGuidance(
        authHelpUrl: String?,
        deviceKind: DeviceCoordinator.DeviceKind,
        isChinese: Boolean,
        validator: (String) -> Boolean,
    ): AuthKeyGuidance {
        val accepts24 = validator("a".repeat(24))
        val accepts32 = validator("0x" + "a".repeat(32)) || validator("a".repeat(32))
        val accepts64NoPrefix = validator("a".repeat(64))

        if (accepts24 && !accepts32) {
            return AuthKeyGuidance(
                formatKind = KeyFormatKind.HEX_24_CLOUD_TOKEN,
                helpUrl = authHelpUrl,
                usesVitaBridgeDocs = false,
            )
        }

        val isScooter = deviceKind == DeviceCoordinator.DeviceKind.SCOOTER ||
            authHelpUrl?.contains("scooters", ignoreCase = true) == true ||
            (accepts64NoPrefix && !accepts32)
        if (isScooter) {
            return AuthKeyGuidance(
                formatKind = KeyFormatKind.HEX_64_SCOOTER,
                helpUrl = authHelpUrl,
                usesVitaBridgeDocs = false,
            )
        }

        val isDefaultOrHuamiXiaomi = authHelpUrl.isNullOrBlank() ||
            authHelpUrl.contains("#authentication-key") ||
            authHelpUrl.contains("huami-xiaomi-server")
        if (!isDefaultOrHuamiXiaomi && deviceKind != DeviceCoordinator.DeviceKind.SCALE) {
            return AuthKeyGuidance(
                formatKind = KeyFormatKind.SPECIAL_UPSTREAM,
                helpUrl = authHelpUrl,
                usesVitaBridgeDocs = false,
            )
        }

        val docUrl = if (authHelpUrl == null && deviceKind != DeviceCoordinator.DeviceKind.SCALE) {
            null
        } else {
            vitabridgePairingKeyUrl(isChinese)
        }
        val kind = if (deviceKind == DeviceCoordinator.DeviceKind.SCALE) {
            KeyFormatKind.HEX_32_SCALE
        } else {
            KeyFormatKind.HEX_32_WEARABLE
        }
        return AuthKeyGuidance(
            formatKind = kind,
            helpUrl = docUrl,
            usesVitaBridgeDocs = docUrl != null,
        )
    }

    @StringRes
    @JvmStatic
    fun docTitleResFor(formatKind: KeyFormatKind): Int = when (formatKind) {
        KeyFormatKind.HEX_32_SCALE -> R.string.vb_auth_key_doc_title_scale
        else -> R.string.vb_auth_key_doc_title_wearable
    }

    @StringRes
    @JvmStatic
    fun docBodyResFor(formatKind: KeyFormatKind): Int = when (formatKind) {
        KeyFormatKind.HEX_32_SCALE -> R.string.vb_auth_key_doc_body_scale
        else -> R.string.vb_auth_key_doc_body_wearable
    }

    @StringRes
    @JvmStatic
    fun warningResFor(formatKind: KeyFormatKind): Int? = when (formatKind) {
        KeyFormatKind.HEX_32_WEARABLE -> R.string.vb_auth_key_guide_warning_wearable
        KeyFormatKind.HEX_32_SCALE -> R.string.vb_auth_key_guide_warning
        else -> null
    }

    @JvmStatic
    fun showInAppGuideDialog(
        context: Context,
        guidance: AuthKeyGuidance,
        onOpenOnline: (String) -> Unit,
    ): AlertDialog {
        val onlineUrl = guidance.helpUrl?.takeIf { it.isNotBlank() }
        return VitaBridgeDialogs.showConfirm(
            context = context,
            title = context.getText(docTitleResFor(guidance.formatKind)),
            message = context.getText(docBodyResFor(guidance.formatKind)),
            positiveLabel = context.getText(R.string.vb_auth_key_doc_dismiss),
            negativeLabel = if (onlineUrl != null) {
                context.getText(R.string.vb_auth_key_doc_open_online)
            } else {
                null
            },
            onCancel = onlineUrl?.let { url -> { onOpenOnline(url) } },
            onConfirm = {},
        )
    }

    @JvmStatic
    fun bindGuideViews(
        root: View,
        guidance: AuthKeyGuidance,
        onOpenHelp: () -> Unit,
    ) {
        val formatHintView = root.findViewById<TextView>(R.id.vb_auth_key_format_hint)
        val guideCard = root.findViewById<View>(R.id.vb_auth_key_guide_card)
        val guideTitleView = root.findViewById<TextView>(R.id.vb_auth_key_guide_title)
        val guideStepsView = root.findViewById<TextView>(R.id.vb_auth_key_guide_steps)
        val guideWarningView = root.findViewById<TextView>(R.id.vb_auth_key_guide_warning)
        val helpButton = root.findViewById<Button>(R.id.vb_auth_key_help_button)

        formatHintView?.setText(
            when (guidance.formatKind) {
                KeyFormatKind.HEX_32_WEARABLE -> R.string.vb_auth_key_format_wearable
                KeyFormatKind.HEX_32_SCALE -> R.string.vb_auth_key_format_scale
                KeyFormatKind.HEX_24_CLOUD_TOKEN -> R.string.vb_auth_key_format_token24
                KeyFormatKind.HEX_64_SCOOTER -> R.string.vb_auth_key_format_scooter64
                KeyFormatKind.SPECIAL_UPSTREAM -> R.string.vb_auth_key_format_upstream
            }
        )

        guideCard?.isVisible = true
        guideTitleView?.setText(R.string.vb_auth_key_guide_title)
        guideStepsView?.setText(
            when (guidance.formatKind) {
                KeyFormatKind.HEX_32_WEARABLE -> R.string.vb_auth_key_guide_steps_wearable
                KeyFormatKind.HEX_32_SCALE -> R.string.vb_auth_key_guide_steps_scale
                KeyFormatKind.HEX_24_CLOUD_TOKEN,
                KeyFormatKind.HEX_64_SCOOTER,
                KeyFormatKind.SPECIAL_UPSTREAM -> R.string.vb_auth_key_guide_steps_other
            }
        )
        val warningRes = warningResFor(guidance.formatKind)
        guideWarningView?.apply {
            isVisible = warningRes != null
            if (warningRes != null) {
                setText(warningRes)
            }
        }

        val hasHelp = guidance.usesVitaBridgeDocs || !guidance.helpUrl.isNullOrBlank()
        helpButton?.apply {
            isVisible = hasHelp
            setOnClickListener {
                if (hasHelp) {
                    onOpenHelp()
                }
            }
        }
    }

    private fun foldHexPrefix(value: String): String =
        if (value.startsWith("0X")) "0x" + value.substring(2) else value
}
