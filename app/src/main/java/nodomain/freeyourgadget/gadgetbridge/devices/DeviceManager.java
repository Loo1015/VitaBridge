/*  Copyright (C) 2016-2024 Andreas Shimokawa, Carsten Pfeiffer, Daniel
    Dakhno, Daniele Gobbetti, Gordon Williams, José Rebelo

    This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.devices;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.MainThread;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.util.DeviceHelper;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.widgets.DashboardDefaults;

/**
 * Provides access to the list of devices managed by Gadgetbridge.
 * Changes to the devices (e.g. connection state) or the list of devices
 * are broadcasted via #ACTION_DEVICE_CHANGED
 */
public class DeviceManager {
    private static final Logger LOG = LoggerFactory.getLogger(DeviceManager.class);

    public static final String BLUETOOTH_DEVICE_ACTION_ALIAS_CHANGED = "android.bluetooth.device.action.ALIAS_CHANGED";
    /**
     * Intent action to notify that the list of devices has changed.
     */
    public static final String ACTION_DEVICES_CHANGED
            = "nodomain.freeyourgadget.gadgetbridge.devices.devicemanager.action.devices_changed";
    /**
     * Intent action to notify this class that the list of devices shall be refreshed.
     */
    public static final String ACTION_REFRESH_DEVICELIST
            = "nodomain.freeyourgadget.gadgetbridge.devices.devicemanager.action.set_version";

    /** Optional debug-only virtual device list fallback; always null in release builds. */
    @Nullable
    public static volatile java.util.function.Supplier<List<GBDevice>> debugVirtualDevicesProvider;
    private final Context context;
    /**
     * This list is final, it will never be recreated. Only its contents change.
     * This allows direct access to the list from ListAdapters.
     * Background threads can iterate over the list while the main thread updates it.
     */
    private final List<GBDevice> deviceList = new CopyOnWriteArrayList<>();
    private final List<GBDevice> selectedDevices = new ArrayList<>();

    /**
     * The addresses of the devices in the database at the last refresh, or null before the first refresh.
     */
    @Nullable
    private Set<String> knownAddresses;

    private static final long DEVICE_CHANGED_THROTTLE_MS = 250;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable deviceChangedRunnable = this::onDeviceChanged;
    private boolean deviceChangedPending = false;
    private volatile boolean initialized = false;

    private final Object dbPersistLock = new Object();
    private final Map<String, DeviceMetadataSnapshot> lastPersistedMetadata = new HashMap<>();
    private final Map<String, DeviceMetadataSnapshot> pendingPersistMetadata = new LinkedHashMap<>();
    private final Set<String> pendingRefreshAddresses = new HashSet<>();
    @Nullable
    private String inFlightPersistAddress;
    private boolean persistDrainScheduled = false;
    @Nullable
    private ExecutorService dbPersistExecutor;

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) {
                return;
            }
            switch (action) {
                case ACTION_REFRESH_DEVICELIST: // fall through
                case BluetoothDevice.ACTION_BOND_STATE_CHANGED:
                    refreshPairedDevices();
                    break;
                case BluetoothDevice.ACTION_NAME_CHANGED:
                case BLUETOOTH_DEVICE_ACTION_ALIAS_CHANGED:
                    BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    String newName = intent.getStringExtra(BluetoothDevice.EXTRA_NAME);
                    if (device!=null)
                      updateDeviceName(device, newName);
                    break;
                case GBDevice.ACTION_DEVICE_CHANGED:
                    GBDevice dev = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
                    boolean newDevice = false;
                    if (dev != null && dev.getAddress() != null) {
                        int index = deviceList.indexOf(dev); // search by address
                        if (index >= 0) {
                            deviceList.get(index).copyFromDevice(dev);
                        } else {
                            deviceList.add(dev);
                            newDevice = true;
                        }
                        if (dev.isConnecting() || dev.isConnected() || dev.isInitialized()) {
                            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDeviceArchiveManager
                                    .unarchive(context, dev.getAddress());
                        }
                        if (dev.isInitialized()) {
                            scheduleDeviceMetadataPersist(dev, newDevice);
                        }
                    }
                    updateSelectedDevices();
                    if (newDevice) {
                        GB.updateNotification(selectedDevices, context);
                        if (dev != null && dev.isInitialized()) {
                            sortDevices();
                            notifyDevicesChanged();
                        } else {
                            refreshPairedDevices();
                        }
                    } else if (!deviceChangedPending) {
                        deviceChangedPending = true;
                        handler.postDelayed(deviceChangedRunnable, DEVICE_CHANGED_THROTTLE_MS);
                    }
                    break;
            }
        }
    };

    public DeviceManager(Context context) {
        this.context = context;
    }

    /**
     * Starts managing devices: registers the broadcast receivers and loads the devices from the
     * database. Must be called after the application has finished its initialization (prefs and
     * database). Does nothing if already initialized.
     */
    @MainThread
    public void initialize() {
        if (initialized) {
            return;
        }
        initialized = true;
        registerReceivers();
        refreshPairedDevices();
    }

    /**
     * Stops managing devices: unregisters the broadcast receivers registered by {@link #initialize()}.
     * Does nothing if not initialized. {@link #initialize()} may be called again afterwards.
     */
    @MainThread
    public void shutdown() {
        final ExecutorService executorToShutdown;
        synchronized (dbPersistLock) {
            if (!initialized) {
                return;
            }
            initialized = false;
            pendingPersistMetadata.clear();
            pendingRefreshAddresses.clear();
            lastPersistedMetadata.clear();
            inFlightPersistAddress = null;
            persistDrainScheduled = false;
            executorToShutdown = dbPersistExecutor;
            dbPersistExecutor = null;
        }
        LocalBroadcastManager.getInstance(context).unregisterReceiver(mReceiver);
        context.unregisterReceiver(mReceiver);
        handler.removeCallbacks(deviceChangedRunnable);
        deviceChangedPending = false;
        if (executorToShutdown != null) {
            executorToShutdown.shutdownNow();
        }
    }

    private void registerReceivers() {
        IntentFilter filterLocal = new IntentFilter();
        filterLocal.addAction(DeviceManager.ACTION_REFRESH_DEVICELIST);
        filterLocal.addAction(GBDevice.ACTION_DEVICE_CHANGED);
        filterLocal.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        LocalBroadcastManager.getInstance(context).registerReceiver(mReceiver, filterLocal);

        IntentFilter filterGlobal = new IntentFilter();
        filterGlobal.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        filterGlobal.addAction(BLUETOOTH_DEVICE_ACTION_ALIAS_CHANGED);
        filterGlobal.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        ContextCompat.registerReceiver(context, mReceiver, filterGlobal, ContextCompat.RECEIVER_EXPORTED);
    }

    private void updateDeviceName(BluetoothDevice device, String newName) {
        for (GBDevice dev : deviceList) {
            if (device.getAddress().equals(dev.getAddress())) {
                if (!dev.getName().equals(newName)) {
                    dev.setName(newName);
                    notifyDevicesChanged();
                    return;
                }
            }
        }
    }

    private void updateSelectedDevices() {
        selectedDevices.clear();
        for(GBDevice device : deviceList){
            if(device.isInitialized()){
                selectedDevices.add(device);
            }
        }
    }

    private void scheduleDeviceMetadataPersist(final GBDevice dev, final boolean refreshAfterPersist) {
        final DeviceMetadataSnapshot snapshot = DeviceMetadataSnapshot.from(dev);
        final ExecutorService executor;
        synchronized (dbPersistLock) {
            if (!initialized) {
                return;
            }
            final boolean isInFlight = snapshot.address().equals(inFlightPersistAddress);
            if (!refreshAfterPersist && !isInFlight && Objects.equals(lastPersistedMetadata.get(snapshot.address()), snapshot)) {
                pendingPersistMetadata.remove(snapshot.address());
                return;
            }
            pendingPersistMetadata.put(snapshot.address(), snapshot);
            if (refreshAfterPersist) {
                pendingRefreshAddresses.add(snapshot.address());
            }
            if (persistDrainScheduled) {
                return;
            }
            persistDrainScheduled = true;
            executor = getOrCreateDbPersistExecutorLocked();
        }
        try {
            executor.execute(this::drainPendingDeviceMetadataPersists);
        } catch (RejectedExecutionException e) {
            synchronized (dbPersistLock) {
                persistDrainScheduled = false;
            }
            LOG.debug("Skipping device metadata persist after executor shutdown for {}", snapshot.address(), e);
        }
    }

    private ExecutorService getOrCreateDbPersistExecutorLocked() {
        if (dbPersistExecutor == null || dbPersistExecutor.isShutdown()) {
            dbPersistExecutor = Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "DeviceManager-DB");
                thread.setDaemon(true);
                return thread;
            });
        }
        return dbPersistExecutor;
    }

    private void drainPendingDeviceMetadataPersists() {
        while (true) {
            final DeviceMetadataSnapshot snapshot;
            final boolean shouldRefresh;
            synchronized (dbPersistLock) {
                if (!initialized || pendingPersistMetadata.isEmpty()) {
                    persistDrainScheduled = false;
                    inFlightPersistAddress = null;
                    return;
                }
                Iterator<Map.Entry<String, DeviceMetadataSnapshot>> iterator =
                        pendingPersistMetadata.entrySet().iterator();
                Map.Entry<String, DeviceMetadataSnapshot> entry = iterator.next();
                iterator.remove();
                snapshot = entry.getValue();
                shouldRefresh = pendingRefreshAddresses.remove(snapshot.address());
                if (!shouldRefresh && Objects.equals(lastPersistedMetadata.get(snapshot.address()), snapshot)) {
                    inFlightPersistAddress = null;
                    continue;
                }
                inFlightPersistAddress = snapshot.address();
            }

            final boolean persisted = persistDeviceMetadata(snapshot);
            synchronized (dbPersistLock) {
                inFlightPersistAddress = null;
                if (persisted && initialized) {
                    lastPersistedMetadata.put(snapshot.address(), snapshot);
                }
            }
            if (persisted && shouldRefresh && initialized) {
                handler.post(() -> {
                    if (initialized) {
                        refreshPairedDevices();
                    }
                });
            }
        }
    }

    private boolean persistDeviceMetadata(final DeviceMetadataSnapshot snapshot) {
        try (DBHandler dbHandler = GBApplication.acquireDB()) {
            DBHelper.getDevice(snapshot.toInitializedDevice(), dbHandler.getDaoSession());
            return true;
        } catch (Exception e) {
            LOG.debug("Failed to persist device metadata for {}", snapshot.address(), e);
            return false;
        }
    }

    private void onDeviceChanged() {
        deviceChangedPending = false;
        GB.updateNotification(selectedDevices, context);
        sortDevices();
        notifyDevicesChanged();
    }

    private void refreshPairedDevices() {
        final Set<GBDevice> availableDevices = DeviceHelper.getInstance().getAvailableDevices();
        final List<GBDevice> addedDevices = new ArrayList<>();
        if (knownAddresses != null) {
            for (final GBDevice availableDevice : availableDevices) {
                if (!knownAddresses.contains(availableDevice.getAddress())) {
                    LOG.info("Device {} was added", availableDevice.getAddress());
                    addedDevices.add(availableDevice);
                }
            }
        }
        knownAddresses = addressesOf(availableDevices);
        synchronized (dbPersistLock) {
            lastPersistedMetadata.keySet().retainAll(knownAddresses);
        }
        deviceList.retainAll(availableDevices);
        for (GBDevice availableDevice : availableDevices) {
            if (!deviceList.contains(availableDevice)) {
                deviceList.add(availableDevice);
            }
        }
        for (final GBDevice addedDevice : addedDevices) {
            DashboardDefaults.INSTANCE.onDeviceAdded(addedDevice);
        }

        sortDevices();
        notifyDevicesChanged();
    }

    private static Set<String> addressesOf(final Set<GBDevice> devices) {
        final Set<String> addresses = new HashSet<>();
        for (final GBDevice device : devices) {
            addresses.add(device.getAddress());
        }
        return addresses;
    }

    private void sortDevices() {
        // Snapshot the sort keys up front, instead of re-reading mutable GBDevice
        // fields on every compare() call. GBDevice state can be mutated concurrently by
        // device support threads while this sort runs, and re-reading it mid-sort can
        // make compare() inconsistent between calls, which violates the contract TimSort
        // relies on (IllegalArgumentException: Comparison method violates its general contract!).
        final boolean sortByLastConnectedTs = GBApplication.getPrefs().getSortByLastConnectedTs();
        final Collator collator = Collator.getInstance();
        final Map<GBDevice, DeviceSortKey> sortKeys = new HashMap<>();
        for (GBDevice device : deviceList) {
            final long lastConnectedTs;
            if (sortByLastConnectedTs) {
                lastConnectedTs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress())
                        .getLong(GBPrefs.LAST_CONNECTED_TS, 0L);
            } else {
                lastConnectedTs = 0L;
            }
            sortKeys.put(device, new DeviceSortKey(device.getStateOrdinal(), lastConnectedTs, device.getAliasOrName()));
        }

        Collections.sort(deviceList, (lhs, rhs) -> {
            final DeviceSortKey lhsKey = Objects.requireNonNull(sortKeys.get(lhs));
            final DeviceSortKey rhsKey = Objects.requireNonNull(sortKeys.get(rhs));

            int stateDiff = rhsKey.stateOrdinal - lhsKey.stateOrdinal;
            if (stateDiff != 0) {
                return stateDiff;
            }

            if (sortByLastConnectedTs) {
                int lastConnDiff = Long.compare(rhsKey.lastConnectedTs, lhsKey.lastConnectedTs); // più recente prima
                if (lastConnDiff != 0) {
                    return lastConnDiff;
                }
            }
            return collator.compare(lhsKey.aliasOrName, rhsKey.aliasOrName);
        });
    }

    private record DeviceMetadataSnapshot(
            String address,
            String name,
            @Nullable String alias,
            DeviceType type,
            @Nullable String model,
            @Nullable String firmwareVersion,
            @Nullable String firmwareVersion2,
            @Nullable String volatileAddress
    ) {
        static DeviceMetadataSnapshot from(GBDevice device) {
            return new DeviceMetadataSnapshot(
                    device.getAddress(),
                    device.getName(),
                    device.getAlias(),
                    device.getType(),
                    device.getModel(),
                    device.getFirmwareVersion(),
                    device.getFirmwareVersion2(),
                    device.getVolatileAddress()
            );
        }

        GBDevice toInitializedDevice() {
            GBDevice copy = new GBDevice(address, volatileAddress, name, alias, null, type);
            copy.setModel(model);
            copy.setFirmwareVersion(firmwareVersion);
            copy.setFirmwareVersion2(firmwareVersion2);
            copy.setState(GBDevice.State.INITIALIZED);
            return copy;
        }
    }

    private record DeviceSortKey(int stateOrdinal,
                                 long lastConnectedTs,
                                 String aliasOrName) {
    }

    /**
     * The returned list is final, it will never be recreated. Only its contents change.
     * This allows direct access to the list from ListAdapters.
     */
    public List<GBDevice> getDevices() {
        final java.util.function.Supplier<List<GBDevice>> provider = debugVirtualDevicesProvider;
        if (provider != null) {
            final List<GBDevice> virtual = provider.get();
            if (virtual != null && !virtual.isEmpty()) {
                final List<GBDevice> merged = new ArrayList<>(virtual.size() + deviceList.size());
                final Set<String> virtualAddrs = new HashSet<>(virtual.size());
                for (GBDevice v : virtual) {
                    merged.add(v);
                    if (v.getAddress() != null) {
                        virtualAddrs.add(v.getAddress().toLowerCase());
                    }
                }
                for (GBDevice real : deviceList) {
                    if (real.getAddress() == null || !virtualAddrs.contains(real.getAddress().toLowerCase())) {
                        merged.add(real);
                    }
                }
                return Collections.unmodifiableList(merged);
            }
        }
        return Collections.unmodifiableList(deviceList);
    }

    /**
     * Returns the devices that support vendor data import.
     */
    public List<GBDevice> getSupportedDevices() {
        final List<GBDevice> supportedDevices = new ArrayList<>();
        for (final GBDevice device : deviceList) {
            if (device.getDeviceCoordinator().getVendorDataImporter(device) != null) {
                supportedDevices.add(device);
            }
        }
        return supportedDevices;
    }

    @Nullable
    public GBDevice getDeviceByAddress(String address){
        if (address == null) {
            return null;
        }
        final java.util.function.Supplier<List<GBDevice>> provider = debugVirtualDevicesProvider;
        if (provider != null) {
            final List<GBDevice> virtual = provider.get();
            if (virtual != null) {
                for (GBDevice device : virtual) {
                    if (device.getAddress() != null && device.getAddress().compareToIgnoreCase(address) == 0) {
                        return device;
                    }
                }
            }
        }
        for(GBDevice device : deviceList){
            if(device.getAddress().compareToIgnoreCase(address) == 0){
                return device;
            }
        }
        return null;
    }

    public List<GBDevice> getSelectedDevices() {
        return selectedDevices;
    }

    private void notifyDevicesChanged() {
        LocalBroadcastManager.getInstance(context).sendBroadcast(new Intent(ACTION_DEVICES_CHANGED));
    }
}
