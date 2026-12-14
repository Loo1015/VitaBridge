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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeAppUpdater
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import java.io.File
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Direction A update check controller & in-app download/install dialog.
 */
object VitaBridgeUpdateUi {

    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var coordinator: VitaBridgeForegroundUpdateCoordinator? = null
    private var hostActivityRef: WeakReference<AppCompatActivity>? = null
    private var activeDialogRef: WeakReference<AlertDialog>? = null
    private var manualCheckInFlight = false

    private class AndroidPrefsGateway(
        appContext: Context,
    ) : VitaBridgeForegroundUpdateCoordinator.PrefsGateway {
        private val prefs = VitaBridgePrefs(PreferenceManager.getDefaultSharedPreferences(appContext))

        override val autoCheckUpdatesEnabled: Boolean
            get() = prefs.autoCheckUpdatesEnabled

        override val lastUpdateCheckMs: Long
            get() = prefs.lastUpdateCheckMs

        override val skippedUpdateTag: String?
            get() = prefs.skippedUpdateTag

        override fun includePrereleaseUpdates(defaultValue: Boolean): Boolean =
            prefs.includePrereleaseUpdates(defaultValue)
    }

    private fun ensureCoordinator(appContext: Context): VitaBridgeForegroundUpdateCoordinator {
        coordinator?.let { return it }
        val appCtx = appContext.applicationContext
        return VitaBridgeForegroundUpdateCoordinator(
            scope = processScope,
            ioDispatcher = Dispatchers.IO,
            wallClockMs = { System.currentTimeMillis() },
            monotonicClockMs = { SystemClock.elapsedRealtime() },
            currentVersionProvider = { BuildConfig.VERSION_NAME },
            internetAccessEnabled = { BuildConfig.INTERNET_ACCESS },
            prefs = AndroidPrefsGateway(appCtx),
            checkUpdate = { VitaBridgeAppUpdater.checkForUpdate(appCtx, force = false) },
            canPresentOnHost = { isHostReadyForDialog(hostActivityRef?.get()) },
            isHostStarted = { isHostAtLeastStarted(hostActivityRef?.get()) },
            isDialogShowing = { activeDialogRef?.get()?.isShowing == true },
            showDialog = { release ->
                val host = hostActivityRef?.get()
                if (host != null && isHostReadyForDialog(host)) {
                    showUpdateDialog(host, release, allowSkip = true)
                } else {
                    false
                }
            },
        ).also { coordinator = it }
    }

    private fun isHostAtLeastStarted(activity: AppCompatActivity?): Boolean {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return false
        return activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    private fun isHostReadyForDialog(activity: AppCompatActivity?): Boolean {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return false
        return activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && activity.hasWindowFocus()
    }

    @JvmStatic
    fun maybeCheckOnForeground(activity: AppCompatActivity) {
        if (!BuildConfig.INTERNET_ACCESS) return
        hostActivityRef = WeakReference(activity)
        ensureCoordinator(activity.applicationContext).onForeground()
    }

    @JvmStatic
    fun maybeCheckOnLaunch(activity: AppCompatActivity) {
        maybeCheckOnForeground(activity)
    }

    @JvmStatic
    fun onUpdatePreferencesChanged() {
        coordinator?.onUpdatePreferencesChanged()
    }

    fun checkManually(activity: AppCompatActivity, onFinished: (() -> Unit)? = null) {
        if (!BuildConfig.INTERNET_ACCESS) {
            onFinished?.invoke()
            return
        }
        if (activity.isFinishing || activity.isDestroyed || !activity.lifecycleScope.isActive) {
            onFinished?.invoke()
            return
        }
        if (manualCheckInFlight) return
        manualCheckInFlight = true
        val appCtx = activity.applicationContext
        val coord = ensureCoordinator(appCtx)
        coord.onManualCheckStarted()
        Toast.makeText(activity, activity.getString(R.string.vb_update_check_checking), Toast.LENGTH_SHORT).show()
        activity.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    VitaBridgeAppUpdater.checkForUpdate(appCtx, force = true)
                }
                if (activity.isFinishing || activity.isDestroyed) return@launch
                onFinished?.invoke()
                when (result) {
                    is VitaBridgeAppUpdater.CheckResult.UpdateAvailable -> {
                        showUpdateDialog(activity, result.release, allowSkip = false)
                    }
                    VitaBridgeAppUpdater.CheckResult.UpToDate -> {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.vb_update_up_to_date, BuildConfig.VERSION_NAME),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    is VitaBridgeAppUpdater.CheckResult.NetworkError -> {
                        VitaBridgeDialogs.showConfirm(
                            activity,
                            title = activity.getText(R.string.vb_update_check_title),
                            message = activity.getString(R.string.vb_update_check_failed) + "\n(${result.message})",
                            positiveLabel = activity.getText(R.string.vb_update_action_browser),
                            negativeLabel = activity.getText(android.R.string.cancel),
                        ) {
                            openBrowser(activity, VitaBridgeAppUpdater.RELEASES_WEB_URL)
                        }
                    }
                    VitaBridgeAppUpdater.CheckResult.Skipped -> Unit
                }
            } finally {
                manualCheckInFlight = false
                coord.onManualCheckFinished()
            }
        }
    }

    fun showUpdateDialog(
        activity: AppCompatActivity,
        release: VitaBridgeAppUpdater.UpdateRelease,
        allowSkip: Boolean,
    ): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        if (activeDialogRef?.get()?.isShowing == true) return false
        val dp = { v: Int -> VitaBridgeUiMode.dp(activity, v) }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        if (release.apkSizeBytes > 0L) {
            val sizeStr = formatMegabytes(release.apkSizeBytes)
            val metaText = if (release.sha256Url != null) {
                activity.getString(R.string.vb_update_dialog_meta_size, sizeStr)
            } else {
                activity.getString(R.string.vb_update_dialog_meta_size_only, sizeStr)
            }
            body.addView(TextView(activity).apply {
                text = metaText
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(activity, R.color.vb_teal_ink))
                setPadding(dp(2), 0, dp(2), dp(8))
            })
        }

        val notesText = release.notes.ifBlank { activity.getString(R.string.vb_update_dialog_notes_empty) }
        body.addView(TextView(activity).apply {
            text = notesText
            textSize = 13f
            setTextColor(ContextCompat.getColor(activity, R.color.vb_ink2))
            setBackgroundResource(R.drawable.vb_bg_box_sunk_r12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        })

        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            isVisible = false
            max = 100
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(12)
            }
        }
        val statusLabel = TextView(activity).apply {
            isVisible = false
            textSize = 12f
            setTextColor(ContextCompat.getColor(activity, R.color.vb_ink3))
            setPadding(dp(2), dp(4), dp(2), 0)
        }
        body.addView(progressBar)
        body.addView(statusLabel)

        val secondaryRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        }
        val browserBtn = VitaBridgeButtons.full(
            activity,
            activity.getString(R.string.vb_update_action_browser),
            tone = VitaBridgeButtons.Tone.SECONDARY,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (allowSkip) marginEnd = dp(6)
            }
            setOnClickListener { openBrowser(activity, release.htmlUrl) }
        }
        secondaryRow.addView(browserBtn)

        var dialogRef: AlertDialog? = null
        if (allowSkip) {
            val skipBtn = VitaBridgeButtons.full(
                activity,
                activity.getString(R.string.vb_update_action_skip),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    marginStart = dp(6)
                }
                setOnClickListener {
                    VitaBridgePrefs(activity).skippedUpdateTag = release.tagName
                    dialogRef?.dismiss()
                }
            }
            secondaryRow.addView(skipBtn)
        }
        body.addView(secondaryRow)

        var downloading = false
        var downloadJob: Job? = null
        var readyApkFile: File? = null
        val canDownloadInApp = !release.apkUrl.isNullOrBlank()
        val positiveLabel = activity.getString(
            if (canDownloadInApp) R.string.vb_update_action_now else R.string.vb_update_action_browser,
        )

        fun tryInstall(apkFile: File, positiveBtn: android.widget.Button) {
            when (VitaBridgeAppUpdater.launchApkInstaller(activity, apkFile)) {
                VitaBridgeAppUpdater.InstallLaunchResult.LAUNCHED -> {
                    dialogRef?.dismiss()
                }
                VitaBridgeAppUpdater.InstallLaunchResult.NEEDS_UNKNOWN_SOURCES_PERMISSION -> {
                    positiveBtn.isEnabled = true
                    positiveBtn.alpha = 1f
                    positiveBtn.text = activity.getString(R.string.vb_update_action_install)
                    VitaBridgeDialogs.showConfirm(
                        activity,
                        title = activity.getText(R.string.vb_update_perm_title),
                        message = activity.getText(R.string.vb_update_perm_message),
                        positiveLabel = activity.getText(R.string.vb_update_perm_action),
                    ) {
                        VitaBridgeAppUpdater.openUnknownSourcesSettings(activity)
                    }
                }
                VitaBridgeAppUpdater.InstallLaunchResult.FAILED -> {
                    positiveBtn.isEnabled = true
                    positiveBtn.alpha = 1f
                    positiveBtn.text = activity.getString(R.string.vb_update_action_browser)
                    openBrowser(activity, release.htmlUrl)
                }
            }
        }

        val dialog = try {
            VitaBridgeDialogs.showCustomForm(
                context = activity,
                title = activity.getString(R.string.vb_update_dialog_title),
                subtitle = activity.getString(R.string.vb_update_dialog_subtitle, BuildConfig.VERSION_NAME, release.tagName),
                bodyView = body,
                positiveLabel = positiveLabel,
                negativeLabel = activity.getString(R.string.vb_update_action_later),
            ) { dlg, positiveBtn ->
                if (!canDownloadInApp) {
                    openBrowser(activity, release.htmlUrl)
                    dlg.dismiss()
                    return@showCustomForm
                }
                val alreadyDownloaded = readyApkFile?.takeIf { it.isFile }
                if (alreadyDownloaded != null) {
                    tryInstall(alreadyDownloaded, positiveBtn)
                    return@showCustomForm
                }
                if (downloading) return@showCustomForm
                downloading = true
                positiveBtn.isEnabled = false
                positiveBtn.alpha = VitaBridgeButtons.DISABLED_ALPHA
                progressBar.isVisible = true
                progressBar.isIndeterminate = true
                statusLabel.isVisible = true
                statusLabel.setTextColor(ContextCompat.getColor(activity, R.color.vb_ink3))
                statusLabel.text = activity.getString(R.string.vb_update_downloading_unknown, "0 MB")

                val appCtx = activity.applicationContext
                downloadJob = activity.lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            VitaBridgeAppUpdater.downloadAndVerifyApk(
                                context = appCtx,
                                release = release,
                                onProgress = { read, total ->
                                    activity.runOnUiThread {
                                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                        if (total > 0L) {
                                            val pct = ((read * 100L) / total).toInt().coerceIn(0, 100)
                                            progressBar.isIndeterminate = false
                                            progressBar.progress = pct
                                            statusLabel.text = activity.getString(
                                                R.string.vb_update_downloading,
                                                pct,
                                                formatMegabytes(read),
                                                formatMegabytes(total),
                                            )
                                        } else {
                                            progressBar.isIndeterminate = true
                                            statusLabel.text = activity.getString(
                                                R.string.vb_update_downloading_unknown,
                                                formatMegabytes(read),
                                            )
                                        }
                                    }
                                },
                                onVerifying = {
                                    activity.runOnUiThread {
                                        if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                                        progressBar.isIndeterminate = true
                                        statusLabel.text = activity.getString(R.string.vb_update_verifying)
                                    }
                                },
                            )
                        }
                    }
                    downloading = false
                    if (activity.isFinishing || activity.isDestroyed) return@launch
                    res.onSuccess { file ->
                        readyApkFile = file
                        progressBar.isIndeterminate = false
                        progressBar.progress = 100
                        tryInstall(file, positiveBtn)
                    }.onFailure { err ->
                        if (err is CancellationException) return@onFailure
                        progressBar.isVisible = false
                        statusLabel.isVisible = true
                        statusLabel.setTextColor(ContextCompat.getColor(activity, R.color.vb_coral))
                        statusLabel.text = if (err is VitaBridgeAppUpdater.ChecksumMismatchException) {
                            activity.getString(R.string.vb_update_sha_mismatch)
                        } else {
                            activity.getString(R.string.vb_update_download_failed, err.message ?: err.javaClass.simpleName)
                        }
                        positiveBtn.isEnabled = true
                        positiveBtn.alpha = 1f
                        positiveBtn.text = activity.getString(R.string.vb_update_action_now)
                    }
                }
            }
        } catch (_: WindowManager.BadTokenException) {
            return false
        }
        dialogRef = dialog
        activeDialogRef = WeakReference(dialog)
        lateinit var lifecycleObserver: LifecycleEventObserver
        lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) {
                if (dialog.isShowing) {
                    if (activity.isChangingConfigurations && allowSkip && !downloading) {
                        coordinator?.requeuePendingOnConfigChange(release)
                    }
                    runCatching { dialog.dismiss() }
                }
                activity.lifecycle.removeObserver(lifecycleObserver)
                if (activeDialogRef?.get() === dialog) {
                    activeDialogRef = null
                }
            }
        }
        activity.lifecycle.addObserver(lifecycleObserver)
        dialog.setOnDismissListener {
            activity.lifecycle.removeObserver(lifecycleObserver)
            downloadJob?.cancel()
            if (activeDialogRef?.get() === dialog) {
                activeDialogRef = null
            }
        }
        return true
    }

    private fun openBrowser(context: Context, url: String) {
        val safeUrl = url.takeIf { VitaBridgeAppUpdater.isTrustedUrl(it) } ?: VitaBridgeAppUpdater.RELEASES_WEB_URL
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)))
        }
    }

    private fun formatMegabytes(bytes: Long): String {
        val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f MB", mb)
    }
}
