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

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper.KeyFormatKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeAuthKeyGuideHelperTest {
    private val huamiValidator: (String) -> Boolean = { key ->
        key.startsWith("0x") && key.toByteArray().size >= 34
    }

    private val xiaomiValidator: (String) -> Boolean = { key ->
        val trimmed = key.trim()
        trimmed.toByteArray().size == 32 ||
            (trimmed.startsWith("0x") && trimmed.toByteArray().size == 34) ||
            trimmed.matches(Regex("^[0-9]+$"))
    }

    private val token24Validator: (String) -> Boolean = { key ->
        var hex = key.trim()
        if (hex.startsWith("0x")) hex = hex.substring(2)
        hex.length == 24 && hex.matches(Regex("[0-9a-fA-F]+"))
    }

    private val scooter64Validator: (String) -> Boolean = { key ->
        val trimmed = key.trim()
        trimmed.toByteArray().size == 64 || (trimmed.startsWith("0x") && trimmed.toByteArray().size == 66)
    }

    private val scale32Validator: (String) -> Boolean = { key ->
        val cleaned = key.trim().let { if (it.startsWith("0x", ignoreCase = true)) it.substring(2) else it }
            .replace(Regex("[\\s:-]+"), "")
        cleaned.length == 32 && cleaned.matches(Regex("[0-9a-fA-F]+"))
    }

    @Test
    fun normalizeAuthKeyPrepends0xFor32HexHuamiWithoutCorruptingOtherFormats() {
        val raw32 = "0123456789abcdef0123456789abcdef"
        assertEquals("0x$raw32", VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(raw32, huamiValidator))

        val spaced32 = "0123 4567:89ab-cdef 0123456789abcdef"
        assertEquals("0x$raw32", VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(spaced32, huamiValidator))

        val upperPrefix = "0X$raw32"
        assertEquals("0x$raw32", VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(upperPrefix, huamiValidator))

        val prefixedSpaced32 = "0x0123 4567:89ab-cdef 0123 4567 89ab cdef"
        assertEquals("0x$raw32", VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(prefixedSpaced32, huamiValidator))

        // Xiaomi plaintext numeric User ID must remain untouched (never prefixed with 0x).
        assertEquals("1234567890", VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(" 1234567890 ", xiaomiValidator))

        // 24-hex Mi Home cloud token (Roidmi / MagicTouch) must remain untouched.
        val token24 = "00112233445566778899aabb"
        assertEquals(token24, VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(" $token24 ", token24Validator))
        assertEquals("0x$token24", VitaBridgeAuthKeyGuideHelper.normalizeAuthKey("0X$token24", token24Validator))

        // 64-hex Xiaomi Scooter key must remain untouched.
        val scooter64 = "a".repeat(64)
        assertEquals(scooter64, VitaBridgeAuthKeyGuideHelper.normalizeAuthKey(scooter64, scooter64Validator))

        // Test device password "hunter2" must remain untouched.
        assertEquals("hunter2", VitaBridgeAuthKeyGuideHelper.normalizeAuthKey("hunter2") { it == "hunter2" })
    }

    @Test
    fun resolveGuidanceRoutesWearablesAndScalesToBilingualDocsAndPreservesSpecializedUpstreamDocs() {
        val huamiZh = VitaBridgeAuthKeyGuideHelper.resolveGuidance(
            authHelpUrl = "https://gadgetbridge.org/basics/pairing/huami-xiaomi-server/",
            deviceKind = DeviceCoordinator.DeviceKind.FITNESS_BAND,
            isChinese = true,
            validator = huamiValidator,
        )
        assertEquals(KeyFormatKind.HEX_32_WEARABLE, huamiZh.formatKind)
        assertEquals("https://vitabridge.org/docs/pairing-key/", huamiZh.helpUrl)
        assertTrue(huamiZh.usesVitaBridgeDocs)

        val scaleEn = VitaBridgeAuthKeyGuideHelper.resolveGuidance(
            authHelpUrl = "https://gadgetbridge.org/basics/pairing/#authentication-key",
            deviceKind = DeviceCoordinator.DeviceKind.SCALE,
            isChinese = false,
            validator = scale32Validator,
        )
        assertEquals(KeyFormatKind.HEX_32_SCALE, scaleEn.formatKind)
        assertEquals("https://vitabridge.org/en/docs/pairing-key/", scaleEn.helpUrl)
        assertTrue(scaleEn.usesVitaBridgeDocs)

        val token24 = VitaBridgeAuthKeyGuideHelper.resolveGuidance(
            authHelpUrl = "https://gadgetbridge.org/basics/pairing/#authentication-key",
            deviceKind = DeviceCoordinator.DeviceKind.VACUUM,
            isChinese = true,
            validator = token24Validator,
        )
        assertEquals(KeyFormatKind.HEX_24_CLOUD_TOKEN, token24.formatKind)
        assertEquals("https://gadgetbridge.org/basics/pairing/#authentication-key", token24.helpUrl)
        assertFalse(token24.usesVitaBridgeDocs)

        val scooter = VitaBridgeAuthKeyGuideHelper.resolveGuidance(
            authHelpUrl = "https://gadgetbridge.org/gadgets/scooters/xiaomi/#auth-key",
            deviceKind = DeviceCoordinator.DeviceKind.SCOOTER,
            isChinese = false,
            validator = scooter64Validator,
        )
        assertEquals(KeyFormatKind.HEX_64_SCOOTER, scooter.formatKind)
        assertEquals("https://gadgetbridge.org/gadgets/scooters/xiaomi/#auth-key", scooter.helpUrl)
        assertFalse(scooter.usesVitaBridgeDocs)

        val cmf = VitaBridgeAuthKeyGuideHelper.resolveGuidance(
            authHelpUrl = "https://gadgetbridge.org/basics/pairing/nothing-cmf-server/",
            deviceKind = DeviceCoordinator.DeviceKind.WATCH,
            isChinese = true,
            validator = huamiValidator,
        )
        assertEquals(KeyFormatKind.SPECIAL_UPSTREAM, cmf.formatKind)
        assertEquals("https://gadgetbridge.org/basics/pairing/nothing-cmf-server/", cmf.helpUrl)
        assertFalse(cmf.usesVitaBridgeDocs)

        val fossil = VitaBridgeAuthKeyGuideHelper.resolveGuidance(
            authHelpUrl = "https://gadgetbridge.org/basics/pairing/fossil-server/",
            deviceKind = DeviceCoordinator.DeviceKind.WATCH,
            isChinese = false,
            validator = huamiValidator,
        )
        assertEquals(KeyFormatKind.SPECIAL_UPSTREAM, fossil.formatKind)
        assertEquals("https://gadgetbridge.org/basics/pairing/fossil-server/", fossil.helpUrl)
        assertFalse(fossil.usesVitaBridgeDocs)
    }

    @Test
    fun inAppDocResourcesDistinguishWearablesFromScales() {
        assertEquals(
            R.string.vb_auth_key_doc_title_wearable,
            VitaBridgeAuthKeyGuideHelper.docTitleResFor(KeyFormatKind.HEX_32_WEARABLE),
        )
        assertEquals(
            R.string.vb_auth_key_doc_body_wearable,
            VitaBridgeAuthKeyGuideHelper.docBodyResFor(KeyFormatKind.HEX_32_WEARABLE),
        )
        assertEquals(
            R.string.vb_auth_key_doc_title_scale,
            VitaBridgeAuthKeyGuideHelper.docTitleResFor(KeyFormatKind.HEX_32_SCALE),
        )
        assertEquals(
            R.string.vb_auth_key_doc_body_scale,
            VitaBridgeAuthKeyGuideHelper.docBodyResFor(KeyFormatKind.HEX_32_SCALE),
        )
    }
}
