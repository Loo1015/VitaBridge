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
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService
import nodomain.freeyourgadget.gadgetbridge.service.btle.BLEScanService
import nodomain.freeyourgadget.gadgetbridge.service.receivers.AutoConnectIntervalReceiver
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.DeviceHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.OkHttpVendorTransport
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnosticsUpload
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSearchBar
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class VitaBridgePerfCoreTest : TestBase() {

    @Test
    fun vitaBridgeHttpDerivesClientsSharingPoolAndDispatcher() {
        val shared = VitaBridgeHttp.sharedClient
        val derived = VitaBridgeHttp.derive(
            connectTimeoutMs = 5_000L,
            readTimeoutMs = 12_000L,
            writeTimeoutMs = 8_000L,
            followRedirects = false,
        )

        assertSame(shared.connectionPool, derived.connectionPool)
        assertSame(shared.dispatcher, derived.dispatcher)
        assertEquals(5_000, derived.connectTimeoutMillis)
        assertEquals(12_000, derived.readTimeoutMillis)
        assertEquals(8_000, derived.writeTimeoutMillis)
        assertFalse(derived.followRedirects)
        assertFalse(derived.followSslRedirects)

        // Webhook client shares pool
        val webhookClient = readPrivateField<OkHttpClient>(VitaBridgeWebhookClient(), "httpClient")
        assertSame(shared.connectionPool, webhookClient.connectionPool)

        // App updater apiClient() & downloadClient() share pool
        val apiClient = invokePrivateMethod<OkHttpClient>(VitaBridgeAppUpdater, "apiClient")
        val downloadClient = invokePrivateMethod<OkHttpClient>(VitaBridgeAppUpdater, "downloadClient")
        assertSame(shared.connectionPool, apiClient.connectionPool)
        assertSame(shared.connectionPool, downloadClient.connectionPool)

        // Diagnostics upload shares pool
        val diagClient = readPrivateField<OkHttpClient>(VitaBridgeDiagnosticsUpload(app), "httpClient")
        assertSame(shared.connectionPool, diagClient.connectionPool)

        // Vendor HTTP transport shares pool
        val vendorClient = readPrivateField<OkHttpClient>(OkHttpVendorTransport(), "client")
        assertSame(shared.connectionPool, vendorClient.connectionPool)
    }

    @Test
    fun vitaBridgeDispatchersEnforceBoundedParallelism() = runBlocking {
        assertSame(Dispatchers.IO, VitaBridgeDispatchers.io)

        val dbActive = AtomicInteger(0)
        val dbMax = AtomicInteger(0)
        (1..6).map {
            async(VitaBridgeDispatchers.dbWriter) {
                val active = dbActive.incrementAndGet()
                updateMax(dbMax, active)
                try {
                    Thread.sleep(20)
                } finally {
                    dbActive.decrementAndGet()
                }
            }
        }.awaitAll()
        assertEquals(1, dbMax.get())

        val imgActive = AtomicInteger(0)
        val imgMax = AtomicInteger(0)
        (1..8).map {
            async(VitaBridgeDispatchers.imageDecode) {
                val active = imgActive.incrementAndGet()
                updateMax(imgMax, active)
                try {
                    Thread.sleep(25)
                } finally {
                    imgActive.decrementAndGet()
                }
            }
        }.awaitAll()
        assertTrue("Expected imageDecode parallelism <= 2, got ${imgMax.get()}", imgMax.get() <= 2)
    }

    @Test
    fun secretStoreCachesEncryptedPrefsPerAppContextAndWriteThroughV1Session() {
        val factoryCalls = mutableMapOf<String, AtomicInteger>()
        val allReadsByFile = mutableMapOf<String, AtomicInteger>()

        VitaBridgeSecretStore.clearCacheForTesting()
        VitaBridgeSecretStore.encryptedPrefsFactory = { ctx, fileName ->
            factoryCalls.getOrPut(fileName) { AtomicInteger(0) }.incrementAndGet()
            val delegate = ctx.getSharedPreferences("perf-test-$fileName", Context.MODE_PRIVATE)
            delegate.edit().clear().commit()
            val readCounter = allReadsByFile.getOrPut(fileName) { AtomicInteger(0) }
            object : SharedPreferences by delegate {
                override fun getAll(): MutableMap<String, *> {
                    readCounter.incrementAndGet()
                    return delegate.all
                }
            }
        }
        try {
            val store1 = VitaBridgeSecretStore(app)
            val store2 = VitaBridgeSecretStore(app)

            // Cold null session read populates both prefs cache and @Volatile null snapshot
            assertNull(store1.cloudV1Session())
            assertNull(store2.cloudV1Session())
            assertNull(store1.cloudV1Session())
            assertEquals(1, factoryCalls["vitabridge_cloud_secrets"]?.get())
            assertEquals(1, allReadsByFile["vitabridge_cloud_secrets"]?.get())

            // Hub prefs created once across instances
            assertEquals("", store1.bearerToken)
            assertEquals("", store2.bearerToken)
            assertEquals(1, factoryCalls["vitabridge_hub_secrets"]?.get())

            // Save writes through to shared in-memory snapshot without extra getAll() reads
            val session = CloudV1Session(
                server = "https://api.vitabridge.org",
                accountId = "vb_perf_1",
                accessToken = "acc_1",
                refreshToken = "ref_1",
                mcpToken = "vb_mcp_1",
                mcpTokenPrefix = "vb_mcp_1",
                mcpTokenLabel = "Primary",
            )
            store1.saveCloudV1Session(session)
            assertEquals(session, store2.cloudV1Session())
            assertEquals(1, allReadsByFile["vitabridge_cloud_secrets"]?.get())

            // Token rotation writes through
            store2.updateCloudV1Tokens("acc_2", "ref_2")
            val rotated = store1.cloudV1Session()
            assertEquals("acc_2", rotated?.accessToken)
            assertEquals("ref_2", rotated?.refreshToken)
            assertEquals(1, allReadsByFile["vitabridge_cloud_secrets"]?.get())

            // Local MCP key update writes through
            store1.saveLocalMcpKey(id = 9, label = "Laptop", mcpToken = "vb_mcp_9", mcpTokenPrefix = "vb_mcp_9")
            val withNewKey = store2.cloudV1Session()
            assertEquals("vb_mcp_9", withNewKey?.mcpToken)
            assertEquals("vb_mcp_9", withNewKey?.mcpTokenPrefix)
            assertEquals("Laptop", withNewKey?.mcpTokenLabel)
            assertEquals(1, allReadsByFile["vitabridge_cloud_secrets"]?.get())

            // Clear writes through null snapshot
            store2.clearCloudV1Session()
            assertNull(store1.cloudV1Session())
            assertEquals(1, allReadsByFile["vitabridge_cloud_secrets"]?.get())
        } finally {
            VitaBridgeSecretStore.encryptedPrefsFactory = null
            VitaBridgeSecretStore.clearCacheForTesting()
        }
    }

    @Test
    fun deviceHelperUsesReadOnlyDbLockAndDeviceManagerUnblocksMainThread() {
        // Release TestBase's write lock so concurrent read-only locking can be verified.
        dbHandler.close()
        dbHandler = null

        val readLockHeld = CountDownLatch(1)
        val releaseReadLock = CountDownLatch(1)
        val readerThread = Thread {
            GBApplication.acquireDbReadOnly().use {
                readLockHeld.countDown()
                releaseReadLock.await(5, TimeUnit.SECONDS)
            }
        }
        readerThread.start()
        try {
            assertTrue(readLockHeld.await(5, TimeUnit.SECONDS))
            // Must succeed immediately using acquireDbReadOnly() even while another thread holds read lock.
            assertNotNull(DeviceHelper.getInstance().getAvailableDevices())
        } finally {
            releaseReadLock.countDown()
            readerThread.join(5_000)
        }

        // Hold exclusive write lock on a background thread and send ACTION_DEVICE_CHANGED on main thread.
        val mac = "AA:BB:CC:DD:EE:42"
        val device = createDummyGDevice(mac)
        device.state = GBDevice.State.INITIALIZED
        registerDeviceWithManager(device)

        val writeLockHeld = CountDownLatch(1)
        val releaseWriteLock = CountDownLatch(1)
        val writerThread = Thread {
            GBApplication.acquireDB().use {
                writeLockHeld.countDown()
                releaseWriteLock.await(5, TimeUnit.SECONDS)
            }
        }
        writerThread.start()
        try {
            assertTrue(writeLockHeld.await(5, TimeUnit.SECONDS))
            val changed = createDummyGDevice(mac).apply {
                name = "AsyncBand"
                state = GBDevice.State.INITIALIZED
            }
            val startNs = System.nanoTime()
            LocalBroadcastManager.getInstance(app).sendBroadcastSync(
                Intent(GBDevice.ACTION_DEVICE_CHANGED).putExtra(GBDevice.EXTRA_DEVICE, changed),
            )
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
            assertTrue("Main thread blocked waiting for DB write lock (${elapsedMs}ms)", elapsedMs < 2_000L)
            assertEquals("AsyncBand", device.name)
        } finally {
            releaseWriteLock.countDown()
            writerThread.join(5_000)
        }

        // Wait for background single-thread executor to persist the device metadata AND update lastPersistedMetadata.
        val dbPersistLock = readPrivateField<Any>(app.deviceManagerInstance, "dbPersistLock")
        val lastPersisted = readPrivateField<Map<String, *>>(app.deviceManagerInstance, "lastPersistedMetadata")
        val deadline = System.currentTimeMillis() + 5_000L
        var persistedName: String? = null
        var metadataRecorded = false
        while (System.currentTimeMillis() < deadline) {
            persistedName = GBApplication.acquireDbReadOnly().use { db ->
                DBHelper.findDevice(device, db.daoSession)?.name
            }
            metadataRecorded = synchronized(dbPersistLock) { lastPersisted.containsKey(mac) }
            if (persistedName == "AsyncBand" && metadataRecorded) break
            Thread.sleep(25)
        }
        assertEquals("AsyncBand", persistedName)
        assertTrue(synchronized(dbPersistLock) { lastPersisted.containsKey(mac) })

        // Sending identical metadata again must not enqueue a redundant DB write.
        val pendingPersist = readPrivateField<Map<String, *>>(app.deviceManagerInstance, "pendingPersistMetadata")
        LocalBroadcastManager.getInstance(app).sendBroadcastSync(
            Intent(GBDevice.ACTION_DEVICE_CHANGED).putExtra(GBDevice.EXTRA_DEVICE, createDummyGDevice(mac).apply {
                name = "AsyncBand"
                state = GBDevice.State.INITIALIZED
            }),
        )
        assertTrue(pendingPersist.isEmpty())
    }

    @Test
    fun newlyInitializedUnbondedDeviceStaysInDeviceListUntilAsyncPersistCompletes() {
        dbHandler.close()
        dbHandler = null

        val mac = "AA:BB:CC:DD:EE:99"
        val liveDevice = createDummyGDevice(mac).apply {
            name = "FreshUnbondedBand"
            state = GBDevice.State.INITIALIZED
        }
        val manager = app.deviceManagerInstance
        assertNull(manager.getDeviceByAddress(mac))

        val writeLockHeld = CountDownLatch(1)
        val releaseWriteLock = CountDownLatch(1)
        val writerThread = Thread {
            GBApplication.acquireDB().use {
                writeLockHeld.countDown()
                releaseWriteLock.await(5, TimeUnit.SECONDS)
            }
        }
        writerThread.start()
        try {
            assertTrue(writeLockHeld.await(5, TimeUnit.SECONDS))
            LocalBroadcastManager.getInstance(app).sendBroadcastSync(
                Intent(GBDevice.ACTION_DEVICE_CHANGED).putExtra(GBDevice.EXTRA_DEVICE, liveDevice),
            )

            // Must NOT be evicted before async DB insert completes.
            assertSame(liveDevice, manager.getDeviceByAddress(mac))
            assertTrue(manager.selectedDevices.contains(liveDevice))
        } finally {
            releaseWriteLock.countDown()
            writerThread.join(5_000)
        }

        // Wait for background single-thread executor to insert the device row.
        val deadline = System.currentTimeMillis() + 5_000L
        var persistedName: String? = null
        while (System.currentTimeMillis() < deadline) {
            persistedName = GBApplication.acquireDbReadOnly().use { db ->
                DBHelper.findDevice(liveDevice, db.daoSession)?.name
            }
            if (persistedName == "FreshUnbondedBand") break
            Thread.sleep(25)
        }
        assertEquals("FreshUnbondedBand", persistedName)

        // Post-persist refreshPairedDevices() is posted to the main looper AFTER persistDeviceMetadata()
        // commits to SQLite, so idle the main looper until the posted runnable arrives and reconciles
        // knownAddresses while preserving the live instance.
        val reconcileDeadline = System.currentTimeMillis() + 5_000L
        var knownAddresses = readPrivateField<Set<String>>(manager, "knownAddresses")
        while (!knownAddresses.contains(mac) && System.currentTimeMillis() < reconcileDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            knownAddresses = readPrivateField<Set<String>>(manager, "knownAddresses")
            if (!knownAddresses.contains(mac)) {
                Thread.sleep(25)
            }
        }
        assertSame(liveDevice, manager.getDeviceByAddress(mac))
        assertTrue(knownAddresses.contains(mac))
    }

    @Test
    fun secretStoreSerializesConcurrentV1MutationsBetweenPrefsAndCache() {
        val inFlightCommits = AtomicInteger(0)
        val maxConcurrentCommits = AtomicInteger(0)
        lateinit var rawDelegatePrefs: SharedPreferences

        VitaBridgeSecretStore.clearCacheForTesting()
        VitaBridgeSecretStore.encryptedPrefsFactory = { ctx, fileName ->
            val delegate = ctx.getSharedPreferences("perf-serial-$fileName", Context.MODE_PRIVATE)
            delegate.edit().clear().commit()
            if (fileName == "vitabridge_cloud_secrets") {
                rawDelegatePrefs = delegate
                object : SharedPreferences by delegate {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = delegate.edit()
                        return object : SharedPreferences.Editor {
                            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                                editor.putString(key, value)
                                return this
                            }

                            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor {
                                editor.putStringSet(key, values)
                                return this
                            }

                            override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
                                editor.putInt(key, value)
                                return this
                            }

                            override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
                                editor.putLong(key, value)
                                return this
                            }

                            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
                                editor.putFloat(key, value)
                                return this
                            }

                            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
                                editor.putBoolean(key, value)
                                return this
                            }

                            override fun remove(key: String?): SharedPreferences.Editor {
                                editor.remove(key)
                                return this
                            }

                            override fun clear(): SharedPreferences.Editor {
                                editor.clear()
                                return this
                            }

                            override fun commit(): Boolean {
                                val active = inFlightCommits.incrementAndGet()
                                updateMax(maxConcurrentCommits, active)
                                return try {
                                    Thread.sleep(5)
                                    editor.commit()
                                } finally {
                                    inFlightCommits.decrementAndGet()
                                }
                            }

                            override fun apply() {
                                editor.apply()
                            }
                        }
                    }
                }
            } else {
                delegate
            }
        }
        try {
            val baseSession = CloudV1Session(
                server = "https://api.vitabridge.org",
                accountId = "vb_serial",
                accessToken = "acc_0",
                refreshToken = "ref_0",
            )
            val storeA = VitaBridgeSecretStore(app)
            val storeB = VitaBridgeSecretStore(app)
            val failure = AtomicReference<Throwable?>(null)

            val t1 = Thread {
                try {
                    repeat(15) { i ->
                        storeA.saveCloudV1Session(baseSession.copy(accessToken = "a_$i", refreshToken = "r_$i"))
                        storeA.updateCloudV1Tokens("a_rot_$i", "r_rot_$i")
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                }
            }
            val t2 = Thread {
                try {
                    repeat(15) { i ->
                        storeB.clearCloudV1Session()
                        storeB.saveCloudV1Session(baseSession.copy(accessToken = "b_$i", refreshToken = "rb_$i"))
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                }
            }
            t1.start()
            t2.start()
            t1.join(10_000)
            t2.join(10_000)

            assertNull(failure.get())
            assertEquals("Expected strictly serialized V1 commits", 1, maxConcurrentCommits.get())

            val cached = VitaBridgeSecretStore(app).cloudV1Session()
            val disk = VitaBridgeSecretStore(app, rawDelegatePrefs).cloudV1Session()
            assertEquals(disk, cached)
        } finally {
            VitaBridgeSecretStore.encryptedPrefsFactory = null
            VitaBridgeSecretStore.clearCacheForTesting()
        }
    }

    @Test
    fun searchBarDebouncesAttachedInputPreservesClearImmediacyAndCancelsOnDetach() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            activity.setTheme(R.style.GadgetbridgeTheme)
            val container = FrameLayout(activity)
            activity.setContentView(container)

            val search = VitaBridgeSearchBar.create(activity, "Search")
            container.addView(search.card)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(search.input.isAttachedToWindow)

            val events = mutableListOf<String>()
            search.onQueryChanged { events += it }

            // Rapid keystrokes coalesce until 180ms elapses
            search.input.setText("r")
            search.input.setText("ru")
            search.input.setText("run")
            assertTrue(events.isEmpty())

            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            assertTrue(events.isEmpty())

            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
            assertEquals(listOf("run"), events)

            // Clear button fires immediately and cancels pending debounce
            search.input.setText("walk")
            assertEquals(listOf("run"), events)
            assertTrue(search.clearButton.performClick())
            assertEquals(listOf("run", ""), events)
            shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS)
            assertEquals(listOf("run", ""), events)

            // Detaching cancels any pending debounced callback
            search.input.setText("bike")
            (search.card.parent as ViewGroup).removeView(search.card)
            shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
            assertEquals(listOf("run", ""), events)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun bleScanServiceRemovesPendingRestartCallbackAndStopsScanOnDestroy() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        val mockManager = Mockito.mock(BluetoothManager::class.java)
        val mockAdapter = Mockito.mock(BluetoothAdapter::class.java)
        val mockScanner = Mockito.mock(BluetoothLeScanner::class.java)
        Mockito.`when`(mockManager.adapter).thenReturn(mockAdapter)
        Mockito.`when`(mockAdapter.state).thenReturn(BluetoothAdapter.STATE_ON)
        Mockito.`when`(mockAdapter.bluetoothLeScanner).thenReturn(mockScanner)

        val controller = Robolectric.buildService(BLEScanService::class.java)
        val service = controller.create().get()
        setPrivateField(service, "bluetoothManager", mockManager)
        setPrivateField(service, "scanner", mockScanner)

        val scanningStateEnum = BLEScanService::class.java.declaredClasses.first { it.simpleName == "ScanningState" }
        val scanningWithFilters = scanningStateEnum.enumConstants.first { it.toString() == "SCANNING_WITH_FILTERS" }
        val notScanning = scanningStateEnum.enumConstants.first { it.toString() == "NOT_SCANNING" }
        setPrivateField(service, "currentState", scanningWithFilters)

        val scanCallback = readPrivateField<ScanCallback>(service, "scanCallback")
        controller.destroy()

        Mockito.verify(mockScanner, Mockito.times(1)).stopScan(scanCallback)
        assertEquals(notScanning, readPrivateField<Any>(service, "currentState"))

        // Advancing main looper past initial 5s + 5m restart window must not restart scanning.
        shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MINUTES)
        Mockito.verify(mockScanner, Mockito.never()).startScan(any(), any(), any(ScanCallback::class.java))

        // Defensive check: destroying with null scanner does not throw.
        val controllerNull = Robolectric.buildService(BLEScanService::class.java)
        val serviceNull = controllerNull.create().get()
        setPrivateField(serviceNull, "scanner", null)
        setPrivateField(serviceNull, "currentState", scanningWithFilters)
        controllerNull.destroy()
    }

    @Test
    fun autoConnectIntervalReceiverWidensCapAfterTenMinutesAndResetsOnWakeSignals() {
        assertEquals(64_000, AutoConnectIntervalReceiver.computeMaxDelayMs(0L))
        assertEquals(64_000, AutoConnectIntervalReceiver.computeMaxDelayMs(10L * 60_000L))
        assertEquals(128_000, AutoConnectIntervalReceiver.computeMaxDelayMs(10L * 60_000L + 1L))
        assertEquals(256_000, AutoConnectIntervalReceiver.computeMaxDelayMs(20L * 60_000L + 1L))
        assertEquals(512_000, AutoConnectIntervalReceiver.computeMaxDelayMs(30L * 60_000L + 1L))
        assertEquals(600_000, AutoConnectIntervalReceiver.computeMaxDelayMs(40L * 60_000L + 1L))
        assertEquals(600_000, AutoConnectIntervalReceiver.computeMaxDelayMs(3L * 60L * 60_000L))

        val fakeClockMs = AtomicLong(1_000L)
        AutoConnectIntervalReceiver.resetStateForTest()
        AutoConnectIntervalReceiver.setElapsedClockForTest { fakeClockMs.get() }
        val mockService = Mockito.mock(DeviceCommunicationService::class.java)
        Mockito.`when`(mockService.applicationContext).thenReturn(app)
        val band = GBDevice("70:A7:03:CA:33:D5", "HONOR Band 10-3D5", "Honor Band 10", null, DeviceType.HONORBAND10)
        band.state = GBDevice.State.WAITING_FOR_RECONNECT
        Mockito.`when`(mockService.gbDevices).thenReturn(arrayOf(band))

        val receiver = AutoConnectIntervalReceiver(mockService)
        try {
            val baseDelay = band.deviceCoordinator.reconnectionDelay
            fun triggerBackoffStep() {
                setStaticBoolean(AutoConnectIntervalReceiver::class.java, "mScheduled", false)
                receiver.onReceive(app, Intent(DeviceManager.ACTION_DEVICES_CHANGED))
            }

            // During the first 10 minutes, backoff caps at 64s.
            repeat(10) { triggerBackoffStep() }
            assertEquals(64_000, readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay"))

            // After 15 minutes offline, cap widens to 128s.
            fakeClockMs.addAndGet(15L * 60_000L)
            triggerBackoffStep()
            assertEquals(128_000, readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay"))

            // After 45 minutes offline, cap widens step-by-step up to 600s (10 min).
            fakeClockMs.addAndGet(30L * 60_000L)
            repeat(4) { triggerBackoffStep() }
            assertEquals(600_000, readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay"))

            // BT STATE_OFF must not reset backoff.
            receiver.onReceive(
                app,
                Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF),
            )
            assertEquals(600_000, readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay"))

            // BT STATE_ON resets immediately back to short base delay.
            receiver.onReceive(
                app,
                Intent(BluetoothAdapter.ACTION_STATE_CHANGED).putExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_ON),
            )
            assertEquals(baseDelay * 2, readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay"))

            // User unlock resets prolonged backoff.
            fakeClockMs.addAndGet(50L * 60_000L)
            repeat(6) { triggerBackoffStep() }
            assertTrue(readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay") > 64_000)
            receiver.onReceive(app, Intent(Intent.ACTION_USER_PRESENT))
            assertEquals(baseDelay * 2, readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay"))

            // ACL connected resets prolonged backoff.
            fakeClockMs.addAndGet(50L * 60_000L)
            repeat(6) { triggerBackoffStep() }
            assertTrue(readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay") > 64_000)
            receiver.onReceive(app, Intent(BluetoothDevice.ACTION_ACL_CONNECTED))
            assertEquals(baseDelay * 2, readStaticInt(AutoConnectIntervalReceiver::class.java, "mDelay"))
        } finally {
            receiver.destroy()
            AutoConnectIntervalReceiver.setElapsedClockForTest(null)
            AutoConnectIntervalReceiver.resetStateForTest()
        }
    }

    private fun updateMax(target: AtomicInteger, candidate: Int) {
        while (true) {
            val current = target.get()
            if (candidate <= current || target.compareAndSet(current, candidate)) return
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> readPrivateField(instance: Any, name: String): T {
        val field: Field = findField(instance.javaClass, name)
        field.isAccessible = true
        return field.get(instance) as T
    }

    private fun setPrivateField(instance: Any, name: String, value: Any?) {
        val field: Field = findField(instance.javaClass, name)
        field.isAccessible = true
        field.set(instance, value)
    }

    private fun findField(type: Class<*>, name: String): Field {
        var current: Class<*>? = type
        while (current != null) {
            try {
                return current.getDeclaredField(name)
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        throw NoSuchFieldException(name)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> invokePrivateMethod(instance: Any, name: String): T {
        val method: Method = instance.javaClass.getDeclaredMethod(name)
        method.isAccessible = true
        return method.invoke(instance) as T
    }

    private fun readStaticInt(type: Class<*>, name: String): Int =
        type.getDeclaredField(name).apply { isAccessible = true }.getInt(null)

    private fun setStaticBoolean(type: Class<*>, name: String, value: Boolean) {
        type.getDeclaredField(name).apply { isAccessible = true }.setBoolean(null, value)
    }
}
