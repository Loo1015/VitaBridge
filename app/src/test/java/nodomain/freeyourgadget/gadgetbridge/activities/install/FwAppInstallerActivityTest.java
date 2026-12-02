package nodomain.freeyourgadget.gadgetbridge.activities.install;

import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.junit.Test;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.Watchface;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.test.TestBase;
import nodomain.freeyourgadget.gadgetbridge.util.GB;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FwAppInstallerActivityTest extends TestBase {

    @Test
    public void finishedStateStaysClosedAcrossSubsequentDeviceChangedBroadcasts() throws Exception {
        final File hnt = new File(app.getCacheDir(), "test-corona.hnt");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(hnt))) {
            zip.putNextEntry(new ZipEntry("com.honor.watchface"));
            zip.write(new byte[]{1, 2, 3, 4});
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("description.xml"));
            zip.write("<HnTheme><title>Corona</title><screen>HNHD05</screen><version>1.0.0</version></HnTheme>"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }

        final GBDevice device = new GBDevice("10:00:00:00:00:99", "HONOR Band 10", "HONOR Band 10", null, DeviceType.HONORBAND10);
        device.setState(GBDevice.State.INITIALIZED);
        final Watchface.WatchfaceDeviceParams params = new Watchface.WatchfaceDeviceParams();
        params.width = 256;
        params.height = 402;
        HuaweiDeviceStateManager.get(device).setWatchfaceDeviceParams(params);

        final Intent launchIntent = new Intent(app, FwAppInstallerActivity.class)
                .setData(Uri.fromFile(hnt))
                .putExtra(GBDevice.EXTRA_DEVICE, device);

        final ActivityController<FwAppInstallerActivity> controller = Robolectric.buildActivity(FwAppInstallerActivity.class, launchIntent);
        final FwAppInstallerActivity activity = controller.create().start().resume().get();

        final LocalBroadcastManager broadcasts = LocalBroadcastManager.getInstance(app);
        broadcasts.sendBroadcastSync(new Intent(GBDevice.ACTION_DEVICE_CHANGED).putExtra(GBDevice.EXTRA_DEVICE, device));

        final Button installButton = activity.findViewById(R.id.installButton);
        final Button closeButton = activity.findViewById(R.id.closeButton);
        final ProgressBar progressBar = activity.findViewById(R.id.installProgressBar);
        final TextView progressText = activity.findViewById(R.id.installProgressText);

        assertTrue(installButton.isEnabled());
        assertEquals(View.VISIBLE, installButton.getVisibility());

        broadcasts.sendBroadcastSync(new Intent(GB.ACTION_SET_PROGRESS_BAR).putExtra(GB.PROGRESS_BAR_PROGRESS, 100));
        broadcasts.sendBroadcastSync(new Intent(GB.ACTION_SET_PROGRESS_TEXT).putExtra(GB.DISPLAY_MESSAGE_MESSAGE, app.getString(R.string.installation_successful)));
        broadcasts.sendBroadcastSync(new Intent(GB.ACTION_SET_FINISHED));

        assertEquals(View.GONE, progressBar.getVisibility());
        assertEquals(View.VISIBLE, progressText.getVisibility());
        assertEquals(app.getString(R.string.installation_successful), progressText.getText().toString());
        assertFalse(installButton.isEnabled());
        assertEquals(View.GONE, installButton.getVisibility());
        assertTrue(closeButton.isEnabled());
        assertEquals(View.VISIBLE, closeButton.getVisibility());

        // Subsequent device updates (e.g. unsetDeviceBusy or status sync) must not revert completion UI.
        broadcasts.sendBroadcastSync(new Intent(GBDevice.ACTION_DEVICE_CHANGED).putExtra(GBDevice.EXTRA_DEVICE, device));
        broadcasts.sendBroadcastSync(new Intent(GB.ACTION_SET_PROGRESS_BAR).putExtra(GB.PROGRESS_BAR_PROGRESS, 100));

        assertEquals(View.GONE, progressBar.getVisibility());
        assertFalse(installButton.isEnabled());
        assertEquals(View.GONE, installButton.getVisibility());
        assertTrue(closeButton.isEnabled());
        assertEquals(View.VISIBLE, closeButton.getVisibility());

        controller.pause().stop().destroy();
    }
}
