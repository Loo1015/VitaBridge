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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.FileUpload
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Watchface
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetWatchfacesList
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetWatchfacesNames
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendWatchfaceOperation
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito
import java.util.UUID

class HuaweiWatchfaceSwitchTest : TestBase() {

    private val plainParams = object : HuaweiPacket.ParamsProvider() {
        override fun areTransactionsCrypted(): Boolean = false
    }

    private fun extractTlv(packet: HuaweiPacket): HuaweiTLV {
        val field = HuaweiPacket::class.java.getDeclaredField("tlv")
        field.isAccessible = true
        return field.get(packet) as HuaweiTLV
    }

    private fun buildOperationResponseBytes(resultCode: Int?): ByteArray {
        val packet = object : HuaweiPacket(plainParams) {
            init {
                serviceId = Watchface.id
                commandId = Watchface.WatchfaceOperation.id
                tlv = HuaweiTLV().apply {
                    if (resultCode != null) {
                        put(0x7f, resultCode)
                    }
                }
            }
        }
        return packet.serialize().first()
    }

    @Test
    fun hexIdsWithInternalAndTrailingFRoundTripLosslessly() {
        for (id in listOf("12f34F56", "deadbeef", "123456ff", "90001234")) {
            val uuid = HuaweiWatchfaceManager.toWatchfaceUUID(id)
            assertEquals("Round-trip failed for $id", id, HuaweiWatchfaceManager.toWatchfaceId(uuid))
        }

        // Cold UUID lookup (never registered in map) must still preserve internal f/F and strip only trailing padding.
        val coldUuid = UUID.fromString("12f34560-ffff-ffff-ffff-ffffffffffff")
        assertEquals("12f34560", HuaweiWatchfaceManager.toWatchfaceId(coldUuid))
    }

    @Test
    fun nonHexAndOver32CharIdsConvertToUuidAndBackWithoutThrowing() {
        val nonHexId = "hw_custom-wf_01"
        val longId = "a1b2c3d4e5f60718293a4b5c6d7e8f901234567890"
        val emptyId = ""

        for (id in listOf(nonHexId, longId, emptyId)) {
            val uuid = HuaweiWatchfaceManager.toWatchfaceUUID(id)
            assertNotNull(uuid)
            assertEquals(id, HuaweiWatchfaceManager.toWatchfaceId(uuid))
        }
    }

    @Test
    fun watchfaceOperationRequestHandlesEmptyVersionAndUnderscoreInId() {
        // Explicit (id, version) constructor preserves underscores in ID and empty version.
        val explicitReq = Watchface.WatchfaceOperation.Request(
            plainParams,
            "wf_with_underscore",
            "",
            Watchface.WatchfaceOperation.operationActive,
        )
        val explicitTlv = extractTlv(explicitReq)
        assertEquals("wf_with_underscore", explicitTlv.getString(0x01))
        assertEquals("", explicitTlv.getString(0x02))
        assertEquals(Watchface.WatchfaceOperation.operationActive, explicitTlv.getByte(0x03))

        // Legacy fileName constructor must not throw ArrayIndexOutOfBoundsException on empty version or missing '_'.
        val trailingUnderscoreReq = Watchface.WatchfaceOperation.Request(
            plainParams,
            "12345_",
            Watchface.WatchfaceOperation.operationActive,
        )
        assertEquals("12345", extractTlv(trailingUnderscoreReq).getString(0x01))
        assertEquals("", extractTlv(trailingUnderscoreReq).getString(0x02))

        val noUnderscoreReq = Watchface.WatchfaceOperation.Request(
            plainParams,
            "12345",
            Watchface.WatchfaceOperation.operationDelete,
        )
        assertEquals("12345", extractTlv(noUnderscoreReq).getString(0x01))
        assertEquals("", extractTlv(noUnderscoreReq).getString(0x02))

        // Multi-underscore legacy name keeps full version tail via split("_", 2).
        val multiUnderscore = Watchface.WatchfaceOperation.splitFileName("12345_1.2.3_beta")
        assertEquals("12345", multiUnderscore[0])
        assertEquals("1.2.3_beta", multiUnderscore[1])

        // FileUpload.Request with empty watchface version must not throw ArrayIndexOutOfBoundsException.
        val uploadReq = FileUpload.FileInfoSend.Request(
            plainParams,
            1024,
            "12345_",
            FileUpload.Filetype.watchface,
            null,
            null,
            null,
            null,
        )
        val uploadTlv = extractTlv(uploadReq)
        assertEquals("12345", uploadTlv.getString(0x05))
        assertEquals("", uploadTlv.getString(0x06))
    }

    @Test
    fun huaweiPacketParsesWatchfaceOperationResponseAndResultCode() {
        val okPacket = HuaweiPacket(plainParams).parse(
            buildOperationResponseBytes(Watchface.WatchfaceOperation.RESULT_SUCCESS)
        )
        assertTrue(okPacket is Watchface.WatchfaceOperation.Response)
        okPacket as Watchface.WatchfaceOperation.Response
        okPacket.parseTlv()
        assertTrue(okPacket.hasResultCode)
        assertEquals(Watchface.WatchfaceOperation.RESULT_SUCCESS, okPacket.resultCode)
        assertTrue(okPacket.isSuccess())

        val failPacket = HuaweiPacket(plainParams).parse(buildOperationResponseBytes(100001))
        assertTrue(failPacket is Watchface.WatchfaceOperation.Response)
        failPacket as Watchface.WatchfaceOperation.Response
        failPacket.parseTlv()
        assertTrue(failPacket.hasResultCode)
        assertEquals(100001, failPacket.resultCode)
        assertFalse(failPacket.isSuccess())
    }

    @Test
    fun watchfaceManagerDoesNotThrowNpeWhenInstalledListIsNull() {
        val support = Mockito.mock(HuaweiSupportProvider::class.java)
        Mockito.`when`(support.paramsProvider).thenReturn(plainParams)
        Mockito.`when`(support.isBLE()).thenReturn(true)
        val manager = Mockito.spy(HuaweiWatchfaceManager(support))
        Mockito.doNothing().`when`(manager).requestWatchfaceList()
        val uuid = HuaweiWatchfaceManager.toWatchfaceUUID("12f3456")

        // None of these may throw NPE before 0x27/0x02 completes.
        manager.handleWatchfaceList()
        manager.updateWatchfaceNames()
        assertEquals("12f3456_", manager.getFullFileName(uuid))
        manager.setWatchface(uuid)
        manager.deleteWatchface(uuid)
        Mockito.verify(manager, Mockito.times(2)).requestWatchfaceList()

        // All 3 watchface requests must configure a response timeout.
        val timeoutField = nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.Request::class.java
            .getDeclaredField("timeout")
            .apply { isAccessible = true }
        val opReq = SendWatchfaceOperation(support, "wf_id", "1.0.0", Watchface.WatchfaceOperation.operationActive)
        val listReq = GetWatchfacesList(support)
        val namesReq = GetWatchfacesNames(support, emptyList())
        assertTrue((timeoutField.get(opReq) as Int) > 0)
        assertTrue((timeoutField.get(listReq) as Int) > 0)
        assertTrue((timeoutField.get(namesReq) as Int) > 0)
    }
}
