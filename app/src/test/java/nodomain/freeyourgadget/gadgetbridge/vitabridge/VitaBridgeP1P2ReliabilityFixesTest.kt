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

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.text.SpannableString
import androidx.core.content.FileProvider
import androidx.preference.PreferenceManager
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.lifecycle.ViewModelProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.backup.ZipBackupCallback
import nodomain.freeyourgadget.gadgetbridge.util.backup.ZipBackupImportJob
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.AuthKeyProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.QrChallenge
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorQrCodeRenderer
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeCustomTabsHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUpdateUi
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel.UiState
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.Robolectric
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@Config(sdk = [28], application = GBTestApplication::class)
class VitaBridgeP1P2ReliabilityFixesTest : TestBase() {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Before
    fun resetSharedStateBefore() {
        VitaBridgeNotificationWatchdog.resetForTesting()
        VitaBridgeScalePowerManager.clearHardwareScanWatchState()
        VitaBridgeScalePowerManager.resetBoundaryAlarmStateForTest(app)
        VitaBridgeBluetoothYieldManager.resetForTest(app)
        VitaBridgeUpdateUi.resetForTest()
    }

    @After
    fun resetSharedStateAfter() {
        VitaBridgeNotificationWatchdog.resetForTesting()
        VitaBridgeScalePowerManager.clearHardwareScanWatchState()
        VitaBridgeScalePowerManager.resetBoundaryAlarmStateForTest(app)
        VitaBridgeBluetoothYieldManager.resetForTest(app)
        VitaBridgeUpdateUi.resetForTest()
    }

    @Test
    fun controlCenter_consumeConnectShortcutClearsActionAndExtra_andOnNewIntentConsumesOnce() {
        val shortcutIntent = Intent(DeviceService.ACTION_CONNECT).apply {
            putExtra("device", "AA:BB:CC:DD:EE:11")
        }
        assertEquals(
            "AA:BB:CC:DD:EE:11",
            ControlCenterv2.consumeConnectShortcutDeviceAddress(shortcutIntent),
        )
        assertNull(shortcutIntent.action)
        assertFalse(shortcutIntent.hasExtra("device"))
        assertNull(ControlCenterv2.consumeConnectShortcutDeviceAddress(shortcutIntent))
        assertNull(ControlCenterv2.consumeConnectShortcutDeviceAddress(null))

        val activity = Robolectric.buildActivity(ControlCenterv2::class.java).get()
        val newIntent = Intent(DeviceService.ACTION_CONNECT).apply {
            putExtra("device", "AA:BB:CC:DD:EE:22")
        }
        ReflectionHelpers.callInstanceMethod<Void>(
            activity,
            "onNewIntent",
            ReflectionHelpers.ClassParameter.from(Intent::class.java, newIntent),
        )
        assertEquals(newIntent, activity.intent)
        assertNull(activity.intent.action)
        assertFalse(activity.intent.hasExtra("device"))
    }

    @Test
    fun cloudClient_concurrent401AutoRefresh_rotatesRefreshTokenOnceAndReusesAccessToken() {
        val store = VitaBridgeSecretStore(
            app,
            app.getSharedPreferences("cloud-concurrent-refresh-test", Context.MODE_PRIVATE),
        )
        store.saveCloudV1Session(
            CloudV1Session(
                server = "https://api.example.com",
                accountId = "vb_concurrent",
                accessToken = "expired-access",
                refreshToken = "old-refresh",
            ),
        )

        val refreshCount = AtomicInteger(0)
        val initial401Latch = CountDownLatch(2)
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path == "/v1/auth/refresh" -> {
                        val count = refreshCount.incrementAndGet()
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(
                                """{"account_id":"vb_concurrent","access_token":"fresh-access-$count","access_expires_in":3600,"refresh_token":"rotated-refresh-$count"}"""
                                    .toResponseBody("application/json".toMediaType()),
                            )
                            .build()
                    }
                    path == "/v1/ingest" && req.header("Authorization") == "Bearer expired-access" -> {
                        initial401Latch.countDown()
                        initial401Latch.await(5, TimeUnit.SECONDS)
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized")
                            .body("""{"code":"invalid_token","detail":"expired"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    path == "/v1/ingest" && req.header("Authorization") == "Bearer fresh-access-1" -> {
                        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body("""{"status":"ok","delivery_id":"d1","mode":"live","deduplicated":false,"accepted_records":1,"deleted_records":0,"accepted_events":0,"ignored_events":0,"updated_devices":0,"retention_days":30,"active_record_count":1,"max_records_per_account":50000}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected request: $path auth=${req.header("Authorization")}")
                }
            }
            .build()

        val clientA = VitaBridgeCloudClient("https://api.example.com", httpClient = mockHttp, internetAccessEnabled = true)
        val clientB = VitaBridgeCloudClient("https://api.example.com", httpClient = mockHttp, internetAccessEnabled = true)

        val executor = Executors.newFixedThreadPool(2)
        try {
            val f1 = executor.submit<CloudIngestResult> {
                clientA.executeWithAutoRefresh(store) { access ->
                    clientA.ingest(access, """{"delivery_id":"d1","mode":"live","records":[]}""", gzip = true)
                }
            }
            val f2 = executor.submit<CloudIngestResult> {
                clientB.executeWithAutoRefresh(store) { access ->
                    clientB.ingest(access, """{"delivery_id":"d1","mode":"live","records":[]}""", gzip = true)
                }
            }
            assertEquals(1, f1.get(10, TimeUnit.SECONDS).acceptedRecords)
            assertEquals(1, f2.get(10, TimeUnit.SECONDS).acceptedRecords)
        } finally {
            executor.shutdownNow()
        }

        assertEquals(1, refreshCount.get())
        val updated = store.cloudV1Session()!!
        assertEquals("fresh-access-1", updated.accessToken)
        assertEquals("rotated-refresh-1", updated.refreshToken)
    }

    @Test
    fun healthReader_tryReadIncrementalSecurityException_reissuesScopedChangesTokenViaBackfill() = runBlocking {
        val granted = setOf(
            HealthPermission.getReadPermission(WeightRecord::class),
            HealthPermission.getReadPermission(BodyFatRecord::class),
        )
        val permController = mockk<PermissionController>()
        coEvery { permController.getGrantedPermissions() } returns granted

        val capturedRequest = slot<ChangesTokenRequest>()
        val client = mockk<HealthConnectClient>()
        coEvery { client.permissionController } returns permController
        coEvery { client.getChanges("revoked-scope-tok") } throws SecurityException("Record type permission revoked")
        coEvery { client.getChangesToken(capture(capturedRequest)) } returns "tok-reissued"
        coEvery { client.readRecords(any<ReadRecordsRequest<*>>()) } returns ReadRecordsResponse(emptyList(), pageToken = null)

        val store = VitaBridgeHealthReader.InMemoryTokenSignatureStore()
        val reader = VitaBridgeHealthReader(client, store, ZoneId.of("UTC")) { Instant.parse("2026-12-26T00:00:00Z") }

        val result = reader.readDelta(storedToken = "revoked-scope-tok", lookbackDays = 7)
        val payload = result.syncPayload!!
        assertEquals(VitaBridgeHealthReader.MODE_BACKFILL, payload.mode)
        assertEquals("tok-reissued", payload.hcTokenAfter)
        assertEquals(setOf(WeightRecord::class, BodyFatRecord::class), capturedRequest.captured.recordTypes)
    }

    @Test
    fun healthReader_persistedGrantedTypesSignature_refreshesTokenOnGrantAndRevoke() = runBlocking {
        val prefs = app.getSharedPreferences("hc-token-sig-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val now = Instant.parse("2026-12-26T00:00:00Z")

        val granted = mutableSetOf(HealthPermission.getReadPermission(WeightRecord::class))
        val permController = mockk<PermissionController>()
        coEvery { permController.getGrantedPermissions() } answers { granted.toSet() }

        val client = mockk<HealthConnectClient>()
        coEvery { client.permissionController } returns permController
        coEvery { client.getChangesToken(any()) } returnsMany listOf("tok-v1", "tok-v2", "tok-v3")
        coEvery { client.readRecords(any<ReadRecordsRequest<*>>()) } returns ReadRecordsResponse(emptyList(), pageToken = null)
        coEvery { client.getChanges("tok-v1") } returns ChangesResponse(emptyList(), "tok-v1-next", hasMore = false, changesTokenExpired = false)

        val reader1 = VitaBridgeHealthReader(
            client = client,
            tokenSignatureStore = VitaBridgeHealthReader.SharedPreferencesTokenSignatureStore(prefs) { now },
            zoneId = ZoneId.of("UTC"),
            nowProvider = { now },
        )
        val acquired = reader1.acquireChangesToken()
        assertEquals("tok-v1", acquired)

        // New reader instance backed by the same SharedPreferences (simulating process restart)
        val reader2 = VitaBridgeHealthReader(
            client = client,
            tokenSignatureStore = VitaBridgeHealthReader.SharedPreferencesTokenSignatureStore(prefs) { now },
            zoneId = ZoneId.of("UTC"),
            nowProvider = { now },
        )

        // Same granted types -> stays incremental and carries forward signature to tok-v1-next
        val sameRes = reader2.readDelta("tok-v1", lookbackDays = 7).syncPayload!!
        assertEquals(VitaBridgeHealthReader.MODE_INCREMENTAL, sameRes.mode)
        assertEquals("tok-v1-next", sameRes.hcTokenAfter)

        // Granting a new record type -> refreshes token via backfill
        granted.add(HealthPermission.getReadPermission(SleepSessionRecord::class))
        val grantRes = reader2.readDelta("tok-v1-next", lookbackDays = 7).syncPayload!!
        assertEquals(VitaBridgeHealthReader.MODE_BACKFILL, grantRes.mode)
        assertEquals("tok-v2", grantRes.hcTokenAfter)

        // Revoking a record type -> refreshes token via backfill
        granted.remove(HealthPermission.getReadPermission(WeightRecord::class))
        val revokeRes = reader2.readDelta("tok-v2", lookbackDays = 7).syncPayload!!
        assertEquals(VitaBridgeHealthReader.MODE_BACKFILL, revokeRes.mode)
        assertEquals("tok-v3", revokeRes.hcTokenAfter)
    }

    @Test
    fun scalePowerManager_computeNextWindowBoundaryMillis_handlesMorningEveningExactAndOvernight() {
        val zone = ZoneId.of("UTC")
        val policy = ScalePowerPolicy(
            mode = ScalePowerMode.SCHEDULED_WINDOWS,
            morningEnabled = true,
            morningStartMinute = 6 * 60 + 30,
            morningEndMinute = 9 * 60 + 30,
            eveningEnabled = true,
            eveningStartMinute = 20 * 60,
            eveningEndMinute = 22 * 60 + 30,
        )

        val beforeMorning = ZonedDateTime.of(2026, 12, 26, 6, 0, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 26, 6, 30, 0, 0, zone).toInstant().toEpochMilli(),
            VitaBridgeScalePowerManager.computeNextWindowBoundaryMillis(listOf(policy), beforeMorning),
        )

        val exactMorningStart = ZonedDateTime.of(2026, 12, 26, 6, 30, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 26, 9, 30, 0, 0, zone).toInstant().toEpochMilli(),
            VitaBridgeScalePowerManager.computeNextWindowBoundaryMillis(listOf(policy), exactMorningStart),
        )

        val afterEveningEnd = ZonedDateTime.of(2026, 12, 26, 23, 0, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 27, 6, 30, 0, 0, zone).toInstant().toEpochMilli(),
            VitaBridgeScalePowerManager.computeNextWindowBoundaryMillis(listOf(policy), afterEveningEnd),
        )

        val overnight = ScalePowerPolicy(
            mode = ScalePowerMode.SCHEDULED_WINDOWS,
            morningEnabled = true,
            morningStartMinute = 22 * 60,
            morningEndMinute = 6 * 60,
            eveningEnabled = false,
        )
        assertEquals(
            ZonedDateTime.of(2026, 12, 27, 6, 0, 0, 0, zone).toInstant().toEpochMilli(),
            VitaBridgeScalePowerManager.computeNextWindowBoundaryMillis(listOf(overnight), ZonedDateTime.of(2026, 12, 26, 23, 0, 0, 0, zone)),
        )

        val degenerate = ScalePowerPolicy(
            mode = ScalePowerMode.SCHEDULED_WINDOWS,
            morningEnabled = true,
            morningStartMinute = 8 * 60,
            morningEndMinute = 8 * 60,
            eveningEnabled = false,
        )
        assertNull(VitaBridgeScalePowerManager.computeNextWindowBoundaryMillis(listOf(degenerate), beforeMorning))
        assertNull(VitaBridgeScalePowerManager.computeNextWindowBoundaryMillis(listOf(ScalePowerPolicy(mode = ScalePowerMode.MANUAL_WAKE)), beforeMorning))
    }

    @Test
    fun controlCenter_outerSwipeRefreshDisabledInVitaBridgeMode() {
        assertFalse(ControlCenterv2.shouldEnableOuterSwipeRefresh(true, true))
        assertFalse(ControlCenterv2.shouldEnableOuterSwipeRefresh(true, false))
        assertTrue(ControlCenterv2.shouldEnableOuterSwipeRefresh(false, true))
        assertFalse(ControlCenterv2.shouldEnableOuterSwipeRefresh(false, false))

        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val prevRefresh = prefs.getBoolean("pref_refresh_on_swipe", true)
        prefs.edit().putBoolean("pref_refresh_on_swipe", true).commit()
        try {
            val activity = Robolectric.buildActivity(ControlCenterv2::class.java).get()
            val swipe = SwipeRefreshLayout(app).apply {
                isEnabled = true
                isRefreshing = true
            }
            ReflectionHelpers.setField(activity, "swipeLayout", swipe)
            ReflectionHelpers.callInstanceMethod<Void>(
                activity,
                "syncOuterSwipeRefreshState",
                ReflectionHelpers.ClassParameter.from(
                    nodomain.freeyourgadget.gadgetbridge.util.GBPrefs::class.java,
                    GBApplication.getPrefs(),
                ),
            )
            if (VitaBridgeUiMode.isEnabled()) {
                assertFalse(swipe.isEnabled)
                assertFalse(swipe.isRefreshing)
            } else {
                assertTrue(swipe.isEnabled)
            }
        } finally {
            prefs.edit().putBoolean("pref_refresh_on_swipe", prevRefresh).commit()
        }
    }

    @Test
    fun cloudClient_autoRefresh_abortsWhenAccountOrServerChangesEvenWithoutExpectedSession() {
        val store = VitaBridgeSecretStore(
            app,
            app.getSharedPreferences("cloud-account-switch-test", Context.MODE_PRIVATE),
        )
        val refreshCount = AtomicInteger(0)
        val tokenBCalls = AtomicInteger(0)
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.url.encodedPath == "/v1/auth/refresh") {
                    refreshCount.incrementAndGet()
                }
                if (req.header("Authorization") == "Bearer token-b") {
                    tokenBCalls.incrementAndGet()
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val client = VitaBridgeCloudClient("https://api-a.example.com", httpClient = mockHttp, internetAccessEnabled = true)

        // Case 1: accountId changes while expectedSession == null
        store.saveCloudV1Session(
            CloudV1Session(
                server = "https://api-a.example.com",
                accountId = "vb_account_a",
                accessToken = "token-a",
                refreshToken = "refresh-a",
            ),
        )
        val accountErr = assertThrows(VitaBridgeCloudClient.ApiException::class.java) {
            client.executeWithAutoRefresh(store, expectedSession = null) {
                store.saveCloudV1Session(
                    CloudV1Session(
                        server = "https://api-a.example.com",
                        accountId = "vb_account_b",
                        accessToken = "token-b",
                        refreshToken = "refresh-b",
                    ),
                )
                throw VitaBridgeCloudClient.ApiException(401, "invalid_token", "expired")
            }
        }
        assertEquals(401, accountErr.httpCode)
        assertEquals("account_changed", accountErr.errorCode)
        assertEquals(0, refreshCount.get())
        assertEquals(0, tokenBCalls.get())
        assertEquals("vb_account_b", store.cloudV1Session()?.accountId)

        // Case 2: server changes (same accountId) while expectedSession == null
        store.saveCloudV1Session(
            CloudV1Session(
                server = "https://api-a.example.com",
                accountId = "vb_account_a",
                accessToken = "token-a",
                refreshToken = "refresh-a",
            ),
        )
        val serverErr = assertThrows(VitaBridgeCloudClient.ApiException::class.java) {
            client.executeWithAutoRefresh(store, expectedSession = null) {
                store.saveCloudV1Session(
                    CloudV1Session(
                        server = "https://api-b.example.com",
                        accountId = "vb_account_a",
                        accessToken = "token-b",
                        refreshToken = "refresh-b",
                    ),
                )
                throw VitaBridgeCloudClient.ApiException(401, "invalid_token", "expired")
            }
        }
        assertEquals(401, serverErr.httpCode)
        assertEquals("account_changed", serverErr.errorCode)
        assertEquals(0, refreshCount.get())
        assertEquals(0, tokenBCalls.get())
    }

    @Test
    fun healthReader_tokenSignatureStore_updatingExistingKeyDoesNotOverPrune() {
        val prefs = app.getSharedPreferences("hc-token-sig-prune-test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        var currentMs = 1_000L
        val store = VitaBridgeHealthReader.SharedPreferencesTokenSignatureStore(prefs) {
            Instant.ofEpochMilli(currentMs)
        }

        for (i in 0 until 64) {
            currentMs = 1_000L + i
            store.putSignature("t$i", "sig-$i")
        }
        assertEquals(64, prefs.all.size)
        assertEquals("sig-0", store.getSignature("t0"))

        // Updating an existing key must NOT evict t0 (off-by-1 guard)
        currentMs = 2_000L
        store.putSignature("t10", "sig-10-updated")
        assertEquals(64, prefs.all.size)
        assertEquals("sig-0", store.getSignature("t0"))
        assertEquals("sig-10-updated", store.getSignature("t10"))

        // Adding a 65th distinct key evicts the oldest key (t0)
        currentMs = 2_001L
        store.putSignature("t64", "sig-64")
        assertEquals(64, prefs.all.size)
        assertNull(store.getSignature("t0"))
        assertEquals("sig-64", store.getSignature("t64"))
    }

    @Test
    fun scalePowerManager_scheduledWindows_schedulesCancelsAndHandlesBoundaryAlarm() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val scale = mockScale("20:00:00:00:00:AA")
        val dm = GBApplication.app().deviceManager
        val listField = dm.javaClass.getDeclaredField("deviceList").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val backingList = listField.get(dm) as MutableList<GBDevice>
        val snapshot = ArrayList(backingList)
        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = Shadows.shadowOf(alarmManager)
        try {
            backingList.clear()
            backingList.add(scale)
            VitaBridgeScalePowerManager.savePolicy(
                app,
                scale.address,
                ScalePowerPolicy(
                    mode = ScalePowerMode.SCHEDULED_WINDOWS,
                    morningEnabled = true,
                    morningStartMinute = 6 * 60 + 30,
                    morningEndMinute = 9 * 60 + 30,
                    eveningEnabled = true,
                    eveningStartMinute = 20 * 60,
                    eveningEndMinute = 22 * 60 + 30,
                ),
            )
            VitaBridgeScalePowerManager.syncWindowBoundaryAlarm(
                app,
                ZonedDateTime.of(2026, 12, 26, 5, 0, 0, 0, ZoneId.systemDefault()),
            )
            val scheduled = shadowAlarm.scheduledAlarms
            assertEquals(1, scheduled.size)
            assertEquals(AlarmManager.RTC_WAKEUP, scheduled.first().type)
            val firstOperation = checkNotNull(scheduled.first().operation)
            val savedIntent = Shadows.shadowOf(firstOperation).savedIntent
            assertEquals(VitaBridgeScaleWakeReceiver::class.java.name, savedIntent.component?.className)
            assertEquals(VitaBridgeScalePowerManager.ACTION_SCALE_WINDOW_BOUNDARY, savedIntent.action)

            // Simulate process death by canceling and delivering directly to manifest-registered receiver
            alarmManager.cancel(firstOperation)
            assertTrue(shadowAlarm.scheduledAlarms.isEmpty())
            VitaBridgeScaleWakeReceiver().onReceive(app, savedIntent)
            assertEquals(1, shadowAlarm.scheduledAlarms.size)
            val rearmedIntent = Shadows.shadowOf(shadowAlarm.scheduledAlarms.first().operation).savedIntent
            assertEquals(VitaBridgeScaleWakeReceiver::class.java.name, rearmedIntent.component?.className)
            assertEquals(VitaBridgeScalePowerManager.ACTION_SCALE_WINDOW_BOUNDARY, rearmedIntent.action)

            VitaBridgeScalePowerManager.savePolicy(app, scale.address, ScalePowerPolicy(mode = ScalePowerMode.MANUAL_WAKE))
            VitaBridgeScalePowerManager.syncWindowBoundaryAlarm(app)
            assertTrue(shadowAlarm.scheduledAlarms.isEmpty())
        } finally {
            backingList.clear()
            backingList.addAll(snapshot)
        }
    }

    @Test
    fun scalePowerManager_syncHardwareScanWatch_shortCircuitsWhenTargetMacSetUnchanged() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        val scale1 = mockScale("aa:bb:cc:00:00:01")
        val scale2 = mockScale("aa:bb:cc:00:00:02")

        val dm = GBApplication.app().deviceManager
        val listField = dm.javaClass.getDeclaredField("deviceList").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val backingList = listField.get(dm) as MutableList<GBDevice>
        val snapshot = ArrayList(backingList)

        val scanner = mockk<BluetoothLeScanner>(relaxed = true)
        every { scanner.startScan(any(), any(), any<android.app.PendingIntent>()) } returns 0
        val adapter = mockk<BluetoothAdapter>(relaxed = true)
        every { adapter.state } returns BluetoothAdapter.STATE_ON
        every { adapter.bluetoothLeScanner } returns scanner
        val btManager = mockk<BluetoothManager>(relaxed = true)
        every { btManager.adapter } returns adapter

        val testCtx = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this

            override fun getSystemService(name: String): Any? =
                if (name == Context.BLUETOOTH_SERVICE) btManager else super.getSystemService(name)

            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                if (permission == Manifest.permission.ACCESS_FINE_LOCATION ||
                    permission == Manifest.permission.BLUETOOTH_SCAN
                ) {
                    PackageManager.PERMISSION_GRANTED
                } else {
                    super.checkPermission(permission, pid, uid)
                }
        }

        try {
            backingList.clear()
            backingList.add(scale1)

            // Cold-start with empty active targets must still call stopScan once (P1-5)
            VitaBridgeScalePowerManager.savePolicy(prefs, scale1.address, ScalePowerPolicy(mode = ScalePowerMode.MANUAL_WAKE))
            VitaBridgeScalePowerManager.syncHardwareScanWatch(testCtx)
            verify(exactly = 1) { scanner.stopScan(any<android.app.PendingIntent>()) }
            verify(exactly = 0) { scanner.startScan(any(), any(), any<android.app.PendingIntent>()) }

            // Repeated empty sync short-circuits after first cold-start sync
            VitaBridgeScalePowerManager.syncHardwareScanWatch(testCtx)
            verify(exactly = 1) { scanner.stopScan(any<android.app.PendingIntent>()) }
            verify(exactly = 0) { scanner.startScan(any(), any(), any<android.app.PendingIntent>()) }

            // Enabling scale1 registers hardware filter (reads real SharedPreferences)
            VitaBridgeScalePowerManager.savePolicy(prefs, scale1.address, ScalePowerPolicy(mode = ScalePowerMode.ALWAYS_LISTEN))
            VitaBridgeScalePowerManager.syncHardwareScanWatch(testCtx)
            verify(exactly = 2) { scanner.stopScan(any<android.app.PendingIntent>()) }
            verify(exactly = 1) { scanner.startScan(any(), any(), any<android.app.PendingIntent>()) }

            // Repeated call with same normalized MAC set short-circuits
            VitaBridgeScalePowerManager.syncHardwareScanWatch(testCtx)
            verify(exactly = 2) { scanner.stopScan(any<android.app.PendingIntent>()) }
            verify(exactly = 1) { scanner.startScan(any(), any(), any<android.app.PendingIntent>()) }

            // Changing target MAC set triggers a real update
            VitaBridgeScalePowerManager.savePolicy(prefs, scale2.address, ScalePowerPolicy(mode = ScalePowerMode.ALWAYS_LISTEN))
            backingList.add(scale2)
            VitaBridgeScalePowerManager.syncHardwareScanWatch(testCtx)
            verify(exactly = 3) { scanner.stopScan(any<android.app.PendingIntent>()) }
            verify(exactly = 2) { scanner.startScan(any(), any(), any<android.app.PendingIntent>()) }

            // After clearHardwareScanWatchState(), cold-start empty again invokes stopScan
            VitaBridgeScalePowerManager.clearHardwareScanWatchState()
            VitaBridgeScalePowerManager.savePolicy(prefs, scale1.address, ScalePowerPolicy(mode = ScalePowerMode.MANUAL_WAKE))
            VitaBridgeScalePowerManager.savePolicy(prefs, scale2.address, ScalePowerPolicy(mode = ScalePowerMode.MANUAL_WAKE))
            VitaBridgeScalePowerManager.syncHardwareScanWatch(testCtx)
            verify(exactly = 4) { scanner.stopScan(any<android.app.PendingIntent>()) }
            verify(exactly = 2) { scanner.startScan(any(), any(), any<android.app.PendingIntent>()) }
        } finally {
            backingList.clear()
            backingList.addAll(snapshot)
        }
    }

    @Test
    fun vendorAuthKeyFetch_persistsLaunchedBrowserRequestIdAcrossRecreation_andFileProviderServesQrCache() {
        // Subtest A (all flavors): shared_paths.xml exposes cache/qr/ via FileProvider
        val qrDir = File(app.cacheDir, "qr").apply { mkdirs() }
        val qrFile = File(qrDir, "test_qr.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.screenshot_provider", qrFile)
            assertNotNull(uri)
            assertEquals("content", uri.scheme)
        } finally {
            qrFile.delete()
            qrDir.delete()
        }

        // Subtest B (vitabridge flavor): Activity recreation does not relaunch the same QrReady requestId
        assumeTrue(VitaBridgeUiMode.isEnabled() && BuildConfig.INTERNET_ACCESS)
        val launchCount = AtomicInteger(0)
        mockkObject(VitaBridgeCustomTabsHelper)
        try {
            every { VitaBridgeCustomTabsHelper.launchPinned(any(), any(), any(), any()) } answers {
                launchCount.incrementAndGet()
                true
            }
            val qrBitmap = VendorQrCodeRenderer.render("https://account.xiaomi.com/fe/service/login/qrcode?t=test", 128)
            val intent = VitaBridgeVendorAuthKeyFetchActivity.newIntent(
                app, "AA:BB:CC:DD:EE:FF", "Mi Band 8", AuthKeyProvider.MI_FITNESS,
            )

            val controller1 = Robolectric.buildActivity(VitaBridgeVendorAuthKeyFetchActivity::class.java, intent).setup()
            val activity1 = controller1.get()
            val vm1 = ViewModelProvider(activity1)[VitaBridgeVendorAuthKeyFetchViewModel::class.java]
            val state1 = ReflectionHelpers.getField<MutableStateFlow<UiState>>(vm1, "_uiState")
            state1.value = UiState.QrReady(
                QrChallenge("https://account.xiaomi.com/fe/service/login/qrcode?t=test", "https://lp.account.xiaomi.com/lp/s", 120),
                qrBitmap,
                42L,
                autoOpenBrowser = true,
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, launchCount.get())

            val savedState = Bundle()
            controller1.saveInstanceState(savedState).pause().stop().destroy()

            val controller2 = Robolectric.buildActivity(VitaBridgeVendorAuthKeyFetchActivity::class.java, intent).setup(savedState)
            val activity2 = controller2.get()
            val vm2 = ViewModelProvider(activity2)[VitaBridgeVendorAuthKeyFetchViewModel::class.java]
            val state2 = ReflectionHelpers.getField<MutableStateFlow<UiState>>(vm2, "_uiState")
            state2.value = UiState.QrReady(
                QrChallenge("https://account.xiaomi.com/fe/service/login/qrcode?t=test", "https://lp.account.xiaomi.com/lp/s", 120),
                qrBitmap,
                42L,
                autoOpenBrowser = true,
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, launchCount.get())

            state2.value = UiState.QrReady(
                QrChallenge("https://account.xiaomi.com/fe/service/login/qrcode?t=test2", "https://lp.account.xiaomi.com/lp/s", 120),
                qrBitmap,
                43L,
                autoOpenBrowser = true,
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(2, launchCount.get())
            controller2.pause().stop().destroy()
        } finally {
            unmockkObject(VitaBridgeCustomTabsHelper)
        }
    }

    @Test
    fun notificationListener_voipCall_preservesSpannableStringCallerNameInTitleAndText() {
        val listener = Robolectric.buildService(NotificationListener::class.java).create().get()
        val originalService = app.deviceServiceInstance
        val mockService = mockk<DeviceService>(relaxed = true)
        val capturedCalls = mutableListOf<CallSpec>()
        every { mockService.onSetCallState(capture(capturedCalls)) } answers {}

        app.deviceServiceInstance = mockService
        try {
            val wechatExtras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, SpannableString("Alice VoIP"))
                putCharSequence(Notification.EXTRA_TEXT, SpannableString("邀请你语音通话"))
            }
            val wechatNoti = Notification().apply { extras = wechatExtras }
            val wechatSbn = mockk<StatusBarNotification>(relaxed = true) {
                every { packageName } returns "com.tencent.mm"
                every { notification } returns wechatNoti
                every { key } returns "k-wechat"
                every { postTime } returns 1_000L
            }
            ReflectionHelpers.callInstanceMethod<Void>(
                listener,
                "handleCallNotification",
                ReflectionHelpers.ClassParameter.from(StatusBarNotification::class.java, wechatSbn),
            )

            val genericExtras = Bundle().apply {
                putCharSequence(Notification.EXTRA_TITLE, SpannableString("Generic VoIP"))
                putCharSequence(Notification.EXTRA_TEXT, SpannableString("Bob Calling"))
            }
            val genericNoti = Notification().apply { extras = genericExtras }
            val genericSbn = mockk<StatusBarNotification>(relaxed = true) {
                every { packageName } returns "com.example.voip"
                every { notification } returns genericNoti
                every { key } returns "k-generic"
                every { postTime } returns 2_000L
            }
            ReflectionHelpers.callInstanceMethod<Void>(
                listener,
                "handleCallNotification",
                ReflectionHelpers.ClassParameter.from(StatusBarNotification::class.java, genericSbn),
            )

            assertEquals(2, capturedCalls.size)
            assertEquals("Alice VoIP", capturedCalls[0].number)
            assertEquals("Bob Calling", capturedCalls[1].number)
        } finally {
            app.deviceServiceInstance = originalService
        }
    }

    @Test
    fun zipBackupImportJob_closesZipAndDeletesTempFileOnErrorAndInvalidMetadata() {
        val cacheDir = tempFolder.newFolder("zip-cache")
        val uri = Uri.parse("content://test/backup.zip")
        val callback = object : ZipBackupCallback {
            override fun onProgress(progress: Int, message: String?) = Unit
            override fun onSuccess(warnings: String?) = Unit
            override fun onFailure(errorMessage: String?) = Unit
            override fun onConfirmationRequired(message: String) = Unit
        }

        // Case 1: null InputStream
        val nullStreamResolver = mockk<ContentResolver> {
            every { openInputStream(uri) } returns null
        }
        val nullStreamCtx = mockk<Context>(relaxed = true) {
            every { this@mockk.cacheDir } returns cacheDir
            every { contentResolver } returns nullStreamResolver
        }
        ZipBackupImportJob(nullStreamCtx, callback, uri).run()
        assertTrue(cacheDir.listFiles().isNullOrEmpty())

        // Case 2: corrupt ZIP bytes
        val corruptResolver = mockk<ContentResolver> {
            every { openInputStream(uri) } returns ByteArrayInputStream("not-a-zip".toByteArray(StandardCharsets.UTF_8))
        }
        val corruptCtx = mockk<Context>(relaxed = true) {
            every { this@mockk.cacheDir } returns cacheDir
            every { contentResolver } returns corruptResolver
        }
        ZipBackupImportJob(corruptCtx, callback, uri).run()
        assertTrue(cacheDir.listFiles().isNullOrEmpty())

        // Case 3: valid ZIP missing metadata entry
        val validNoMeta = tempFolder.newFile("no-meta.zip")
        ZipOutputStream(FileOutputStream(validNoMeta)).use { zos ->
            zos.putNextEntry(ZipEntry("dummy.txt"))
            zos.write("hello".toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val noMetaResolver = mockk<ContentResolver> {
            every { openInputStream(uri) } returns ByteArrayInputStream(validNoMeta.readBytes())
        }
        val noMetaCtx = mockk<Context>(relaxed = true) {
            every { this@mockk.cacheDir } returns cacheDir
            every { contentResolver } returns noMetaResolver
        }
        ZipBackupImportJob(noMetaCtx, callback, uri).run()
        assertTrue(cacheDir.listFiles().isNullOrEmpty())
    }

    @Test
    fun safExporter_fallbackWriteModes_truncateStaleTrailingBytesViaFileChannel() {
        val docUri = Uri.parse("content://com.example.docs/single.jsonl")
        val initialContent = "{" + "\"k\":\"" + "A".repeat(80) + "\"}\n{" + "\"k\":\"" + "B".repeat(80) + "\"}\n"

        // Case 1: openOutputStream("wt") returns null, falls back to non-truncating openOutputStream("w")
        val file1 = tempFolder.newFile("fallback-w.jsonl").apply { writeText(initialContent, StandardCharsets.UTF_8) }
        val resolver1 = mockk<ContentResolver> {
            every { openOutputStream(docUri, "wt") } returns null
            every { openOutputStream(docUri, "w") } answers {
                val raf = RandomAccessFile(file1, "rw")
                object : FileOutputStream(raf.fd) {
                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            raf.close()
                        }
                    }
                }
            }
            every { openInputStream(docUri) } answers { file1.inputStream() }
        }
        val ctx1 = mockk<Context>(relaxed = true) {
            every { contentResolver } returns resolver1
            every { filesDir } returns tempFolder.newFolder("saf-files-1")
        }
        val writer1 = VitaBridgeSafExporter.AndroidSafFileWriter(ctx1, docUri.toString(), maxLines = 2)
        writer1.appendSingleDocumentLine("""{"k":"C"}""")
        val lines1 = file1.readLines(StandardCharsets.UTF_8)
        assertEquals(2, lines1.size)
        assertTrue(lines1[0].contains("B".repeat(80)))
        assertEquals("""{"k":"C"}""", lines1[1])

        // Case 2: openOutputStream throws/returns null, falls back to openFileDescriptor("w")
        val file2 = tempFolder.newFile("fallback-pfd.jsonl").apply { writeText(initialContent, StandardCharsets.UTF_8) }
        val resolver2 = mockk<ContentResolver> {
            every { openOutputStream(docUri, any()) } returns null
            every { openOutputStream(docUri) } returns null
            every { openFileDescriptor(docUri, "w") } answers {
                ParcelFileDescriptor.open(file2, ParcelFileDescriptor.MODE_READ_WRITE)
            }
            every { openInputStream(docUri) } answers { file2.inputStream() }
        }
        val ctx2 = mockk<Context>(relaxed = true) {
            every { contentResolver } returns resolver2
            every { filesDir } returns tempFolder.newFolder("saf-files-2")
        }
        val writer2 = VitaBridgeSafExporter.AndroidSafFileWriter(ctx2, docUri.toString(), maxLines = 2)
        writer2.appendSingleDocumentLine("""{"k":"D"}""")
        val lines2 = file2.readLines(StandardCharsets.UTF_8)
        assertEquals(2, lines2.size)
        assertTrue(lines2[0].contains("B".repeat(80)))
        assertEquals("""{"k":"D"}""", lines2[1])
    }

    @Test
    fun notificationWatchdog_rebindCooldown_recoversAfterWallClockRollback() {
        val listenerComponent = ComponentName(app.packageName, NotificationListener::class.java.name).flattenToString()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", listenerComponent)

        val invocations = AtomicInteger(0)
        VitaBridgeNotificationWatchdog.rebindInvoker = { invocations.incrementAndGet() }

        assertTrue(VitaBridgeNotificationWatchdog.requestRebindIfNeeded(app, "initial", force = false, nowMs = 100_000L))
        assertEquals(1, invocations.get())

        // Within 15s cooldown -> suppressed
        assertFalse(VitaBridgeNotificationWatchdog.requestRebindIfNeeded(app, "cooldown", force = false, nowMs = 110_000L))
        assertEquals(1, invocations.get())

        // Wall-clock rollback (nowMs < lastAttempt) -> NOT wedged, allowed immediately
        assertTrue(VitaBridgeNotificationWatchdog.requestRebindIfNeeded(app, "rollback", force = false, nowMs = 50_000L))
        assertEquals(2, invocations.get())

        // Cooldown applies cleanly relative to the rolled-back timestamp
        assertFalse(VitaBridgeNotificationWatchdog.requestRebindIfNeeded(app, "cooldown2", force = false, nowMs = 55_000L))
        assertEquals(2, invocations.get())

        // At/after 15s from rolled-back timestamp -> allowed again
        assertTrue(VitaBridgeNotificationWatchdog.requestRebindIfNeeded(app, "after_cooldown", force = false, nowMs = 65_000L))
        assertEquals(3, invocations.get())
    }

    private fun mockScale(address: String): GBDevice {
        val device = mockk<GBDevice>(relaxed = true)
        val coordinator = mockk<DeviceCoordinator>(relaxed = true)
        every { device.address } returns address
        every { device.aliasOrName } returns "Mock Scale"
        every { device.deviceCoordinator } returns coordinator
        every { device.state } returns GBDevice.State.NOT_CONNECTED
        every { coordinator.getDeviceKind(device) } returns DeviceCoordinator.DeviceKind.SCALE
        every { coordinator.isConnectable } returns true
        return device
    }
}
