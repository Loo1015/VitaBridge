/*
 * Sortable Preference ListView. Allows for sorting items in a view,
 * and selecting which ones to use.
 *
 * Example Usage (In a preference file)
 *
 * 	<com.mobeta.android.demodslv.SortableListPreference
 * 		android:defaultValue="@array/pref_name_defaults"
 * 		android:entries="@array/pref_name_titles"
 * 		android:entryValues="@array/pref_name_values"
 * 		android:key="name_order"
 * 		android:persistent="true"
 * 		android:title="@string/pref_name_selection" />
 *
 * Original Source: https://github.com/kd7uiy/drag-sort-listview
 *
 * The MIT License (MIT)
 *
 * Copyright (c) 2013 The Making of a Ham, http://www.kd7uiy.com
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 *
 * Code snippets copied from the following sources:
 * https://gist.github.com/cardil/4754571
 *
 *
 */

package com.mobeta.android.dslv;


import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ArrayAdapter;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.ListPreference;
import androidx.preference.Preference;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.util.dialogs.MaterialListPreferenceDialogFragment;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDisplayItemIcons;


public class DragSortListPreferenceFragment extends MaterialListPreferenceDialogFragment implements ListPreference.TargetFragment {
	protected DragSortListView mListView;
	protected ArrayAdapter<CharSequence> mAdapter;

	@NonNull
	@Override
	public Dialog onCreateDialog(Bundle savedInstanceState) {
		onClick(null, DialogInterface.BUTTON_NEGATIVE);
		final Context context = requireContext();
		final View contentView = onCreateDialogView(context);
		if (contentView == null) {
			return super.onCreateDialog(savedInstanceState);
		}
		onBindDialogView(contentView);

		CharSequence title = getDialogTitle();
		if (title == null) {
			final Preference pref = getPreference();
			title = pref != null ? pref.getTitle() : "";
		}
		if (title == null) {
			title = "";
		}
		CharSequence positive = getPositiveButtonText();
		if (positive == null) {
			positive = context.getText(android.R.string.ok);
		}
		CharSequence negative = getNegativeButtonText();
		if (negative == null) {
			negative = context.getText(android.R.string.cancel);
		}

		CharSequence message = getDialogMessage();
		if (message == null || message.length() == 0) {
			message = context.getString(R.string.vb_drag_sort_hint);
		}

		return VitaBridgeDialogs.createCustomViewDialog(
				context,
				title,
				message,
				contentView,
				positive,
				negative,
				false,
				() -> onClick(null, DialogInterface.BUTTON_NEGATIVE),
				() -> onClick(null, DialogInterface.BUTTON_POSITIVE),
				false
		);
	}


	@Override
	protected void onBindDialogView(View view) {
		super.onBindDialogView(view);

		mListView = (DragSortListView) view.findViewById(android.R.id.list);
			view.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
			view.setClipToOutline(true);
			mListView.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
			mListView.setClipToOutline(true);
		DragSortListPreference dslp = ((DragSortListPreference)getPreference());
		final CharSequence[] entryValuesForIcons = dslp.getEntryValues();
		mAdapter = new ArrayAdapter<CharSequence>(mListView.getContext(),
				R.layout.list_item_checkable, R.id.text) {
			@NonNull
			@Override
			public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
				View row = super.getView(position, convertView, parent);
				ImageView iconView = row.findViewById(R.id.vb_display_item_icon);
				if (iconView != null) {
					CharSequence label = getItem(position);
					String entryKey = null;
					if (label != null && entryValuesForIcons != null) {
						int valueIndex = dslp.getValueTitleIndex(label);
						if (valueIndex >= 0 && valueIndex < entryValuesForIcons.length) {
							entryKey = entryValuesForIcons[valueIndex].toString();
						}
					}
					iconView.setImageResource(VitaBridgeDisplayItemIcons.resolveIcon(entryKey, label));
				}
				return row;
			}
		};
		mListView.setAdapter(mAdapter);
		// This will drop the item in the new location
		mListView.setDropListener(new DragSortListView.DropListener() {
			@Override
			public void drop(int from, int to) {
				CharSequence item = mAdapter.getItem(from);
				mAdapter.remove(item);
				mAdapter.insert(item, to);
				// Updates checked states
				mListView.moveCheckState(from, to);
			}
		});

		CharSequence[] entries = dslp.getEntries();
		CharSequence[] entryValues = dslp.getEntryValues();
		if (entries == null || entryValues == null
				|| entries.length != entryValues.length) {
			throw new IllegalStateException(
					"SortableListPreference requires an entries array and an entryValues "
							+ "array which are both the same length");
		}

		CharSequence[] restoredValues = ((DragSortListPreference)getPreference()).restoreEntries();
		int i = 0;
		for (CharSequence value : restoredValues) {
			int index = dslp.getValueIndex(value);
			if (index >=0) {
				mAdapter.add(entries[index]);
				Boolean checked = dslp.getEntryChecked().get(value);
				if (checked != null && checked.equals(true)) {
					mListView.setItemChecked(i, true);
				}
				i++;
			}
		}
	}

	@Override
	protected void onPrepareDialogBuilder(MaterialAlertDialogBuilder builder) {
		// must be empty
	}

	@Override
	public void onDialogClosed(boolean positiveResult) {
		if (!positiveResult || mAdapter == null || mListView == null) {
			return;
		}
		DragSortListPreference dslp = ((DragSortListPreference) getPreference());
		if (dslp == null) {
			return;
		}

		List<CharSequence> values = new ArrayList<>();

		CharSequence[] entryValues = dslp.getEntryValues();
		if (entryValues != null) {
			int count = mAdapter.getCount();
			for (int i = 0; i < count; i++) {
				CharSequence val = mAdapter.getItem(i);
				boolean isChecked = mListView.isItemChecked(i);
				if (isChecked && val != null) {
					values.add(entryValues[dslp.getValueTitleIndex(val)]);
				}
			}

			String value = DragSortListPreference.join(values);
			dslp.setValueAndEvent(value);
			dslp.persistStringValue(value);
		}
	}

	@Override
	public Preference findPreference(@NonNull CharSequence key) {
		return getPreference();
	}

}
