/*  Copyright (C) 2020-2024 Andreas Shimokawa, José Rebelo, Petr Vaněk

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

import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_ACTIVETIME_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_CALORIES_BURNT;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_DATE_OF_BIRTH;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_DISTANCE_METERS;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GENDER;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_FAT_BURN_TIME_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_HYDRATION_ML;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_STANDING_TIME_HOURS;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_GOAL_WEIGHT_KG;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_HEIGHT_CM;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_NAME;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_SLEEP_DURATION_MINUTES;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_STEPS_GOAL;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_STEP_LENGTH_CM;
import static nodomain.freeyourgadget.gadgetbridge.model.ActivityUser.PREF_USER_WEIGHT_KG;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager;

public class AboutUserPreferencesActivity extends AbstractSettingsActivityV2 {
    private static final Logger LOG = LoggerFactory.getLogger(AboutUserPreferencesActivity.class);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
            setTitle(R.string.vb_settings_profile);
        }
    }

    @Override
    protected PreferenceFragmentCompat newFragment() {
        return new AboutUserPreferencesFragment();
    }

    public static class AboutUserPreferencesFragment extends AbstractPreferenceFragment {
        private androidx.activity.result.ActivityResultLauncher<String> avatarPickerLauncher;
        private Preference avatarPref;

        @Override
        public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
            setPreferencesFromResource(R.xml.about_user, rootKey);

            if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
                avatarPickerLauncher = registerForActivityResult(
                        new androidx.activity.result.contract.ActivityResultContracts.GetContent(),
                        uri -> {
                            if (uri == null || getContext() == null) return;
                            boolean ok = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeProfileAvatarHelper
                                    .saveAvatarFromUri(requireContext(), uri);
                            if (ok) {
                                refreshAvatarPreference();
                                android.widget.Toast.makeText(requireContext(), getString(R.string.vb_r3_ar_avatar_updated), android.widget.Toast.LENGTH_SHORT).show();
                            } else {
                                android.widget.Toast.makeText(requireContext(), getString(R.string.vb_r3_ar_avatar_load_failed), android.widget.Toast.LENGTH_SHORT).show();
                            }
                        }
                );
                setupVitaBridgeProfileExtras();
            }

            addPreferenceHandlerFor(PREF_USER_NAME, true, false);
            addPreferenceHandlerFor(PREF_USER_DATE_OF_BIRTH, true, false);
            addPreferenceHandlerFor(PREF_USER_HEIGHT_CM, true, true);
            addPreferenceHandlerFor(PREF_USER_WEIGHT_KG, true, false);
            addPreferenceHandlerFor(PREF_USER_GENDER, true, false);
            addPreferenceHandlerFor(PREF_USER_STEPS_GOAL, true, true);
            addPreferenceHandlerFor(PREF_USER_CALORIES_BURNT, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_WEIGHT_KG, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_STANDING_TIME_HOURS, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_FAT_BURN_TIME_MINUTES, true, true);
            addPreferenceHandlerFor(PREF_USER_GOAL_HYDRATION_ML, true, true);
            addPreferenceHandlerFor(PREF_USER_SLEEP_DURATION_MINUTES, false, true);
            addPreferenceHandlerFor(PREF_USER_STEP_LENGTH_CM, false, true);
            addPreferenceHandlerFor(PREF_USER_DISTANCE_METERS, false, true);

            setInputTypeFor(PREF_USER_HEIGHT_CM, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_WEIGHT_KG, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_STEPS_GOAL, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_WEIGHT_KG, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_STANDING_TIME_HOURS, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_FAT_BURN_TIME_MINUTES, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_GOAL_HYDRATION_ML, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_SLEEP_DURATION_MINUTES, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_CALORIES_BURNT, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_ACTIVETIME_MINUTES, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_STEP_LENGTH_CM, InputType.TYPE_CLASS_NUMBER);
            setInputTypeFor(PREF_USER_DISTANCE_METERS, InputType.TYPE_CLASS_NUMBER);

            if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
                syncAndBindVitaBridgeWeight();
            }
        }

        @Override
        public void onResume() {
            super.onResume();
            if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
                syncAndBindVitaBridgeWeight();
                refreshAvatarPreference();
            }
        }

        private void setupVitaBridgeProfileExtras() {
            final androidx.preference.PreferenceCategory personalCat = findPreference("pref_category_activity_personal");
            if (personalCat != null) {
                personalCat.setTitle(getString(R.string.vb_r3_ar_basic_info_title));
                avatarPref = new Preference(requireContext());
                avatarPref.setKey("vitabridge_profile_avatar");
                avatarPref.setOrder(-1);
                avatarPref.setTitle(getString(R.string.vb_r3_ar_profile_avatar_title));
                avatarPref.setOnPreferenceClickListener(p -> {
                    showAvatarActionDialog();
                    return true;
                });
                personalCat.addPreference(avatarPref);
                refreshAvatarPreference();
            }

            final androidx.preference.PreferenceCategory goalsCat = findPreference("pref_category_targets");
            if (goalsCat != null) {
                goalsCat.setSummary(getString(R.string.vb_r3_ar_goals_summary));
            }
        }

        private void refreshAvatarPreference() {
            if (avatarPref == null || getContext() == null) return;
            avatarPref.setSummary(
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeProfileAvatarHelper
                            .formatSummary(requireContext())
            );
            final android.graphics.drawable.Drawable custom =
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeProfileAvatarHelper
                            .loadCircularDrawable(requireContext());
            if (custom != null) {
                avatarPref.setIcon(custom);
            } else {
                avatarPref.setIcon(R.drawable.ic_vb_person);
            }
        }

        private void showAvatarActionDialog() {
            if (getContext() == null) return;
            final boolean hasCustom = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeProfileAvatarHelper
                    .hasCustomAvatar(requireContext());
            if (!hasCustom) {
                avatarPickerLauncher.launch("image/*");
                return;
            }
            final nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeBottomSheet.SheetHandle sheet =
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeBottomSheet.create(
                            requireContext(),
                            getString(R.string.vb_r3_ar_profile_avatar_title)
                    );
            final kotlin.Pair<com.google.android.material.card.MaterialCardView, android.widget.LinearLayout> cardPair =
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces.cardContainer(
                            requireContext(),
                            nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces.Level.NESTED
                    );
            final android.widget.LinearLayout rows = cardPair.getSecond();
            rows.addView(
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows.row(
                            requireContext(),
                            getString(R.string.vb_r3_ar_avatar_choose_gallery),
                            null, null, null, null, null, null, true,
                            () -> {
                                sheet.getDialog().dismiss();
                                avatarPickerLauncher.launch("image/*");
                                return kotlin.Unit.INSTANCE;
                            }
                    ).getRoot()
            );
            rows.addView(
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces.divider(requireContext())
            );
            rows.addView(
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows.row(
                            requireContext(),
                            getString(R.string.vb_r3_ar_avatar_reset_default),
                            null, null, null, null, null, null, true,
                            () -> {
                                sheet.getDialog().dismiss();
                                if (getContext() != null) {
                                    nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeProfileAvatarHelper
                                            .clearAvatar(requireContext());
                                    refreshAvatarPreference();
                                    android.widget.Toast.makeText(
                                            requireContext(),
                                            getString(R.string.vb_r3_ar_avatar_restored),
                                            android.widget.Toast.LENGTH_SHORT
                                    ).show();
                                }
                                return kotlin.Unit.INSTANCE;
                            }
                    ).getRoot()
            );
            sheet.getBody().addView(cardPair.getFirst());
            sheet.show();
        }

        private void syncAndBindVitaBridgeWeight() {
            if (getContext() == null) return;
            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleWeightSync.syncLatestScaleWeightToProfile(requireContext());
            final androidx.preference.EditTextPreference weightPref = findPreference(PREF_USER_WEIGHT_KG);
            if (weightPref != null) {
                final String syncedVal = androidx.preference.PreferenceManager.getDefaultSharedPreferences(requireContext())
                        .getString(PREF_USER_WEIGHT_KG, weightPref.getText());
                if (syncedVal != null && !syncedVal.equals(weightPref.getText())) {
                    weightPref.setText(syncedVal);
                }
                weightPref.setSummaryProvider((androidx.preference.Preference.SummaryProvider<androidx.preference.EditTextPreference>) pref ->
                        nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleWeightSync.formatWeightSummary(requireContext(), pref.getText())
                );
            }
        }

        /**
         * @param prefKey           the pref key that changed
         * @param sendToDevice      notify all device support classes of the preference change
         * @param refreshDeviceList Ensure that the Control center is re-rendered when user preferences change
         */
        private void addPreferenceHandlerFor(final String prefKey,
                                             final boolean sendToDevice,
                                             final boolean refreshDeviceList) {
            final Preference pref = findPreference(prefKey);
            if (pref == null) {
                LOG.warn("Could not find preference {}", prefKey);
                return;
            }

            pref.setOnPreferenceChangeListener((preference, newVal) -> {
                if (PREF_USER_WEIGHT_KG.equals(prefKey)
                        && nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()
                        && getContext() != null) {
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleWeightSync.markManualWeightEdit(requireContext());
                }
                if (sendToDevice) {
                    GBApplication.deviceService().onSendConfiguration(prefKey);
                }
                if (refreshDeviceList) {
                    final Intent refreshIntent = new Intent(DeviceManager.ACTION_REFRESH_DEVICELIST);
                    LocalBroadcastManager.getInstance(requireActivity().getApplicationContext()).sendBroadcast(refreshIntent);
                    return true;
                }
                return true;
            });
        }
    }
}
