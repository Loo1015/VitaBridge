/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.honor;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiTLV;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.FileUpload;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiUploadManager;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendFileUploadInfo;

/**
 * Handles Honor Band / Watch dynamic notification app icon requests ({@code serviceId = 0xD1,
 * commandId = 0x05}) and uploads the encoded icon over the standard {@code 0x28} FileUpload
 * channel ({@code fileType = 9}) using a serial FIFO queue.
 *
 * <p>Key safety guarantees:
 * <ul>
 *   <li>Never sends an ACK on {@code 0xD1/0x05} (device immediately expects {@code 0x28/0x02}).</li>
 *   <li>Yields to active watchface/OTA/notification-picture uploads on {@link HuaweiUploadManager}
 *       instead of overwriting {@code fileUploadInfo}.</li>
 *   <li>Posts queue drainage asynchronously on {@link Handler} after {@code onUploadComplete}/
 *       {@code onError} so {@code AsynchronousResponse.handleFileUpload}'s post-callback
 *       {@code setFileUploadInfo(null)} never clears the next upload.</li>
 *   <li>Protects against stalled transfers with a per-upload watchdog timeout and failure cooldown.</li>
 * </ul>
 */
public class HonorAppIconSyncManager {
    private static final Logger LOG = LoggerFactory.getLogger(HonorAppIconSyncManager.class);

    public static final byte SERVICE_ID_ICON_SYNC = (byte) 0xD1;
    public static final byte COMMAND_ID_ICON_REQUEST = 0x05;

    private static final int DEFAULT_ICON_SIZE = 32;
    private static final int MIN_ICON_SIZE = 16;
    private static final int MAX_ICON_SIZE = 128;
    private static final int MAX_QUEUE_SIZE = 32;
    private static final long FAILURE_COOLDOWN_MS = 60_000L;
    private static final long UPLOAD_TIMEOUT_MS = 20_000L;
    private static final long BUSY_RETRY_DELAY_MS = 2_000L;
    private static final int MAX_BUSY_RETRIES = 30;

    private static final class IconRequest {
        final String packageName;
        final int width;
        final int height;
        int busyRetries = 0;

        IconRequest(String packageName, int width, int height) {
            this.packageName = packageName;
            this.width = width;
            this.height = height;
        }
    }

    private final HuaweiSupportProvider support;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService encodeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "HonorAppIconEncoder");
        t.setDaemon(true);
        return t;
    });

    private final ArrayDeque<IconRequest> pendingQueue = new ArrayDeque<>();
    private final Map<String, Long> failedAtMs = new HashMap<>();

    @Nullable
    private IconRequest activeRequest = null;
    @Nullable
    private HuaweiUploadManager.FileUploadInfo activeUploadInfo = null;
    @Nullable
    private Runnable uploadWatchdog = null;
    @Nullable
    private Runnable busyRetryRunnable = null;
    private boolean disposed = false;

    public HonorAppIconSyncManager(@NonNull HuaweiSupportProvider support) {
        this.support = support;
    }

    /**
     * Intercepts unsolicited Honor {@code 0xD1/0x05} icon requests.
     *
     * @return {@code true} if the packet was {@code 0xD1/0x05} and consumed here.
     */
    public boolean handleAsyncPacket(@NonNull HuaweiPacket response) {
        if (response.serviceId != SERVICE_ID_ICON_SYNC || response.commandId != COMMAND_ID_ICON_REQUEST) {
            return false;
        }
        final HuaweiTLV tlv = response.getTlv();
        if (tlv == null || !tlv.contains(0x01)) {
            LOG.warn("Honor 0xD1/0x05 icon request missing packageName tag 0x01");
            return true;
        }

        final String packageName;
        try {
            packageName = tlv.getString(0x01);
        } catch (HuaweiPacket.MissingTagException e) {
            LOG.warn("Honor 0xD1/0x05 failed to read packageName", e);
            return true;
        }
        if (packageName == null || packageName.trim().isEmpty()) {
            LOG.warn("Honor 0xD1/0x05 received empty packageName");
            return true;
        }

        final int width = clampIconSize(tlv.getAsInteger(0x02, DEFAULT_ICON_SIZE));
        final int height = clampIconSize(tlv.getAsInteger(0x03, DEFAULT_ICON_SIZE));
        LOG.info("Honor band requested app icon via 0xD1/0x05: pkg={}, size={}x{}", packageName, width, height);

        mainHandler.post(() -> enqueueRequest(new IconRequest(packageName.trim(), width, height)));
        return true;
    }

    private static int clampIconSize(int requested) {
        if (requested < MIN_ICON_SIZE || requested > MAX_ICON_SIZE) {
            return DEFAULT_ICON_SIZE;
        }
        return requested;
    }

    private void enqueueRequest(@NonNull IconRequest request) {
        disposed = false;
        final long now = System.currentTimeMillis();
        final Long lastFail = failedAtMs.get(request.packageName);
        if (lastFail != null && (now - lastFail) < FAILURE_COOLDOWN_MS) {
            LOG.debug("Skipping Honor icon request for {} (in failure cooldown)", request.packageName);
            return;
        }
        if (activeRequest != null && activeRequest.packageName.equals(request.packageName)) {
            LOG.debug("Skipping duplicate Honor icon request for {} (already active)", request.packageName);
            return;
        }
        for (IconRequest queued : pendingQueue) {
            if (queued.packageName.equals(request.packageName)) {
                LOG.debug("Skipping duplicate Honor icon request for {} (already queued)", request.packageName);
                return;
            }
        }
        if (pendingQueue.size() >= MAX_QUEUE_SIZE) {
            IconRequest dropped = pendingQueue.pollFirst();
            LOG.warn("Honor icon queue full; dropping oldest request {}", dropped != null ? dropped.packageName : "null");
        }
        pendingQueue.offerLast(request);
        drainNext();
    }

    private void drainNext() {
        if (disposed || activeRequest != null) {
            return;
        }
        if (support.getDevice() == null || !support.getDevice().isConnected()) {
            pendingQueue.clear();
            return;
        }
        final IconRequest next = pendingQueue.peekFirst();
        if (next == null) {
            return;
        }

        // Yield if another 0x28 upload (watchface, OTA, notification picture, etc.) is active.
        final HuaweiUploadManager uploadManager = support.getUploadManager();
        if (uploadManager.getFileUploadInfo() != null) {
            if (next.busyRetries >= MAX_BUSY_RETRIES) {
                LOG.warn("Honor icon sync gave up waiting for busy upload slot: pkg={}", next.packageName);
                pendingQueue.pollFirst();
                failedAtMs.put(next.packageName, System.currentTimeMillis());
                drainNext();
                return;
            }
            next.busyRetries++;
            LOG.debug("HuaweiUploadManager busy; deferring Honor icon upload for {} (attempt {})",
                    next.packageName, next.busyRetries);
            scheduleBusyRetry();
            return;
        }

        pendingQueue.pollFirst();
        activeRequest = next;
        cancelBusyRetry();

        final Context appContext = support.getContext().getApplicationContext();
        encodeExecutor.execute(() -> encodeAndPostUpload(appContext, next));
    }

    private void encodeAndPostUpload(@NonNull Context context, @NonNull IconRequest request) {
        final byte[] encoded;
        try {
            final PackageManager pm = context.getPackageManager();
            final ApplicationInfo appInfo = pm.getApplicationInfo(request.packageName, 0);
            final CharSequence labelCs = pm.getApplicationLabel(appInfo);
            final String appName = labelCs != null ? labelCs.toString() : request.packageName;
            final Drawable icon = pm.getApplicationIcon(appInfo);
            final byte[] rawRgba = HonorAppIconEncoder.renderDrawableToRgba(icon, request.width, request.height);
            encoded = HonorAppIconEncoder.encode(request.packageName, appName, request.width, request.height, rawRgba);
            LOG.debug("Encoded Honor icon for {} ({}): {}x{} -> {} bytes",
                    request.packageName, appName, request.width, request.height, encoded.length);
        } catch (PackageManager.NameNotFoundException e) {
            LOG.warn("Cannot sync Honor icon; package not installed: {}", request.packageName);
            mainHandler.post(() -> finishActiveRequest(request, false));
            return;
        } catch (Exception e) {
            LOG.warn("Failed to render/encode Honor icon for {}: {}", request.packageName, e.getMessage());
            mainHandler.post(() -> finishActiveRequest(request, false));
            return;
        }

        mainHandler.post(() -> startUpload(request, encoded));
    }

    private void startUpload(@NonNull IconRequest request, @NonNull byte[] payload) {
        if (disposed || activeRequest != request) {
            return;
        }
        if (support.getDevice() == null || !support.getDevice().isConnected()) {
            finishActiveRequest(request, false);
            return;
        }

        final HuaweiUploadManager uploadManager = support.getUploadManager();
        if (uploadManager.getFileUploadInfo() != null) {
            // Re-queue at head and yield to the upload that started while we were encoding.
            activeRequest = null;
            pendingQueue.offerFirst(request);
            scheduleBusyRetry();
            return;
        }

        final String timestamp = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(new Date());
        final String fileName = request.packageName + "_" + timestamp;

        final HuaweiUploadManager.FileUploadInfo fileInfo = new HuaweiUploadManager.FileUploadInfo();
        fileInfo.setFileType(FileUpload.Filetype.notificationIcon);
        fileInfo.setFileName(fileName);
        fileInfo.setUploadData(new HuaweiUploadManager.UploadDataBuffer(payload));

        fileInfo.setFileUploadCallback(new HuaweiUploadManager.FileUploadCallback() {
            @Override
            public void onUploadStart() {
                LOG.debug("Honor icon upload started: {}", fileName);
            }

            @Override
            public void onUploadProgress(int progress) {
                LOG.trace("Honor icon upload progress {}: {}%", fileName, progress);
            }

            @Override
            public void onUploadComplete() {
                LOG.info("Honor icon upload completed: pkg={}, fileName={}", request.packageName, fileName);
                // Post asynchronously so AsynchronousResponse.handleFileUpload runs setFileUploadInfo(null) first.
                mainHandler.post(() -> finishActiveRequest(request, true));
            }

            @Override
            public void onError(int code) {
                LOG.warn("Honor icon upload error: pkg={}, code={}", request.packageName, code);
                mainHandler.post(() -> finishActiveRequest(request, false));
            }
        });

        activeUploadInfo = fileInfo;
        uploadManager.setFileUploadInfo(fileInfo);
        scheduleUploadWatchdog(request, fileInfo);

        try {
            LOG.info("Starting Honor icon 0x28 upload (fileType=9): fileName={}, size={} bytes", fileName, payload.length);
            SendFileUploadInfo sendFileUploadInfo = new SendFileUploadInfo(support, uploadManager);
            sendFileUploadInfo.doPerform();
        } catch (IOException e) {
            LOG.error("Failed to send Honor icon FileUploadInfo for {}", request.packageName, e);
            clearUploadInfoIfMatching(fileInfo);
            finishActiveRequest(request, false);
        }
    }

    private void finishActiveRequest(@NonNull IconRequest request, boolean success) {
        if (activeRequest != request) {
            return;
        }
        cancelUploadWatchdog();
        activeRequest = null;
        activeUploadInfo = null;
        if (success) {
            failedAtMs.remove(request.packageName);
        } else {
            failedAtMs.put(request.packageName, System.currentTimeMillis());
        }
        drainNext();
    }

    private void scheduleUploadWatchdog(
            @NonNull IconRequest request,
            @NonNull HuaweiUploadManager.FileUploadInfo fileInfo
    ) {
        cancelUploadWatchdog();
        Runnable watchdog = () -> {
            if (activeRequest == request) {
                LOG.warn("Honor icon upload timed out after {} ms: pkg={}", UPLOAD_TIMEOUT_MS, request.packageName);
                clearUploadInfoIfMatching(fileInfo);
                finishActiveRequest(request, false);
            }
        };
        uploadWatchdog = watchdog;
        mainHandler.postDelayed(watchdog, UPLOAD_TIMEOUT_MS);
    }

    private void cancelUploadWatchdog() {
        if (uploadWatchdog != null) {
            mainHandler.removeCallbacks(uploadWatchdog);
            uploadWatchdog = null;
        }
    }

    private void scheduleBusyRetry() {
        cancelBusyRetry();
        Runnable retry = this::drainNext;
        busyRetryRunnable = retry;
        mainHandler.postDelayed(retry, BUSY_RETRY_DELAY_MS);
    }

    private void cancelBusyRetry() {
        if (busyRetryRunnable != null) {
            mainHandler.removeCallbacks(busyRetryRunnable);
            busyRetryRunnable = null;
        }
    }

    private void clearUploadInfoIfMatching(@Nullable HuaweiUploadManager.FileUploadInfo expected) {
        if (expected != null && support.getUploadManager().getFileUploadInfo() == expected) {
            support.getUploadManager().setFileUploadInfo(null);
        }
    }

    public void dispose() {
        mainHandler.post(() -> {
            disposed = true;
            cancelUploadWatchdog();
            cancelBusyRetry();
            clearUploadInfoIfMatching(activeUploadInfo);
            activeRequest = null;
            activeUploadInfo = null;
            pendingQueue.clear();
        });
    }
}
