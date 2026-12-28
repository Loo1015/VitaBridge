/*  Copyright (C) 2023-2024 José Rebelo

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

import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceScreen;

import com.bytehamster.lib.preferencesearch.SearchPreferenceFragment;
import com.bytehamster.lib.preferencesearch.SearchPreferenceResult;
import com.bytehamster.lib.preferencesearch.SearchPreferenceResultListener;

import java.util.Objects;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.util.SearchPreferenceHighlighter;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

public abstract class AbstractSettingsActivityV2 extends AbstractGBActivity implements
        PreferenceFragmentCompat.OnPreferenceStartFragmentCallback,
        PreferenceFragmentCompat.OnPreferenceStartScreenCallback,
        SearchPreferenceResultListener {
    public static final String EXTRA_PREF_SCREEN = "preferenceScreen";
    public static final String EXTRA_PREF_HIGHLIGHT = "preferenceToHighlight";

    protected abstract PreferenceFragmentCompat newFragment();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        if (VitaBridgeUiMode.isEnabled()) {
            final ActionBar ab = getSupportActionBar();
            if (ab != null) {
                ab.hide();
            }
            final View contentFrame = findViewById(android.R.id.content);
            if (contentFrame != null) {
                ViewCompat.setOnApplyWindowInsetsListener(contentFrame, null);
                contentFrame.setPadding(0, 0, 0, 0);
            }
            final int canvas = VitaBridgeUiMode.canvasColor(this);
            final View vbRoot = findViewById(R.id.vb_settings_root);
            if (vbRoot != null) {
                vbRoot.setBackgroundColor(canvas);
                final View insetHost = vbRoot.getParent() instanceof View parent ? parent : vbRoot;
                insetHost.setBackgroundColor(canvas);
                ViewCompat.setOnApplyWindowInsetsListener(insetHost, (v, insets) -> {
                    final Insets bars = insets.getInsets(
                            WindowInsetsCompat.Type.systemBars()
                                    | WindowInsetsCompat.Type.displayCutout()
                                    | WindowInsetsCompat.Type.ime()
                    );
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                });
            }
            final View vbAppBar = findViewById(R.id.vb_settings_appbar);
            if (vbAppBar != null) {
                vbAppBar.setBackgroundColor(canvas);
                vbAppBar.setOutlineProvider(null);
            }
            final View vbBack = findViewById(R.id.vb_settings_back);
            if (vbBack != null) {
                VitaBridgeUiMode.applyRippleForeground(vbBack, 20);
                vbBack.setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
            }
            final TextView vbTitle = findViewById(R.id.vb_settings_header_title);
            if (vbTitle != null && getTitle() != null) {
                vbTitle.setText(getTitle());
            }
            final View vbSearch = findViewById(R.id.vb_settings_header_search);
            if (vbSearch != null) {
                VitaBridgeUiMode.applyRippleForeground(vbSearch, 20);
                vbSearch.setOnClickListener(v -> {
                    final Fragment curr = getSupportFragmentManager().findFragmentById(R.id.settings_container);
                    if (curr instanceof AbstractPreferenceFragment apf) {
                        final com.bytehamster.lib.preferencesearch.SearchConfiguration cfg = apf.getSearchConfiguration();
                        if (cfg != null) {
                            cfg.showSearchFragment();
                        }
                    }
                });
            }
            getSupportFragmentManager().addOnBackStackChangedListener(this::syncVitaBridgeHeaderSearch);
            getWindow().getDecorView().post(this::syncVitaBridgeHeaderSearch);
        }
        if (savedInstanceState == null && !isFinishing()) {
            PreferenceFragmentCompat fragment = (PreferenceFragmentCompat) getSupportFragmentManager().findFragmentByTag(AbstractPreferenceFragment.FRAGMENT_TAG);
            if (fragment == null) {
                fragment = newFragment();
            }
            final String prefScreen = getIntent().getStringExtra(EXTRA_PREF_SCREEN);
            if (prefScreen != null) {
                final Bundle args;
                if (fragment.getArguments() != null) {
                    args = fragment.getArguments();
                } else {
                    args = new Bundle();
                    fragment.setArguments(args);
                }
                args.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, prefScreen);
            }
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.settings_container, fragment, AbstractPreferenceFragment.FRAGMENT_TAG)
                    .commit();
            final String highlightKey = getIntent().getStringExtra(EXTRA_PREF_HIGHLIGHT);
            if (highlightKey != null) {
                SearchPreferenceHighlighter.highlight(fragment, highlightKey);
            }
        }
    }

    @Override
    public boolean onPreferenceStartFragment(@NonNull final PreferenceFragmentCompat caller,
                                             @NonNull final Preference pref) {
        final Fragment fragment = getSupportFragmentManager().getFragmentFactory().instantiate(
                getClassLoader(),
                Objects.requireNonNull(pref.getFragment())
        );
        fragment.setArguments(pref.getExtras());
        goToScreen(fragment, null, null);
        return true;
    }

    @Override
    public boolean onPreferenceStartScreen(@NonNull final PreferenceFragmentCompat caller,
                                           @NonNull final PreferenceScreen preferenceScreen) {
        final PreferenceFragmentCompat fragment = newFragment();
        final Bundle args;
        if (fragment.getArguments() != null) {
            args = fragment.getArguments();
        } else {
            args = new Bundle();
        }
        args.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, preferenceScreen.getKey());
        fragment.setArguments(args);

        goToScreen(fragment, preferenceScreen.getKey(), preferenceScreen.getKey());

        return true;
    }

    /**
     * Replaces the current screen with {@code fragment}, and adds the change to the back stack.
     */
    public void goToScreen(@NonNull final Fragment fragment,
                           @Nullable final String tag,
                           @Nullable final String backStackName) {
        getSupportFragmentManager()
            .beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                R.animator.settings_screen_enter,
                R.animator.settings_screen_exit,
                R.animator.settings_screen_enter,
                R.animator.settings_screen_exit
            )
            .replace(R.id.settings_container, fragment, tag)
            .addToBackStack(backStackName)
            .commit();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
        final int itemId = item.getItemId();
        if (itemId == android.R.id.home) {
            // Simulate a back press, so that we don't actually exit the activity when
            // in a nested PreferenceScreen
            this.onBackPressed();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onSearchResultClicked(final SearchPreferenceResult result) {
        navigateToSearchResult(result, result.getScreen());
    }

    /**
     * Closes the search page and navigates to a search result. Unlike {@link SearchPreferenceResult#getScreen()},
     * {@code screenKey} can be resolved by the caller from somewhere other than the library's own XML parsing
     * (e.g. from a {@link nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsSpec},
     * for a preference that was indexed programmatically and therefore has no XML-derived screen).
     *
     * @param result    the clicked search result.
     * @param screenKey the key of the {@link PreferenceScreen} to navigate to, or null to
     *                  highlight the result on the current screen.
     */
    protected void navigateToSearchResult(final SearchPreferenceResult result, @Nullable final String screenKey) {
        final FragmentManager fragmentManager = getSupportFragmentManager();

        result.closeSearchPage(this);
        // FIXME: Not sure why we need this, but otherwise we need to go back twice when switching preference screens
        fragmentManager.popBackStack(SearchPreferenceFragment.TAG, FragmentManager.POP_BACK_STACK_INCLUSIVE);

        final Fragment currentFragment = fragmentManager.findFragmentByTag(AbstractPreferenceFragment.FRAGMENT_TAG);
        if (currentFragment == null) {
            return;
        }

        if (!(currentFragment instanceof PreferenceFragmentCompat currentPreferenceFragment)) {
            return;
        }

        final String currentScreen = currentPreferenceFragment.getPreferenceScreen().getKey();

        if (screenKey != null && !screenKey.equals(currentScreen)) {
            final PreferenceFragmentCompat newFragmentForScreen = newFragment();
            final Bundle args;
            if (newFragmentForScreen.getArguments() != null) {
                args = newFragmentForScreen.getArguments();
            } else {
                args = new Bundle();
            }
            args.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, screenKey);
            newFragmentForScreen.setArguments(args);

            goToScreen(newFragmentForScreen, null, "search_goto_" + screenKey);
            result.highlight(newFragmentForScreen);
        } else {
            final Preference preference = currentPreferenceFragment.findPreference(result.getKey());
            if (preference != null) {
                result.highlight(currentPreferenceFragment);
            }
        }
    }

    protected void open(final Class<? extends AbstractSettingsActivityV2> clazz,
                        final SearchPreferenceResult result) {
        final Intent intent = new Intent(this, clazz);
        intent.putExtra(EXTRA_PREF_SCREEN, result.getScreen());
        intent.putExtra(EXTRA_PREF_HIGHLIGHT, result.getKey());
        startActivity(intent);
    }

    private void syncVitaBridgeHeaderSearch() {
        if (!VitaBridgeUiMode.isEnabled()) return;
        final View vbSearch = findViewById(R.id.vb_settings_header_search);
        if (vbSearch == null) return;
        final Fragment curr = getSupportFragmentManager().findFragmentById(R.id.settings_container);
        boolean hasSearch = false;
        if (curr instanceof AbstractPreferenceFragment apf) {
            hasSearch = apf.getSearchConfiguration() != null;
        }
        vbSearch.setVisibility(hasSearch ? View.VISIBLE : View.GONE);
    }

    @Override
    public void setTitle(final CharSequence title) {
        super.setTitle(title);
        if (VitaBridgeUiMode.isEnabled()) {
            final TextView vbTitle = findViewById(R.id.vb_settings_header_title);
            if (vbTitle != null && title != null) {
                vbTitle.setText(title);
            }
        }
    }

    @Override
    public void setTitle(final int titleId) {
        super.setTitle(titleId);
        if (VitaBridgeUiMode.isEnabled()) {
            final TextView vbTitle = findViewById(R.id.vb_settings_header_title);
            if (vbTitle != null) {
                vbTitle.setText(titleId);
            }
        }
    }

    public void setActionBarTitle(final CharSequence title) {
        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setTitle(title);
        }
        if (VitaBridgeUiMode.isEnabled()) {
            final TextView vbTitle = findViewById(R.id.vb_settings_header_title);
            if (vbTitle != null && title != null) {
                vbTitle.setText(title);
            }
        }
    }
}
