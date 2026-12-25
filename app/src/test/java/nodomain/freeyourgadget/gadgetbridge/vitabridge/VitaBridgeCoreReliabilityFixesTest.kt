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

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeNotificationBuilder
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeCoreReliabilityFixesTest {

    private val app: Application
        get() = RuntimeEnvironment.getApplication()

    private val repoRoot: File = locateRepoRoot()

    @Before
    fun setUp() {
        VitaBridgeBluetoothYieldManager.resetForTest(app)
        VitaBridgeNotificationBuilder.resetForTest()
    }

    @After
    fun tearDown() {
        VitaBridgeBluetoothYieldManager.resetForTest(app)
        VitaBridgeNotificationBuilder.resetForTest()
    }

    @Test
    fun notificationContentAndSyncIntentsPreserveBackStackAndAllowRepeatedTaps() {
        val device = mock(GBDevice::class.java)
        val coordinator = mock(DeviceCoordinator::class.java)
        `when`(device.aliasOrName).thenReturn("Honor Band 10")
        `when`(device.isInitialized).thenReturn(true)
        `when`(device.isBusy).thenReturn(false)
        `when`(device.isConnecting).thenReturn(false)
        `when`(device.isInitializing).thenReturn(false)
        `when`(device.state).thenReturn(GBDevice.State.INITIALIZED)
        `when`(device.getBatteryLevel(0)).thenReturn(85)
        `when`(device.deviceCoordinator).thenReturn(coordinator)
        `when`(coordinator.getDeviceKind(device)).thenReturn(DeviceCoordinator.DeviceKind.FITNESS_BAND)
        `when`(coordinator.supportsStepCounter(device)).thenReturn(false)
        `when`(coordinator.supportsDataFetching(device)).thenReturn(true)

        val notif = VitaBridgeNotificationBuilder.build(listOf(device), app)
        val contentIntent = Shadows.shadowOf(notif.contentIntent).savedIntent
        assertTrue(
            "contentIntent must include FLAG_ACTIVITY_SINGLE_TOP",
            (contentIntent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0,
        )
        assertTrue(
            "contentIntent must include FLAG_ACTIVITY_CLEAR_TOP to avoid duplicate ControlCenterv2 instances",
            (contentIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP) != 0,
        )
        assertEquals(
            "contentIntent must not nuke back-stack with FLAG_ACTIVITY_CLEAR_TASK",
            0,
            contentIntent.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK,
        )
        assertTrue(
            "contentIntent should use a distinct non-zero requestCode",
            Shadows.shadowOf(notif.contentIntent).requestCode != 0,
        )

        val syncAction = notif.actions?.firstOrNull()
        assertNotNull(syncAction)
        val syncPiFlags = Shadows.shadowOf(syncAction!!.actionIntent).flags
        assertEquals(
            "Sync now action must not use FLAG_ONE_SHOT",
            0,
            syncPiFlags and PendingIntent.FLAG_ONE_SHOT,
        )
        assertTrue(
            "Sync now action must use FLAG_UPDATE_CURRENT",
            (syncPiFlags and PendingIntent.FLAG_UPDATE_CURRENT) != 0,
        )
    }

    @Test
    fun yieldExpiryReceiverClearsExpiredYieldAndPendingIntentTargetsReceiver() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val addr = "AA:BB:CC:DD:EE:44"
        val device = mock(GBDevice::class.java)
        val coordinator = mock(DeviceCoordinator::class.java)
        `when`(device.address).thenReturn(addr)
        `when`(device.aliasOrName).thenReturn("Honor Band 10")
        `when`(device.deviceCoordinator).thenReturn(coordinator)
        `when`(coordinator.getDeviceKind(device)).thenReturn(DeviceCoordinator.DeviceKind.FITNESS_BAND)
        val now = System.currentTimeMillis()
        VitaBridgeBluetoothYieldManager.yieldDevice(
            app,
            device,
            VitaBridgeBluetoothYieldManager.YieldDuration.MINUTES_30,
            nowMs = now,
        )

        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val scheduled = Shadows.shadowOf(alarmManager).nextScheduledAlarm
        assertNotNull("Timed yield should schedule an AlarmManager alarm", scheduled)
        val savedIntent = Shadows.shadowOf(scheduled!!.operation).savedIntent
        assertEquals(
            VitaBridgeYieldExpiryReceiver::class.java.name,
            savedIntent.component?.className,
        )

        // Simulate an already-expired persisted yield (e.g. after process death / reboot)
        val sp = app.getSharedPreferences("vitabridge_bt_yield", Context.MODE_PRIVATE)
        sp.edit()
            .putStringSet("yielded_addresses", setOf(addr))
            .putLong("started:$addr", now - 60L * 60_000L)
            .putLong("until:$addr", now - 1_000L)
            .commit()
        VitaBridgeBluetoothYieldManager.clearMemoryCacheForTest()

        VitaBridgeYieldExpiryReceiver().onReceive(
            app,
            Intent(VitaBridgeBluetoothYieldManager.ACTION_YIELD_EXPIRY_ALARM),
        )
        assertFalse(VitaBridgeBluetoothYieldManager.isYielded(app, addr))

        val vitaManifest = File(repoRoot, "app/src/vitabridge/AndroidManifest.xml").readText()
        val mainManifest = File(repoRoot, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(vitaManifest.contains("VitaBridgeYieldExpiryReceiver"))
        assertFalse(mainManifest.contains("VitaBridgeYieldExpiryReceiver"))

        val dcsSrc = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/service/DeviceCommunicationService.java",
        ).readText()
        assertFalse(
            "Dead dynamic mVbYieldExpiryReceiver should be removed from DeviceCommunicationService",
            dcsSrc.contains("mVbYieldExpiryReceiver"),
        )

        val reconnectIntent = VitaBridgeBluetoothYieldManager.buildReconnectIntent(app, device)
        assertEquals(DeviceCommunicationService::class.java.name, reconnectIntent.component?.className)
        assertEquals(DeviceService.ACTION_CONNECT, reconnectIntent.action)
        assertEquals(false, reconnectIntent.getBooleanExtra(DeviceService.EXTRA_CONNECT_FIRST_TIME, true))
    }

    @Test
    fun schedulerEnqueuesAndCancelsWorkoutInboxPeriodicWorkForLocalOnlyUsers() {
        runCatching {
            WorkManager.initialize(app, Configuration.Builder().build())
        }
        val prefs = VitaBridgePrefs(app)
        prefs.cloudEnabled = false
        prefs.webhookEnabled = false
        prefs.safEnabled = false
        prefs.workoutInboxTreeUri = "content://example/tree/workouts"

        VitaBridgeScheduler.reschedulePeriodicSync(app)
        val enqueued = WorkManager.getInstance(app)
            .getWorkInfosForUniqueWork(VitaBridgeScheduler.WORKOUT_INBOX_PERIODIC_WORK)
            .get()
        assertTrue(enqueued.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })

        prefs.clearWorkoutInbox()
        VitaBridgeScheduler.reschedulePeriodicSync(app)
        val afterClear = WorkManager.getInstance(app)
            .getWorkInfosForUniqueWork(VitaBridgeScheduler.WORKOUT_INBOX_PERIODIC_WORK)
            .get()
        assertTrue(afterClear.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun scaleHardwareScanAddressFilterNormalizesLowercaseAndDropsMalformedWithoutAborting() {
        val result = VitaBridgeScalePowerManager.validHardwareScanAddresses(
            listOf("aa:bb:cc:dd:ee:01", "not-a-mac", "AA:BB:CC:DD:EE:01", "", null, "11:22:33:44:55:66"),
        )
        assertEquals(listOf("AA:BB:CC:DD:EE:01", "11:22:33:44:55:66"), result)
    }

    @Test
    fun updaterSourceClearsStaleMirrorEtagOnTier2Fallback() {
        val src = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/VitaBridgeAppUpdater.kt",
        ).readText()
        assertTrue(
            "Tier 1 must overwrite ETag unconditionally so missing header clears stale ETag",
            src.contains("prefs.updateCheckEtag = resp.header(\"ETag\")?.takeIf { it.isNotBlank() }"),
        )
        assertTrue(
            "Tier 2 fallback must clear stale Tier 1 ETag",
            src.contains(Regex("""if \(sourceIdx == 0\) \{[\s\S]*?\} else \{\s*prefs\.updateCheckEtag = null\s*\}""")),
        )
    }

    private companion object {
        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            throw IllegalStateException("Could not locate VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
