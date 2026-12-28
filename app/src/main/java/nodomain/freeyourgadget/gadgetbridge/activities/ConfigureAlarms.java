/*  Copyright (C) 2015-2024 Andreas Shimokawa, Carsten Pfeiffer, Damien
    Gaignon, Daniel Dakhno, Daniele Gobbetti, Dmitry Markin, José Rebelo,
    Lem Dulfo, Martin Braun, Petr Vaněk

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
package nodomain.freeyourgadget.gadgetbridge.activities;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;

import androidx.fragment.app.FragmentActivity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.adapter.GBAlarmListAdapter;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.util.AlarmUtils;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAlarmEditorSheet;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;


public class ConfigureAlarms extends AbstractGBActivity {
    private static final int REQ_CONFIGURE_ALARM = 1;
    static final long INLINE_SYNC_DEBOUNCE_MS = 450L;
    private static final long REFRESH_SPINNER_TIMEOUT_MS = 2000L;

    private GBAlarmListAdapter mGBAlarmListAdapter;
    private FloatingActionButton fab;
    private View capacityCard;
    private TextView capacityLabel;
    private TextView capacityCount;
    private LinearProgressIndicator capacityProgress;
    private ColorStateList defaultPrimaryTextColors;
    private ColorStateList defaultSecondaryTextColors;
    private SwipeRefreshLayout swipeRefreshLayout;
    private View emptyStateView;
    private TextView emptyHintView;

    private GBDevice gbDevice;
    private ArrayList<Alarm> fullAlarmList = new ArrayList<>();
    private final AlarmRefreshGate alarmRefreshGate = new AlarmRefreshGate();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable stopRefreshSpinnerRunnable = this::stopRefreshIndicator;
    private AlarmSyncCoordinator syncCoordinator;
    private BottomSheetDialog activeEditorDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_configure_alarms);

        syncCoordinator = new AlarmSyncCoordinator(
                new AlarmSyncCoordinator.Scheduler() {
                    @Override
                    public void schedule(final Runnable task, final long delayMs) {
                        mainHandler.postDelayed(task, delayMs);
                    }

                    @Override
                    public void cancel(final Runnable task) {
                        mainHandler.removeCallbacks(task);
                    }
                },
                this::sendAlarmsToDevice
        );

        IntentFilter filterLocal = new IntentFilter();
        filterLocal.addAction(DeviceService.ACTION_SAVE_ALARMS);
        LocalBroadcastManager.getInstance(this).registerReceiver(mReceiver, filterLocal);

        gbDevice = getIntent().getParcelableExtra(GBDevice.EXTRA_DEVICE);

        mGBAlarmListAdapter = new GBAlarmListAdapter(this);

        capacityCard = findViewById(R.id.alarm_capacity_card);
        capacityLabel = findViewById(R.id.alarm_capacity_label);
        capacityCount = findViewById(R.id.alarm_capacity_count);
        capacityProgress = findViewById(R.id.alarm_capacity_progress);
        defaultPrimaryTextColors = capacityCount.getTextColors();
        defaultSecondaryTextColors = capacityLabel.getTextColors();

        swipeRefreshLayout = findViewById(R.id.alarm_swipe_refresh);
        swipeRefreshLayout.setColorSchemeColors(ContextCompat.getColor(
                this,
                VitaBridgeUiMode.isEnabled() ? R.color.vb_button_primary_bg : R.color.vb_teal));
        swipeRefreshLayout.setEnabled(supportsRefreshFromDevice());
        swipeRefreshLayout.setOnRefreshListener(() -> requestRefreshFromDevice(true));

        emptyStateView = findViewById(R.id.alarm_empty_state);
        emptyHintView = findViewById(R.id.alarm_empty_hint);

        RecyclerView alarmsRecyclerView = findViewById(R.id.alarm_list);
        alarmsRecyclerView.setHasFixedSize(true);
        alarmsRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        alarmsRecyclerView.setAdapter(mGBAlarmListAdapter);

        fab = findViewById(R.id.fab);
        fab.setOnClickListener(v -> addAlarm());

        updateAlarmsFromDB();
    }

    @Override
    protected void onResume() {
        super.onResume();
        final GBDevice current = resolveCurrentDevice();
        // Ask automatically only on the first open. Returning from AlarmDetails must not re-read
        // the watch before our edit is pushed. Manual refresh remains available via toolbar / pull.
        if (alarmRefreshGate.requestIfNeeded(current)) {
            GBApplication.deviceService(current).onSendConfiguration(
                    DeviceSettingsPreferenceConst.PREF_REFRESH_ALARMS_FROM_DEVICE);
        }
    }

    /**
     * One-shot guard for the automatic initial device alarm refresh. Package-private so the
     * lifecycle rule can be unit tested without launching the activity.
     */
    static final class AlarmRefreshGate {
        private boolean requested;

        boolean requestIfNeeded(final GBDevice device) {
            if (requested || device == null || !device.isInitialized()
                    || !device.getDeviceCoordinator().supportsAlarmRefreshFromDevice(device)) {
                return false;
            }
            requested = true;
            return true;
        }
    }

    /**
     * Coordinates immediate and debounced alarm writes so edits in the alarm list reach the watch
     * right away without spamming writes on rapid toggles or rewriting untouched lists on exit.
     */
    static final class AlarmSyncCoordinator {
        interface Scheduler {
            void schedule(Runnable task, long delayMs);

            void cancel(Runnable task);
        }

        private final Scheduler scheduler;
        private final Runnable flushAction;
        private final Runnable flushTask = this::flushIfDirty;
        private boolean dirty;
        private boolean inEditor;

        AlarmSyncCoordinator(final Scheduler scheduler, final Runnable flushAction) {
            this.scheduler = scheduler;
            this.flushAction = flushAction;
        }

        void onInlineEdit() {
            dirty = true;
            scheduler.cancel(flushTask);
            scheduler.schedule(flushTask, INLINE_SYNC_DEBOUNCE_MS);
        }

        void onEditorOpening() {
            inEditor = true;
            scheduler.cancel(flushTask);
        }

        void onEditorReturned() {
            inEditor = false;
            dirty = true;
            scheduler.cancel(flushTask);
            flushIfDirty();
        }

        /**
         * The editor was cancelled (back / "up") without saving. Do not mark dirty for the
         * cancellation itself, but preserve and re-schedule any pending inline edit that was
         * already queued before the editor opened so it is not silently dropped.
         */
        void onEditorCancelled() {
            inEditor = false;
            if (dirty) {
                scheduler.cancel(flushTask);
                scheduler.schedule(flushTask, INLINE_SYNC_DEBOUNCE_MS);
            }
        }

        void onBeforeRefresh() {
            scheduler.cancel(flushTask);
            flushIfDirty();
        }

        void onPause() {
            scheduler.cancel(flushTask);
            if (!inEditor) {
                flushIfDirty();
            }
        }

        void onDestroy() {
            scheduler.cancel(flushTask);
        }

        boolean hasPendingSync() {
            return dirty;
        }

        private void flushIfDirty() {
            if (!dirty) {
                return;
            }
            dirty = false;
            flushAction.run();
        }
    }

    @Override
    protected void onPause() {
        syncCoordinator.onPause();
        super.onPause();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_CONFIGURE_ALARM) {
            if (resultCode == RESULT_OK) {
                updateAlarmsFromDB();
                syncCoordinator.onEditorReturned();
            } else {
                // Cancelled: AlarmDetails did not write anything, so do not push a stale list.
                syncCoordinator.onEditorCancelled();
            }
        }
    }

    public void onAlarmToggled() {
        syncCoordinator.onInlineEdit();
    }

    public void onAlarmDeleted() {
        updateAlarmsFromDB();
        syncCoordinator.onInlineEdit();
    }

    /**
     * Reads the available alarms from the database and updates the view afterwards.
     * Unused slots stay hidden in the UI and are summarized by the capacity bar instead.
     */
    public void updateAlarmsFromDB() {
        final GBDevice current = resolveCurrentDevice();
        if (current == null) {
            return;
        }
        List<Alarm> alarms = DBHelper.getAlarms(current);
        if (alarms.isEmpty()) {
            alarms = AlarmUtils.readAlarmsFromPrefs(current);
            storeMigratedAlarms(alarms);
        }
        DBHelper.fillMissingAlarms(current, alarms);
        fullAlarmList = new ArrayList<>(alarms);

        final List<Alarm> visibleAlarms = new ArrayList<>();
        for (Alarm alarm : alarms) {
            if (!alarm.getUnused()) {
                visibleAlarms.add(alarm);
            }
        }
        visibleAlarms.sort(Comparator.comparingInt(Alarm::getHour).thenComparingInt(Alarm::getMinute));

        updateCapacityUi(visibleAlarms.size(), fullAlarmList.size(), current);
        updateEmptyStateUi(visibleAlarms.isEmpty());

        mGBAlarmListAdapter.setAlarmList(visibleAlarms);
        mGBAlarmListAdapter.notifyDataSetChanged();
    }

    private void updateCapacityUi(final int usedCount, final int totalSlots, final GBDevice current) {
        if ((current != null && current.getDeviceCoordinator().supportsDynamicAlarmSlots(current))
                || totalSlots <= 0) {
            capacityCard.setVisibility(View.GONE);
            fab.setAlpha(1.0f);
            return;
        }

        capacityCard.setVisibility(View.VISIBLE);
        capacityCount.setText(getString(R.string.vb_alarms_slots_count, usedCount, totalSlots));
        capacityProgress.setMax(totalSlots);
        capacityProgress.setProgressCompat(Math.min(usedCount, totalSlots), true);

        final boolean atLimit = usedCount >= totalSlots;
        if (atLimit) {
            final int limitColor = ContextCompat.getColor(this, R.color.vb_coral);
            capacityLabel.setText(R.string.vb_alarms_slots_limit_reached);
            capacityLabel.setTextColor(limitColor);
            capacityCount.setTextColor(limitColor);
            capacityProgress.setIndicatorColor(limitColor);
            fab.setAlpha(0.55f);
        } else {
            capacityLabel.setText(R.string.vb_alarms_slots_title);
            capacityLabel.setTextColor(defaultSecondaryTextColors);
            capacityCount.setTextColor(defaultPrimaryTextColors);
            capacityProgress.setIndicatorColor(ContextCompat.getColor(
                    this,
                    VitaBridgeUiMode.isEnabled() ? R.color.vb_button_primary_bg : R.color.vb_teal));
            fab.setAlpha(1.0f);
        }
    }

    private void updateEmptyStateUi(final boolean empty) {
        emptyStateView.setVisibility(empty ? View.VISIBLE : View.GONE);
        emptyHintView.setText(supportsRefreshFromDevice()
                ? R.string.vb_alarms_empty_hint_refreshable
                : R.string.vb_alarms_empty_hint);
    }

    /**
     * Prefers a regular alarm over a dedicated smart alarm, or informs the user that
     * the device has reached its alarm limit.
     */
    private void addAlarm() {
        final GBDevice current = resolveCurrentDevice();
        final Alarm slot = current != null
                && (VitaBridgeUiMode.isEnabled() || current.getDeviceCoordinator().supportsDynamicAlarmSlots(current))
                ? AlarmSlots.firstFree(current, fullAlarmList)
                : fullAlarmList.stream().filter(Alarm::getUnused).findFirst().orElse(null);
        if (slot != null) {
            prepareUnusedSlotForCreate(slot, current);
            configureAlarm(slot);
            return;
        }
        if (!fullAlarmList.isEmpty()) {
            Toast.makeText(
                    this,
                    getString(R.string.vb_alarms_slots_limit_toast, fullAlarmList.size()),
                    Toast.LENGTH_SHORT
            ).show();
        } else {
            Toast.makeText(this, R.string.alarm_max_slots_reached, Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Resets stale fields from a previously deleted alarm before opening the editor for a new one.
     */
    static void prepareUnusedSlotForCreate(final Alarm alarm, final GBDevice device) {
        alarm.setHour(6);
        alarm.setMinute(30);
        alarm.setRepetition(Alarm.ALARM_ONCE);
        alarm.setEnabled(false);
        alarm.setSmartWakeup(device != null
                && device.getDeviceCoordinator().forcedSmartWakeup(device, alarm.getPosition()));
        alarm.setSmartWakeupInterval(null);
        alarm.setSnooze(false);
        alarm.setTitle("");
        alarm.setDescription("");
    }

    private void storeMigratedAlarms(List<Alarm> alarms) {
        for (Alarm alarm : alarms) {
            DBHelper.store(alarm);
        }
    }

    @Override
    public boolean onCreateOptionsMenu(final Menu menu) {
        final MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.configure_alarms, menu);
        final MenuItem refreshItem = menu.findItem(R.id.alarms_action_refresh);
        if (refreshItem != null) {
            refreshItem.setVisible(supportsRefreshFromDevice());
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(final MenuItem item) {
        final int itemId = item.getItemId();
        if (itemId == android.R.id.home) {
            // back button
            finish();
            return true;
        }
        if (itemId == R.id.alarms_action_refresh) {
            requestRefreshFromDevice(true);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private boolean supportsRefreshFromDevice() {
        final GBDevice current = resolveCurrentDevice();
        return current != null && current.getDeviceCoordinator().supportsAlarmRefreshFromDevice(current);
    }

    private void requestRefreshFromDevice(final boolean userInitiated) {
        final GBDevice current = resolveCurrentDevice();
        if (current == null || !current.getDeviceCoordinator().supportsAlarmRefreshFromDevice(current)) {
            stopRefreshIndicator();
            return;
        }
        if (!current.isInitialized()) {
            stopRefreshIndicator();
            if (userInitiated) {
                Toast.makeText(this, R.string.vb_alarms_refresh_disconnected, Toast.LENGTH_SHORT).show();
            }
            return;
        }
        syncCoordinator.onBeforeRefresh();
        GBApplication.deviceService(current).onSendConfiguration(
                DeviceSettingsPreferenceConst.PREF_REFRESH_ALARMS_FROM_DEVICE);
        if (userInitiated) {
            swipeRefreshLayout.setRefreshing(true);
            mainHandler.removeCallbacks(stopRefreshSpinnerRunnable);
            mainHandler.postDelayed(stopRefreshSpinnerRunnable, REFRESH_SPINNER_TIMEOUT_MS);
        }
    }

    private void stopRefreshIndicator() {
        mainHandler.removeCallbacks(stopRefreshSpinnerRunnable);
        if (swipeRefreshLayout != null && swipeRefreshLayout.isRefreshing()) {
            swipeRefreshLayout.setRefreshing(false);
        }
    }

    public void configureAlarm(Alarm alarm) {
        final GBDevice current = resolveCurrentDevice();
        if (VitaBridgeUiMode.isEnabled() && current != null) {
            if (activeEditorDialog != null && activeEditorDialog.isShowing()) {
                activeEditorDialog.dismiss();
            }
            syncCoordinator.onEditorOpening();
            activeEditorDialog = VitaBridgeAlarmEditorSheet.show(
                    (FragmentActivity) this, current, alarm, alarm.getUnused(),
                    () -> {
                        activeEditorDialog = null;
                        updateAlarmsFromDB();
                        syncCoordinator.onEditorReturned();
                    },
                    () -> {
                        activeEditorDialog = null;
                        updateAlarmsFromDB();
                        syncCoordinator.onEditorReturned();
                    },
                    () -> {
                        activeEditorDialog = null;
                        syncCoordinator.onEditorCancelled();
                    },
                    fullAlarmList
            );
            return;
        }
        syncCoordinator.onEditorOpening();
        Intent startIntent = new Intent(getApplicationContext(), AlarmDetails.class);
        startIntent.putExtra(Alarm.EXTRA_ALARM, alarm);
        startIntent.putExtra(GBDevice.EXTRA_DEVICE, current);
        startActivityForResult(startIntent, REQ_CONFIGURE_ALARM);
    }

    private GBDevice resolveCurrentDevice() {
        if (gbDevice == null) {
            return null;
        }
        final GBDevice live = GBApplication.app().getDeviceManager().getDeviceByAddress(gbDevice.getAddress());
        return live != null ? live : gbDevice;
    }

    private void sendAlarmsToDevice() {
        final GBDevice current = resolveCurrentDevice();
        if (current == null || !current.isInitialized()) {
            return;
        }
        // We always send the full alarm list to the device support classes, including all unused alarms,
        // since many device protocols write a fixed slot array and expect every slot index to be present.
        GBApplication.deviceService(current).onSetAlarms(fullAlarmList);
    }

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (DeviceService.ACTION_SAVE_ALARMS.equals(action)) {
                stopRefreshIndicator();
                updateAlarmsFromDB();
            }
        }
    };

    @Override
    protected void onDestroy() {
        if (activeEditorDialog != null && activeEditorDialog.isShowing()) {
            activeEditorDialog.dismiss();
        }
        activeEditorDialog = null;
        syncCoordinator.onDestroy();
        mainHandler.removeCallbacks(stopRefreshSpinnerRunnable);
        LocalBroadcastManager.getInstance(this).unregisterReceiver(mReceiver);
        super.onDestroy();
    }

}
