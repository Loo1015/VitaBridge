/*  Copyright (C) 2021-2026 Daniel Dakhno, José Rebelo, Petr Vaněk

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
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.adapter.DeviceStatusDot;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryConfig;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSubPageChrome;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceSurfaceCategory;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.ResolvedDeviceSurfaceColors;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceBatteryMapper;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceSurfaceTheme;

public class BatteryInfoActivity extends AbstractGBActivity {
    private static final Logger LOG = LoggerFactory.getLogger(BatteryInfoActivity.class);
    private static final String STATE_BATTERY_INDEX = "state_battery_index";
    private static final String STATE_SPAN_INDEX = "state_span_index";
    private static final String STATE_TIME_TO = "state_time_to";
    private static final int DEFAULT_SPAN_INDEX = 2;

    private static final int[] RANGE_PILL_IDS = {
            R.id.vb_battery_range_pill_0,
            R.id.vb_battery_range_pill_1,
            R.id.vb_battery_range_pill_2,
            R.id.vb_battery_range_pill_3,
            R.id.vb_battery_range_pill_4,
            R.id.vb_battery_range_pill_5,
    };

    GBDevice gbDevice;
    private int timeFrom;
    private int timeTo;
    private int batteryIndex = 0;
    private int selectedSpanIndex = DEFAULT_SPAN_INDEX;

    private BatteryInfoChartFragment batteryInfoChartFragment;
    private DeviceCoordinator coordinator;
    private ImageView batteryStatusDeviceIcon;
    private TextView battery_status_battery_level_text;
    private TextView battery_status_battery_voltage;
    @Nullable
    private TextView battery_status_connection_state;
    private TextView battery_status_extra_name;
    private View battery_status_details;
    @Nullable
    private View battery_status_connection_dot;
    private TextView batteryStatusDateFromText;
    private TextView batteryStatusDateToText;
    private TextView batteryStatusTimeSpanText;
    @Nullable
    private SeekBar batteryStatusTimeSpanSeekbar;

    @Nullable
    private VitaBridgeStatusLampView vbBatteryStatusLamp;
    @Nullable
    private LinearProgressIndicator vbBatteryLevelBar;
    @Nullable
    private View vbBatterySwitcherDivider;
    @Nullable
    private View vbBatterySwitcherScroll;
    @Nullable
    private LinearLayout vbBatterySwitcherContainer;
    private final List<TextView> vbRangePills = new ArrayList<>();

    LocalBroadcastManager localBroadcastManager;

    private static final class BatteryCellSlot {
        final int index;
        final int labelRes;
        final int iconRes;

        BatteryCellSlot(final int index, final int labelRes, final int iconRes) {
            this.index = index;
            this.labelRes = labelRes;
            this.iconRes = iconRes;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final Context appContext = this.getApplicationContext();
        if (appContext instanceof GBApplication) {
            setContentView(R.layout.activity_battery_info);
        }

        if (VitaBridgeUiMode.isEnabled()) {
            setupVitaBridgeChrome();
        }

        final Intent intent = getIntent();
        final Bundle bundle = intent.getExtras();
        if (bundle != null) {
            gbDevice = bundle.getParcelable(GBDevice.EXTRA_DEVICE);
            batteryIndex = bundle.getInt(GBDevice.BATTERY_INDEX, 0);
        } else {
            throw new IllegalArgumentException("Must provide a device when invoking this activity");
        }
        if (gbDevice == null) {
            throw new IllegalArgumentException("Must provide a device when invoking this activity");
        }

        if (savedInstanceState != null) {
            batteryIndex = savedInstanceState.getInt(STATE_BATTERY_INDEX, batteryIndex);
            selectedSpanIndex = savedInstanceState.getInt(STATE_SPAN_INDEX, DEFAULT_SPAN_INDEX);
            timeTo = savedInstanceState.getInt(STATE_TIME_TO, (int) (System.currentTimeMillis() / 1000));
        } else {
            timeTo = (int) (System.currentTimeMillis() / 1000);
        }

        coordinator = gbDevice.getDeviceCoordinator();
        final int batteryCount = getClampedBatteryCount();
        if (batteryCount > 0 && (batteryIndex < 0 || batteryIndex >= batteryCount)) {
            batteryIndex = 0;
        }

        localBroadcastManager = LocalBroadcastManager.getInstance(this);
        final IntentFilter filter = new IntentFilter();
        filter.addAction(GBDevice.ACTION_DEVICE_CHANGED);
        localBroadcastManager.registerReceiver(commandReceiver, filter);

        final Fragment existing = getSupportFragmentManager().findFragmentById(R.id.batteryChartFragmentHolder);
        if (existing instanceof BatteryInfoChartFragment) {
            batteryInfoChartFragment = (BatteryInfoChartFragment) existing;
        } else {
            batteryInfoChartFragment = new BatteryInfoChartFragment();
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.batteryChartFragmentHolder, batteryInfoChartFragment)
                    .commit();
        }

        final TextView battery_status_device_name_text = findViewById(R.id.battery_status_device_name);
        batteryStatusDeviceIcon = findViewById(R.id.battery_status_device_icon);
        battery_status_battery_level_text = findViewById(R.id.battery_status_battery_level);
        battery_status_battery_voltage = findViewById(R.id.battery_status_battery_voltage);
        battery_status_extra_name = findViewById(R.id.battery_status_extra_name);
        battery_status_details = findViewById(R.id.battery_status_details);
        battery_status_connection_state = findViewById(R.id.battery_status_connection_state);
        battery_status_connection_dot = findViewById(R.id.battery_status_connection_dot);
        batteryStatusDateFromText = findViewById(R.id.battery_status_date_from_text);
        batteryStatusDateToText = findViewById(R.id.battery_status_date_to_text);
        batteryStatusTimeSpanText = findViewById(R.id.battery_status_time_span_text);
        batteryStatusTimeSpanSeekbar = findViewById(R.id.battery_status_time_span_seekbar);

        vbBatteryStatusLamp = findViewById(R.id.vb_battery_status_lamp);
        vbBatteryLevelBar = findViewById(R.id.vb_battery_level_bar);
        vbBatterySwitcherDivider = findViewById(R.id.vb_battery_switcher_divider);
        vbBatterySwitcherScroll = findViewById(R.id.vb_battery_switcher_scroll);
        vbBatterySwitcherContainer = findViewById(R.id.vb_battery_switcher_container);

        vbRangePills.clear();
        for (int i = 0; i < RANGE_PILL_IDS.length; i++) {
            final TextView pill = findViewById(RANGE_PILL_IDS[i]);
            if (pill != null) {
                final int spanIndex = i;
                VitaBridgeUiMode.applyRippleForeground(pill, 999);
                pill.setOnClickListener(v -> applyTimeSpan(spanIndex));
                vbRangePills.add(pill);
            }
        }

        final View datePrev = findViewById(R.id.vb_battery_date_prev);
        if (datePrev != null) {
            VitaBridgeUiMode.applyRippleForeground(datePrev, 999);
            datePrev.setOnClickListener(v -> shiftPeriod(-1));
        }
        final View dateNext = findViewById(R.id.vb_battery_date_next);
        if (dateNext != null) {
            VitaBridgeUiMode.applyRippleForeground(dateNext, 999);
            dateNext.setOnClickListener(v -> shiftPeriod(1));
        }

        if (batteryStatusTimeSpanSeekbar != null) {
            batteryStatusTimeSpanSeekbar.setMax(5);
            batteryStatusTimeSpanSeekbar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int i, boolean b) {
                    applyTimeSpan(i);
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                }
            });
        }

        final View battery_status_date_to_layout = findViewById(R.id.battery_status_date_to_layout);
        if (battery_status_date_to_layout != null) {
            if (VitaBridgeUiMode.isEnabled()) {
                VitaBridgeUiMode.applyRippleForeground(battery_status_date_to_layout, 999);
            }
            battery_status_date_to_layout.setOnClickListener(v -> {
                final MaterialDatePicker.Builder<Long> builder = MaterialDatePicker.Builder.datePicker()
                        .setSelection(DateTimeUtils.toUtcDayStartMillis(timeTo * 1000L));
                if (VitaBridgeUiMode.isEnabled()) {
                    builder.setTitleText(R.string.vb_battery_pick_end_date);
                }
                final MaterialDatePicker<Long> datePicker = builder.build();
                datePicker.addOnPositiveButtonClickListener(selection -> {
                    final LocalDate selectedDate = DateTimeUtils.utcMillisToLocalDate(selection);
                    final Calendar date = Calendar.getInstance();
                    date.set(selectedDate.getYear(), selectedDate.getMonthValue() - 1, selectedDate.getDayOfMonth());
                    timeTo = (int) (date.getTimeInMillis() / 1000);
                    if (batteryStatusDateToText != null) {
                        batteryStatusDateToText.setText(DateTimeUtils.formatDate(new Date(timeTo * 1000L)));
                    }
                    if (!VitaBridgeUiMode.isEnabled() && batteryStatusTimeSpanSeekbar != null) {
                        batteryStatusTimeSpanSeekbar.setProgress(0);
                        batteryStatusTimeSpanSeekbar.setProgress(1);
                        batteryInfoChartFragment.setDateAndGetData(gbDevice, batteryIndex, timeFrom, timeTo);
                    } else {
                        applyTimeSpan(selectedSpanIndex);
                    }
                });
                datePicker.show(getSupportFragmentManager(), "BATTERY_DATE_PICKER");
            });
        }

        if (batteryStatusTimeSpanSeekbar != null) {
            batteryStatusTimeSpanSeekbar.setProgress(selectedSpanIndex);
        } else {
            applyTimeSpan(selectedSpanIndex);
        }

        if (battery_status_device_name_text != null) {
            battery_status_device_name_text.setText(gbDevice.getAliasOrName());
        }

        updateDeviceIconAndCellChip();
        setBatteryLabels();
        setConnectionState();
        renderMultiBatterySwitcher();
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_BATTERY_INDEX, batteryIndex);
        outState.putInt(STATE_SPAN_INDEX, selectedSpanIndex);
        outState.putInt(STATE_TIME_TO, timeTo);
    }

    private void setupVitaBridgeChrome() {
        final ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.hide();
        }
        setTopShade(null);

        final View contentFrame = findViewById(android.R.id.content);
        if (contentFrame != null) {
            ViewCompat.setOnApplyWindowInsetsListener(contentFrame, null);
            contentFrame.setPadding(0, 0, 0, 0);
        }

        final int canvas = VitaBridgeUiMode.canvasColor(this);
        final View vbRoot = findViewById(R.id.vb_battery_root);
        if (vbRoot != null) {
            vbRoot.setBackgroundColor(canvas);
            final View insetHost = vbRoot.getParent() instanceof View parent ? parent : vbRoot;
            insetHost.setBackgroundColor(canvas);
            ViewCompat.setOnApplyWindowInsetsListener(insetHost, (v, insets) -> {
                final Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        }
        final View vbAppBar = findViewById(R.id.vb_battery_appbar);
        if (vbAppBar != null) {
            vbAppBar.setBackgroundColor(canvas);
            vbAppBar.setOutlineProvider(null);
        }
        VitaBridgeUiMode.syncSystemBars(this);

        final View vbBack = findViewById(R.id.vb_battery_back);
        if (vbBack != null) {
            VitaBridgeUiMode.applyRippleForeground(vbBack, 20);
            vbBack.setOnClickListener(v -> finish());
        }

        if (VitaBridgeUiMode.isContrastingSurfaces(this)) {
            final int strokeWidth = Math.max(1, VitaBridgeUiMode.dp(this, 1));
            final int strokeColor = ContextCompat.getColor(this, R.color.vb_hair);
            applyCardStroke(findViewById(R.id.vb_battery_hero_card), strokeWidth, strokeColor);
            applyCardStroke(findViewById(R.id.vb_battery_chart_card), strokeWidth, strokeColor);
        }
    }

    private void applyCardStroke(@Nullable final View view, final int strokeWidthPx, final int strokeColor) {
        if (view instanceof MaterialCardView card) {
            card.setStrokeWidth(strokeWidthPx);
            card.setStrokeColor(strokeColor);
        }
    }

    private void applyTimeSpan(final int spanIndex) {
        selectedSpanIndex = spanIndex;
        final String text;
        switch (spanIndex) {
            case 0:
                text = getString(R.string.calendar_day);
                timeFrom = DateTimeUtils.shiftDays(timeTo, -1);
                break;
            case 1:
                text = getString(R.string.calendar_week);
                timeFrom = DateTimeUtils.shiftDays(timeTo, -7);
                break;
            case 2:
                text = getString(R.string.calendar_two_weeks);
                timeFrom = DateTimeUtils.shiftDays(timeTo, -14);
                break;
            case 3:
                text = getString(R.string.calendar_month);
                timeFrom = DateTimeUtils.shiftMonths(timeTo, -1);
                break;
            case 4:
                text = getString(R.string.calendar_six_months);
                timeFrom = DateTimeUtils.shiftMonths(timeTo, -6);
                break;
            case 5:
                text = getString(R.string.calendar_year);
                timeFrom = DateTimeUtils.shiftMonths(timeTo, -12);
                break;
            default:
                selectedSpanIndex = DEFAULT_SPAN_INDEX;
                text = getString(R.string.calendar_two_weeks);
                timeFrom = DateTimeUtils.shiftDays(timeTo, -14);
                break;
        }

        if (batteryStatusTimeSpanText != null) {
            batteryStatusTimeSpanText.setText(text);
        }
        if (batteryStatusDateFromText != null) {
            batteryStatusDateFromText.setText(DateTimeUtils.formatDate(new Date(timeFrom * 1000L)));
        }
        if (batteryStatusDateToText != null) {
            batteryStatusDateToText.setText(DateTimeUtils.formatDate(new Date(timeTo * 1000L)));
        }
        updateRangePillSelection();
        if (batteryInfoChartFragment != null) {
            batteryInfoChartFragment.setDateAndGetData(gbDevice, batteryIndex, timeFrom, timeTo);
        }
    }

    private void shiftPeriod(final int direction) {
        final int now = (int) (System.currentTimeMillis() / 1000);
        final int updated = switch (selectedSpanIndex) {
            case 0 -> DateTimeUtils.shiftDays(timeTo, direction);
            case 1 -> DateTimeUtils.shiftDays(timeTo, direction * 7);
            case 2 -> DateTimeUtils.shiftDays(timeTo, direction * 14);
            case 3 -> DateTimeUtils.shiftMonths(timeTo, direction);
            case 4 -> DateTimeUtils.shiftMonths(timeTo, direction * 6);
            case 5 -> DateTimeUtils.shiftMonths(timeTo, direction * 12);
            default -> DateTimeUtils.shiftDays(timeTo, direction * 14);
        };
        timeTo = Math.min(updated, now);
        applyTimeSpan(selectedSpanIndex);
    }

    private void updateRangePillSelection() {
        if (vbRangePills.isEmpty()) {
            return;
        }
        final android.view.ViewGroup container = findViewById(R.id.vb_battery_range_pills);
        if (container != null) {
            VitaBridgeSubPageChrome.styleSegmentedTrack(container, vbRangePills, selectedSpanIndex);
            return;
        }
        final int selectedBg = ContextCompat.getColor(this, R.color.vb_today_pill_bg);
        final int selectedInk = ContextCompat.getColor(this, R.color.vb_today_pill_day);
        final int unselectedBg = ContextCompat.getColor(this, R.color.vb_sunk);
        final int unselectedInk = ContextCompat.getColor(this, R.color.vb_ink2);
        final float radius = VitaBridgeUiMode.dp(this, 999);

        for (int i = 0; i < vbRangePills.size(); i++) {
            final TextView pill = vbRangePills.get(i);
            final boolean selected = i == selectedSpanIndex;
            pill.setSelected(selected);
            pill.setTextColor(selected ? selectedInk : unselectedInk);
            final GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(radius);
            bg.setColor(selected ? selectedBg : unselectedBg);
            pill.setBackground(bg);
        }
    }

    private int getClampedBatteryCount() {
        if (coordinator == null || gbDevice == null) {
            return 1;
        }
        try {
            return Math.max(0, Math.min(3, coordinator.getBatteryCount(gbDevice)));
        } catch (Exception e) {
            return 1;
        }
    }

    private List<BatteryCellSlot> buildBatterySlots() {
        final int count = getClampedBatteryCount();
        final BatteryConfig[] configs;
        try {
            final BatteryConfig[] raw = coordinator.getBatteryConfig(gbDevice);
            configs = raw != null ? raw : new BatteryConfig[0];
        } catch (Exception e) {
            return new ArrayList<>();
        }
        final Map<Integer, BatteryConfig> configByIndex = new HashMap<>();
        for (BatteryConfig cfg : configs) {
            if (cfg != null) {
                configByIndex.put(cfg.getBatteryIndex(), cfg);
            }
        }
        final List<BatteryCellSlot> slots = new ArrayList<>(Math.max(count, 1));
        for (int i = 0; i < count; i++) {
            final BatteryConfig cfg = configByIndex.get(i);
            int labelRes = cfg != null ? cfg.getBatteryLabel() : GBDevice.BATTERY_LABEL_DEFAULT;
            if (labelRes == GBDevice.BATTERY_LABEL_DEFAULT || labelRes == 0) {
                labelRes = gbDevice.getBatteryLabel(i);
            }
            int iconRes = cfg != null ? cfg.getBatteryIcon() : GBDevice.BATTERY_ICON_DEFAULT;
            if (iconRes == GBDevice.BATTERY_ICON_DEFAULT || iconRes == 0) {
                iconRes = gbDevice.getBatteryIcon(i);
            }
            slots.add(new BatteryCellSlot(i, labelRes, iconRes));
        }
        if (slots.size() > 1) {
            slots.sort(Comparator.comparingInt(slot -> {
                if (slot.labelRes == R.string.left_earbud) return 0;
                if (slot.labelRes == R.string.right_earbud) return 1;
                if (slot.labelRes == R.string.battery_case) return 2;
                return 3 + slot.index;
            }));
        }
        return slots;
    }

    private String resolveCellShortLabel(final BatteryCellSlot slot) {
        if (slot.labelRes != GBDevice.BATTERY_LABEL_DEFAULT && slot.labelRes != 0) {
            return VitaBridgeDeviceBatteryMapper.INSTANCE.shortSegmentLabel(this, slot.labelRes);
        }
        return getString(R.string.battery_i, slot.index + 1);
    }

    private void renderMultiBatterySwitcher() {
        if (!VitaBridgeUiMode.isEnabled() || vbBatterySwitcherContainer == null) {
            return;
        }
        final List<BatteryCellSlot> slots = buildBatterySlots();
        final boolean showSwitcher = slots.size() > 1;
        if (vbBatterySwitcherDivider != null) {
            vbBatterySwitcherDivider.setVisibility(showSwitcher ? View.VISIBLE : View.GONE);
        }
        if (vbBatterySwitcherScroll != null) {
            vbBatterySwitcherScroll.setVisibility(showSwitcher ? View.VISIBLE : View.GONE);
        }
        vbBatterySwitcherContainer.removeAllViews();
        if (!showSwitcher) {
            return;
        }

        final int selectedBorder = ContextCompat.getColor(this, R.color.vb_button_primary_bg);
        final int selectedBg = ContextCompat.getColor(this, R.color.vb_sheet);
        final int unselectedBg = ContextCompat.getColor(this, R.color.vb_sunk);
        final int ink = ContextCompat.getColor(this, R.color.vb_ink);
        final int ink2 = ContextCompat.getColor(this, R.color.vb_ink2);
        final int ink3 = ContextCompat.getColor(this, R.color.vb_ink3);
        final int padH = VitaBridgeUiMode.dp(this, 10);
        final int padV = VitaBridgeUiMode.dp(this, 9);
        final int gap = VitaBridgeUiMode.dp(this, 6);
        final float radius = VitaBridgeUiMode.dp(this, 14);
        final int strokeW = Math.max(1, Math.round(1.5f * getResources().getDisplayMetrics().density));

        final boolean fitEqualGrid = slots.size() <= 3;
        final android.view.ViewGroup.LayoutParams containerLp = vbBatterySwitcherContainer.getLayoutParams();
        if (containerLp != null) {
            containerLp.width = fitEqualGrid
                    ? android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            vbBatterySwitcherContainer.setLayoutParams(containerLp);
        }
        if (vbBatterySwitcherScroll instanceof android.widget.HorizontalScrollView hsv) {
            hsv.setFillViewport(fitEqualGrid);
        }

        for (int i = 0; i < slots.size(); i++) {
            final BatteryCellSlot slot = slots.get(i);
            final boolean selected = slot.index == batteryIndex;
            final String shortLabel = resolveCellShortLabel(slot);
            final int level = gbDevice.getBatteryLevel(slot.index);
            final boolean hasLevel = level >= 0 && level <= 100;
            final String levelText = hasLevel
                    ? String.format(Locale.ROOT, "%d%%", level)
                    : getString(R.string.vb_battery_level_unknown);

            final LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setTag(slot.index);
            cell.setPadding(padH, padV, padH, padV);
            cell.setSelected(selected);
            cell.setContentDescription(hasLevel
                    ? getString(R.string.vb_battery_cell_pill_with_level, shortLabel, level)
                    : shortLabel);
            final GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(radius);
            bg.setColor(selected ? selectedBg : unselectedBg);
            if (selected) {
                bg.setStroke(strokeW, selectedBorder);
            }
            cell.setBackground(bg);
            VitaBridgeUiMode.applyRippleForeground(cell, 14);
            cell.setClickable(true);
            cell.setFocusable(true);
            cell.setOnClickListener(v -> selectBatteryIndex(slot.index));

            final LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);
            final TextView nameTv = new TextView(this);
            nameTv.setText(shortLabel);
            nameTv.setTextSize(12f);
            nameTv.setTypeface(null, Typeface.BOLD);
            nameTv.setTextColor(ink2);
            nameTv.setMaxLines(1);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            topRow.addView(nameTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            final String badge = (slot.labelRes == R.string.left_earbud) ? "L"
                    : (slot.labelRes == R.string.right_earbud) ? "R"
                    : (slot.labelRes == R.string.battery_case) ? "C"
                    : String.valueOf(slot.index + 1);
            final TextView badgeTv = new TextView(this);
            badgeTv.setText(badge);
            badgeTv.setTextSize(11f);
            badgeTv.setTextColor(ink3);
            topRow.addView(badgeTv);
            cell.addView(topRow);

            final TextView valTv = new TextView(this);
            valTv.setText(levelText);
            valTv.setTextSize(20f);
            Typeface numTypeface = null;
            try {
                numTypeface = androidx.core.content.res.ResourcesCompat.getFont(this, R.font.vb_num);
            } catch (final Exception ignored) {
                // Robolectric API 24 cannot resolve XML font resources; fall back cleanly.
            }
            valTv.setTypeface(numTypeface, Typeface.BOLD);
            valTv.setIncludeFontPadding(false);
            valTv.setFontFeatureSettings("tnum");
            valTv.setTextColor(ink);
            final LinearLayout.LayoutParams valLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            valLp.topMargin = VitaBridgeUiMode.dp(this, 4);
            valLp.bottomMargin = VitaBridgeUiMode.dp(this, 6);
            cell.addView(valTv, valLp);

            final LinearProgressIndicator miniBar = new LinearProgressIndicator(this);
            miniBar.setMax(100);
            miniBar.setTrackThickness(VitaBridgeUiMode.dp(this, 5));
            miniBar.setTrackCornerRadius(VitaBridgeUiMode.dp(this, 3));
            miniBar.setTrackColor(ContextCompat.getColor(this, selected ? R.color.vb_sunk : R.color.vb_hair));
            final int barColorRes = !hasLevel ? R.color.vb_ink4
                    : level <= 10 ? R.color.vb_coral
                    : level <= 20 ? R.color.vb_amber
                    : R.color.vb_leaf;
            miniBar.setIndicatorColor(ContextCompat.getColor(this, barColorRes));
            miniBar.setProgressCompat(hasLevel ? level : 0, false);
            cell.addView(miniBar, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            ));

            final LinearLayout.LayoutParams lp = fitEqualGrid
                    ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    : new LinearLayout.LayoutParams(VitaBridgeUiMode.dp(this, 108), LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i < slots.size() - 1) {
                lp.setMarginEnd(gap);
            }
            vbBatterySwitcherContainer.addView(cell, lp);
        }
    }

    private void selectBatteryIndex(final int newIndex) {
        if (newIndex == batteryIndex) {
            return;
        }
        batteryIndex = newIndex;
        updateDeviceIconAndCellChip();
        setBatteryLabels();
        setConnectionState();
        renderMultiBatterySwitcher();
        if (batteryInfoChartFragment != null) {
            batteryInfoChartFragment.setDateAndGetData(gbDevice, batteryIndex, timeFrom, timeTo);
        }
    }

    private void updateDeviceIconAndCellChip() {
        if (batteryStatusDeviceIcon == null || coordinator == null) {
            return;
        }
        final int batteryCount = getClampedBatteryCount();
        BatteryConfig matchingConfig = null;
        try {
            final BatteryConfig[] configs = coordinator.getBatteryConfig(gbDevice);
            if (configs != null) {
                for (BatteryConfig batteryConfig : configs) {
                    if (batteryConfig != null && batteryConfig.getBatteryIndex() == batteryIndex) {
                        matchingConfig = batteryConfig;
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        if (VitaBridgeUiMode.isEnabled()) {
            final boolean isScale = VitaBridgeScalePowerManager.INSTANCE.isScaleDevice(gbDevice);
            DeviceCoordinator.DeviceKind kind = null;
            try {
                kind = coordinator.getDeviceKind(gbDevice);
            } catch (Exception ignored) {
            }
            final DeviceSurfaceCategory category = VitaBridgeDeviceSurfaceTheme.categoryFor(kind, isScale);
            final ResolvedDeviceSurfaceColors colors = VitaBridgeDeviceSurfaceTheme.resolve(this, category);
            final int iconRes = VitaBridgeDeviceSurfaceTheme.iconResFor(kind, isScale);

            final View orbView = findViewById(R.id.vb_battery_device_icon_orb);
            if (orbView != null) {
                final GradientDrawable orbBg = new GradientDrawable();
                orbBg.setShape(GradientDrawable.OVAL);
                orbBg.setColor(colors.getOrbBg());
                orbView.setBackground(orbBg);
                orbView.setAlpha(gbDevice.isInitialized() ? 1.0f : 0.55f);
            }
            batteryStatusDeviceIcon.setImageResource(iconRes);
            batteryStatusDeviceIcon.setBackground(null);
            batteryStatusDeviceIcon.setColorFilter(colors.getOnOrb());

            if (battery_status_extra_name != null) {
                final int labelRes = matchingConfig != null ? matchingConfig.getBatteryLabel() : gbDevice.getBatteryLabel(batteryIndex);
                final boolean hasExplicitLabel = labelRes != GBDevice.BATTERY_LABEL_DEFAULT && labelRes != 0;
                if (hasExplicitLabel) {
                    battery_status_extra_name.setText(labelRes);
                    battery_status_extra_name.setVisibility(View.VISIBLE);
                } else if (batteryCount > 1) {
                    battery_status_extra_name.setText(getString(R.string.battery_i, batteryIndex + 1));
                    battery_status_extra_name.setVisibility(View.VISIBLE);
                } else {
                    battery_status_extra_name.setText("");
                    battery_status_extra_name.setVisibility(View.GONE);
                }
            }
            return;
        }

        if (gbDevice.isInitialized()) {
            final Context iconContext = new ContextThemeWrapper(batteryStatusDeviceIcon.getContext(), R.style.ThemeOverlay_App_DeviceCardIcon_Connected);
            batteryStatusDeviceIcon.setImageDrawable(AppCompatResources.getDrawable(iconContext, coordinator.getDefaultIconResource()));
            batteryStatusDeviceIcon.setBackground(AppCompatResources.getDrawable(iconContext, R.drawable.device_card_icon_bg));
            batteryStatusDeviceIcon.setColorFilter(null);
        } else {
            batteryStatusDeviceIcon.setImageResource(coordinator.getDefaultIconResource());
            final ColorMatrix colorMatrix = new ColorMatrix();
            colorMatrix.setSaturation(0);
            batteryStatusDeviceIcon.setColorFilter(new ColorMatrixColorFilter(colorMatrix));
        }

        if (battery_status_extra_name != null) {
            battery_status_extra_name.setText("");
        }
        if (matchingConfig != null) {
            if (matchingConfig.getBatteryLabel() != GBDevice.BATTERY_LABEL_DEFAULT && battery_status_extra_name != null) {
                battery_status_extra_name.setText(matchingConfig.getBatteryLabel());
            }
            if (matchingConfig.getBatteryIcon() != GBDevice.BATTERY_ICON_DEFAULT) {
                batteryStatusDeviceIcon.setImageResource(matchingConfig.getBatteryIcon());
                if (gbDevice.isInitialized()) {
                    batteryStatusDeviceIcon.setColorFilter(MaterialColors.getColor(batteryStatusDeviceIcon, R.attr.accent_color));
                }
            }
        }
    }

    private void setBatteryLabels() {
        final int rawLevel = gbDevice.getBatteryLevel(batteryIndex);
        final float rawVoltage = gbDevice.getBatteryVoltage(batteryIndex);

        if (VitaBridgeUiMode.isEnabled()) {
            final boolean hasLevel = rawLevel >= 0 && rawLevel <= 100;
            final String levelText = hasLevel
                    ? String.format(Locale.ROOT, "%d%%", rawLevel)
                    : getString(R.string.vb_battery_level_unknown);
            final String voltageText = rawVoltage > 0
                    ? getString(R.string.vb_battery_voltage_format, rawVoltage)
                    : "";

            if (battery_status_battery_level_text != null) {
                battery_status_battery_level_text.setText(levelText);
            }
            if (battery_status_battery_voltage != null) {
                battery_status_battery_voltage.setText(voltageText);
            }
            if (battery_status_details != null) {
                battery_status_details.setVisibility(voltageText.isEmpty() ? View.GONE : View.VISIBLE);
            }
            if (vbBatteryLevelBar != null) {
                final int clamped = hasLevel ? rawLevel : 0;
                vbBatteryLevelBar.setProgressCompat(clamped, false);
                final int colorRes;
                if (!hasLevel) {
                    colorRes = R.color.vb_ink4;
                } else if (clamped <= 10) {
                    colorRes = R.color.vb_coral;
                } else if (clamped <= 20) {
                    colorRes = R.color.vb_amber;
                } else {
                    colorRes = R.color.vb_leaf;
                }
                vbBatteryLevelBar.setIndicatorColor(ContextCompat.getColor(this, colorRes));
            }
            return;
        }

        final String level = rawLevel > 0 ? String.format("%1s%%", rawLevel) : "";
        final String voltage = rawVoltage > 0 ? String.format("%1sV", rawVoltage) : "";
        if (battery_status_battery_level_text != null) {
            battery_status_battery_level_text.setText(level);
        }
        if (battery_status_battery_voltage != null) {
            battery_status_battery_voltage.setText(voltage);
        }
        if (battery_status_details != null) {
            final boolean extraEmpty = battery_status_extra_name == null || battery_status_extra_name.getText().length() == 0;
            battery_status_details.setVisibility(voltage.isEmpty() && extraEmpty ? View.GONE : View.VISIBLE);
        }
    }

    private void setConnectionState() {
        if (battery_status_connection_state != null) {
            battery_status_connection_state.setText(gbDevice.getStateString(this));
        }
        if (battery_status_connection_dot != null) {
            DeviceStatusDot.apply(battery_status_connection_dot, gbDevice);
        }
        if (vbBatteryStatusLamp != null) {
            final BatteryState batteryState = gbDevice.getBatteryState(batteryIndex);
            if (batteryState == BatteryState.BATTERY_CHARGING) {
                vbBatteryStatusLamp.setLamp(VitaBridgeStatusLampView.Kind.ACTIVE, getString(R.string.vb_battery_status_charging), true);
            } else if (batteryState == BatteryState.BATTERY_CHARGING_FULL) {
                vbBatteryStatusLamp.setLamp(VitaBridgeStatusLampView.Kind.OK, getString(R.string.vb_battery_status_charging_full), false);
            } else if (gbDevice.isInitialized() || gbDevice.isConnected()) {
                vbBatteryStatusLamp.setLamp(VitaBridgeStatusLampView.Kind.OK, getString(R.string.vb_battery_status_connected), false);
            } else if (gbDevice.isConnecting() || gbDevice.isInitializing()) {
                vbBatteryStatusLamp.setLamp(VitaBridgeStatusLampView.Kind.ACTIVE, gbDevice.getStateString(this), false);
            } else {
                vbBatteryStatusLamp.setLamp(VitaBridgeStatusLampView.Kind.OFF, getString(R.string.vb_battery_status_disconnected), false);
            }
        }
    }

    BroadcastReceiver commandReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            LOG.debug("device receiver received {}", intent.getAction());
            if (GBDevice.ACTION_DEVICE_CHANGED.equals(intent.getAction())) {
                final GBDevice newDevice = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
                if (gbDevice.equals(newDevice)) {
                    gbDevice = newDevice;
                    updateDeviceIconAndCellChip();
                    setBatteryLabels();
                    setConnectionState();
                    renderMultiBatterySwitcher();
                }
            }
        }
    };

    @Override
    protected void onDestroy() {
        super.onDestroy();
        LocalBroadcastManager.getInstance(this).unregisterReceiver(commandReceiver);
    }
}
