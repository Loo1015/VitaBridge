package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Watchface
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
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
