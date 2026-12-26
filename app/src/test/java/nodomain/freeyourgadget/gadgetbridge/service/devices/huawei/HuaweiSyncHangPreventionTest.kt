package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiState
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.FileDownloadService0A
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.FileDownloadService2C
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.btle.TransactionBuilder
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.p2p.HuaweiP2PCalendarService
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.p2p.HuaweiP2PDataDictionarySyncService
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.Request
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
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

class HuaweiSyncHangPreventionTest : TestBase() {

    companion object {
        private const val HONOR_MAC = "70:A7:03:CA:33:E1"
    }

    private lateinit var device: GBDevice
    private lateinit var leSupport: HuaweiLESupport
    private lateinit var provider: TestableHuaweiSupportProvider

    private open inner class TestableHuaweiSupportProvider(
        support: HuaweiLESupport,
    ) : HuaweiSupportProvider(support) {
        var queueEmptyCalls = 0

        override fun getParamsProvider(): HuaweiPacket.ParamsProvider = plainParams()

        override fun createLeTransactionBuilder(taskName: String): TransactionBuilder {
            return Mockito.mock(TransactionBuilder::class.java) { invocation ->
                if (invocation.method.returnType == TransactionBuilder::class.java) {
                    invocation.mock
                } else {
                    null
                }
            }
        }

        override fun downloadQueueEmpty(needSync: Boolean) {
            queueEmptyCalls++
            super.downloadQueueEmpty(needSync)
        }
    }

    @Before
    fun setUpFixture() {
        GBApplication.getDeviceSpecificSharedPrefs(HONOR_MAC).edit(commit = true) { clear() }
        GBApplication.getContext()
            .getSharedPreferences(HuaweiState.getCapabilitiesSharedPreferencesName(HONOR_MAC), Context.MODE_PRIVATE)
            .edit(commit = true) { clear() }
        device = GBDevice(HONOR_MAC, "HONOR Band 10-E1", "Honor Band 10", null, DeviceType.HONORBAND10)
        device.state = GBDevice.State.INITIALIZED
        val mockAdapter = Mockito.mock(BluetoothAdapter::class.java)
        leSupport = HuaweiLESupport()
        leSupport.setContext(device, mockAdapter, app)
        provider = TestableHuaweiSupportProvider(leSupport)
        provider.setContext(device, app)
        provider.deviceMac = device.address
        provider.createRandomMacAddress()
        provider.createAndroidID()
    }

    private fun plainParams() = object : HuaweiPacket.ParamsProvider() {
        override fun areTransactionsCrypted(): Boolean = false
    }

    private fun buildRawPacket(serviceId: Byte, commandId: Byte, tlv: HuaweiTLV): ByteArray {
        val packet = object : HuaweiPacket(plainParams()) {
            init {
                this.serviceId = serviceId
                this.commandId = commandId
                this.tlv = tlv
                this.isEncrypted = false
                this.complete = true
            }
        }
        return packet.serialize()[0]
    }

    private fun buildRawPayloadPacket(serviceId: Byte, commandId: Byte, rawBody: ByteArray): ByteArray {
        val length = 2 + rawBody.size
        val frame = ByteBuffer.allocate(4 + length + 2)
        frame.put(0x5A.toByte())
        frame.put((length shr 8).toByte())
        frame.put((length and 0xFF).toByte())
        frame.put(0x00.toByte())
        frame.put(serviceId)
        frame.put(commandId)
        frame.put(rawBody)
        val crc = 0
        frame.put((crc shr 8).toByte())
        frame.put((crc and 0xFF).toByte())
        return frame.array()
    }

    private fun currentHandlers(mgr: HuaweiSupportProvider = provider): List<Request> {
        val responseManager = ReflectionHelpers.getField<ResponseManager>(mgr, "responseManager")
        return ReflectionHelpers.getField<List<Request>>(responseManager, "handlers").toList()
    }

    @Test
    fun fileDownloadInitParseException_resetsBusyAndStartsNextQueuedFile() {
        val mgr = HuaweiFileDownloadManager(provider)
        val errors = mutableListOf<HuaweiFileDownloadManager.HuaweiFileDownloadException>()

        val req1 = HuaweiFileDownloadManager.FileRequest.sleepStateFileRequest(false, 100, 200, object : HuaweiFileDownloadManager.FileDownloadCallback() {
            override fun downloadException(e: HuaweiFileDownloadManager.HuaweiFileDownloadException) {
                errors.add(e)
            }
        })
        val req2 = HuaweiFileDownloadManager.FileRequest.rriFileRequest(false, 100, 200, object : HuaweiFileDownloadManager.FileDownloadCallback() {
            override fun downloadException(e: HuaweiFileDownloadManager.HuaweiFileDownloadException) {
                errors.add(e)
            }
        })

        mgr.addToQueue(req1, false)
        mgr.addToQueue(req2, false)

        val firstInit = currentHandlers().single { it.javaClass.simpleName == "GetFileDownloadInitRequest" }
        val errorPacket = FileDownloadService0A.FileDownloadInit.Response(plainParams()).apply {
            this.serviceId = FileDownloadService0A.id.toByte()
            this.commandId = FileDownloadService0A.FileDownloadInit.id.toByte()
            this.tlv = HuaweiTLV().put(0x7F, 0x000186A3)
            this.complete = true
        }
        assertTrue(firstInit.handleResponse(errorPacket))
        firstInit.handleResponse()

        // First request errored AND queue reset allowed the second file's init to be queued immediately.
        assertEquals(1, errors.size)
        val current = ReflectionHelpers.getField<HuaweiFileDownloadManager.FileRequest>(mgr, "currentFileRequest")
        assertNotNull(current)
        assertEquals(HuaweiFileDownloadManager.FileType.RRI, current.fileType)
        assertTrue(ReflectionHelpers.getField<Boolean>(mgr, "isBusy"))
    }

    @Test
    fun oldSyncGps_emptyOrNonGpsFilenames_notifiesExceptionWithoutCrashAndResets() {
        for (filenames in listOf(emptyArray(), arrayOf(""), arrayOf("123_pdr.bin"))) {
            val mgr = HuaweiFileDownloadManager(provider)
            val errors = mutableListOf<HuaweiFileDownloadManager.HuaweiFileDownloadException>()
            val gpsReq = HuaweiFileDownloadManager.FileRequest.workoutGpsFileRequest(
                false,
                1.toShort(),
                10L,
                object : HuaweiFileDownloadManager.FileDownloadCallback() {
                    override fun downloadException(e: HuaweiFileDownloadManager.HuaweiFileDownloadException) {
                        errors.add(e)
                    }
                },
            )

            mgr.addToQueue(gpsReq, false)
            val initReq = currentHandlers().last { it.javaClass.simpleName == "GetFileDownloadInitRequest" }
            val resp = FileDownloadService0A.FileDownloadInit.Response(plainParams())
            resp.serviceId = FileDownloadService0A.id.toByte()
            resp.commandId = FileDownloadService0A.FileDownloadInit.id.toByte()
            resp.fileNames = filenames
            resp.tlv = HuaweiTLV().put(0x01, filenames.joinToString(";"))
            resp.complete = true

            assertTrue(initReq.handleResponse(resp))
            initReq.handleResponse()

            assertEquals("Expected error callback for filenames=${filenames.toList()}", 1, errors.size)
            assertFalse(ReflectionHelpers.getField<Boolean>(mgr, "isBusy"))
            assertNull(ReflectionHelpers.getField<Any?>(mgr, "currentFileRequest"))
        }
    }

    @Test
    fun getFileHash_timesOutAndResetsQueue() {
        val mgr = HuaweiFileDownloadManager(provider)
        val errors = mutableListOf<HuaweiFileDownloadManager.HuaweiFileDownloadException>()
        val incoming = HuaweiFileDownloadManager.FileRequest.IncomingFileRequest(
            "test.bin",
            object : HuaweiFileDownloadManager.FileDownloadCallback() {
                override fun downloadException(e: HuaweiFileDownloadManager.HuaweiFileDownloadException) {
                    errors.add(e)
                }
            },
        ).apply {
            setInitFormDevice(true)
            setNeedVerify(true)
            setFileId(7.toByte())
            setFileSize(16)
        }

        mgr.addToQueue(incoming, false)
        assertTrue(ReflectionHelpers.getField<Boolean>(mgr, "isBusy"))

        ShadowLooper.idleMainLooper(31, TimeUnit.SECONDS)

        assertEquals(1, errors.size)
        assertTrue(errors[0] is HuaweiFileDownloadManager.HuaweiFileDownloadTimeoutException)
        assertFalse(ReflectionHelpers.getField<Boolean>(mgr, "isBusy"))
    }

    @Test
    fun handleFileDataAndReceiverParseError_failGracefullyAndResetQueue() {
        val mgr = HuaweiFileDownloadManager(provider)
        val errors = mutableListOf<HuaweiFileDownloadManager.HuaweiFileDownloadException>()
        val req = HuaweiFileDownloadManager.FileRequest.sleepStateFileRequest(
            true,
            100,
            200,
            object : HuaweiFileDownloadManager.FileDownloadCallback() {
                override fun downloadException(e: HuaweiFileDownloadManager.HuaweiFileDownloadException) {
                    errors.add(e)
                }
            },
        ).apply {
            fileId = 1.toByte()
            fileSize = 4
            ReflectionHelpers.setField(this, "maxBlockSize", 4)
            ReflectionHelpers.setField(this, "timeout", 5)
            ReflectionHelpers.setField(this, "buffer", ByteBuffer.allocate(4))
        }

        ReflectionHelpers.setField(mgr, "isBusy", true)
        ReflectionHelpers.setField(mgr, "currentFileRequest", req)
        ReflectionHelpers.callInstanceMethod<Void>(
            mgr,
            "handleFileData",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(Byte::class.javaPrimitiveType, 1.toByte()),
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(ByteArray::class.java, ByteArray(10)),
        )

        assertEquals(1, errors.size)
        assertFalse(ReflectionHelpers.getField<Boolean>(mgr, "isBusy"))

        // Now verify FileDataReceiver parse error also notifies callback and resets.
        val req2 = HuaweiFileDownloadManager.FileRequest.sleepDataFileRequest(
            true,
            100,
            200,
            object : HuaweiFileDownloadManager.FileDownloadCallback() {
                override fun downloadException(e: HuaweiFileDownloadManager.HuaweiFileDownloadException) {
                    errors.add(e)
                }
            },
        )
        ReflectionHelpers.callInstanceMethod<Void>(mgr, "initFileDataReceiver")
        ReflectionHelpers.setField(mgr, "isBusy", true)
        ReflectionHelpers.setField(mgr, "currentFileRequest", req2)
        val receiver = ReflectionHelpers.getField<Request>(mgr, "fileDataReceiver")
        val callback = ReflectionHelpers.getField<Request.RequestCallback>(receiver, "finalizeReq")
        callback.handleException(Request.ResponseParseException("corrupt block"))

        assertEquals(2, errors.size)
        assertFalse(ReflectionHelpers.getField<Boolean>(mgr, "isBusy"))
        assertNull(ReflectionHelpers.getField<Any?>(mgr, "currentFileRequest"))
    }

    @Test
    fun p2pDictionarySync_handlesTimeoutUnknownOpEmptyDataAndUnregister() {
        val manager = HuaweiP2PManager(provider)
        val service = HuaweiP2PDataDictionarySyncService(manager)
        val available = ReflectionHelpers.getField<java.util.concurrent.atomic.AtomicBoolean>(service, "serviceAvailable")
        available.set(true)

        val completions = mutableListOf<Boolean>()
        val cb = object : HuaweiP2PDataDictionarySyncService.DictionarySyncCallback {
            override fun onGetLastDataSyncTimestamp(dictClass: Int): Long = 1000L
            override fun onData(dictClass: Int, dictData: MutableList<HuaweiP2PDataDictionarySyncService.DictData>?) {}
            override fun onComplete(complete: Boolean) {
                completions.add(complete)
            }
        }

        // 1. Timeout when watch never responds
        service.startSync(mutableListOf(0x0A), cb)
        ShadowLooper.idleMainLooper(31, TimeUnit.SECONDS)
        assertEquals(listOf(false), completions)

        // 2. Unknown operation (!= 1) must invoke onComplete(false)
        completions.clear()
        service.startSync(mutableListOf(0x0A), cb)
        val badOpTlv = HuaweiTLV().put(0x01, 2).put(0x02, 0x0A).serialize()
        service.handleData(byteArrayOf(0x01) + badOpTlv)
        assertEquals(listOf(false), completions)

        // 3. Empty and non-0x01 packets must not crash
        service.handleData(ByteArray(0))
        service.handleData(byteArrayOf(0x02, 0x00))

        // 4. unregister() cancels pending timeouts without firing onComplete
        completions.clear()
        service.startSync(mutableListOf(0x0A), cb)
        service.unregister()
        ShadowLooper.idleMainLooper(35, TimeUnit.SECONDS)
        assertTrue(completions.isEmpty())
    }

    @Test
    fun syncState_guardsEcgStressAndClampsGpsCounter() {
        val syncState = HuaweiSyncState(provider)
        device.setBusyTask(R.string.busy_task_fetch_activity_data, app)

        // stopActivitySync waits for ecgSync
        syncState.addActivitySyncToQueue()
        assertTrue(syncState.startActivitySync())
        syncState.setEcgSync(true)
        syncState.stopActivitySync()
        assertTrue(device.isBusy)

        // setEcgSync(false) waits for stressSync
        syncState.setStressSync(true)
        syncState.setEcgSync(false)
        assertTrue(device.isBusy)
        syncState.setStressSync(false)
        assertFalse(device.isBusy)

        // Double stopWorkoutGpsDownload must not underflow to -1
        device.setBusyTask(R.string.busy_task_fetch_activity_data, app)
        syncState.startWorkoutGpsDownload()
        syncState.stopWorkoutGpsDownload()
        syncState.stopWorkoutGpsDownload()
        assertEquals(0, ReflectionHelpers.getField<Int>(syncState, "workoutGpsDownload"))
        assertFalse(device.isBusy)
    }

    @Test
    fun workoutSyncManager_disposeClearsStuckCallback() {
        val workoutMgr = HuaweiWorkoutSyncManager(provider)
        var calls = 0
        val cb = object : HuaweiWorkoutSyncManager.WorkoutSyncCallback {
            override fun syncComplete() { calls++ }
            override fun handleTimeout() { calls++ }
            override fun handleException() { calls++ }
        }
        ReflectionHelpers.setField(workoutMgr, "callback", cb)

        provider.resetSessionState()
        val ownWorkoutMgr = ReflectionHelpers.getField<HuaweiWorkoutSyncManager>(provider, "huaweiWorkoutSyncManager")
        ReflectionHelpers.setField(ownWorkoutMgr, "callback", cb)
        provider.resetSessionState()
        assertNull(ReflectionHelpers.getField<Any?>(ownWorkoutMgr, "callback"))

        workoutMgr.dispose()
        assertNull(ReflectionHelpers.getField<Any?>(workoutMgr, "callback"))
        assertEquals(0, calls)
    }

    @Test
    fun calendarUploadOnError_clearsBusyTask() {
        val manager = HuaweiP2PManager(provider)
        val calService = HuaweiP2PCalendarService(manager)
        device.setBusyTask(R.string.updating_firmware, app)
        assertTrue(device.isBusy)

        ReflectionHelpers.callInstanceMethod<Boolean>(
            calService,
            "sendCalendarFile",
            ReflectionHelpers.ClassParameter.from(String::class.java, "1"),
            ReflectionHelpers.ClassParameter.from(Short::class.javaPrimitiveType, 1.toShort()),
            ReflectionHelpers.ClassParameter.from(com.google.gson.JsonArray::class.java, com.google.gson.JsonArray()),
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true),
        )
        val uploadMgr = provider.uploadManager
        val info = ReflectionHelpers.getField<HuaweiUploadManager.FileUploadInfo>(uploadMgr, "fileUploadInfo")
        info.fileUploadCallback.onError(-1)
        assertFalse(device.isBusy)
    }
}
