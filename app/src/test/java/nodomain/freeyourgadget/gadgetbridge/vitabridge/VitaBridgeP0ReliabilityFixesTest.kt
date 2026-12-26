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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Application
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.impl.GBDeviceService
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService
import nodomain.freeyourgadget.gadgetbridge.service.DeviceSupport
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], application = Application::class)
class VitaBridgeP0ReliabilityFixesTest {

    @Test
    fun gbDeviceService_connectFallsBackToForegroundServiceOnApi31WhenStartServiceBlocked() {
        val recordedForegroundIntents = mutableListOf<Intent>()
        val wrapper = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startService(service: Intent?): ComponentName? {
                throw IllegalStateException("Not allowed to start service Intent in background")
            }

            override fun startForegroundService(service: Intent?): ComponentName? {
                if (service != null) {
                    recordedForegroundIntents.add(service)
                }
                return null
            }
        }

        GBDeviceService(wrapper).connect()

        assertEquals(1, recordedForegroundIntents.size)
        assertEquals(DeviceService.ACTION_CONNECT, recordedForegroundIntents[0].action)
    }

    @Test
    fun gbDeviceService_connectSwallowsForegroundStartExceptionsWithoutCrash() {
        val illegalStateWrapper = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startService(service: Intent?): ComponentName? {
                throw IllegalStateException("background start blocked")
            }

            override fun startForegroundService(service: Intent?): ComponentName? {
                throw IllegalStateException("ForegroundServiceStartNotAllowedException")
            }
        }
        GBDeviceService(illegalStateWrapper).connect()

        val securityWrapper = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startService(service: Intent?): ComponentName? {
                throw IllegalStateException("background start blocked")
            }

            override fun startForegroundService(service: Intent?): ComponentName? {
                throw SecurityException("missing FGS permission")
            }
        }
        GBDeviceService(securityWrapper).connect()
    }

    @Test
    fun gbDeviceService_nonColdStartActionDoesNotFallbackToForegroundService() {
        val recordedForegroundIntents = mutableListOf<Intent>()
        val wrapper = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startService(service: Intent?): ComponentName? {
                throw IllegalStateException("background start blocked")
            }

            override fun startForegroundService(service: Intent?): ComponentName? {
                if (service != null) {
                    recordedForegroundIntents.add(service)
                }
                return null
            }
        }

        val service = GBDeviceService(wrapper)
        service.disconnect()
        service.requestDeviceInfo()

        assertTrue(recordedForegroundIntents.isEmpty())
    }

    @Test
    @Config(sdk = [24])
    fun gbDeviceService_belowApi26DoesNotFallbackToForegroundService() {
        val recordedForegroundIntents = mutableListOf<Intent>()
        val wrapper = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun startService(service: Intent?): ComponentName? {
                throw IllegalStateException("background start blocked")
            }

            override fun startForegroundService(service: Intent?): ComponentName? {
                if (service != null) {
                    recordedForegroundIntents.add(service)
                }
                return null
            }
        }

        GBDeviceService(wrapper).connect()

        assertTrue(recordedForegroundIntents.isEmpty())
    }

    @Test
    fun deviceCommunicationService_updateReceiversStateFilterOnlyAllowsStateChangesAndNull() {
        assertTrue(DeviceCommunicationService.shouldUpdateReceiversForSubject(GBDevice.DeviceUpdateSubject.DEVICE_STATE))
        assertTrue(DeviceCommunicationService.shouldUpdateReceiversForSubject(GBDevice.DeviceUpdateSubject.CONNECTION_STATE))
        assertTrue(DeviceCommunicationService.shouldUpdateReceiversForSubject(null))
        assertFalse(DeviceCommunicationService.shouldUpdateReceiversForSubject(GBDevice.DeviceUpdateSubject.UNKNOWN))
        assertFalse(DeviceCommunicationService.shouldUpdateReceiversForSubject(GBDevice.DeviceUpdateSubject.NOTHING))
    }

    @Test
    fun deviceCommunicationService_applyAutoReconnectSkipsNullSupportAndUpdatesActiveSupport() {
        val prefs = mock(GBPrefs::class.java)
        val deviceWithNullSupport = mock(GBDevice::class.java)
        val deviceWithSupport = mock(GBDevice::class.java)
        val activeSupport = mock(DeviceSupport::class.java)

        `when`(prefs.getAutoReconnect(deviceWithNullSupport)).thenReturn(true)
        `when`(prefs.getAutoReconnect(deviceWithSupport)).thenReturn(false)

        val nullSupportStruct = DeviceCommunicationService.DeviceStruct().apply {
            setDevice(deviceWithNullSupport)
            setDeviceSupport(null)
        }
        val activeStruct = DeviceCommunicationService.DeviceStruct().apply {
            setDevice(deviceWithSupport)
            setDeviceSupport(activeSupport)
        }

        DeviceCommunicationService.applyAutoReconnectToStructs(listOf(nullSupportStruct, activeStruct), prefs)
        verifyNoInteractions(deviceWithNullSupport)
        verify(activeSupport).setAutoReconnect(false)

        `when`(prefs.getAutoReconnect(deviceWithSupport)).thenReturn(true)
        DeviceCommunicationService.applyAutoReconnectToStructs(listOf(nullSupportStruct, activeStruct), prefs)
        verify(activeSupport).setAutoReconnect(true)
    }

    @Test
    fun deviceCommunicationService_sourceGuardsStartForegroundAndDeviceSpecificAutoReconnect() {
        val source = File(
            locateRepoRoot(),
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/DeviceCommunicationService.java",
        ).readText()

        assertTrue(source.contains("ServiceCompat.startForeground("))
        assertTrue(source.contains("catch (IllegalStateException | SecurityException e)"))
        assertTrue(source.contains("GBApplication.getDeviceSpecificSharedPrefs(address)"))
        assertTrue(source.contains("unregisterDeviceSpecificPrefsListeners();"))
        assertTrue(source.contains("if (shouldUpdateReceiversForSubject(subject))"))
        assertTrue(source.contains("applyAutoReconnectToStructs(deviceStructs, getPrefs());"))
    }

    @Test
    fun healthConnectSyncWorker_tryPromoteForegroundDegradesOnIllegalStateAndSecurityAndRethrowsCancel() = runBlocking {
        assertTrue(HealthConnectSyncWorker.tryPromoteForeground { })
        assertFalse(HealthConnectSyncWorker.tryPromoteForeground { throw IllegalStateException("bg FGS blocked") })
        assertFalse(HealthConnectSyncWorker.tryPromoteForeground { throw SecurityException("no FGS permission") })

        var cancelled = false
        try {
            HealthConnectSyncWorker.tryPromoteForeground { throw CancellationException("worker stopped") }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun healthConnectSyncWorker_sourceGuardsForegroundDegradationAndAsyncApply() {
        val source = File(
            locateRepoRoot(),
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/util/healthconnect/HealthConnectSyncWorker.kt",
        ).readText()

        assertTrue(source.contains("tryPromoteForeground { setForeground(createForegroundInfo()) }"))
        assertTrue(source.contains("runCatching {"))
        assertFalse(source.contains(".commit()"))
        assertTrue(source.contains(".apply()"))
    }

    @Test
    fun cloudBackfillWorker_computeSlicePercentIsMonotonicAndCappedBelow100() {
        assertEquals(0, VitaBridgeCloudBackfillWorker.computeSlicePercent(0, 0))
        assertEquals(0, VitaBridgeCloudBackfillWorker.computeSlicePercent(0, 3))
        assertEquals(16, VitaBridgeCloudBackfillWorker.computeSlicePercent(0, 3, 50, 100))
        assertEquals(33, VitaBridgeCloudBackfillWorker.computeSlicePercent(1, 3))
        assertEquals(66, VitaBridgeCloudBackfillWorker.computeSlicePercent(2, 3))
        assertEquals(99, VitaBridgeCloudBackfillWorker.computeSlicePercent(3, 3))
    }

    @Test
    fun cloudBackfillWorker_progressDataRespectsSlicePercentOverrideAndCompleted100() {
        val mid = VitaBridgeCloudBackfillWorker.progressData(
            state = VitaBridgeCloudBackfillWorker.STATE_UPLOADING,
            range = VitaBridgeCloudBackfillWorker.RANGE_90D,
            uploaded = 50,
            total = 200,
            currentMonth = "2026-10",
            earliestDate = "2026-09-08",
        )
        assertEquals(25, mid.getInt(VitaBridgeCloudBackfillWorker.KEY_PERCENT, -1))

        val overrideMid = VitaBridgeCloudBackfillWorker.progressData(
            state = VitaBridgeCloudBackfillWorker.STATE_UPLOADING,
            range = VitaBridgeCloudBackfillWorker.RANGE_90D,
            uploaded = 10,
            total = 100,
            currentMonth = "2026-10",
            earliestDate = "2026-09-08",
            percent = 42,
        )
        assertEquals(42, overrideMid.getInt(VitaBridgeCloudBackfillWorker.KEY_PERCENT, -1))

        val cancelled = VitaBridgeCloudBackfillWorker.progressData(
            state = VitaBridgeCloudBackfillWorker.STATE_CANCELLED,
            range = VitaBridgeCloudBackfillWorker.RANGE_90D,
            uploaded = 10,
            total = 100,
            currentMonth = "2026-10",
            earliestDate = "2026-09-08",
            percent = 66,
        )
        assertEquals(66, cancelled.getInt(VitaBridgeCloudBackfillWorker.KEY_PERCENT, -1))

        val done = VitaBridgeCloudBackfillWorker.progressData(
            state = VitaBridgeCloudBackfillWorker.STATE_COMPLETED,
            range = VitaBridgeCloudBackfillWorker.RANGE_90D,
            uploaded = 200,
            total = 200,
            currentMonth = "2026-09",
            earliestDate = "2026-09-08",
            percent = 99,
        )
        assertEquals(100, done.getInt(VitaBridgeCloudBackfillWorker.KEY_PERCENT, -1))
    }

    @Test
    fun cloudBackfillWorker_sourceEliminatesDoubleScanAndGuardsStopOrdering() {
        val source = File(
            locateRepoRoot(),
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/VitaBridgeCloudBackfillWorker.kt",
        ).readText()

        val collectCallCount = Regex("VitaBridgeCloudCollector\\.collectSlice\\(").findAll(source).count()
        assertEquals("Backfill worker must scan each slice only once", 1, collectCallCount)

        val collectIdx = source.indexOf("VitaBridgeCloudCollector.collectSlice(")
        val stopAfterCollectIdx = source.indexOf("if (isStopped)", collectIdx)
        val emptyCheckIdx = source.indexOf("if (records.isEmpty())", collectIdx)
        assertTrue(collectIdx >= 0 && stopAfterCollectIdx > collectIdx && emptyCheckIdx > stopAfterCollectIdx)

        val afterLoopIdx = source.indexOf("if (failure != null) return failure")
        val postLoopStopIdx = source.indexOf("if (isStopped)", afterLoopIdx)
        val clearCheckpointIdx = source.indexOf("prefs.clearCloudBackfillCheckpoint()", afterLoopIdx)
        val completedEmitIdx = source.indexOf("state = STATE_COMPLETED", afterLoopIdx)
        assertTrue(
            afterLoopIdx >= 0 &&
                postLoopStopIdx > afterLoopIdx &&
                clearCheckpointIdx > postLoopStopIdx &&
                completedEmitIdx > postLoopStopIdx,
        )
    }

    private fun locateRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        error("Could not locate repo root from ${System.getProperty("user.dir")}")
    }
}
