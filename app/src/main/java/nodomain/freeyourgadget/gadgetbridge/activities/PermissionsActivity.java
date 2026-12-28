/*  Copyright (C) 2024 Arjan Schrijver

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
    along with this program.  If not, see <http://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.activities;

import android.os.Bundle;
import android.view.View;

import androidx.core.view.ViewCompat;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.welcome.WelcomeFragmentPermissions;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

public class PermissionsActivity extends AbstractGBActivity {
    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (VitaBridgeUiMode.isEnabled() && getSupportActionBar() != null) {
            getSupportActionBar().hide();
        }
        setContentView(R.layout.activity_permissions);
        if (VitaBridgeUiMode.isEnabled()) {
            // VitaBridgePermissionsView hosts a VitaBridgePageScaffold that applies system-bar and
            // display-cutout insets itself, so clear AbstractGBActivity's android.R.id.content insets.
            final View contentFrame = findViewById(android.R.id.content);
            if (contentFrame != null) {
                ViewCompat.setOnApplyWindowInsetsListener(contentFrame, null);
                contentFrame.setPadding(0, 0, 0, 0);
                VitaBridgeUiMode.applyPaperOrBlackBackground(contentFrame);
            }
            VitaBridgeUiMode.syncSystemBars(this);
            setTopShade(null);
        }

        if (savedInstanceState == null) {
            getSupportFragmentManager().beginTransaction()
                .replace(R.id.fragment_container, new WelcomeFragmentPermissions())
                .commit();
        }
    }
}
