package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Coverage for the Watchface Center empty/error state mapping and generic wearable capability routing.
 *
 * Guards that every state carries a concrete status value (a number or a real cause, never
 * subjective words like 良好/正常), a non-empty brand-neutral subtitle and action label, that
 * an error always wins over stale connectivity/cache inputs, and that all wearable devices
 * gracefully route to UPSTREAM_APP_MANAGER / INSTALLER_ONLY while scales remain excluded.
 */
class VitaBridgeWatchfaceCenterStateTest : TestBase() {

    private val subjectiveWords = listOf("良好", "正常", "很好", "优秀")

    private fun assertBrandNeutralAndConcrete(state: WatchfaceCenterState) {
        assertTrue("status must be non-empty", state.statusValue.isNotBlank())
        assertTrue("subtitle must be non-empty", state.subtitle.isNotBlank())
        assertTrue("action label must be non-empty", state.actionLabel.isNotBlank())
        subjectiveWords.forEach { word ->
            assertFalse("status must not use subjective word '$word'", state.statusValue.contains(word))
            assertFalse("subtitle must not use subjective word '$word'", state.subtitle.contains(word))
        }
        // No single-brand names or brand-specific file extensions in user-visible copies.
        listOf("荣耀", "华为", "小米", "Amazfit", "Garmin", ".hnt", ".hwt").forEach { brand ->
            assertFalse("copy must stay brand-neutral (found '$brand')", state.subtitle.contains(brand))
        }
    }

    @Test
    fun errorStateWinsOverConnectedAndCachedFaces() {
        val state = WatchfaceCenterState.resolve(
            isConnected = true,
            hasWatchfaces = true,
            errorMessage = "同步失败：连接中断",
        )
        assertTrue(state is WatchfaceCenterState.Error)
        assertEquals("同步失败：连接中断", state.statusValue)
        assertEquals("重试", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun disconnectedStateWhenNoConnectionAndNoError() {
        val state = WatchfaceCenterState.resolve(isConnected = false, hasWatchfaces = false, errorMessage = null)
        assertTrue(state is WatchfaceCenterState.Disconnected)
        assertEquals("0", state.statusValue)
        assertEquals("去连接设备", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun emptyStateWhenConnectedWithoutWatchfaces() {
        val state = WatchfaceCenterState.resolve(isConnected = true, hasWatchfaces = false, errorMessage = "")
        assertTrue(state is WatchfaceCenterState.Empty)
        assertEquals("0", state.statusValue)
        assertEquals("去连接设备", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun readyStateCarriesConcreteFaceCount() {
        val state = WatchfaceCenterState.resolve(isConnected = true, hasWatchfaces = true, errorMessage = null, faceCount = 3)
        assertTrue(state is WatchfaceCenterState.Ready)
        assertEquals("3", state.statusValue)
        assertEquals("管理表盘", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun blankErrorFallsBackToConcreteCauseWithoutSubjectiveWords() {
        val state = WatchfaceCenterState.resolve(isConnected = true, hasWatchfaces = false, errorMessage = "   ")
        assertTrue(state is WatchfaceCenterState.Empty)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun errorCopyWithBlankCauseStillHasConcreteFallback() {
        val state = WatchfaceCenterState.Error("")
        assertEquals("同步失败", state.statusValue)
        assertEquals("重试", state.actionLabel)
        assertBrandNeutralAndConcrete(state)
    }

    @Test
    fun everySealedVariantIsBrandNeutralAndNonEmpty() {
        val states = listOf(
            WatchfaceCenterState.Ready(3),
            WatchfaceCenterState.Empty,
            WatchfaceCenterState.Error("读取表盘失败"),
            WatchfaceCenterState.Disconnected,
        )
        assertEquals(4, states.size)
        states.forEach(::assertBrandNeutralAndConcrete)
        states.forEach { assertEquals(R.drawable.ic_vb_watchface, it.iconRes) }
    }

    @Test
    fun genericWearablesFallbackToUpstreamAppManagerOrInstallerOnly() {
        val pinetime = GBDevice("20:00:00:00:00:01", "InfiniTime", null, null, DeviceType.PINETIME_JF)
        val asteroid = GBDevice("20:00:00:00:00:02", "AsteroidOS", null, null, DeviceType.ASTEROIDOS)
        val colmi = GBDevice("20:00:00:00:00:03", "Colmi P10", null, null, DeviceType.COLMI_P10)
        val cmf = GBDevice("20:00:00:00:00:04", "CMF Watch Pro", null, null, DeviceType.NOTHING_CMF_WATCH_PRO)
        val bangle = GBDevice("20:00:00:00:00:05", "Bangle.js", null, null, DeviceType.BANGLEJS)

        val pinetimeProfile = VitaBridgeWatchfaces.deviceProfile(pinetime)
        assertNotNull("PineTime/InfiniTime must resolve a watchface profile", pinetimeProfile)
        assertEquals(VitaBridgeWatchfaces.ManagementMode.INSTALLER_ONLY, pinetimeProfile!!.mode)

        val asteroidProfile = VitaBridgeWatchfaces.deviceProfile(asteroid)
        assertNotNull("AsteroidOS must resolve a watchface profile", asteroidProfile)
        assertEquals(VitaBridgeWatchfaces.ManagementMode.INSTALLER_ONLY, asteroidProfile!!.mode)

        val colmiProfile = VitaBridgeWatchfaces.deviceProfile(colmi)
        assertNotNull("Colmi wearable must resolve a watchface profile", colmiProfile)
        assertEquals(VitaBridgeWatchfaces.ManagementMode.INSTALLER_ONLY, colmiProfile!!.mode)

        val cmfProfile = VitaBridgeWatchfaces.deviceProfile(cmf)
        assertNotNull("CMF Watch Pro must resolve a watchface profile", cmfProfile)
        assertEquals(VitaBridgeWatchfaces.ManagementMode.UPSTREAM_APP_MANAGER, cmfProfile!!.mode)
        assertNotNull(cmfProfile.managementActivity)

        val bangleProfile = VitaBridgeWatchfaces.deviceProfile(bangle)
        assertNotNull("Bangle.js must never return null", bangleProfile)
        assertTrue(
            "Bangle.js must route to UPSTREAM_APP_MANAGER or INSTALLER_ONLY",
            bangleProfile!!.mode == VitaBridgeWatchfaces.ManagementMode.UPSTREAM_APP_MANAGER ||
                bangleProfile.mode == VitaBridgeWatchfaces.ManagementMode.INSTALLER_ONLY,
        )
    }

    @Test
    fun scalesAndNonWearableSensorsStillReturnNullProfile() {
        val miScale = GBDevice("20:00:00:00:00:11", "Mi Scale", null, null, DeviceType.MISMARTSCALE)
        val genericScale = GBDevice("20:00:00:00:00:12", "Scale", null, null, DeviceType.GENERIC_WEIGHT_SCALE)
        val qnScale = GBDevice("20:00:00:00:00:13", "QN Scale", null, null, DeviceType.QN_SCALE)
        val chestStrap = GBDevice("20:00:00:00:00:14", "HRM Pro", null, null, DeviceType.GARMIN_HRM_PRO_PLUS)
        val pulseOx = GBDevice("20:00:00:00:00:15", "PulseOx", null, null, DeviceType.INNOVO_IP900BP_B)
        val unknown = GBDevice("20:00:00:00:00:16", "Unknown", null, null, DeviceType.UNKNOWN)

        assertNull(VitaBridgeWatchfaces.deviceProfile(miScale))
        assertNull(VitaBridgeWatchfaces.deviceProfile(genericScale))
        assertNull(VitaBridgeWatchfaces.deviceProfile(qnScale))
        assertNull(VitaBridgeWatchfaces.deviceProfile(chestStrap))
        assertNull(VitaBridgeWatchfaces.deviceProfile(pulseOx))
        assertNull(VitaBridgeWatchfaces.deviceProfile(unknown))

        assertFalse(VitaBridgeWatchfaces.supportsAnyWatchface(miScale))
        assertFalse(VitaBridgeWatchfaces.supportsAnyWatchface(genericScale))
        assertFalse(VitaBridgeWatchfaces.supportsAnyWatchface(qnScale))
    }
}
