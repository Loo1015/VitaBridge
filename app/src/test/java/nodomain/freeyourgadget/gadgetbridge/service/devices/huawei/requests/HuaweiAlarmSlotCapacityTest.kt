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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests

import android.content.Context
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Alarms
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito

class HuaweiAlarmSlotCapacityTest : TestBase() {

    private companion object {
        const val GT5_MAC = "70:A7:03:AA:05:01"
        const val BAND_MAC = "70:A7:03:AA:10:02"
        const val DYNAMIC_MAC = "70:A7:03:AA:12:03"
    }

    private val plainParams = object : HuaweiPacket.ParamsProvider() {
        override fun areTransactionsCrypted(): Boolean = false
        override fun getSliceSize(): Int = 0xF4
    }

    @Before
    fun clearPrefs() {
        val ctx = GBApplication.getContext()
        listOf(GT5_MAC, BAND_MAC, DYNAMIC_MAC).forEach { mac ->
            ctx.getSharedPreferences(HuaweiState.getCapabilitiesSharedPreferencesName(mac), Context.MODE_PRIVATE)
                .edit(commit = true) { clear() }
            GBApplication.getDeviceSpecificSharedPrefs(mac).edit(commit = true) { clear() }
        }
    }

    private fun createDevice(mac: String, name: String, type: DeviceType): GBDevice =
        GBDevice(mac, name, name, null, type)

    private fun mockSupport(device: GBDevice, state: HuaweiState, saved: MutableList<Alarm>): HuaweiSupportProvider {
        val support = Mockito.mock(HuaweiSupportProvider::class.java)
        Mockito.`when`(support.getDevice()).thenReturn(device)
        Mockito.`when`(support.getDeviceMac()).thenReturn(device.address)
        Mockito.`when`(support.getDeviceState()).thenReturn(state)
        Mockito.`when`(support.getParamsProvider()).thenReturn(plainParams)
        Mockito.doAnswer { inv ->
            @Suppress("UNCHECKED_CAST")
            val alarms = inv.getArgument<Array<Alarm>>(0)
            saved.clear()
            saved.addAll(alarms)
            null
        }.`when`(support).saveAlarms(Mockito.any())
        return support
    }

    private fun buildEventAlarmListResponse(entries: List<Alarms.EventAlarm>): Alarms.EventAlarmsList.Response {
        val listTlv = HuaweiTLV()
        entries.forEach { listTlv.put(0x82, it.asTlv()) }
        val response = Alarms.EventAlarmsList.Response(plainParams)
        response.serviceId = Alarms.id
        response.commandId = Alarms.EventAlarmsList.id.toByte()
        response.tlv = HuaweiTLV().put(0x81, listTlv)
        response.parseTlv()
        return response
    }

    @Test
    fun harmonyWatchDefaultsToTenEventAlarmSlots() {
        val gt5 = createDevice(GT5_MAC, "HUAWEI WATCH GT 5-123", DeviceType.HUAWEIWATCHGT5)
        val state = HuaweiDeviceStateManager.get(gt5)
        state.addCommandsForService(0x08, byteArrayOf(0x01, 0x03))

        assertFalse(state.supportsSmartAlarm(gt5))
        assertEquals(10, state.getEventAlarmSlotCount(gt5))
        assertEquals(10, gt5.deviceCoordinator.getAlarmSlotCount(gt5))
    }

    @Test
    fun legacyBandKeepsFiveEventSlotsAndExpandsToFourteenWithSleepModeSync() {
        val band = createDevice(BAND_MAC, "HONOR Band 10-456", DeviceType.HONORBAND10)
        val state = HuaweiDeviceStateManager.get(band)
        state.addCommandsForService(0x08, byteArrayOf(0x01, 0x02, 0x03))

        assertEquals(5, state.getEventAlarmSlotCount(band))
        assertEquals(6, band.deviceCoordinator.getAlarmSlotCount(band))

        state.addCommandsForService(0x07, byteArrayOf(0x16, 0x35))
        assertTrue(state.supportsSyncSleepMode())
        assertEquals(14, state.getEventAlarmSlotCount(band))
        assertEquals(15, band.deviceCoordinator.getAlarmSlotCount(band))
    }

    @Test
    fun getEventAlarmListHandlesIndicesAboveEightPersistsCapacityAndAvoidsDbLimitTruncation() {
        val gt5 = createDevice(DYNAMIC_MAC, "HUAWEI WATCH GT 5-789", DeviceType.HUAWEIWATCHGT5)
        val state = HuaweiDeviceStateManager.get(gt5)
        state.addCommandsForService(0x08, byteArrayOf(0x01, 0x03))

        // Persist device in DB so DBHelper.getAlarms queries against a real Device row.
        GBApplication.acquireDB().use { db ->
            val session = db.daoSession
            DBHelper.getDevice(gt5, session)
        }

        // Send active alarms across indices 1..12 with gaps at 4 and 9 (tests >8 bit overflow too).
        val activeIndices = listOf(1, 2, 3, 5, 6, 7, 8, 10, 11, 12)
        val watchAlarms = activeIndices.map { idx ->
            Alarms.EventAlarm(idx.toByte(), true, (6 + idx % 12).toByte(), (idx * 3).toByte(), 0, "Alarm $idx")
        }

        val captured = mutableListOf<Alarm>()
        val support = mockSupport(gt5, state, captured)
        val req = GetEventAlarmList(support)
        val response = buildEventAlarmListResponse(watchAlarms)
        assertTrue(req.handleResponse(response))
        req.processResponse()

        // Capacity expands to 12 and persists across a fresh HuaweiState instance.
        assertEquals(12, state.getEventAlarmSlotCount(gt5))
        assertEquals(12, HuaweiState(DYNAMIC_MAC).getEventAlarmSlotCount(gt5))

        // All 12 slots saved: 10 active + 2 unused gaps (positions 3 and 8 for indices 4 and 9).
        assertEquals(12, captured.size)
        val byPos = captured.associateBy { it.position }
        assertTrue(byPos.getValue(3).unused)
        assertTrue(byPos.getValue(8).unused)
        activeIndices.forEach { idx ->
            val row = byPos.getValue(idx - 1)
            assertFalse("Index $idx should be active", row.unused)
            assertEquals("Alarm $idx", row.title)
        }

        // Store all captured rows in SQLite and verify DBHelper.getAlarms does not truncate at 5.
        GBApplication.acquireDB().use { db ->
            val session = db.daoSession
            val dbDevice = DBHelper.getDevice(gt5, session)
            val user = DBHelper.getUser(session)
            captured.forEach { alarm ->
                alarm.deviceId = dbDevice.id!!
                alarm.userId = user.id!!
                session.insertOrReplace(alarm)
            }
        }
        val dbAlarms = DBHelper.getAlarms(gt5)
        assertEquals(12, dbAlarms.size)
        assertEquals("Alarm 12", dbAlarms.single { it.position == 11 }.title)
    }

    @Test
    fun eventAlarmsRequestSerializesTwelveAlarmsCleanly() {
        val request = Alarms.EventAlarmsRequest(plainParams)
        for (idx in 1..12) {
            request.addEventAlarm(
                Alarms.EventAlarm(idx.toByte(), idx % 2 == 0, 7.toByte(), (idx * 2).toByte(), 0x1F.toByte(), "GT5-$idx"),
            )
        }
        val packets = request.serialize()
        assertTrue("Expected at least one serialized packet", packets.isNotEmpty())
        assertEquals(0x08, request.serviceId.toInt())
        assertEquals(0x01, request.commandId.toInt())
    }
}
