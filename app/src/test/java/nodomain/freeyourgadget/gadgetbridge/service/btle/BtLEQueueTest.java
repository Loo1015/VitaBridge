package nodomain.freeyourgadget.gadgetbridge.service.btle;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Handler;

import androidx.annotation.NonNull;

import org.junit.After;
import org.junit.Test;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.btle.actions.WriteAction;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.preferences.DevicePrefs;

public class BtLEQueueTest extends TestBase {

    private static final String TEST_MAC = "70:A7:03:CA:33:D5";
    private BtLEQueue queue;

    @Override
    public void setUp() throws Exception {
        super.setUp();
    }

    @After
    public void tearDownQueue() {
        if (queue != null) {
            queue.dispose();
            queue = null;
        }
    }

    private static class QueueFixture {
        final GBDevice device;
        final BluetoothGatt mockGatt;
        final BtLEQueue queue;
        final BluetoothGattCallback gattCallback;

        QueueFixture(GBDevice device, BluetoothGatt mockGatt, BtLEQueue queue, BluetoothGattCallback gattCallback) {
            this.device = device;
            this.mockGatt = mockGatt;
            this.queue = queue;
            this.gattCallback = gattCallback;
        }
    }

    private QueueFixture createFixture(boolean autoReconnect) throws Exception {
        GBDevice device = new GBDevice(TEST_MAC, "Test BLE Band", "Test Alias", null, DeviceType.HONORBAND10);
        BluetoothAdapter adapter = mock(BluetoothAdapter.class);
        BluetoothDevice remoteDevice = mock(BluetoothDevice.class);
        BluetoothGatt mockGatt = mock(BluetoothGatt.class);
        AbstractBTLEDeviceSupport support = mock(AbstractBTLEDeviceSupport.class);
        DevicePrefs devicePrefs = mock(DevicePrefs.class);

        when(remoteDevice.getAddress()).thenReturn(TEST_MAC);
        when(remoteDevice.getBondState()).thenReturn(BluetoothDevice.BOND_BONDED);
        when(mockGatt.getDevice()).thenReturn(remoteDevice);
        when(mockGatt.getServices()).thenReturn(Collections.emptyList());

        when(adapter.getRemoteDevice(TEST_MAC)).thenReturn(remoteDevice);
        when(remoteDevice.connectGatt(any(Context.class), anyBoolean(), any(BluetoothGattCallback.class), anyInt()))
                .thenReturn(mockGatt);

        when(support.getBluetoothAdapter()).thenReturn(adapter);
        when(support.getContext()).thenReturn(getContext());
        when(support.getDevicePrefs()).thenReturn(devicePrefs);
        when(devicePrefs.getConnectionForceLegacyGatt()).thenReturn(true);
        when(support.getAutoReconnect()).thenReturn(autoReconnect);
        when(support.getScanReconnect()).thenReturn(false);
        when(support.getServiceDiscoveryDelay(anyBoolean())).thenReturn(0L);

        queue = new BtLEQueue(device, Collections.emptySet(), support);
        Field cbField = BtLEQueue.class.getDeclaredField("internalGattCallback");
        cbField.setAccessible(true);
        BluetoothGattCallback gattCallback = (BluetoothGattCallback) cbField.get(queue);

        return new QueueFixture(device, mockGatt, queue, gattCallback);
    }

    private BluetoothGatt getCurrentGatt(BtLEQueue q) throws Exception {
        Field gattField = BtLEQueue.class.getDeclaredField("mBluetoothGatt");
        gattField.setAccessible(true);
        return (BluetoothGatt) gattField.get(q);
    }

    @Test
    public void onServicesDiscovered_failureClosesGattAndTransitionsToWaitingForReconnect() throws Exception {
        QueueFixture f = createFixture(true);
        when(f.mockGatt.discoverServices()).thenReturn(true);

        f.queue.connect();
        assertEquals(GBDevice.State.CONNECTING, f.device.getState());

        f.gattCallback.onConnectionStateChange(f.mockGatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        assertEquals(GBDevice.State.CONNECTED, f.device.getState());

        f.gattCallback.onServicesDiscovered(f.mockGatt, BluetoothGatt.GATT_FAILURE);

        verify(f.mockGatt).disconnect();
        verify(f.mockGatt).close();
        assertNull(getCurrentGatt(f.queue));
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, f.device.getState());
    }

    @Test
    public void dropConnection_closesOpenGattAndEntersWaitingForReconnect() throws Exception {
        QueueFixture f = createFixture(true);
        when(f.mockGatt.discoverServices()).thenReturn(true);

        f.queue.connect();
        f.gattCallback.onConnectionStateChange(f.mockGatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        f.device.setState(GBDevice.State.AUTHENTICATING);

        f.queue.dropConnection();

        verify(f.mockGatt).disconnect();
        verify(f.mockGatt).close();
        assertNull(getCurrentGatt(f.queue));
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, f.device.getState());
    }

    @Test
    public void dropConnection_doesNotBounceAlreadyNotConnectedDevice() throws Exception {
        QueueFixture f = createFixture(true);
        f.device.setState(GBDevice.State.NOT_CONNECTED);

        f.queue.dropConnection();

        assertNull(getCurrentGatt(f.queue));
        assertEquals(GBDevice.State.NOT_CONNECTED, f.device.getState());
    }

    @Test
    public void onConnectionStateChange_discoverServicesReturningFalseTriggersReconnect() throws Exception {
        QueueFixture f = createFixture(true);
        when(f.mockGatt.discoverServices()).thenReturn(false);

        f.queue.connect();
        f.gattCallback.onConnectionStateChange(f.mockGatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        ShadowLooper.idleMainLooper();

        verify(f.mockGatt).disconnect();
        verify(f.mockGatt).close();
        assertNull(getCurrentGatt(f.queue));
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, f.device.getState());
    }

    @Test
    public void onConnectionStateChange_missingServicesDiscoveredCallbackTimesOutAndReconnects() throws Exception {
        QueueFixture f = createFixture(true);
        when(f.mockGatt.discoverServices()).thenReturn(true);

        f.queue.connect();
        f.gattCallback.onConnectionStateChange(f.mockGatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        ShadowLooper.idleMainLooper();
        assertEquals(GBDevice.State.CONNECTED, f.device.getState());

        ShadowLooper.idleMainLooper(31, TimeUnit.SECONDS);

        verify(f.mockGatt).disconnect();
        verify(f.mockGatt).close();
        assertNull(getCurrentGatt(f.queue));
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, f.device.getState());
    }

    private void connectAndInitialize(QueueFixture f) {
        when(f.mockGatt.discoverServices()).thenReturn(true);
        f.queue.connect();
        f.gattCallback.onConnectionStateChange(f.mockGatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        ShadowLooper.idleMainLooper();
        f.gattCallback.onServicesDiscovered(f.mockGatt, BluetoothGatt.GATT_SUCCESS);
        f.device.setState(GBDevice.State.INITIALIZED);
    }

    private void waitForDeviceState(GBDevice device, GBDevice.State expected, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (device.getState() != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
        }
    }

    @Test
    public void onCharacteristicWrite_threeConsecutiveFailuresOnInitializedDeviceForcesReconnect() throws Exception {
        QueueFixture f = createFixture(true);
        connectAndInitialize(f);

        BluetoothGattCharacteristic ch = new BluetoothGattCharacteristic(
                UUID.randomUUID(),
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
        );

        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);
        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);
        verify(f.mockGatt, never()).disconnect();
        verify(f.mockGatt, never()).close();
        assertEquals(GBDevice.State.INITIALIZED, f.device.getState());

        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);
        verify(f.mockGatt).disconnect();
        verify(f.mockGatt).close();
        assertNull(getCurrentGatt(f.queue));
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, f.device.getState());
    }

    @Test
    public void onCharacteristicWrite_successResetsConsecutiveFailureCounter() throws Exception {
        QueueFixture f = createFixture(true);
        connectAndInitialize(f);

        BluetoothGattCharacteristic ch = new BluetoothGattCharacteristic(
                UUID.randomUUID(),
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
        );

        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);
        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);
        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_SUCCESS);
        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);
        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);

        verify(f.mockGatt, never()).disconnect();
        verify(f.mockGatt, never()).close();
        assertEquals(GBDevice.State.INITIALIZED, f.device.getState());
    }

    @Test
    public void onCharacteristicWrite_threeFailuresBeforeInitializedDoNotDisconnect() throws Exception {
        QueueFixture f = createFixture(true);
        when(f.mockGatt.discoverServices()).thenReturn(true);
        f.queue.connect();
        f.gattCallback.onConnectionStateChange(f.mockGatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED);
        ShadowLooper.idleMainLooper();
        f.gattCallback.onServicesDiscovered(f.mockGatt, BluetoothGatt.GATT_SUCCESS);
        f.device.setState(GBDevice.State.INITIALIZING);

        BluetoothGattCharacteristic ch = new BluetoothGattCharacteristic(
                UUID.randomUUID(),
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
        );

        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);
        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);
        f.gattCallback.onCharacteristicWrite(f.mockGatt, ch, BluetoothGatt.GATT_FAILURE);

        verify(f.mockGatt, never()).disconnect();
        verify(f.mockGatt, never()).close();
        assertEquals(GBDevice.State.INITIALIZING, f.device.getState());
    }

    @Test
    public void writeActionReturningFalse_threeConsecutiveFailuresForcesReconnectAndIgnoresNonWriteAction() throws Exception {
        QueueFixture f = createFixture(true);
        connectAndInitialize(f);

        BluetoothGattCharacteristic ch = new BluetoothGattCharacteristic(
                UUID.randomUUID(),
                BluetoothGattCharacteristic.PROPERTY_WRITE,
                BluetoothGattCharacteristic.PERMISSION_WRITE
        );

        // Non-WriteAction returning false 3 times must NOT trigger write-failure disconnect
        CountDownLatch nonWriteLatch = new CountDownLatch(3);
        for (int i = 0; i < 3; i++) {
            Transaction tx = new Transaction("non-write-" + i);
            tx.add(new BtLEAction(ch) {
                @Override
                public boolean expectsResult() {
                    return false;
                }

                @Override
                public boolean run(@NonNull BluetoothGatt gatt) {
                    nonWriteLatch.countDown();
                    return false;
                }
            });
            f.queue.add(tx);
        }
        assertEquals(true, nonWriteLatch.await(3, TimeUnit.SECONDS));
        verify(f.mockGatt, never()).disconnect();
        verify(f.mockGatt, never()).close();
        assertEquals(GBDevice.State.INITIALIZED, f.device.getState());

        // 3 consecutive WriteAction.run() == false on initialized device -> disconnects & WAITING_FOR_RECONNECT
        when(f.mockGatt.writeCharacteristic(any(BluetoothGattCharacteristic.class))).thenReturn(false);
        for (int i = 0; i < 2; i++) {
            Transaction tx = new Transaction("write-fail-" + i);
            tx.add(new WriteAction(ch, new byte[]{0x01}, true));
            f.queue.add(tx);
        }
        verify(f.mockGatt, timeout(3000).times(2)).writeCharacteristic(any(BluetoothGattCharacteristic.class));
        verify(f.mockGatt, never()).disconnect();
        assertEquals(GBDevice.State.INITIALIZED, f.device.getState());

        Transaction tx3 = new Transaction("write-fail-2");
        tx3.add(new WriteAction(ch, new byte[]{0x01}, true));
        f.queue.add(tx3);

        verify(f.mockGatt, timeout(3000)).disconnect();
        verify(f.mockGatt, timeout(3000)).close();
        waitForDeviceState(f.device, GBDevice.State.WAITING_FOR_RECONNECT, 3000L);
        assertNull(getCurrentGatt(f.queue));
        assertEquals(GBDevice.State.WAITING_FOR_RECONNECT, f.device.getState());
    }
}
