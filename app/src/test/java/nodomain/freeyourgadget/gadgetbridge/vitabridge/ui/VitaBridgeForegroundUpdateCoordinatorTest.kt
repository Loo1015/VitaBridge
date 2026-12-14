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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeAppUpdater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VitaBridgeForegroundUpdateCoordinatorTest {

    private class FakePrefs(
        override var autoCheckUpdatesEnabled: Boolean = true,
        override var lastUpdateCheckMs: Long = 0L,
        override var skippedUpdateTag: String? = null,
        var includePrereleaseOverride: Boolean? = null,
    ) : VitaBridgeForegroundUpdateCoordinator.PrefsGateway {
        override fun includePrereleaseUpdates(defaultValue: Boolean): Boolean =
            includePrereleaseOverride ?: defaultValue
    }

    private fun release(tag: String, isPrerelease: Boolean = tag.contains('-')): VitaBridgeAppUpdater.UpdateRelease {
        val version = VitaBridgeAppUpdater.AppVersion.parse(tag)!!
        return VitaBridgeAppUpdater.UpdateRelease(
            tagName = tag,
            version = version,
            title = "VitaBridge $tag",
            notes = "Release notes for $tag",
            htmlUrl = "https://github.com/Loo1015/VitaBridge/releases/tag/$tag",
            apkUrl = "https://github.com/Loo1015/VitaBridge/releases/download/$tag/VitaBridge-$tag-release.apk",
            apkName = "VitaBridge-$tag-release.apk",
            apkSizeBytes = 25_000_000L,
            sha256Url = "https://github.com/Loo1015/VitaBridge/releases/download/$tag/VitaBridge-$tag-release.apk.sha256",
            isPrerelease = isPrerelease,
            publishedAt = "2026-12-14T00:00:00Z",
        )
    }

    private fun TestScope.coordinator(
        prefs: FakePrefs,
        wallClockMs: () -> Long,
        monotonicClockMs: () -> Long,
        currentVersion: () -> String = { "0.1.0-beta.4" },
        internetAccessEnabled: () -> Boolean = { true },
        canPresentOnHost: () -> Boolean = { true },
        isHostStarted: () -> Boolean = canPresentOnHost,
        isDialogShowing: () -> Boolean = { false },
        checkUpdate: suspend () -> VitaBridgeAppUpdater.CheckResult,
        showDialog: (VitaBridgeAppUpdater.UpdateRelease) -> Boolean,
    ): VitaBridgeForegroundUpdateCoordinator = VitaBridgeForegroundUpdateCoordinator(
        scope = this,
        ioDispatcher = StandardTestDispatcher(testScheduler),
        wallClockMs = wallClockMs,
        monotonicClockMs = monotonicClockMs,
        currentVersionProvider = currentVersion,
        internetAccessEnabled = internetAccessEnabled,
        prefs = prefs,
        checkUpdate = checkUpdate,
        canPresentOnHost = canPresentOnHost,
        isHostStarted = isHostStarted,
        isDialogShowing = isDialogShowing,
        showDialog = showDialog,
    )

    @Test
    fun residentProcessReChecksAndPromptsAfter24Hours() = runTest {
        val prefs = FakePrefs()
        var wall = 1_700_000_000_000L
        var mono = 10_000L
        var checkCalls = 0
        val shown = mutableListOf<String>()
        val target = release("v0.2.0")

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            checkUpdate = {
                checkCalls++
                prefs.lastUpdateCheckMs = wall
                if (checkCalls == 1) {
                    VitaBridgeAppUpdater.CheckResult.UpToDate
                } else {
                    VitaBridgeAppUpdater.CheckResult.UpdateAvailable(target)
                }
            },
            showDialog = { r ->
                shown += r.tagName
                true
            },
        )

        // Day 1: first check runs and finds no update.
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)
        assertTrue(shown.isEmpty())

        // Day 2 (+24h) in the same kept-alive process: re-checks and prompts.
        wall += VitaBridgeAppUpdater.AUTO_CHECK_INTERVAL_MS
        mono += VitaBridgeAppUpdater.AUTO_CHECK_INTERVAL_MS
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(2, checkCalls)
        assertEquals(listOf("v0.2.0"), shown)
    }

    @Test
    fun repeatedForegroundWithin24HoursSendsSingleRequest() = runTest {
        val prefs = FakePrefs()
        var wall = 1_700_000_000_000L
        var mono = 10_000L
        var checkCalls = 0

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            checkUpdate = {
                checkCalls++
                prefs.lastUpdateCheckMs = wall
                VitaBridgeAppUpdater.CheckResult.UpToDate
            },
            showDialog = { true },
        )

        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)

        // Multiple foreground returns within 24h should not trigger more requests.
        repeat(5) {
            wall += 4L * 60L * 60L * 1000L
            mono += 4L * 60L * 60L * 1000L
            coord.onForeground()
            advanceTimeBy(5_000L)
            runCurrent()
        }
        assertEquals(1, checkCalls)
    }

    @Test
    fun secondForegroundDuringPreDelayReschedulesWithoutDroppingCheck() = runTest {
        val prefs = FakePrefs()
        val wall = 1_700_000_000_000L
        val mono = 10_000L
        var checkCalls = 0
        val shown = mutableListOf<String>()
        val target = release("v0.2.0")

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            checkUpdate = {
                checkCalls++
                prefs.lastUpdateCheckMs = wall
                VitaBridgeAppUpdater.CheckResult.UpdateAvailable(target)
            },
            showDialog = { r ->
                shown += r.tagName
                true
            },
        )

        coord.onForeground()
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(0, checkCalls)

        // Second foreground cancels the old 3s timer and reschedules a fresh 3s timer.
        coord.onForeground()
        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(0, checkCalls)

        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(1, checkCalls)
        assertEquals(listOf("v0.2.0"), shown)
    }

    @Test
    fun backgroundingDuringPreDelaySkipsNetworkRequest() = runTest {
        val prefs = FakePrefs()
        val wall = 1_700_000_000_000L
        val mono = 10_000L
        var hostStarted = true
        var checkCalls = 0

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            canPresentOnHost = { hostStarted },
            isHostStarted = { hostStarted },
            checkUpdate = {
                checkCalls++
                VitaBridgeAppUpdater.CheckResult.UpToDate
            },
            showDialog = { true },
        )

        coord.onForeground()
        advanceTimeBy(1_000L)
        runCurrent()
        hostStarted = false

        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(0, checkCalls)
    }

    @Test
    fun concurrentForegroundDuringInFlightIoDeduplicatesAndPromptsLatestHost() = runTest {
        val prefs = FakePrefs()
        val wall = 1_700_000_000_000L
        val mono = 10_000L
        val deferred = CompletableDeferred<VitaBridgeAppUpdater.CheckResult>()
        var checkCalls = 0
        var activeHost = "host-1"
        val shownOnHosts = mutableListOf<Pair<String, String>>()
        val target = release("v0.2.0")

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            checkUpdate = {
                checkCalls++
                deferred.await()
            },
            showDialog = { r ->
                shownOnHosts += activeHost to r.tagName
                true
            },
        )

        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)

        // Activity recreates / returns to foreground while IO is still in-flight.
        activeHost = "host-2"
        coord.onForeground()
        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(1, checkCalls)

        prefs.lastUpdateCheckMs = wall
        deferred.complete(VitaBridgeAppUpdater.CheckResult.UpdateAvailable(target))
        advanceUntilIdle()

        assertEquals(1, checkCalls)
        assertEquals(listOf("host-2" to "v0.2.0"), shownOnHosts)
    }

    @Test
    fun unfocusedWindowDefersPromptAndConsumesAfter450msWithoutReChecking() = runTest {
        val prefs = FakePrefs()
        val wall = 1_700_000_000_000L
        val mono = 10_000L
        var hasWindowFocus = false
        var checkCalls = 0
        val shown = mutableListOf<String>()
        val target = release("v0.2.0")

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            canPresentOnHost = { hasWindowFocus },
            isHostStarted = { true },
            checkUpdate = {
                checkCalls++
                prefs.lastUpdateCheckMs = wall
                VitaBridgeAppUpdater.CheckResult.UpdateAvailable(target)
            },
            showDialog = { r ->
                shown += r.tagName
                true
            },
        )

        // Host is started (e.g. changelog dialog covers window), so IO completes and stashes pending release.
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)
        assertTrue(shown.isEmpty())

        // Still unfocused on another foreground event -> pending release is preserved, not lost.
        coord.onForeground()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(1, checkCalls)
        assertTrue(shown.isEmpty())

        // Window gains focus -> 450ms later the pending prompt is consumed without another network call.
        hasWindowFocus = true
        coord.onForeground()
        advanceTimeBy(449L)
        runCurrent()
        assertTrue(shown.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf("v0.2.0"), shown)
        assertEquals(1, checkCalls)

        // Subsequent foreground does not re-show the consumed pending release.
        coord.onForeground()
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf("v0.2.0"), shown)
        assertEquals(1, checkCalls)
    }

    @Test
    fun disablingPrereleaseOrAutoCheckClearsPendingBetaPrompt() = runTest {
        val betaRelease = release("v0.2.0-beta.1", isPrerelease = true)

        // Case 1: disabling prerelease channel clears pending Beta release.
        val betaPrefs = FakePrefs(includePrereleaseOverride = true)
        var hasFocus = false
        val betaShown = mutableListOf<String>()
        val betaCoord = coordinator(
            prefs = betaPrefs,
            wallClockMs = { 1_700_000_000_000L },
            monotonicClockMs = { 10_000L },
            canPresentOnHost = { hasFocus },
            isHostStarted = { true },
            checkUpdate = {
                betaPrefs.lastUpdateCheckMs = 1_700_000_000_000L
                VitaBridgeAppUpdater.CheckResult.UpdateAvailable(betaRelease)
            },
            showDialog = { r ->
                betaShown += r.tagName
                true
            },
        )
        betaCoord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertTrue(betaShown.isEmpty())

        betaPrefs.includePrereleaseOverride = false
        betaCoord.onUpdatePreferencesChanged()
        hasFocus = true
        betaCoord.onForeground()
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(betaShown.isEmpty())

        // Case 2: disabling auto-check clears pending release.
        val autoPrefs = FakePrefs(autoCheckUpdatesEnabled = true, includePrereleaseOverride = true)
        var autoFocus = false
        val autoShown = mutableListOf<String>()
        val autoCoord = coordinator(
            prefs = autoPrefs,
            wallClockMs = { 1_700_000_000_000L },
            monotonicClockMs = { 10_000L },
            canPresentOnHost = { autoFocus },
            isHostStarted = { true },
            checkUpdate = {
                autoPrefs.lastUpdateCheckMs = 1_700_000_000_000L
                VitaBridgeAppUpdater.CheckResult.UpdateAvailable(betaRelease)
            },
            showDialog = { r ->
                autoShown += r.tagName
                true
            },
        )
        autoCoord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertTrue(autoShown.isEmpty())

        autoPrefs.autoCheckUpdatesEnabled = false
        autoCoord.onUpdatePreferencesChanged()
        autoFocus = true
        autoCoord.onForeground()
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(autoShown.isEmpty())
    }

    @Test
    fun manualCheckDuringInFlightAutoCheckInvalidatesResultAndPendingWriteback() = runTest {
        val prefs = FakePrefs()
        val wall = 1_700_000_000_000L
        val mono = 10_000L
        val deferred = CompletableDeferred<VitaBridgeAppUpdater.CheckResult>()
        var canPresent = false
        var checkCalls = 0
        val shown = mutableListOf<String>()
        val target = release("v0.2.0")

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            canPresentOnHost = { canPresent },
            isHostStarted = { true },
            checkUpdate = {
                checkCalls++
                deferred.await()
            },
            showDialog = { r ->
                shown += r.tagName
                true
            },
        )

        // Start in-flight auto check.
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)

        // User triggers a manual check in AboutActivity while auto check is still in flight.
        coord.onManualCheckStarted()
        prefs.lastUpdateCheckMs = wall
        coord.onManualCheckFinished()

        // Old auto check finishes later (even when unfocused, it must not write pendingAutoPromptRelease).
        deferred.complete(VitaBridgeAppUpdater.CheckResult.UpdateAvailable(target))
        advanceUntilIdle()
        assertTrue(shown.isEmpty())

        // Returning to focused foreground must not show any stale pending release.
        canPresent = true
        coord.onForeground()
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(shown.isEmpty())
        assertEquals(1, checkCalls)
    }

    @Test
    fun skippedUpdateTagSuppressesAutoPrompt() = runTest {
        val prefs = FakePrefs(skippedUpdateTag = "v0.2.0")
        val wall = 1_700_000_000_000L
        val mono = 10_000L
        val shown = mutableListOf<String>()

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            checkUpdate = {
                prefs.lastUpdateCheckMs = wall
                VitaBridgeAppUpdater.CheckResult.UpdateAvailable(release("v0.2.0"))
            },
            showDialog = { r ->
                shown += r.tagName
                true
            },
        )

        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertTrue(shown.isEmpty())

        // Also ensure nothing was stashed as pending.
        coord.onForeground()
        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(shown.isEmpty())
    }

    @Test
    fun networkFailureUses15MinuteMonotonicBackoffAndClearsOnSuccess() = runTest {
        val prefs = FakePrefs()
        var wall = 1_700_000_000_000L
        var mono = 10_000L
        var checkCalls = 0
        var nextResult: VitaBridgeAppUpdater.CheckResult = VitaBridgeAppUpdater.CheckResult.NetworkError("timeout")

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            checkUpdate = {
                checkCalls++
                val res = nextResult
                if (res !is VitaBridgeAppUpdater.CheckResult.NetworkError) {
                    prefs.lastUpdateCheckMs = wall
                }
                res
            },
            showDialog = { true },
        )

        // First attempt fails -> records failure monotonic timestamp.
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)

        // 14m59s later (even if wall clock rolls backwards) -> still backed off by monotonic clock.
        mono += VitaBridgeForegroundUpdateCoordinator.DEFAULT_FAILURE_BACKOFF_MS - 1L
        wall -= 60_000L
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)

        // Full 15 minutes elapsed -> retries and succeeds, clearing backoff.
        mono += 1L
        nextResult = VitaBridgeAppUpdater.CheckResult.UpToDate
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(2, checkCalls)

        // After success cleared backoff, a new eligible check (e.g. +24h wall clock without +15m mono) runs immediately.
        wall += VitaBridgeAppUpdater.AUTO_CHECK_INTERVAL_MS
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(3, checkCalls)
    }

    @Test
    fun configChangeRequeueReshowsPendingPromptOnNextForegroundWithoutNetworkCall() = runTest {
        val prefs = FakePrefs()
        val wall = 1_700_000_000_000L
        val mono = 10_000L
        var checkCalls = 0
        val shown = mutableListOf<String>()
        val target = release("v0.2.0")

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            checkUpdate = {
                checkCalls++
                prefs.lastUpdateCheckMs = wall
                VitaBridgeAppUpdater.CheckResult.UpdateAvailable(target)
            },
            showDialog = { r ->
                shown += r.tagName
                true
            },
        )

        // Initial foreground check displays dialog.
        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)
        assertEquals(listOf("v0.2.0"), shown)

        // Activity rotates: dialog dismisses in ON_DESTROY and requeues the release.
        coord.requeuePendingOnConfigChange(target)

        // Recreated Activity calls onForeground -> prompts again after 450ms without another network request.
        coord.onForeground()
        advanceTimeBy(450L)
        runCurrent()
        assertEquals(1, checkCalls)
        assertEquals(listOf("v0.2.0", "v0.2.0"), shown)
    }

    @Test
    fun failedDialogShowPreservesPendingReleaseForNextForeground() = runTest {
        val prefs = FakePrefs()
        val wall = 1_700_000_000_000L
        val mono = 10_000L
        var checkCalls = 0
        var allowShow = false
        val shown = mutableListOf<String>()
        val target = release("v0.2.0")

        val coord = coordinator(
            prefs = prefs,
            wallClockMs = { wall },
            monotonicClockMs = { mono },
            checkUpdate = {
                checkCalls++
                prefs.lastUpdateCheckMs = wall
                VitaBridgeAppUpdater.CheckResult.UpdateAvailable(target)
            },
            showDialog = { r ->
                if (!allowShow) {
                    false
                } else {
                    shown += r.tagName
                    true
                }
            },
        )

        coord.onForeground()
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, checkCalls)
        assertTrue(shown.isEmpty())

        // Still fails to show on second attempt -> keeps pending release.
        coord.onForeground()
        advanceTimeBy(450L)
        runCurrent()
        assertTrue(shown.isEmpty())

        // Succeeds on third attempt -> consumes pending release without re-checking network.
        allowShow = true
        coord.onForeground()
        advanceTimeBy(450L)
        runCurrent()
        assertEquals(listOf("v0.2.0"), shown)
        assertEquals(1, checkCalls)
    }
}
