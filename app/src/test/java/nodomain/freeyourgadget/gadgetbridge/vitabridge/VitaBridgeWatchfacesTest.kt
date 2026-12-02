package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Watchface
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VitaBridgeWatchfacesTest : TestBase() {
    @Test
    fun compatibilityChecksPairedModelAndScreen() {
        val honor = GBDevice("10:00:00:00:00:01", "Band", "Huawei", null, DeviceType.HONORBAND10)
        val huawei = GBDevice("10:00:00:00:00:02", "Band", "Honor", null, DeviceType.HUAWEIBAND10)
        assertEquals("荣耀设备需要 .hnt 表盘", VitaBridgeWatchfaces.compatibility(honor, "hwt", "HWHD07"))
        assertEquals("华为设备需要 .hwt 表盘", VitaBridgeWatchfaces.compatibility(huawei, "hnt", "HNHD05"))
        assertEquals("连接设备后才能确认屏幕规格", VitaBridgeWatchfaces.compatibility(honor, "hnt", "HNHD05"))
        HuaweiDeviceStateManager.get(honor).setWatchfaceDeviceParams(Watchface.WatchfaceDeviceParams().apply {
            width = 256
            height = 402
        })
        assertNull(VitaBridgeWatchfaces.compatibility(honor, "hnt", "HNHD05"))
        assertEquals("表盘屏幕规格与设备不符", VitaBridgeWatchfaces.compatibility(honor, "hnt", "HNHD02"))
    }

    @Test
    fun supportsAllMajorWearableBrandsAndExcludesScales() {
        val xiaomi = GBDevice("10:00:00:00:00:11", "Mi Band 9", null, null, DeviceType.MIBAND9)
        val amazfit = GBDevice("10:00:00:00:00:12", "GTR 4", null, null, DeviceType.AMAZFITGTR4)
        val pebble = GBDevice("10:00:00:00:00:13", "Pebble", null, null, DeviceType.PEBBLE)
        val fossil = GBDevice("10:00:00:00:00:14", "Fossil HR", null, null, DeviceType.FOSSILQHYBRID)
        val scale = GBDevice("10:00:00:00:00:15", "Mi Scale", null, null, DeviceType.MISMARTSCALE)
        val chestStrap = GBDevice("10:00:00:00:00:16", "HRM Pro", null, null, DeviceType.GARMIN_HRM_PRO_PLUS)

        val xiaomiProfile = VitaBridgeWatchfaces.deviceProfile(xiaomi)
        assertNotNull(xiaomiProfile)
        assertEquals("小米 / Redmi", xiaomiProfile!!.brandLabel)
        assertNull(VitaBridgeWatchfaces.compatibility(xiaomi, "bin", ""))
        assertNotNull(VitaBridgeWatchfaces.compatibility(xiaomi, "hnt", ""))

        val amazfitProfile = VitaBridgeWatchfaces.deviceProfile(amazfit)
        assertNotNull(amazfitProfile)
        assertEquals("Amazfit / 华米", amazfitProfile!!.brandLabel)
        assertNull(VitaBridgeWatchfaces.compatibility(amazfit, "zpk", ""))
        assertNull(VitaBridgeWatchfaces.compatibility(amazfit, "bin", ""))

        val pebbleProfile = VitaBridgeWatchfaces.deviceProfile(pebble)
        assertNotNull(pebbleProfile)
        assertEquals(VitaBridgeWatchfaces.ManagementMode.UPSTREAM_APP_MANAGER, pebbleProfile!!.mode)
        assertNull(VitaBridgeWatchfaces.compatibility(pebble, "pbw", ""))
        assertNotNull(VitaBridgeWatchfaces.compatibility(pebble, "hwt", ""))

        val fossilProfile = VitaBridgeWatchfaces.deviceProfile(fossil)
        assertNotNull(fossilProfile)
        assertEquals(VitaBridgeWatchfaces.ManagementMode.DESIGNER, fossilProfile!!.mode)
        assertNull(VitaBridgeWatchfaces.compatibility(fossil, "wfb", ""))

        assertFalse(VitaBridgeWatchfaces.supportsAnyWatchface(scale))
        assertFalse(VitaBridgeWatchfaces.supportsAnyWatchface(chestStrap))
    }

    @Test
    fun recognizesAllWatchfaceExtensionsWithoutHijackingFirmwareFiles() {
        assertEquals("hnt", VitaBridgeWatchfaces.extension("dial.HNT"))
        assertEquals("hwt", VitaBridgeWatchfaces.extension("dial.hwt"))
        assertEquals("bin", VitaBridgeWatchfaces.extension("miband9.bin"))
        assertEquals("zpk", VitaBridgeWatchfaces.extension("gtr4.zpk"))
        assertEquals("wfz", VitaBridgeWatchfaces.extension("stratos.wfz"))
        assertEquals("pbw", VitaBridgeWatchfaces.extension("retro.pbw"))
        assertEquals("wfb", VitaBridgeWatchfaces.extension("hybrid.wfb"))
        assertEquals("prg", VitaBridgeWatchfaces.extension("garmin.prg"))
        assertNull(VitaBridgeWatchfaces.extension("notes.txt"))

        // Exclusive watchface extensions can auto-route from external "Open With"
        assertTrue(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("a.hnt"))
        assertTrue(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("a.hwt"))
        assertTrue(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("a.zpk"))
        assertTrue(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("a.wfz"))
        assertTrue(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("a.pbw"))
        assertTrue(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("a.wfb"))

        // Generic .bin/.zip/.prg must NOT hijack external firmware / route opens
        assertFalse(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("firmware.bin"))
        assertFalse(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("bundle.zip"))
        assertFalse(VitaBridgeWatchfaces.isExclusiveWatchfaceExtension("app.prg"))
    }

    @Test
    fun libraryTitlePersistsAndCleansUp() {
        val fileName = "${"b".repeat(64)}.bin"
        VitaBridgeWatchfaces.saveLibraryTitle(app, fileName, "CyberBand9")
        assertEquals("CyberBand9", VitaBridgeWatchfaces.libraryTitle(app, fileName))
        VitaBridgeWatchfaces.removeLibraryMeta(app, fileName)
        assertNull(VitaBridgeWatchfaces.libraryTitle(app, fileName))
    }

    @Test
    fun removingLibraryFileKeepsInstalledFaceAndLocalEdits() {
        val address = "10:00:00:00:00:03"
        val id = "191870300"
        val watchface = Watchface.InstalledWatchfaceInfo(HuaweiTLV()
            .put(0x03, id).put(0x04, "1.0.0").put(0x05, 3.toByte()))
        val file = File(VitaBridgeWatchfaces.directory(app), "${"a".repeat(64)}.hnt")
        file.writeText("test package")
        VitaBridgeWatchfaces.rememberUpload(app, address, "${id}_1.0.0",
            VitaBridgeWatchfaces.libraryUri(app, file), "CyberNeon", null)
        val note = VitaBridgeWatchfaces.Note("霓虹", "训练时使用")
        VitaBridgeWatchfaces.saveNote(app, address, id, note)
        VitaBridgeWatchfaces.publish(app, address, listOf(watchface), emptyMap())

        assertTrue(file.delete())
        assertEquals(file.name, VitaBridgeWatchfaces.packageName(app, address, id))
        assertEquals("CyberNeon", VitaBridgeWatchfaces.importedTitle(app, address, id))
        assertEquals(note, VitaBridgeWatchfaces.note(app, address, id))
        assertEquals(VitaBridgeWatchfaces.Face(id, "", "1.0.0", current = true, factory = true),
            VitaBridgeWatchfaces.snapshot(app, address)?.faces?.single())
    }
}
