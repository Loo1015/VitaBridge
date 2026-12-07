/*  Copyright (C) 2024 José Rebelo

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

import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.view.MenuItem;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.documentfile.provider.DocumentFile;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityBackupRestoreProgressBinding;
import nodomain.freeyourgadget.gadgetbridge.util.backup.AbstractZipBackupJob;
import nodomain.freeyourgadget.gadgetbridge.util.backup.VitaBridgeZipBackupHelper;
import nodomain.freeyourgadget.gadgetbridge.util.backup.ZipBackupCallback;
import nodomain.freeyourgadget.gadgetbridge.util.backup.ZipBackupExportJob;
import nodomain.freeyourgadget.gadgetbridge.util.backup.ZipBackupImportJob;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

public class BackupRestoreProgressActivity extends AbstractGBActivity {
    private static final Logger LOG = LoggerFactory.getLogger(BackupRestoreProgressActivity.class);

    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_ACTION = "action"; // import/export

    private boolean jobFinished = false;
    private Uri uri;
    private String action;
    private Thread mThread;
    private AbstractZipBackupJob mZipBackupJob;

    private final OnBackPressedCallback confirmExitCallback = new OnBackPressedCallback(true) {
        @Override
        public void handleOnBackPressed() {
            confirmExit();
        }
    };

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final ActivityBackupRestoreProgressBinding binding = ActivityBackupRestoreProgressBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        final Bundle extras = getIntent().getExtras();
        if (extras == null) {
            LOG.error("No extras");
            finish();
            return;
        }

        uri = extras.getParcelable(EXTRA_URI);
        if (uri == null) {
            LOG.error("No uri");
            finish();
            return;
        }

        action = extras.getString(EXTRA_ACTION);
        if (action == null) {
            LOG.error("No action");
            finish();
            return;
        }

        final TextView backupRestoreHint = binding.backupRestoreHint;
        final ProgressBar backupRestoreProgressBar = binding.backupRestoreProgressBar;
        final TextView backupRestoreProgressText = binding.backupRestoreProgressText;
        final TextView backupRestoreProgressPercentage = binding.backupRestoreProgressPercentage;

        backupRestoreProgressBar.setKeepScreenOn(true);

        final Handler mHandler = new Handler(getMainLooper());

        final ZipBackupCallback zipBackupCallback = new ZipBackupCallback() {
            @Override
            public void onProgress(final int progress, final @Nullable String message) {
                mHandler.post(() -> {
                    backupRestoreProgressBar.setIndeterminate(progress == 0);
                    backupRestoreProgressBar.setProgress(progress);
                    backupRestoreProgressText.setText(message);
                    backupRestoreProgressPercentage.setText(getString(R.string.battery_percentage_str, String.valueOf(progress)));
                });
            }

            @Override
            public void onSuccess(final @Nullable String warnings) {
                mHandler.post(() -> {
                    jobFinished = true;
                    confirmExitCallback.setEnabled(false);
                    backupRestoreHint.setVisibility(View.GONE);
                    backupRestoreProgressBar.setProgress(100);
                    backupRestoreProgressPercentage.setText(getString(R.string.battery_percentage_str, "100"));

                    switch (action) {
                        case "import":
                            backupRestoreProgressText.setText(R.string.backup_restore_import_complete);

                            final String dialogMessage;
                            if (VitaBridgeUiMode.isEnabled()) {
                                dialogMessage = VitaBridgeZipBackupHelper.buildPostImportDialogMessage(
                                        BackupRestoreProgressActivity.this,
                                        warnings
                                );
                            } else {
                                final StringBuilder message = new StringBuilder();
                                message.append(getString(R.string.backup_restore_restart_summary, getString(R.string.app_name)));
                                if (warnings != null) {
                                    message.append("\n\n").append(warnings);
                                }
                                dialogMessage = message.toString();
                            }

                            if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
                                final androidx.appcompat.app.AlertDialog restartDialog =
                                        nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs.showConfirm(
                                                BackupRestoreProgressActivity.this,
                                                getText(R.string.backup_restore_restart_title),
                                                dialogMessage,
                                                getText(R.string.ok),
                                                null,
                                                false,
                                                R.drawable.ic_vb_sync,
                                                null,
                                                () -> {
                                                    finishAffinity();
                                                    GBApplication.restart();
                                                    return kotlin.Unit.INSTANCE;
                                                }
                                        );
                                restartDialog.setCancelable(false);
                                restartDialog.setCanceledOnTouchOutside(false);
                            } else {
                                new MaterialAlertDialogBuilder(BackupRestoreProgressActivity.this)
                                        .setCancelable(false)
                                        .setIcon(R.drawable.ic_sync)
                                        .setTitle(R.string.backup_restore_restart_title)
                                        .setMessage(dialogMessage)
                                        .setOnCancelListener((dialog -> {
                                            finishAffinity();
                                            GBApplication.restart();
                                        }))
                                        .setPositiveButton(R.string.ok, (dialog, which) -> {
                                            finishAffinity();
                                            GBApplication.restart();
                                        }).show();
                            }
                            break;
                        case "export":
                            backupRestoreProgressText.setText(R.string.backup_restore_export_complete);
                            backupRestoreProgressBar.setKeepScreenOn(false);
                            break;
                    }
                });
            }

            @Override
            public void onFailure(@Nullable final String errorMessage) {
                mHandler.post(() -> {
                    jobFinished = true;
                    confirmExitCallback.setEnabled(false);

                    switch (action) {
                        case "import":
                            backupRestoreHint.setText(R.string.backup_restore_error_import);
                            break;
                        case "export":
                            backupRestoreHint.setText(R.string.backup_restore_error_export);
                            break;
                    }

                    backupRestoreProgressText.setText(getString(R.string.error_message, errorMessage));
                    backupRestoreProgressText.setTypeface(backupRestoreProgressText.getTypeface(), Typeface.BOLD);
                    backupRestoreProgressPercentage.setVisibility(View.GONE);

                    if ("export".equals(action)) {
                        final DocumentFile documentFile = DocumentFile.fromSingleUri(BackupRestoreProgressActivity.this, uri);
                        if (documentFile != null) {
                            documentFile.delete();
                        }
                    }
                });
            }

            @Override
            public void onConfirmationRequired(@NonNull final String message) {
                mHandler.post(() -> {
                    final Runnable onConfirm = () -> {
                        LOG.info("Import confirmed by the user");
                        ((ZipBackupImportJob) mZipBackupJob).confirm();
                    };
                    final Runnable onCancel = () -> {
                        // Nothing was imported yet, it is safe to exit
                        LOG.info("Import cancelled by the user");
                        jobFinished = true;
                        mZipBackupJob.abort();
                        finish();
                    };
                    if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
                        final androidx.appcompat.app.AlertDialog confirmDialog =
                                nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs.showConfirm(
                                        BackupRestoreProgressActivity.this,
                                        getText(R.string.open_fw_installer_warning_title),
                                        message,
                                        getText(R.string.zip_backup_restore_continue),
                                        getText(R.string.cancel),
                                        true,
                                        R.drawable.ic_vb_db,
                                        () -> {
                                            onCancel.run();
                                            return kotlin.Unit.INSTANCE;
                                        },
                                        () -> {
                                            onConfirm.run();
                                            return kotlin.Unit.INSTANCE;
                                        }
                                );
                        confirmDialog.setCancelable(false);
                        confirmDialog.setCanceledOnTouchOutside(false);
                    } else {
                        new MaterialAlertDialogBuilder(BackupRestoreProgressActivity.this)
                            .setCancelable(false)
                            .setIcon(R.drawable.ic_warning)
                            .setTitle(R.string.open_fw_installer_warning_title)
                            .setMessage(message)
                            .setPositiveButton(R.string.zip_backup_restore_continue, (dialog, which) -> onConfirm.run())
                            .setNegativeButton(R.string.cancel, (dialog, which) -> onCancel.run())
                            .show();
                    }
                });
            }
        };

        switch (action) {
            case "import":
                backupRestoreHint.setText(getString(R.string.backup_restore_do_not_exit, getString(R.string.backup_restore_importing)));
                mZipBackupJob = new ZipBackupImportJob(GBApplication.getContext(), zipBackupCallback, uri);
                break;
            case "export":
                backupRestoreHint.setText(getString(R.string.backup_restore_do_not_exit, getString(R.string.backup_restore_exporting)));
                mZipBackupJob = new ZipBackupExportJob(GBApplication.getContext(), zipBackupCallback, uri);
                break;
            default:
                LOG.error("Unknown action {}", action);
                finish();
                return;
        }

        mThread = new Thread(mZipBackupJob, "gb-backup-restore");
        mThread.start();

        getOnBackPressedDispatcher().addCallback(confirmExitCallback);
    }

    @Override
    public boolean onOptionsItemSelected(final MenuItem item) {
        final int itemId = item.getItemId();
        if (itemId == android.R.id.home) {
            // back button
            confirmExit();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void confirmExit() {
        if (jobFinished) {
            finish();
            return;
        }

        final Runnable doAbort = () -> {
            if (mZipBackupJob != null) {
                LOG.info("Aborting {}", action);
                final Handler handler = new Handler(getMainLooper());
                mZipBackupJob.abort();
                new Thread(() -> {
                    try {
                        mThread.join(60_000);
                    } catch (final InterruptedException ignored) {
                    }
                    handler.post(() -> {
                        LOG.info("Aborted {}", action);
                        if ("export".equals(action)) {
                            // Delete the incomplete export file
                            final DocumentFile documentFile = DocumentFile.fromSingleUri(BackupRestoreProgressActivity.this, uri);
                            if (documentFile != null) {
                                documentFile.delete();
                            }
                        }
                        finish();
                    });
                }).start();
            }
        };
        final int abortMsgRes = "import".equals(action)
                ? R.string.backup_restore_abort_import_confirmation
                : R.string.backup_restore_abort_export_confirmation;

        if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
            nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs.showConfirm(
                    this,
                    getText(R.string.backup_restore_abort_title),
                    getText(abortMsgRes),
                    getText(R.string.backup_restore_abort_title),
                    getText(R.string.cancel),
                    true,
                    R.drawable.ic_vb_db,
                    null,
                    () -> {
                        doAbort.run();
                        return kotlin.Unit.INSTANCE;
                    }
            );
            return;
        }

        new MaterialAlertDialogBuilder(this)
                .setCancelable(true)
                .setIcon(R.drawable.ic_warning)
                .setTitle(R.string.backup_restore_abort_title)
                .setMessage(abortMsgRes)
                .setPositiveButton(R.string.backup_restore_abort_title, (dialog, which) -> doAbort.run())
                .setNegativeButton(R.string.cancel, (dialog, which) -> {
                })
                .show();
    }
}
