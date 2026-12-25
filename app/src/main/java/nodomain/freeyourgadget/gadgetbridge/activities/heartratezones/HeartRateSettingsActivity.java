/*  Copyright (C) 2025 Me7c7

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
package nodomain.freeyourgadget.gadgetbridge.activities.heartratezones;

import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSubPageChrome;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

public class HeartRateSettingsActivity extends AbstractGBActivity {
    private GBDevice device;


    protected String fragmentTag() {
        return HeartRateSettingsFragment.FRAGMENT_TAG;
    }


    protected Fragment newFragment() {
        return HeartRateSettingsFragment.newInstance(device);
    }

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        device = getIntent().getParcelableExtra(GBDevice.EXTRA_DEVICE);

        setContentView(R.layout.activity_settings);

        if (device == null) {
            GB.toast(getString(R.string.device_not_connected), Toast.LENGTH_SHORT, GB.INFO);
            finish();
            return;
        }

        if (VitaBridgeUiMode.isEnabled()) {
            final View legacyAppBar = findViewById(R.id.vb_settings_appbar);
            if (legacyAppBar != null) {
                legacyAppBar.setVisibility(View.GONE);
            }
            final View savePill = VitaBridgeSubPageChrome.actionPill(
                    this,
                    getString(R.string.vb_v2_hr_save),
                    () -> {
                        final Fragment f = getSupportFragmentManager().findFragmentByTag(fragmentTag());
                        if (f instanceof HeartRateSettingsFragment hrFrag) {
                            hrFrag.saveCurrentConfigFromChrome();
                            GB.toast(this, R.string.save_configuration, Toast.LENGTH_SHORT, GB.INFO);
                        }
                    }
            );
            VitaBridgeSubPageChrome.wrap(
                    this,
                    getString(R.string.heart_rate_settings),
                    device.getAliasOrName(),
                    savePill
            );
        }

        if (savedInstanceState == null) {
            Fragment fragment = getSupportFragmentManager().findFragmentByTag(fragmentTag());
            if (fragment == null) {
                fragment = newFragment();
            }
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.settings_container, fragment, fragmentTag())
                    .commit();
        }

    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
        final int itemId = item.getItemId();
        if (itemId == android.R.id.home) {
            // Simulate a back press, so that we don't actually exit the activity when
            // in a nested PreferenceScreen
            this.getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}