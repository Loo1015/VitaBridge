/*  Copyright (C) 2015-2024 Andreas Shimokawa, Carsten Pfeiffer, Daniel
    Dakhno, Daniele Gobbetti, Dmitry Markin, Lem Dulfo, Martin.JM, Martin Braun,
    Taavi Eomäe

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

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.format.DateFormat;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.NumberPicker;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.TooltipCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.chip.Chip;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;

import java.text.DateFormatSymbols;
import java.text.NumberFormat;
import java.time.DayOfWeek;
import java.time.format.TextStyle;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityAlarmDetailsBinding;
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.util.AlarmUtils;
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_LABEL;
import nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_SOUND;
import nodomain.freeyourgadget.gadgetbridge.util.StringUtils;

public class AlarmDetails extends AbstractGBActivity {
    private static final String TAG_TIME_PICKER = "ALARM_TIME_PICKER";
    private static final int[] WEEKDAY_REPETITION_BITS = {
        Alarm.ALARM_MON, Alarm.ALARM_TUE, Alarm.ALARM_WED, Alarm.ALARM_THU,
        Alarm.ALARM_FRI, Alarm.ALARM_SAT, Alarm.ALARM_SUN,
    };

    private ActivityAlarmDetailsBinding binding;

    private Alarm alarm;
    private GBDevice device;

    private final Map<String, ALARM_SOUND> textToAlarmSound = new HashMap<>(ALARM_SOUND.values().length);
    private final Map<String, ALARM_LABEL> textToAlarmLabel = new HashMap<>(ALARM_LABEL.values().length);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAlarmDetailsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        if (savedInstanceState != null) {
            alarm = (Alarm) savedInstanceState.getSerializable(nodomain.freeyourgadget.gadgetbridge.model.Alarm.EXTRA_ALARM);
        } else {
            alarm = (Alarm) getIntent().getSerializableExtra(nodomain.freeyourgadget.gadgetbridge.model.Alarm.EXTRA_ALARM);
        }
        device = getIntent().getParcelableExtra(GBDevice.EXTRA_DEVICE);
        if (device == null) {
            throw new IllegalArgumentException("No device provided to AlarmDetails");
        }

        binding.cbSmartWakeup.setOnCheckedChangeListener((buttonView, isChecked) -> {
            binding.smartWakeupIntervalLayout.setEnabled(isChecked);
        });

        setupTimeWheels();

        binding.alarmTime.setOnClickListener(v -> showTimePicker());
        // The picker is restored by the fragment manager, without its listener
        final Fragment restoredTimePicker = getSupportFragmentManager().findFragmentByTag(TAG_TIME_PICKER);
        if (restoredTimePicker instanceof MaterialTimePicker) {
            addTimePickerListener((MaterialTimePicker) restoredTimePicker);
        }

        boolean smartAlarmSupported = supportsSmartWakeup(alarm.getPosition());
        boolean smartAlarmForced = forcedSmartWakeup(alarm.getPosition());
        boolean smartAlarmIntervalSupported = supportsSmartWakeupInterval(alarm.getPosition());
        final int smartWakeupMax = getSmartWakeupMaxInterval();
        final String smartWakeupDescription = getSmartWakeupDescription();

        binding.cbSmartWakeup.setChecked(alarm.getSmartWakeup() || smartAlarmForced);
        binding.cbSmartWakeup.setVisibility(smartAlarmSupported ? View.VISIBLE : View.GONE);
        binding.cbSmartWakeup.setEnabled(!smartAlarmForced);

        binding.smartWakeupIntervalLayout.setVisibility(smartAlarmSupported && smartAlarmIntervalSupported ? View.VISIBLE : View.GONE);
        binding.smartWakeupIntervalLayout.setEnabled(alarm.getSmartWakeup() || smartAlarmForced);
        if (alarm.getSmartWakeupInterval() != null) {
            binding.cbSmartWakeupInterval.setText(NumberFormat.getInstance().format(alarm.getSmartWakeupInterval()));
        }
        final int maxDigits = String.valueOf(smartWakeupMax).length();
        binding.cbSmartWakeupInterval.setFilters(new InputFilter[]{
            (source, start, end, dest, dstart, dend) -> {
                if (dend >= maxDigits + 1) // Limit length
                    return "";

                String strValue = dest.subSequence(0, dstart) + source.subSequence(start, end).toString() + dest.subSequence(dend, dest.length());
                try {
                    int value = Integer.parseInt(strValue);
                    if (value > smartWakeupMax) {
                        binding.cbSmartWakeupInterval.setText(String.valueOf(smartWakeupMax));
                        binding.cbSmartWakeupInterval.setSelection(String.valueOf(smartWakeupMax).length()); // Move cursor to end
                    }
                } catch (NumberFormatException e) {
                    return "";
                }
                return null;
            }
        });

        if (smartAlarmIntervalSupported && smartWakeupDescription != null) {
            binding.tvSmartWakeupDescription.setText(smartWakeupDescription);
            binding.tvSmartWakeupDescription.setVisibility(View.VISIBLE);
        } else {
            binding.tvSmartWakeupDescription.setVisibility(View.GONE);
        }

        binding.cbSnooze.setChecked(alarm.getSnooze());
        binding.cbSnooze.setVisibility(supportsSnoozing() ? View.VISIBLE : View.GONE);

        binding.cbBacklight.setChecked(alarm.getBacklight());
        binding.cbBacklight.setVisibility(supportsAlarmBacklight() ? View.VISIBLE : View.GONE);

        binding.presetLabelLayout.setVisibility(supportsAlarmTitlePresets() ? View.VISIBLE : View.GONE);
        if (supportsAlarmTitlePresets()) {
            final List<ALARM_LABEL> alarmTitlePresets = getAlarmTitlePresets();
            String[] items = new String[alarmTitlePresets.size()];
            for (int i = 0; i < alarmTitlePresets.size(); i++) {
                items[i] = getString(alarmTitlePresets.get(i).getLabel());
                if (alarmTitlePresets.get(i).name().equals(alarm.getTitle())) {
                    binding.presetLabelSpinner.setText(items[i], false);
                }
                textToAlarmLabel.put(items[i], alarmTitlePresets.get(i));
            }
            final ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, items);
            binding.presetLabelSpinner.setAdapter(adapter);
            if (StringUtils.isEmpty(binding.presetLabelSpinner.getText().toString())) {
                binding.presetLabelSpinner.setText(items[0], false);
            }
        }

        binding.soundModeLayout.setVisibility(supportsAlarmSounds() ? View.VISIBLE : View.GONE);
        if (supportsAlarmSounds()) {
            String[] items = new String[ALARM_SOUND.values().length - 1];
            for (int i = 0; i < items.length; i++) {
                final ALARM_SOUND alarmSound = ALARM_SOUND.values()[i + 1]; // skip unused
                items[i] = getString(alarmSound.getLabel());
                if (alarm.getSoundCode() == alarmSound.ordinal()) {
                    binding.soundModeSpinner.setText(items[i], false);
                }
                textToAlarmSound.put(items[i], alarmSound);
            }
            final ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, items);
            binding.soundModeSpinner.setAdapter(adapter);
        }

        binding.titleLayout.setVisibility(shouldShowTitle() ? View.VISIBLE : View.GONE);
        final int titleLimit = getAlarmTitleLimit();
        if (shouldShowTitle() && !supportsAlarmTitlePresets() && alarm.getUnused()
                && StringUtils.isEmpty(alarm.getTitle())) {
            binding.title.setText(resolveDefaultTitle(smartAlarmForced,
                    getString(R.string.menuitem_alarm), getString(R.string.alarm_smart_wakeup), titleLimit));
        } else {
            binding.title.setText(alarm.getTitle());
        }
        if (titleLimit > 0) {
            binding.title.setFilters(new InputFilter[]{new InputFilter.LengthFilter(titleLimit)});
        }

        binding.descriptionLayout.setVisibility(supportsDescription() ? View.VISIBLE : View.GONE);
        binding.description.setText(alarm.getDescription());

        setDayOfWeekLabel(binding.cbMonday, DayOfWeek.MONDAY);
        setDayOfWeekLabel(binding.cbTuesday, DayOfWeek.TUESDAY);
        setDayOfWeekLabel(binding.cbWednesday, DayOfWeek.WEDNESDAY);
        setDayOfWeekLabel(binding.cbThursday, DayOfWeek.THURSDAY);
        setDayOfWeekLabel(binding.cbFriday, DayOfWeek.FRIDAY);
        setDayOfWeekLabel(binding.cbSaturday, DayOfWeek.SATURDAY);
        setDayOfWeekLabel(binding.cbSunday, DayOfWeek.SUNDAY);
        final List<Integer> dayIds = AlarmUtils.orderByFirstDayOfWeek(Arrays.asList(
            R.id.cb_monday,
            R.id.cb_tuesday,
            R.id.cb_wednesday,
            R.id.cb_thursday,
            R.id.cb_friday,
            R.id.cb_saturday,
            R.id.cb_sunday
        ));
        final int[] referencedIds = new int[dayIds.size()];
        for (int i = 0; i < referencedIds.length; i++) {
            referencedIds[i] = dayIds.get(i);
        }
        binding.dowFlow.setReferencedIds(referencedIds);

        binding.cbMonday.setChecked(alarm.getRepetition(Alarm.ALARM_MON));
        binding.cbTuesday.setChecked(alarm.getRepetition(Alarm.ALARM_TUE));
        binding.cbWednesday.setChecked(alarm.getRepetition(Alarm.ALARM_WED));
        binding.cbThursday.setChecked(alarm.getRepetition(Alarm.ALARM_THU));
        binding.cbFriday.setChecked(alarm.getRepetition(Alarm.ALARM_FRI));
        binding.cbSaturday.setChecked(alarm.getRepetition(Alarm.ALARM_SAT));
        binding.cbSunday.setChecked(alarm.getRepetition(Alarm.ALARM_SUN));

        // Live repeat summary: reflect the initial selection and every subsequent chip toggle.
        updateRepeatSummary();
        final Chip[] weekdayChips = {
            binding.cbMonday, binding.cbTuesday, binding.cbWednesday, binding.cbThursday,
            binding.cbFriday, binding.cbSaturday, binding.cbSunday,
        };
        for (final Chip chip : weekdayChips) {
            chip.setOnCheckedChangeListener((buttonView, isChecked) -> updateRepeatSummary());
        }

        binding.cardLabel.setVisibility(hasVisibleChild(binding.cardLabelContent) ? View.VISIBLE : View.GONE);
        binding.cardOptions.setVisibility(hasVisibleChild(binding.cardOptionsContent) ? View.VISIBLE : View.GONE);
    }

    @Override
    public boolean onCreateOptionsMenu(final Menu menu) {
        getMenuInflater().inflate(R.menu.alarm_details, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(final MenuItem item) {
        final int itemId = item.getItemId();
        if (itemId == R.id.alarm_action_save) {
            saveAndFinish();
            return true;
        }
        if (itemId == android.R.id.home) {
            // Back / Up cancels: never commit UI state to the DB.
            setResult(RESULT_CANCELED);
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onBackPressed() {
        setResult(RESULT_CANCELED);
        finish();
    }

    private void saveAndFinish() {
        updateAlarm();
        setResult(RESULT_OK);
        finish();
    }

    @Override
    protected void onSaveInstanceState(@NonNull final Bundle outState) {
        // Preserve unsaved edits across configuration changes / backgrounding without marking
        // the slot as used or writing a partial alarm to the DB.
        applyUiToAlarm();
        super.onSaveInstanceState(outState);
        outState.putSerializable(nodomain.freeyourgadget.gadgetbridge.model.Alarm.EXTRA_ALARM, alarm);
    }

    private static boolean hasVisibleChild(final ViewGroup viewGroup) {
        for (int i = 0; i < viewGroup.getChildCount(); i++) {
            if (viewGroup.getChildAt(i).getVisibility() == View.VISIBLE) {
                return true;
            }
        }
        return false;
    }

    private static void setDayOfWeekLabel(final Chip chip, final DayOfWeek dayOfWeek) {
        final Locale locale = Locale.getDefault();
        final String fullName = dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale);
        chip.setText(DateTimeUtils.getNarrowDayOfWeekLabel(dayOfWeek, locale));
        chip.setContentDescription(fullName);
        TooltipCompat.setTooltipText(chip, fullName);
    }

    // ---------------------------------------------------------------------------------------
    // Testable pure helpers
    // ---------------------------------------------------------------------------------------

    public static String resolveDefaultTitle(final boolean forcedSmartWakeup, final String normalDefault,
                                      final String smartDefault, final int titleLimit) {
        String candidate = forcedSmartWakeup ? smartDefault : normalDefault;
        if (titleLimit > 0 && candidate.length() > titleLimit) {
            candidate = candidate.substring(0, titleLimit);
        }
        return candidate;
    }

    public static String resolveTitleForSave(final String rawInput, final boolean shouldShowTitle,
                                      final boolean forcedSmartWakeup, final String normalDefault,
                                      final String smartDefault, final int titleLimit) {
        if (!shouldShowTitle) {
            return rawInput != null ? rawInput : "";
        }
        String candidate = rawInput == null ? "" : rawInput.trim();
        if (candidate.isEmpty()) {
            return resolveDefaultTitle(forcedSmartWakeup, normalDefault, smartDefault, titleLimit);
        }
        if (titleLimit > 0 && candidate.length() > titleLimit) {
            candidate = candidate.substring(0, titleLimit);
        }
        return candidate;
    }

    public static String formatRepeatSummary(final android.content.Context context, final int repetitionMask) {
        if (repetitionMask == nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_ONCE) {
            return context.getString(R.string.vb_alarms_repeat_once);
        }
        if (repetitionMask == Alarm.ALARM_DAILY) {
            return context.getString(R.string.vb_alarms_repeat_daily);
        }
        final int weekdays = Alarm.ALARM_MON | Alarm.ALARM_TUE | Alarm.ALARM_WED | Alarm.ALARM_THU | Alarm.ALARM_FRI;
        if (repetitionMask == weekdays) {
            return context.getString(R.string.vb_alarms_repeat_weekdays);
        }
        final int weekends = Alarm.ALARM_SAT | Alarm.ALARM_SUN;
        if (repetitionMask == weekends) {
            return context.getString(R.string.vb_alarms_repeat_weekends);
        }
        final int[] shortLabels = {
            R.string.alarm_mon_short, R.string.alarm_tue_short, R.string.alarm_wed_short,
            R.string.alarm_thu_short, R.string.alarm_fri_short, R.string.alarm_sat_short,
            R.string.alarm_sun_short,
        };
        String separator = context.getString(R.string.vb_alarms_repeat_separator);
        // Some resource loaders (including Robolectric's) trim trailing whitespace from a
        // <string>, turning ", " into ",". Restore the visible spacing for a readable summary.
        if (!separator.isEmpty() && !Character.isWhitespace(separator.charAt(separator.length() - 1))
                && !"、".equals(separator)) {
            separator = separator + " ";
        }
        final StringBuilder sb = new StringBuilder();
        for (final int bit : AlarmUtils.orderByFirstDayOfWeek(asList(WEEKDAY_REPETITION_BITS))) {
            if ((repetitionMask & bit) == 0) {
                continue;
            }
            final int index = indexOf(WEEKDAY_REPETITION_BITS, bit);
            if (sb.length() > 0) {
                sb.append(separator);
            }
            sb.append(context.getString(shortLabels[index]));
        }
        return sb.toString();
    }

    private static int indexOf(final int[] values, final int value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == value) {
                return i;
            }
        }
        return -1;
    }

    private static List<Integer> asList(final int[] values) {
        final List<Integer> list = new java.util.ArrayList<>(values.length);
        for (final int value : values) {
            list.add(value);
        }
        return list;
    }

    private void updateRepeatSummary() {
        final int repetitionMask = AlarmUtils.createRepetitionMask(
            binding.cbMonday.isChecked(), binding.cbTuesday.isChecked(), binding.cbWednesday.isChecked(),
            binding.cbThursday.isChecked(), binding.cbFriday.isChecked(), binding.cbSaturday.isChecked(),
            binding.cbSunday.isChecked()
        );
        binding.alarmRepeatSummary.setText(formatRepeatSummary(this, repetitionMask));
    }

    // ---------------------------------------------------------------------------------------
    // Inline circular-scrolling time wheels
    // ---------------------------------------------------------------------------------------

    private void setupTimeWheels() {
        final boolean is24Hour = DateFormat.is24HourFormat(this);

        if (is24Hour) {
            configureWheel(binding.alarmHourPicker, 0, 23, "%02d", R.string.vb_dialog_hour, true);
            configureWheel(binding.alarmMinutePicker, 0, 59, "%02d", R.string.vb_dialog_minute, true);
            binding.alarmPeriodPicker.setVisibility(View.GONE);
        } else {
            configureWheel(binding.alarmHourPicker, 1, 12, "%d", R.string.vb_dialog_hour, true);
            configureWheel(binding.alarmMinutePicker, 0, 59, "%02d", R.string.vb_dialog_minute, true);
            final String[] amPm = DateFormatSymbols.getInstance(Locale.getDefault()).getAmPmStrings();
            binding.alarmPeriodPicker.setMinValue(0);
            binding.alarmPeriodPicker.setMaxValue(1);
            binding.alarmPeriodPicker.setDisplayedValues(amPm);
            binding.alarmPeriodPicker.setWrapSelectorWheel(false);
            binding.alarmPeriodPicker.setContentDescription(getString(R.string.vb_dialog_day_period));
            binding.alarmPeriodPicker.setVisibility(View.VISIBLE);
            installWheelTouchGuard(binding.alarmPeriodPicker);
        }

        // The scrolling parent must not steal the wheel's vertical drag gestures.
        installWheelTouchGuard(binding.alarmHourPicker);
        installWheelTouchGuard(binding.alarmMinutePicker);

        final NumberPicker.OnValueChangeListener onWheelChanged = (picker, oldVal, newVal) -> {
            final int hour = binding.alarmHourPicker.getValue();
            final int minute = binding.alarmMinutePicker.getValue();
            if (is24Hour) {
                alarm.setHour(hour);
            } else {
                final int hour12 = hour % 12;
                alarm.setHour(binding.alarmPeriodPicker.getValue() == 1 ? hour12 + 12 : hour12);
            }
            alarm.setMinute(minute);
            updateTimeText();
        };
        binding.alarmHourPicker.setOnValueChangedListener(onWheelChanged);
        binding.alarmMinutePicker.setOnValueChangedListener(onWheelChanged);
        binding.alarmPeriodPicker.setOnValueChangedListener(onWheelChanged);

        restoreWheelsFromAlarm();
        updateTimeText();
    }

    private void configureWheel(final NumberPicker picker, final int min, final int max,
                                final String format, final int contentDescriptionRes,
                                final boolean wrap) {
        picker.setMinValue(min);
        picker.setMaxValue(max);
        picker.setWrapSelectorWheel(wrap);
        final String[] displayed = new String[max - min + 1];
        for (int i = min; i <= max; i++) {
            displayed[i - min] = String.format(Locale.US, format, i);
        }
        picker.setDisplayedValues(displayed);
        picker.setContentDescription(getString(contentDescriptionRes));
    }

    @SuppressLint("ClickableViewAccessibility")
    private static void installWheelTouchGuard(final NumberPicker picker) {
        picker.setOnTouchListener((v, event) -> {
            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false; // let NumberPicker handle the drag normally
        });
    }

    private void restoreWheelsFromAlarm() {
        if (DateFormat.is24HourFormat(this)) {
            binding.alarmHourPicker.setValue(clamp(alarm.getHour(), 0, 23));
        } else {
            final int hour = alarm.getHour();
            final int hour12 = hour % 12;
            binding.alarmHourPicker.setValue(hour12 == 0 ? 12 : hour12);
            binding.alarmPeriodPicker.setValue(hour >= 12 ? 1 : 0);
        }
        binding.alarmMinutePicker.setValue(clamp(alarm.getMinute(), 0, 59));
    }

    private static int clamp(final int value, final int min, final int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void updateTimeText() {
        binding.alarmTime.setText(DateTimeUtils.formatTime(alarm.getHour(), alarm.getMinute()));
    }

    private void showTimePicker() {
        final MaterialTimePicker timePicker = new MaterialTimePicker.Builder()
            .setTimeFormat(DateFormat.is24HourFormat(this) ? TimeFormat.CLOCK_24H : TimeFormat.CLOCK_12H)
            .setInputMode(MaterialTimePicker.INPUT_MODE_KEYBOARD)
            .setHour(alarm.getHour())
            .setMinute(alarm.getMinute())
            .build();
        addTimePickerListener(timePicker);
        timePicker.show(getSupportFragmentManager(), TAG_TIME_PICKER);
    }

    private void addTimePickerListener(final MaterialTimePicker timePicker) {
        timePicker.addOnPositiveButtonClickListener(v -> {
            alarm.setHour(timePicker.getHour());
            alarm.setMinute(timePicker.getMinute());
            restoreWheelsFromAlarm();
            updateTimeText();
        });
    }

    private boolean supportsSmartWakeup(int position) {
        return device.getDeviceCoordinator().supportsSmartWakeup(device, position);
    }

    private boolean supportsSmartWakeupInterval(int position) {
        return device.getDeviceCoordinator().supportsSmartWakeupInterval(device, position);
    }

    private int getSmartWakeupMaxInterval() {
        return device.getDeviceCoordinator().getSmartWakeupMaxInterval(device);
    }

    private String getSmartWakeupDescription() {
        return device.getDeviceCoordinator().getSmartWakeupDescription(device);
    }

    /**
     * The alarm at this position *must* be a smart alarm
     */
    private boolean forcedSmartWakeup(int position) {
        return device.getDeviceCoordinator().forcedSmartWakeup(device, position);
    }

    private boolean shouldShowTitle() {
        return device.getDeviceCoordinator().supportsAlarmTitle(device) ||
            GBApplication.getDeviceSpecificSharedPrefs(device.getAddress())
                .getBoolean("third_party_apps_set_alarms", false);
    }

    private int getAlarmTitleLimit() {
        return device.getDeviceCoordinator().getAlarmTitleLimit(device);
    }

    private boolean supportsDescription() {
        return device.getDeviceCoordinator().supportsAlarmDescription(device);
    }

    private boolean supportsSnoozing() {
        return device.getDeviceCoordinator().supportsAlarmSnoozing(device);
    }

    private boolean supportsAlarmSounds() {
        return device.getDeviceCoordinator().supportsAlarmSounds(device);
    }

    private boolean supportsAlarmBacklight() {
        return device.getDeviceCoordinator().supportsAlarmBacklight(device);
    }

    private boolean supportsAlarmTitlePresets() {
        return device.getDeviceCoordinator().supportsAlarmTitlePresets(device);
    }

    private List<ALARM_LABEL> getAlarmTitlePresets() {
        return device.getDeviceCoordinator().getAlarmTitlePresets(device);
    }

    /**
     * Copies the current UI selections into the in-memory alarm without flipping {@code unused}
     * and without writing to the DB. Used by {@link #onSaveInstanceState(Bundle)} so unsaved
     * edits survive configuration changes / backgrounding.
     */
    private void applyUiToAlarm() {
        final int repetitionMask = AlarmUtils.createRepetitionMask(
            binding.cbMonday.isChecked(),
            binding.cbTuesday.isChecked(),
            binding.cbWednesday.isChecked(),
            binding.cbThursday.isChecked(),
            binding.cbFriday.isChecked(),
            binding.cbSaturday.isChecked(),
            binding.cbSunday.isChecked()
        );
        alarm.setRepetition(repetitionMask);
        alarm.setSmartWakeup(supportsSmartWakeup(alarm.getPosition()) && binding.cbSmartWakeup.isChecked());
        final String interval = binding.cbSmartWakeupInterval.getText().toString();
        alarm.setSmartWakeupInterval(interval.isEmpty() ? null : Integer.parseInt(interval));
        alarm.setSnooze(supportsSnoozing() && binding.cbSnooze.isChecked());
        alarm.setBacklight(binding.cbBacklight.isChecked());
        if (supportsAlarmTitlePresets()) {
            final ALARM_LABEL alarmLabel = textToAlarmLabel.get(binding.presetLabelSpinner.getText().toString());
            alarm.setTitle(alarmLabel != null ? alarmLabel.name() : "");
        } else {
            alarm.setTitle(resolveTitleForSave(
                binding.title.getText().toString(),
                shouldShowTitle(),
                forcedSmartWakeup(alarm.getPosition()),
                getString(R.string.menuitem_alarm),
                getString(R.string.alarm_smart_wakeup),
                getAlarmTitleLimit()
            ));
        }
        final ALARM_SOUND alarmSound = textToAlarmSound.get(binding.soundModeSpinner.getText().toString());
        alarm.setSoundCode(Objects.requireNonNullElse(alarmSound, ALARM_SOUND.UNSET).ordinal());
        alarm.setDescription(binding.description.getText().toString());
        // Time is already kept in sync by the wheel/keyboard listeners.
    }

    private void updateAlarm() {
        // Saving a previously-unused (empty) slot always marks it as used and enabled.
        final boolean wasUnused = alarm.getUnused();
        applyUiToAlarm();
        if (wasUnused) {
            alarm.setUnused(false);
            alarm.setEnabled(true);
        }
        DBHelper.store(alarm);
    }
}
