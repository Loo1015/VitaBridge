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

import android.os.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeAppUpdater

/**
 * Pure foreground update-check coordinator decoupled from Android Activity instances.
 *
 * All state mutations are serialized on [scope]'s main-thread dispatcher:
 * - [pendingScheduleJob] holds only pre-check (3s) or pending-prompt (450ms) delays and can be
 *   safely cancelled and rescheduled on repeated [onForeground] calls without disturbing IO.
 * - [inFlightCheckJob] is the single source of truth for concurrent network-check exclusion.
 * - [promptGeneration] invalidates stale in-flight auto-check UI results whenever update
 *   preferences change or a manual check runs.
 */
internal class VitaBridgeForegroundUpdateCoordinator(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
    private val monotonicClockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val currentVersionProvider: () -> String = { BuildConfig.VERSION_NAME },
    private val internetAccessEnabled: () -> Boolean = { BuildConfig.INTERNET_ACCESS },
    private val autoCheckDelayMs: Long = DEFAULT_AUTO_CHECK_DELAY_MS,
    private val pendingPromptDelayMs: Long = DEFAULT_PENDING_PROMPT_DELAY_MS,
    private val failureBackoffMs: Long = DEFAULT_FAILURE_BACKOFF_MS,
    private val prefs: PrefsGateway,
    private val checkUpdate: suspend () -> VitaBridgeAppUpdater.CheckResult,
    private val canPresentOnHost: () -> Boolean,
    private val isHostStarted: () -> Boolean = canPresentOnHost,
    private val isDialogShowing: () -> Boolean,
    private val showDialog: (VitaBridgeAppUpdater.UpdateRelease) -> Boolean,
) {

    interface PrefsGateway {
        val autoCheckUpdatesEnabled: Boolean
        val lastUpdateCheckMs: Long
        val skippedUpdateTag: String?
        fun includePrereleaseUpdates(defaultValue: Boolean): Boolean
    }

    private var pendingScheduleJob: Job? = null
    private var inFlightCheckJob: Job? = null
    private var promptGeneration: Long = 0L
    private var pendingAutoPromptRelease: VitaBridgeAppUpdater.UpdateRelease? = null
    private var lastFailureMonoMs: Long? = null

    fun onForeground() {
        if (!internetAccessEnabled() || isDialogShowing()) return

        val pending = pendingAutoPromptRelease
        if (pending != null) {
            if (!isReleaseEligibleForAutoPrompt(pending)) {
                pendingAutoPromptRelease = null
            } else {
                schedulePendingPrompt()
                return
            }
        }

        if (inFlightCheckJob?.isActive == true) return

        if (!canStartAutoCheck()) {
            pendingScheduleJob?.cancel()
            pendingScheduleJob = null
            return
        }

        scheduleAutoCheck()
    }

    fun onUpdatePreferencesChanged() {
        invalidatePendingAndBumpGeneration()
    }

    fun onManualCheckStarted() {
        invalidatePendingAndBumpGeneration()
    }

    fun onManualCheckFinished() {
        invalidatePendingAndBumpGeneration()
    }

    fun requeuePendingOnConfigChange(release: VitaBridgeAppUpdater.UpdateRelease) {
        if (isReleaseEligibleForAutoPrompt(release)) {
            pendingAutoPromptRelease = release
        }
    }

    internal fun isReleaseEligibleForAutoPrompt(release: VitaBridgeAppUpdater.UpdateRelease): Boolean {
        if (!prefs.autoCheckUpdatesEnabled) return false
        val currentVersionName = currentVersionProvider()
        val current = VitaBridgeAppUpdater.AppVersion.parse(currentVersionName) ?: return false
        if (release.version <= current) return false
        if (prefs.skippedUpdateTag == release.tagName) return false
        val isPrerelease = release.isPrerelease || release.version.isPrerelease
        if (isPrerelease &&
            !prefs.includePrereleaseUpdates(VitaBridgeAppUpdater.defaultIncludePrerelease(currentVersionName))
        ) {
            return false
        }
        return true
    }

    private fun invalidatePendingAndBumpGeneration() {
        promptGeneration++
        pendingAutoPromptRelease = null
        pendingScheduleJob?.cancel()
        pendingScheduleJob = null
    }

    private fun schedulePendingPrompt() {
        pendingScheduleJob?.cancel()
        val capturedGen = promptGeneration
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                delay(pendingPromptDelayMs)
                if (!internetAccessEnabled()) return@launch
                if (promptGeneration != capturedGen) return@launch
                val release = pendingAutoPromptRelease ?: return@launch
                if (!isReleaseEligibleForAutoPrompt(release)) {
                    pendingAutoPromptRelease = null
                    return@launch
                }
                if (!canPresentOnHost() || isDialogShowing()) return@launch
                pendingAutoPromptRelease = null
                if (!showDialog(release)) {
                    if (promptGeneration == capturedGen &&
                        pendingAutoPromptRelease == null &&
                        isReleaseEligibleForAutoPrompt(release)
                    ) {
                        pendingAutoPromptRelease = release
                    }
                }
            } finally {
                if (pendingScheduleJob === coroutineContext[Job]) {
                    pendingScheduleJob = null
                }
            }
        }
        pendingScheduleJob = job
        job.start()
    }

    private fun scheduleAutoCheck() {
        pendingScheduleJob?.cancel()
        val capturedGen = promptGeneration
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var launchedInFlight = false
            try {
                delay(autoCheckDelayMs)
                if (!internetAccessEnabled()) return@launch
                if (promptGeneration != capturedGen) return@launch
                if (!isHostStarted() || isDialogShowing()) return@launch
                if (inFlightCheckJob?.isActive == true) return@launch
                if (pendingAutoPromptRelease != null) return@launch
                if (!canStartAutoCheck()) return@launch
                if (pendingScheduleJob === coroutineContext[Job]) {
                    pendingScheduleJob = null
                }
                launchedInFlight = true
                startInFlightCheck()
            } finally {
                if (!launchedInFlight && pendingScheduleJob === coroutineContext[Job]) {
                    pendingScheduleJob = null
                }
            }
        }
        pendingScheduleJob = job
        job.start()
    }

    private fun startInFlightCheck() {
        val capturedGen = promptGeneration
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val result = withContext(ioDispatcher) {
                    checkUpdate()
                }
                handleCheckResult(result, capturedGen)
            } finally {
                if (inFlightCheckJob === coroutineContext[Job]) {
                    inFlightCheckJob = null
                }
            }
        }
        inFlightCheckJob = job
        job.start()
    }

    private fun handleCheckResult(
        result: VitaBridgeAppUpdater.CheckResult,
        capturedGeneration: Long,
    ) {
        when (result) {
            is VitaBridgeAppUpdater.CheckResult.NetworkError -> {
                lastFailureMonoMs = monotonicClockMs()
            }
            VitaBridgeAppUpdater.CheckResult.UpToDate -> {
                lastFailureMonoMs = null
            }
            is VitaBridgeAppUpdater.CheckResult.UpdateAvailable -> {
                lastFailureMonoMs = null
                if (promptGeneration != capturedGeneration) return
                if (!isReleaseEligibleForAutoPrompt(result.release)) return
                if (canPresentOnHost() && !isDialogShowing()) {
                    if (!showDialog(result.release)) {
                        pendingAutoPromptRelease = result.release
                    }
                } else {
                    pendingAutoPromptRelease = result.release
                }
            }
            VitaBridgeAppUpdater.CheckResult.Skipped -> Unit
        }
    }

    private fun canStartAutoCheck(): Boolean {
        if (!VitaBridgeAppUpdater.shouldRunAutoCheck(
                autoEnabled = prefs.autoCheckUpdatesEnabled,
                lastCheckMs = prefs.lastUpdateCheckMs,
                nowMs = wallClockMs(),
            )
        ) {
            return false
        }
        return !isInFailureBackoff(monotonicClockMs())
    }

    private fun isInFailureBackoff(monoNow: Long): Boolean {
        val failedAt = lastFailureMonoMs ?: return false
        if (monoNow < failedAt) return false
        return monoNow - failedAt < failureBackoffMs
    }

    companion object {
        const val DEFAULT_AUTO_CHECK_DELAY_MS = 3_000L
        const val DEFAULT_PENDING_PROMPT_DELAY_MS = 450L
        const val DEFAULT_FAILURE_BACKOFF_MS = 15L * 60L * 1000L
    }
}
