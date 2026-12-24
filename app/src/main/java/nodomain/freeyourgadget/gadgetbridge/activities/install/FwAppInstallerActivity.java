/*  Copyright (C) 2015-2026 Andreas Shimokawa, Carsten Pfeiffer, Daniel
    Dakhno, Daniele Gobbetti, José Rebelo, Lem Dulfo, Petr Vaněk, Taavi Eomäe,
    Thomas Kuehne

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
package nodomain.freeyourgadget.gadgetbridge.activities.install;

import static nodomain.freeyourgadget.gadgetbridge.model.DeviceService.EXTRA_OPTIONS;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NavUtils;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.google.android.material.card.MaterialCardView;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity;
import nodomain.freeyourgadget.gadgetbridge.activities.wifi.WifiSessionScreen;
import nodomain.freeyourgadget.gadgetbridge.adapter.ItemWithDetailsAdapter;
import nodomain.freeyourgadget.gadgetbridge.devices.InstallHandler;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.GenericItem;
import nodomain.freeyourgadget.gadgetbridge.model.ItemWithDetails;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;


public class FwAppInstallerActivity extends AbstractGBActivity implements InstallActivity {

    private static final Logger LOG = LoggerFactory.getLogger(FwAppInstallerActivity.class);
    private static final String ITEM_DETAILS = "details";
    private static final String ITEM_FINISHED = "finished";

    private TextView fwAppInstallTextView;
    private ImageView previewImage;
    private Button installButton;
    private CheckBox installConfirmationCheckBox;
    private boolean installRequested;
    private boolean installFinished;
    private Button closeButton;
    private Uri uri;
    private GBDevice device;
    private InstallHandler installHandler;
    private boolean mayConnect;

    private ProgressBar progressBar;
    private TextView progressText;
    private ListView itemListView;
    private final List<ItemWithDetails> items = new ArrayList<>();
    private ItemWithDetailsAdapter itemAdapter;

    private ListView detailsListView;
    private ItemWithDetailsAdapter detailsAdapter;
    private ArrayList<ItemWithDetails> details = new ArrayList<>();
    @Nullable
    private View vbPreviewCard;
    @Nullable
    private View vbProgressCard;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (GBDevice.ACTION_DEVICE_CHANGED.equals(action)) {
                final GBDevice changedDevice = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
                if(changedDevice == null || !changedDevice.equals(device)) {
                    return;
                }
                device = changedDevice;
                if (installFinished) {
                    return;
                }
                refreshBusyState(device);
                if (!device.isInitialized()) {
                    setInstallEnabled(false);
                    if (mayConnect) {
                        GB.toast(FwAppInstallerActivity.this, getString(R.string.connecting), Toast.LENGTH_SHORT, GB.INFO);
                        connect();
                    } else {
                        setInfoText(getString(R.string.fwappinstaller_connection_state, device.getStateString(context)));
                    }
                } else {
                    validateInstallation();
                }
            } else if (GB.ACTION_SET_PROGRESS_BAR.equals(action)) {
                if (installFinished) {
                    return;
                }
                if (intent.hasExtra(GB.PROGRESS_BAR_INDETERMINATE)) {
                    setProgressIndeterminate(intent.getBooleanExtra(GB.PROGRESS_BAR_INDETERMINATE, false));
                }

                if (intent.hasExtra(GB.PROGRESS_BAR_PROGRESS)) {
                    setProgressIndeterminate(false);
                    setProgressBar(intent.getIntExtra(GB.PROGRESS_BAR_PROGRESS, 0));
                }
            } else if (GB.ACTION_SET_PROGRESS_TEXT.equals(action)) {
                if (intent.hasExtra(GB.DISPLAY_MESSAGE_MESSAGE)) {
                    setProgressText(intent.getStringExtra(GB.DISPLAY_MESSAGE_MESSAGE));
                }
            } else if (GB.ACTION_SET_INFO_TEXT.equals(action)) {
                if (intent.hasExtra(GB.DISPLAY_MESSAGE_MESSAGE)) {
                    setInfoText(intent.getStringExtra(GB.DISPLAY_MESSAGE_MESSAGE));
                }
            } else if (GB.ACTION_DISPLAY_MESSAGE.equals(action)) {
                String message = intent.getStringExtra(GB.DISPLAY_MESSAGE_MESSAGE);
                int severity = intent.getIntExtra(GB.DISPLAY_MESSAGE_SEVERITY, GB.INFO);
                addMessage(message, severity);
            } else if (GB.ACTION_SET_FINISHED.equals(action)) {
                installFinished = true;
                progressBar.setVisibility(View.GONE);
                setProgressBarVisibility(false);
                setInstallEnabled(false);
                setCloseEnabled(true);
                syncVitaBridgeInstallerChrome();
            }
        }
    };

    private void refreshBusyState(GBDevice dev) {
        if (dev.isConnecting() || dev.isBusy()) {
            progressBar.setVisibility(View.VISIBLE);
        } else {
            boolean wasBusy = progressBar.getVisibility() != View.GONE;
            if (wasBusy) {
                progressBar.setVisibility(View.GONE);
                // done!
            }
        }
        syncVitaBridgeInstallerChrome();
    }

    public void setProgressIndeterminate(boolean indeterminate) {
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(indeterminate);
        syncVitaBridgeInstallerChrome();
    }

    public void setProgressBar(int progress) {
        progressBar.setProgress(progress);
    }

    public void setProgressText(CharSequence text) {
        progressText.setVisibility(View.VISIBLE);
        progressText.setText(text);
        syncVitaBridgeInstallerChrome();
    }

    private void connect() {
        mayConnect = false; // only do that once per #onCreate
        if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothYieldManager
                    .clearYield(this, device.getAddress());
        }
        GBApplication.deviceService(device).connect();
    }

    private void validateInstallation() {
        if (installHandler != null) {
            setInstallConfirmation(null);
            installHandler.validateInstallation(this, device);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_appinstaller);

        device = getIntent().getParcelableExtra(GBDevice.EXTRA_DEVICE);
        if (device == null) {
            // This activity does not support auto-discovery - see FileInstallerActivity for that
            GB.toast("No device provided to FwAppInstallerActivity", Toast.LENGTH_LONG, GB.ERROR);
            finish();
            return;
        }

        // Keeps a Wi-Fi file transfer session open
        new WifiSessionScreen(this, device);

        if (savedInstanceState != null) {
            installFinished = savedInstanceState.getBoolean(ITEM_FINISHED, false);
            details = savedInstanceState.getParcelableArrayList(ITEM_DETAILS);
            if (details == null) {
                details = new ArrayList<>();
            }
        }

        mayConnect = true;
        itemListView = findViewById(R.id.itemListView);
        itemAdapter = new ItemWithDetailsAdapter(this, items);
        itemListView.setAdapter(itemAdapter);
        fwAppInstallTextView = findViewById(R.id.infoTextView);
        previewImage = findViewById(R.id.previewImage);
        installButton = findViewById(R.id.installButton);
        installConfirmationCheckBox = findViewById(R.id.installConfirmationCheckBox);
        installConfirmationCheckBox.setOnCheckedChangeListener((buttonView, isChecked) -> setInstallEnabled(installRequested));
        closeButton = findViewById(R.id.closeButton);
        progressBar = findViewById(R.id.installProgressBar);
        progressText = findViewById(R.id.installProgressText);
        detailsListView = findViewById(R.id.detailsListView);
        detailsAdapter = new ItemWithDetailsAdapter(this, details);
        detailsAdapter.setSize(ItemWithDetailsAdapter.SIZE_SMALL);
        detailsListView.setAdapter(detailsAdapter);

        if (VitaBridgeUiMode.isEnabled()) {
            setupVitaBridgeInstallerChrome();
        }

        setInstallEnabled(false);
        IntentFilter filter = new IntentFilter();
        filter.addAction(GBDevice.ACTION_DEVICE_CHANGED);
        filter.addAction(GB.ACTION_DISPLAY_MESSAGE);
        filter.addAction(GB.ACTION_SET_PROGRESS_BAR);
        filter.addAction(GB.ACTION_SET_PROGRESS_TEXT);
        filter.addAction(GB.ACTION_SET_INFO_TEXT);
        filter.addAction(GB.ACTION_SET_FINISHED);
        LocalBroadcastManager.getInstance(this).registerReceiver(receiver, filter);

        installButton.setOnClickListener(v -> {
            setInstallEnabled(false);
            installHandler.onStartInstall(device);
            Bundle options = getIntent().getParcelableExtra(EXTRA_OPTIONS);
            if (options == null) {
                options = Bundle.EMPTY;
            }
            GBApplication.deviceService(device).onInstallApp(uri, options);
        });

        closeButton.setOnClickListener(v -> {
            GB.removeNotification(GB.NOTIFICATION_ID_INSTALL, this);
            finish();
        });

        uri = getIntent().getData();
        if (uri == null) { // For "share" intent
            uri = getIntent().getParcelableExtra(Intent.EXTRA_STREAM);
        }

        Bundle options = getIntent().getParcelableExtra(EXTRA_OPTIONS);
        if (options == null) {
            options = Bundle.EMPTY;
        }
        installHandler = device.getDeviceCoordinator().findInstallHandler(uri, options, this);

        if (installHandler == null) {
            // Should never happen? at this point, we got here by installing to the device
            LOG.error("Install handler not found for {}", uri);
            setInfoText(getString(R.string.installer_activity_unable_to_find_handler));
            return;
        }

        LOG.debug("Install handler for {}: {}", uri, installHandler.getClass());

        setInfoText(getString(R.string.installer_activity_wait_while_determining_status));

        if (installFinished) {
            progressBar.setVisibility(View.GONE);
            setInstallEnabled(false);
            setCloseEnabled(true);
            syncVitaBridgeInstallerChrome();
            return;
        }

        syncVitaBridgeInstallerChrome();

        if (!device.isConnected()) {
            if (mayConnect) {
                connect();
            }
        } else {
            GBApplication.deviceService(device).requestDeviceInfo();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(ITEM_FINISHED, installFinished);
        outState.putParcelableArrayList(ITEM_DETAILS, details);
    }

    @Override
    public boolean onOptionsItemSelected(final MenuItem item) {
        final int itemId = item.getItemId();
        if (itemId == android.R.id.home) {
            if (VitaBridgeUiMode.isEnabled()) {
                finish();
            } else {
                NavUtils.navigateUpFromSameTask(this);
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(receiver);
        super.onDestroy();
    }

    @Override
    public void setInfoText(String text) {
        fwAppInstallTextView.setText(text);
    }

    @Override
    public void setPreview(@Nullable final Bitmap bitmap) {
        previewImage.setImageBitmap(bitmap);
        if (bitmap == null) {
            previewImage.setVisibility(View.GONE);
        } else {
            previewImage.setVisibility(View.VISIBLE);
        }
        syncVitaBridgeInstallerChrome();
    }

    @Override
    public CharSequence getInfoText() {
        return fwAppInstallTextView.getText();
    }

    @Override
    public void setInstallEnabled(boolean enable) {
        installRequested = enable;
        final boolean confirmed = installConfirmationCheckBox.getVisibility() == View.GONE || installConfirmationCheckBox.isChecked();
        boolean enabled = device != null && device.isConnected() && enable && confirmed;
        installButton.setEnabled(enabled);
        installButton.setVisibility(enabled ? View.VISIBLE : View.GONE);
        if (enabled) {
            setCloseEnabled(false);
        }
    }

    @Override
    public void setInstallConfirmation(@Nullable final String text) {
        installConfirmationCheckBox.setChecked(false);
        installConfirmationCheckBox.setText(text);
        installConfirmationCheckBox.setVisibility(text == null ? View.GONE : View.VISIBLE);
        setInstallEnabled(installRequested);
    }

    @Override
    public void setCloseEnabled(boolean enable) {
        closeButton.setEnabled(enable);
        closeButton.setVisibility(enable ? View.VISIBLE : View.GONE);
    }

    @Override
    public void clearInstallItems() {
        items.clear();
        itemAdapter.notifyDataSetChanged();
        syncVitaBridgeInstallerChrome();
    }

    @Override
    public void setInstallItem(ItemWithDetails item) {
        items.clear();
        items.add(item);
        itemAdapter.notifyDataSetChanged();
        syncVitaBridgeInstallerChrome();
    }

    private void addMessage(String message, int severity) {
        details.add(new GenericItem(message));
        detailsAdapter.notifyDataSetChanged();
        syncVitaBridgeInstallerChrome();
    }

    private void setupVitaBridgeInstallerChrome() {
        if (getSupportActionBar() != null) {
            getSupportActionBar().hide();
        }
        setTopShade(null);
        VitaBridgeUiMode.syncSystemBars(this);

        final View content = findViewById(android.R.id.content);
        if (content != null) {
            VitaBridgeUiMode.applyPaperOrBlackBackground(content);
        }
        final View root = findViewById(R.id.vb_installer_root);
        if (root != null) {
            VitaBridgeUiMode.applyPaperOrBlackBackground(root);
        }
        final View back = findViewById(R.id.vb_installer_back);
        if (back != null) {
            VitaBridgeUiMode.applyRippleForeground(back, 20);
            back.setOnClickListener(v -> finish());
        }
        final TextView subtitle = findViewById(R.id.vb_installer_subtitle);
        if (subtitle != null && device != null) {
            final String name = device.getAliasOrName();
            if (name != null && !name.trim().isEmpty()) {
                subtitle.setText(name);
                subtitle.setVisibility(View.VISIBLE);
            } else {
                subtitle.setVisibility(View.GONE);
            }
        }
        vbPreviewCard = findViewById(R.id.vb_installer_preview_card);
        vbProgressCard = findViewById(R.id.vb_installer_progress_card);

        if (VitaBridgeUiMode.isContrastingSurfaces(this)) {
            final int strokeWidth = VitaBridgeUiMode.dp(this, 1);
            final int strokeColor = ContextCompat.getColor(this, R.color.vb_hair);
            final int[] cardIds = {
                    R.id.vb_installer_preview_card,
                    R.id.vb_installer_info_card,
                    R.id.vb_installer_progress_card,
            };
            for (final int cardId : cardIds) {
                final View view = findViewById(cardId);
                if (view instanceof MaterialCardView) {
                    final MaterialCardView card = (MaterialCardView) view;
                    card.setStrokeWidth(strokeWidth);
                    card.setStrokeColor(strokeColor);
                }
            }
        }
    }

    private void syncVitaBridgeInstallerChrome() {
        if (!VitaBridgeUiMode.isEnabled()) {
            return;
        }
        if (vbPreviewCard != null) {
            vbPreviewCard.setVisibility(previewImage.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE);
        }
        if (vbProgressCard != null) {
            final boolean showProgress = progressBar.getVisibility() == View.VISIBLE
                    || progressText.getVisibility() == View.VISIBLE
                    || !details.isEmpty();
            vbProgressCard.setVisibility(showProgress ? View.VISIBLE : View.GONE);
        }
        expandListViewHeight(itemListView);
        expandListViewHeight(detailsListView);
    }

    private void expandListViewHeight(@Nullable final ListView listView) {
        if (listView == null) {
            return;
        }
        final ListAdapter adapter = listView.getAdapter();
        if (adapter == null) {
            return;
        }
        try {
            final int count = adapter.getCount();
            final int widthSpec = listView.getWidth() > 0
                    ? View.MeasureSpec.makeMeasureSpec(listView.getWidth(), View.MeasureSpec.AT_MOST)
                    : View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
            int totalHeight = listView.getPaddingTop() + listView.getPaddingBottom();
            for (int i = 0; i < count; i++) {
                final View child = adapter.getView(i, null, listView);
                child.measure(widthSpec, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                totalHeight += child.getMeasuredHeight();
            }
            if (count > 1) {
                totalHeight += listView.getDividerHeight() * (count - 1);
            }
            final ViewGroup.LayoutParams params = listView.getLayoutParams();
            if (params != null && params.height != totalHeight) {
                params.height = count == 0 ? 0 : totalHeight;
                listView.setLayoutParams(params);
            }
        } catch (RuntimeException ignored) {
            // Keep default WRAP_CONTENT sizing if a test/custom view cannot be measured eagerly.
        }
    }
}
