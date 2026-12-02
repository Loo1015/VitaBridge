/*  Copyright (C) 2026 José Rebelo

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
package nodomain.freeyourgadget.gadgetbridge.util.dialogs;

import android.app.Dialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.RadioButton;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.util.preferences.SubtitleListPreference;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

/**
 * Shows a single-choice picker for a {@link SubtitleListPreference}, rendering each entry as a
 * title over its subtitle. If the preference allows a custom value, an extra "Custom…" row is
 * appended, which opens a {@link SubtitleListCustomValueDialogFragment} to let the user type a
 * value that is not one of the known entries.
 */
public class MaterialSubtitleListPreferenceDialogFragment extends MaterialPreferenceDialogFragment {
    private static final String SAVE_STATE_ENTRIES = "SubtitleListPreferenceDialogFragment.entries";
    private static final String SAVE_STATE_ENTRY_VALUES = "SubtitleListPreferenceDialogFragment.entryValues";
    private static final String SAVE_STATE_ENTRY_SUBTITLES = "SubtitleListPreferenceDialogFragment.entrySubtitles";
    private static final String SAVE_STATE_ALLOW_CUSTOM_VALUE = "SubtitleListPreferenceDialogFragment.allowCustomValue";
    private static final String SAVE_STATE_SELECTED_INDEX = "SubtitleListPreferenceDialogFragment.selectedIndex";
    private static final String SAVE_STATE_CUSTOM_VALUE = "SubtitleListPreferenceDialogFragment.customValue";

    private CharSequence[] mEntries;
    private CharSequence[] mEntryValues;
    private CharSequence[] mEntrySubtitles;
    private boolean mAllowCustomValue;
    private int mSelectedIndex;
    private String mCustomValue;

    private boolean mShowCustomValueDialogRequested;

    public static MaterialSubtitleListPreferenceDialogFragment newInstance(final String key) {
        final MaterialSubtitleListPreferenceDialogFragment fragment = new MaterialSubtitleListPreferenceDialogFragment();
        final Bundle b = new Bundle(1);
        b.putString(ARG_KEY, key);
        fragment.setArguments(b);
        return fragment;
    }

    @Override
    public void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) {
            final SubtitleListPreference preference = getSubtitleListPreference();
            mEntries = preference.getEntries() != null ? preference.getEntries() : new CharSequence[0];
            mEntryValues = preference.getEntryValues() != null ? preference.getEntryValues() : new CharSequence[0];
            mEntrySubtitles = preference.getEntrySubtitles();
            mAllowCustomValue = preference.isAllowCustomValue();
            mCustomValue = preference.getValue();
            mSelectedIndex = preference.findIndexOfValue(mCustomValue);
        } else {
            mEntries = savedInstanceState.getCharSequenceArray(SAVE_STATE_ENTRIES);
            mEntryValues = savedInstanceState.getCharSequenceArray(SAVE_STATE_ENTRY_VALUES);
            mEntrySubtitles = savedInstanceState.getCharSequenceArray(SAVE_STATE_ENTRY_SUBTITLES);
            mAllowCustomValue = savedInstanceState.getBoolean(SAVE_STATE_ALLOW_CUSTOM_VALUE);
            mSelectedIndex = savedInstanceState.getInt(SAVE_STATE_SELECTED_INDEX);
            mCustomValue = savedInstanceState.getString(SAVE_STATE_CUSTOM_VALUE);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putCharSequenceArray(SAVE_STATE_ENTRIES, mEntries);
        outState.putCharSequenceArray(SAVE_STATE_ENTRY_VALUES, mEntryValues);
        outState.putCharSequenceArray(SAVE_STATE_ENTRY_SUBTITLES, mEntrySubtitles);
        outState.putBoolean(SAVE_STATE_ALLOW_CUSTOM_VALUE, mAllowCustomValue);
        outState.putInt(SAVE_STATE_SELECTED_INDEX, mSelectedIndex);
        outState.putString(SAVE_STATE_CUSTOM_VALUE, mCustomValue);
    }

    private SubtitleListPreference getSubtitleListPreference() {
        return (SubtitleListPreference) getPreference();
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(final Bundle savedInstanceState) {
        if (!VitaBridgeUiMode.isEnabled()) {
            return super.onCreateDialog(savedInstanceState);
        }
        final int itemCount = mEntries.length + (mAllowCustomValue ? 1 : 0);
        final List<VitaBridgeDialogs.ChoiceItem> items = new ArrayList<>(itemCount);
        for (int i = 0; i < itemCount; i++) {
            items.add(choiceItem(i));
        }
        final int selected = mSelectedIndex < 0 && mAllowCustomValue ? mEntries.length : mSelectedIndex;
        return VitaBridgeDialogs.createSingleChoiceDialog(requireContext(), getDialogTitle(), items,
                selected, getDialogMessage(), getNegativeButtonText(), getDialogIcon(), this::selectEntry);
    }

    private VitaBridgeDialogs.ChoiceItem choiceItem(final int position) {
        if (position < mEntries.length) {
            final CharSequence subtitle = mEntrySubtitles != null && position < mEntrySubtitles.length
                    ? mEntrySubtitles[position] : null;
            return new VitaBridgeDialogs.ChoiceItem(mEntries[position], subtitle);
        }
        final String subtitle = mSelectedIndex < 0 && !TextUtils.isEmpty(mCustomValue)
                ? mCustomValue : getString(R.string.not_set);
        return new VitaBridgeDialogs.ChoiceItem(getString(R.string.custom), subtitle);
    }

    private void selectEntry(final DialogInterface dialog, final int index) {
        if (index < mEntries.length) {
            mSelectedIndex = index;
            onClick(dialog, DialogInterface.BUTTON_POSITIVE);
        } else {
            mShowCustomValueDialogRequested = true;
            onClick(dialog, DialogInterface.BUTTON_NEGATIVE);
        }
    }

    @Override
    protected void onPrepareDialogBuilder(final MaterialAlertDialogBuilder builder) {
        super.onPrepareDialogBuilder(builder);

        final RowAdapter adapter = new RowAdapter();
        builder.setAdapter(adapter, (DialogInterface dialog, int which) -> {
            selectEntry(dialog, which);
            dialog.dismiss();
        });

        // The typical interaction for list-based dialogs is to have click-on-an-item dismiss the
        // dialog instead of the user having to press 'Ok'.
        builder.setPositiveButton(null, null);
    }

    @Override
    public void onDialogClosed(final boolean positiveResult) {
        if (positiveResult) {
            if (mSelectedIndex >= 0 && mSelectedIndex < mEntryValues.length) {
                final String value = mEntryValues[mSelectedIndex].toString();
                final SubtitleListPreference preference = getSubtitleListPreference();
                if (preference.callChangeListener(value)) {
                    preference.setValue(value);
                }
            }
        } else if (mShowCustomValueDialogRequested) {
            showCustomValueDialog();
        }
    }

    private void showCustomValueDialog() {
        final SubtitleListPreference preference = getSubtitleListPreference();
        final String initialValue = mSelectedIndex < 0 && mCustomValue != null ? mCustomValue : "";

        final SubtitleListCustomValueDialogFragment fragment = SubtitleListCustomValueDialogFragment.newInstance(
                preference.getKey(), initialValue, preference.getDialogTitle());
        fragment.setTargetFragment(getTargetFragment(), 0);
        fragment.show(getParentFragmentManager(), "subtitle_list_preference_custom_value");
    }

    private class RowAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return mEntries.length + (mAllowCustomValue ? 1 : 0);
        }

        @Override
        public Object getItem(final int position) {
            return position < mEntries.length ? mEntries[position] : null;
        }

        @Override
        public long getItemId(final int position) {
            return position;
        }

        @Override
        public View getView(final int position, final View convertView, final ViewGroup parent) {
            final View view = convertView != null
                    ? convertView
                    : LayoutInflater.from(parent.getContext()).inflate(R.layout.list_item_subtitle_picker, parent, false);

            final TextView titleView = view.findViewById(R.id.subtitle_picker_item_title);
            final TextView subtitleView = view.findViewById(R.id.subtitle_picker_item_subtitle);
            final RadioButton radioButton = view.findViewById(R.id.subtitle_picker_item_radio);

            final VitaBridgeDialogs.ChoiceItem item = choiceItem(position);
            final CharSequence subtitle = item.getSubtitle();
            titleView.setText(item.getTitle());
            if (TextUtils.isEmpty(subtitle)) {
                subtitleView.setVisibility(View.GONE);
            } else {
                subtitleView.setVisibility(View.VISIBLE);
                subtitleView.setText(subtitle);
            }
            radioButton.setChecked(position < mEntries.length ? position == mSelectedIndex : mSelectedIndex < 0);

            return view;
        }
    }
}
