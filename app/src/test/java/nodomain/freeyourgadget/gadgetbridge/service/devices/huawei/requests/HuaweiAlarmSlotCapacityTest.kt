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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.edit
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.AlarmSlots
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiConstants
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Alarms
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiLESupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast

class HuaweiAlarmSlotCapacityTest : TestBase() {

    private companion object {
        const val GT5_MAC = "70:A7:03:AA:05:01"
        const val BAND_MAC = "70:A7:03:AA:10:02"
        const val GARMIN_MAC = "70:A7:03:AA:20:03"
        const val BANGLE_MAC = "70:A7:03:AA:30:04"
        const val FOSSIL_MAC = "70:A7:03:AA:40:05"
    }

    private val plainParams = object : HuaweiPacket.ParamsProvider() {
        override fun areTransactionsCrypted(): Boolean = false
        override fun getSliceSize(): Int = 0xF4
    }

    @Before
    fun clearPrefs() {
        val ctx = GBApplication.getContext()
        listOf(GT5_MAC, BAND_MAC, GARMIN_MAC, BANGLE_MAC, FOSSIL_MAC).forEach { mac ->
            ctx.getSharedPreferences(HuaweiState.getCapabilitiesSharedPreferencesName(mac), Context.MODE_PRIVATE)
                .edit(commit = true) { clear() }
            GBApplication.getDeviceSpecificSharedPrefs(mac).edit(commit = true) { clear() }
        }
    }

    private fun createDevice(mac: String, name: String, type: DeviceType): GBDevice =
        GBDevice(mac, name, name, null, type)

    private fun mockSupport(
        device: GBDevice,
        state: HuaweiState,
        synced: MutableList<Alarm> = mutableListOf(),
        preserveSmartFlags: MutableList<Boolean> = mutableListOf(),
        refreshArgs: MutableList<Int?> = mutableListOf(),
    ): HuaweiSupportProvider {
        val support = Mockito.mock(HuaweiSupportProvider::class.java)
        Mockito.`when`(support.getDevice()).thenReturn(device)
        Mockito.`when`(support.getDeviceMac()).thenReturn(device.address)
        Mockito.`when`(support.getDeviceState()).thenReturn(state)
        Mockito.`when`(support.getParamsProvider()).thenReturn(plainParams)
        Mockito.`when`(support.getContext()).thenReturn(GBApplication.getContext())
        Mockito.doAnswer { inv ->
            @Suppress("UNCHECKED_CAST")
            val alarms = inv.getArgument<List<Alarm>>(0)
            val preserveSmart = inv.getArgument<Boolean>(1)
            synced.clear()
            synced.addAll(alarms)
            preserveSmartFlags.add(preserveSmart)
            null
        }.`when`(support).syncEventAlarms(Mockito.anyList(), Mockito.anyBoolean())
        Mockito.doAnswer { inv ->
            refreshArgs.add(inv.getArgument<Int?>(0))
            null
        }.`when`(support).refreshEventAlarmsFromDevice(Mockito.any())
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

    private fun buildAckResponse(commandId: Byte, resultCode: Int): HuaweiPacket {
        val response = HuaweiPacket(plainParams)
        response.serviceId = Alarms.id
        response.commandId = commandId
        response.tlv = HuaweiTLV().put(0x7F, resultCode)
        return response
    }

    @Test
    fun variableListBrandsOptIntoDynamicAlarmSlotsWhileFixedOrReportedBrandsStayFalse() {
        val gt5 = createDevice(GT5_MAC, "HUAWEI WATCH GT 5", DeviceType.HUAWEIWATCHGT5)
        HuaweiDeviceStateManager.get(gt5).addCommandsForService(0x08, byteArrayOf(0x01, 0x03))
        assertTrue(gt5.deviceCoordinator.supportsDynamicAlarmSlots(gt5))

        val band = createDevice(BAND_MAC, "HONOR Band 10", DeviceType.HONORBAND10)
        HuaweiDeviceStateManager.get(band).addCommandsForService(0x08, byteArrayOf(0x01, 0x02, 0x03))
        assertTrue(band.deviceCoordinator.supportsDynamicAlarmSlots(band))

        val garmin = createDevice(GARMIN_MAC, "Garmin Watch", DeviceType.GARMIN_FORERUNNER_245)
        assertTrue(garmin.deviceCoordinator.supportsDynamicAlarmSlots(garmin))

        val bangle = createDevice(BANGLE_MAC, "Bangle.js", DeviceType.BANGLEJS)
        assertTrue(bangle.deviceCoordinator.supportsDynamicAlarmSlots(bangle))

        val fossil = createDevice(FOSSIL_MAC, "Fossil Hybrid HR", DeviceType.FOSSILQHYBRID)
        fossil.state = GBDevice.State.INITIALIZED
        assertTrue(fossil.deviceCoordinator.supportsDynamicAlarmSlots(fossil))

        // Fixed-slot or watch-reported brands stay on default false.
        val xiaomi = createDevice("AA:BB:CC:DD:11:01", "Band 8 Pro", DeviceType.XIAOMI_WATCH_S1_ACTIVE)
        assertFalse(xiaomi.deviceCoordinator.supportsDynamicAlarmSlots(xiaomi))
        val zepp = createDevice("AA:BB:CC:DD:11:02", "Amazfit Balance", DeviceType.AMAZFITBALANCE)
        assertFalse(zepp.deviceCoordinator.supportsDynamicAlarmSlots(zepp))
        val casio = createDevice("AA:BB:CC:DD:11:03", "Casio", DeviceType.CASIOGB6900)
        assertFalse(casio.deviceCoordinator.supportsDynamicAlarmSlots(casio))
        val vivomove = createDevice("AA:BB:CC:DD:11:04", "vivomove", DeviceType.GARMIN_VIVOMOVE)
        assertFalse(vivomove.deviceCoordinator.supportsDynamicAlarmSlots(vivomove))
        val testDev = createDevice("AA:BB:CC:DD:11:05", "Test", DeviceType.TEST)
        assertFalse(testDev.deviceCoordinator.supportsDynamicAlarmSlots(testDev))
    }

    @Test
    fun dynamicSlotDevicesDoNotTruncateTwentyAlarmsOrPadFakePlaceholders() {
        val gt5 = createDevice(GT5_MAC, "HUAWEI WATCH GT 5", DeviceType.HUAWEIWATCHGT5)
        HuaweiDeviceStateManager.get(gt5).addCommandsForService(0x08, byteArrayOf(0x01, 0x03))
        val garmin = createDevice(GARMIN_MAC, "Garmin Watch", DeviceType.GARMIN_FORERUNNER_245)
        val bangle = createDevice(BANGLE_MAC, "Bangle.js", DeviceType.BANGLEJS)

        listOf(gt5, garmin, bangle).forEach { device ->
            val emptyWithDefaults = DBHelper.getAlarmsWithDefaults(device)
            assertEquals("Dynamic device ${device.name} must not pre-fill dummy slots", 0, emptyWithDefaults.size)

            GBApplication.acquireDB().use { db ->
                val session = db.daoSession
                val dbDevice = DBHelper.getDevice(device, session)
                val user = DBHelper.getUser(session)
                for (pos in 0 until 20) {
                    session.insertOrReplace(
                        Alarm(
                            dbDevice.id!!, user.id!!, pos, true, false, null, false,
                            0, 6 + (pos % 12), pos, false, "Alarm $pos", "", 0, true,
                        ),
                    )
                }
            }
            val loaded = DBHelper.getAlarms(device)
            assertEquals("Dynamic device ${device.name} must not truncate alarms", 20, loaded.size)
            assertEquals("Alarm 19", loaded.last().title)
        }

        // Device with forced dedicated smart slot 0 only adds slot 0 placeholder.
        val band = createDevice(BAND_MAC, "HONOR Band 10", DeviceType.HONORBAND10)
        HuaweiDeviceStateManager.get(band).addCommandsForService(0x08, byteArrayOf(0x01, 0x02, 0x03))
        val bandSlots = DBHelper.getAlarmsWithDefaults(band)
        assertEquals(1, bandSlots.size)
        assertEquals(0, bandSlots[0].position)
        assertTrue(bandSlots[0].unused)
        assertTrue(bandSlots[0].smartWakeup)
    }

    @Test
    fun alarmSlotsFirstFreeAllocatesNextRegularPositionDynamicallyWithoutWritingDb() {
        val gt5 = createDevice(GT5_MAC, "HUAWEI WATCH GT 5", DeviceType.HUAWEIWATCHGT5)
        HuaweiDeviceStateManager.get(gt5).addCommandsForService(0x08, byteArrayOf(0x01, 0x03))
        val slot0 = AlarmSlots.firstFree(gt5, emptyList())
        assertNotNull(slot0)
        assertEquals(0, slot0!!.position)
        assertTrue(slot0.unused)
        assertEquals("Allocating dynamic slot must not write DB", 0, DBHelper.getAlarms(gt5).size)

        val band = createDevice(BAND_MAC, "HONOR Band 10", DeviceType.HONORBAND10)
        HuaweiDeviceStateManager.get(band).addCommandsForService(0x08, byteArrayOf(0x01, 0x02, 0x03))
        val smartPlaceholder = DBHelper.getAlarmsWithDefaults(band)
        val firstRegular = AlarmSlots.firstFree(band, smartPlaceholder)
        assertNotNull(firstRegular)
        assertEquals(1, firstRegular!!.position)
        assertFalse(firstRegular.smartWakeup)
        assertEquals("Allocating dynamic regular slot must not write DB", 0, DBHelper.getAlarms(band).size)
    }

    @Test
    fun getEventAlarmListParsesTwentyAlarmsIncludingHighUnsignedIndicesWithoutCap() {
        val gt5 = createDevice(GT5_MAC, "HUAWEI WATCH GT 5", DeviceType.HUAWEIWATCHGT5)
        val state = HuaweiDeviceStateManager.get(gt5)
        state.addCommandsForService(0x08, byteArrayOf(0x01, 0x03))

        val indices = (1..19).toList() + listOf(200)
        val watchAlarms = indices.map { idx ->
            Alarms.EventAlarm(idx.toByte(), true, (6 + idx % 12).toByte(), (idx % 60).toByte(), 0, "Alarm $idx")
        }

        val synced = mutableListOf<Alarm>()
        val preserveSmart = mutableListOf<Boolean>()
        val support = mockSupport(gt5, state, synced, preserveSmart)
        val req = GetEventAlarmList(support)
        assertTrue(req.handleResponse(buildEventAlarmListResponse(watchAlarms)))
        req.processResponse()

        assertEquals(20, synced.size)
        assertEquals(listOf(false), preserveSmart)
        assertEquals(199, synced.last().position)
        assertEquals("Alarm 200", synced.last().title)
    }

    @Test
    fun getEventAlarmListSyncsDeletionsDownToZeroAndDetectsSilentTruncation() {
        val gt5 = createDevice(GT5_MAC, "HUAWEI WATCH GT 5", DeviceType.HUAWEIWATCHGT5)
        val state = HuaweiDeviceStateManager.get(gt5)
        state.addCommandsForService(0x08, byteArrayOf(0x01, 0x03))

        val synced = mutableListOf<Alarm>()
        val support = mockSupport(gt5, state, synced)
        val emptyReq = GetEventAlarmList(support)
        assertTrue(emptyReq.handleResponse(buildEventAlarmListResponse(emptyList())))
        emptyReq.processResponse()
        assertTrue(synced.isEmpty())

        val partialWatch = (1..10).map { idx ->
            Alarms.EventAlarm(idx.toByte(), true, 7.toByte(), idx.toByte(), 0, "Kept $idx")
        }
        val truncReq = GetEventAlarmList(support, 11)
        assertTrue(truncReq.handleResponse(buildEventAlarmListResponse(partialWatch)))
        truncReq.processResponse()
        assertEquals(10, synced.size)
    }

    @Test
    fun alarmsRequestChecksResultCodeAndTriggersReadBack() {
        val gt5 = createDevice(GT5_MAC, "HUAWEI WATCH GT 5", DeviceType.HUAWEIWATCHGT5)
        val state = HuaweiDeviceStateManager.get(gt5)
        state.addCommandsForService(0x08, byteArrayOf(0x01, 0x03))

        val rejectRefreshArgs = mutableListOf<Int?>()
        val rejectSupport = mockSupport(gt5, state, refreshArgs = rejectRefreshArgs)
        val rejectReq = AlarmsRequest(rejectSupport, false)
        assertTrue(rejectReq.handleResponse(buildAckResponse(Alarms.EventAlarmsRequest.id, 100001)))
        rejectReq.processResponse()
        assertEquals(listOf<Int?>(null), rejectRefreshArgs)

        val okRefreshArgs = mutableListOf<Int?>()
        val okSupport = mockSupport(gt5, state, refreshArgs = okRefreshArgs)
        val okReq = AlarmsRequest(okSupport, false)
        okReq.addEventAlarm(Alarm(1L, 1L, 0, true, false, null, false, 0, 7, 0, false, "A", "", 0, true), true)
        okReq.addEventAlarm(Alarm(1L, 1L, 1, true, false, null, false, 0, 8, 0, false, "B", "", 0, true), true)
        assertTrue(okReq.handleResponse(buildAckResponse(Alarms.EventAlarmsRequest.id, HuaweiConstants.RESULT_SUCCESS_INT)))
        okReq.processResponse()
        assertEquals(listOf<Int?>(2), okRefreshArgs)
    }

    @Test
    fun syncEventAlarmsDeletesLegacyPlaceholdersAndPreservesSmartSlotZero() {
        val band = createDevice(BAND_MAC, "HONOR Band 10", DeviceType.HONORBAND10)
        HuaweiDeviceStateManager.get(band).addCommandsForService(0x08, byteArrayOf(0x01, 0x02, 0x03))

        GBApplication.acquireDB().use { db ->
            val session = db.daoSession
            val dbDevice = DBHelper.getDevice(band, session)
            val user = DBHelper.getUser(session)
            session.insertOrReplace(
                Alarm(
                    dbDevice.id!!, user.id!!, 0, true, true, 30, false,
                    0, 6, 45, false, "Smart", "", 0, true,
                ),
            )
            for (pos in 1..5) {
                session.insertOrReplace(
                    Alarm(
                        dbDevice.id!!, user.id!!, pos, false, false, null, false,
                        0, 0, 0, true, "", "", 0, true,
                    ),
                )
            }
        }

        val provider = HuaweiSupportProvider(Mockito.mock(HuaweiLESupport::class.java))
        provider.setContext(band, GBApplication.getContext())

        val activePos1 = Alarm(
            0L, 0L, 1, true, false, null, false,
            0, 7, 30, false, "Morning", "", 0, true,
        )

        ShadowToast.reset()
        provider.syncEventAlarms(listOf(activePos1), true)

        assertNull("syncEventAlarms must not show error toast", ShadowToast.getLatestToast())
        val stored = DBHelper.getAlarms(band)
        assertEquals(listOf(0, 1), stored.map { it.position })
        assertEquals("Smart", stored[0].title)
        assertTrue(stored[0].smartWakeup)
        assertEquals(6, stored[0].hour)
        assertEquals(45, stored[0].minute)
        assertEquals("Morning", stored[1].title)
        assertEquals(7, stored[1].hour)
        assertEquals(30, stored[1].minute)
    }

    @Test
    fun syncEventAlarmsDeletesDownToZeroWithoutTouchingOtherDevices() {
        val gt5 = createDevice(GT5_MAC, "HUAWEI WATCH GT 5", DeviceType.HUAWEIWATCHGT5)
        HuaweiDeviceStateManager.get(gt5).addCommandsForService(0x08, byteArrayOf(0x01, 0x03))
        val band = createDevice(BAND_MAC, "HONOR Band 10", DeviceType.HONORBAND10)
        HuaweiDeviceStateManager.get(band).addCommandsForService(0x08, byteArrayOf(0x01, 0x02, 0x03))

        GBApplication.acquireDB().use { db ->
            val session = db.daoSession
            val dbGt5 = DBHelper.getDevice(gt5, session)
            val dbBand = DBHelper.getDevice(band, session)
            val user = DBHelper.getUser(session)
            for (pos in 0..2) {
                session.insertOrReplace(
                    Alarm(
                        dbGt5.id!!, user.id!!, pos, true, false, null, false,
                        0, 7 + pos, 0, false, "GT5 $pos", "", 0, true,
                    ),
                )
            }
            session.insertOrReplace(
                Alarm(
                    dbBand.id!!, user.id!!, 1, true, false, null, false,
                    0, 8, 15, false, "Band Keep", "", 0, true,
                ),
            )
        }

        val provider = HuaweiSupportProvider(Mockito.mock(HuaweiLESupport::class.java))
        provider.setContext(gt5, GBApplication.getContext())

        var broadcastCount = 0
        val lbm = LocalBroadcastManager.getInstance(GBApplication.getContext())
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                broadcastCount++
            }
        }
        lbm.registerReceiver(receiver, IntentFilter(DeviceService.ACTION_SAVE_ALARMS))
        try {
            ShadowToast.reset()
            provider.syncEventAlarms(emptyList(), false)
            ShadowLooper.idleMainLooper()
        } finally {
            lbm.unregisterReceiver(receiver)
        }

        assertNull("syncEventAlarms must not show error toast", ShadowToast.getLatestToast())
        assertEquals(1, broadcastCount)
        assertTrue(DBHelper.getAlarms(gt5).isEmpty())
        val bandAlarms = DBHelper.getAlarms(band)
        assertEquals(1, bandAlarms.size)
        assertEquals(1, bandAlarms[0].position)
        assertEquals("Band Keep", bandAlarms[0].title)
    }
}
