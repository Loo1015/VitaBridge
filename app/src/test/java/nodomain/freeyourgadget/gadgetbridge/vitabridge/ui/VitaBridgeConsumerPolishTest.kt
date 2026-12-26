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

import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLiveHeartRateController.HrStats
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLiveHeartRateController.LiveHrState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import java.time.LocalDate
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Pure-JVM regression tests for Track 1 (v0.2.5) D1 consumer UX polish:
 * cloud status lamp visibility, Today live-HR flicker guard, 14-day numeric baseline deltas,
 * Devices render coalescer & collapsible rules, Settings Cloud & Membership policy,
 * layout clipChildren/design-system invariants, and EN/ZH string parity.
 */
class VitaBridgeConsumerPolishTest {

    private val repoRoot: File = locateRepoRoot()
    private val hanRegex = Regex("""\p{IsHan}""")
    private val formatSpecRegex = Regex("""%(?:(\d+)\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?([sdfboxXeEgGaAcChH])""")
    private val positionalPrefixRegex = Regex("""^%\d+\$.*""")

    // ---- 1. Cloud status lamp rules -----------------------------------------------------------

    @Test
    fun resolveTodayBridgeRecognizesCloudOnlyActive() {
        assertEquals(
            LampDecision(LampState.OK, LampLabel.SYNC_OK),
            VitaBridgeStatusLampRules.resolveTodayBridge(
                hasDevices = true,
                webhookActive = false,
                safActive = false,
                warnCount = 0,
                hasUnconfiguredEnabledOutlet = false,
                cloudActive = true,
            ),
        )
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.OUTLETS_OFF),
            VitaBridgeStatusLampRules.resolveTodayBridge(
                hasDevices = true,
                webhookActive = false,
                safActive = false,
                warnCount = 0,
                hasUnconfiguredEnabledOutlet = false,
                cloudActive = false,
            ),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.ATTENTION, count = 1),
            VitaBridgeStatusLampRules.resolveTodayBridge(
                hasDevices = true,
                webhookActive = false,
                safActive = false,
                warnCount = 1,
                hasUnconfiguredEnabledOutlet = false,
                cloudActive = true,
            ),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.UNCONFIGURED),
            VitaBridgeStatusLampRules.resolveTodayBridge(
                hasDevices = true,
                webhookActive = false,
                safActive = false,
                warnCount = 0,
                hasUnconfiguredEnabledOutlet = true,
                cloudActive = true,
            ),
        )
    }

    @Test
    fun resolveOutletsSummaryRecognizesCloudStates() {
        assertEquals(
            LampDecision(LampState.OK, LampLabel.ENABLED),
            VitaBridgeStatusLampRules.resolveOutletsSummary(
                webhookEnabled = false,
                webhookConfigured = false,
                safEnabled = false,
                safConfigured = false,
                actionNeededCount = 0,
                cloudEnabled = true,
                cloudConfigured = true,
            ),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.UNCONFIGURED),
            VitaBridgeStatusLampRules.resolveOutletsSummary(
                webhookEnabled = false,
                webhookConfigured = false,
                safEnabled = false,
                safConfigured = false,
                actionNeededCount = 0,
                cloudEnabled = true,
                cloudConfigured = false,
            ),
        )
        assertEquals(
            LampDecision(LampState.OFF, LampLabel.DISABLED),
            VitaBridgeStatusLampRules.resolveOutletsSummary(
                webhookEnabled = false,
                webhookConfigured = false,
                safEnabled = false,
                safConfigured = false,
                actionNeededCount = 0,
                cloudEnabled = false,
                cloudConfigured = true,
            ),
        )
        assertEquals(
            LampDecision(LampState.WARN, LampLabel.WARNING, count = 2),
            VitaBridgeStatusLampRules.resolveOutletsSummary(
                webhookEnabled = false,
                webhookConfigured = false,
                safEnabled = false,
                safConfigured = false,
                actionNeededCount = 2,
                cloudEnabled = true,
                cloudConfigured = true,
            ),
        )
    }

    // ---- 2. Today live-HR flicker guard -------------------------------------------------------

    @Test
    fun todayDeviceChangedGuardOnlyRebuildsWhenLiveHrIsActiveOnToday() {
        val today = LocalDate.of(2026, 12, 26)
        val yesterday = today.minusDays(1)
        val stats = HrStats(currentBpm = 72, minBpm = 70, maxBpm = 74, avgBpm = 72, sampleCount = 1)

        assertFalse(shouldRebuildTodayCardsOnDeviceChanged(today, today, LiveHrState.IDLE()))
        assertFalse(shouldRebuildTodayCardsOnDeviceChanged(today, today, LiveHrState.UNSUPPORTED))
        assertFalse(shouldRebuildTodayCardsOnDeviceChanged(today, today, LiveHrState.DISCONNECTED()))
        assertFalse(shouldRebuildTodayCardsOnDeviceChanged(today, today, LiveHrState.TIMED_OUT()))
        assertFalse(shouldRebuildTodayCardsOnDeviceChanged(today, today, LiveHrState.ONE_SHOT_DONE(stats)))

        assertTrue(shouldRebuildTodayCardsOnDeviceChanged(today, today, LiveHrState.CONNECTING(1000L)))
        assertTrue(shouldRebuildTodayCardsOnDeviceChanged(today, today, LiveHrState.STREAMING(1000L, 1000L, stats)))
        assertTrue(shouldRebuildTodayCardsOnDeviceChanged(today, today, LiveHrState.DEVICE_MANAGED(stats)))

        assertFalse(shouldRebuildTodayCardsOnDeviceChanged(yesterday, today, LiveHrState.STREAMING(1000L, 1000L, stats)))
        assertFalse(shouldRebuildTodayCardsOnDeviceChanged(yesterday, today, LiveHrState.CONNECTING(1000L)))
    }

    // ---- 3. Today 14-day numeric baseline delta calculator ------------------------------------

    @Test
    fun baseline14dCalculatorHandlesInsufficientDataAndNumericOnlyFormatting() {
        val insufficient = VitaBridgeBaselineDeltaCalculator.compute(
            currentSleepMin = 440,
            baselineSleepMin = listOf(420, 410),
            currentRhr = 58,
            baselineRhr = listOf(60),
            currentHrv = 50,
            baselineHrv = emptyList(),
        )
        assertTrue(insufficient.isEmpty)
        assertNull(VitaBridgeBaselineDeltaCalculator.formatStripText(insufficient))

        val deltas = VitaBridgeBaselineDeltaCalculator.compute(
            currentSleepMin = 444,
            baselineSleepMin = listOf(420, 420, 420),
            currentRhr = 58,
            baselineRhr = listOf(60, 60, 60),
            currentHrv = 55,
            baselineHrv = listOf(50, 50, 50),
        )
        assertEquals(24, deltas.sleepDeltaMinutes)
        assertEquals(-2, deltas.rhrDeltaBpm)
        assertEquals(5, deltas.hrvDeltaMs)

        val stripText = VitaBridgeBaselineDeltaCalculator.formatStripText(deltas)
        assertEquals("Sleep +24m · RHR -2 · HRV +5 ms", stripText)
        assertNotNull(stripText)
        assertTrue(VitaBridgeTodayLayoutEngine.isNumericOnlyLamp(stripText!!))
        val forbiddenEnglishWords = listOf("good", "normal", "optimal", "poor", "high", "low", "great", "bad")
        val lower = stripText.lowercase()
        assertTrue(forbiddenEnglishWords.none { Regex("""\b$it\b""").containsMatchIn(lower) })

        assertEquals("+1h15m", VitaBridgeBaselineDeltaCalculator.formatSignedMinutes(75))
        assertEquals("-1h", VitaBridgeBaselineDeltaCalculator.formatSignedMinutes(-60))
        assertEquals("0m", VitaBridgeBaselineDeltaCalculator.formatSignedMinutes(0))
        assertEquals("0", VitaBridgeBaselineDeltaCalculator.formatSignedInt(0))

        val partial = VitaBridgeBaselineDeltaCalculator.compute(
            currentSleepMin = 0,
            baselineSleepMin = listOf(400, 410, 420),
            currentRhr = 61,
            baselineRhr = listOf(60, 60, 60),
            currentHrv = null,
            baselineHrv = listOf(45, 46, 47),
        )
        assertNull(partial.sleepDeltaMinutes)
        assertEquals(1, partial.rhrDeltaBpm)
        assertNull(partial.hrvDeltaMs)
        assertEquals("RHR +1", VitaBridgeBaselineDeltaCalculator.formatStripText(partial))
    }

    // ---- 4. Devices broadcast coalescer & collapsible rules -----------------------------------

    @Test
    fun devicesRenderCoalescerDebouncesBurstsAndSupportsClearAndFlush() {
        var nowScheduledDelay = -1L
        val queued = mutableListOf<Runnable>()
        val cancelled = mutableListOf<Runnable>()
        var renderCount = 0

        val coalescer = DevicesRenderCoalescer(
            delayMs = DevicesRenderCoalescer.DEFAULT_DEBOUNCE_MS,
            schedule = { delay, task ->
                nowScheduledDelay = delay
                queued += task
            },
            cancel = { task ->
                cancelled += task
                queued.remove(task)
            },
            onRender = { renderCount++ },
        )

        coalescer.requestRender()
        coalescer.requestRender()
        coalescer.requestRender()
        assertEquals(150L, nowScheduledDelay)
        assertEquals(1, queued.size)
        assertEquals(2, cancelled.size)
        assertEquals(0, renderCount)

        queued.removeAt(0).run()
        assertEquals(1, renderCount)

        coalescer.requestRender()
        assertEquals(1, queued.size)
        coalescer.clear()
        assertEquals(0, queued.size)
        assertEquals(1, renderCount)

        coalescer.requestRender()
        coalescer.flushNow()
        assertEquals(0, queued.size)
        assertEquals(2, renderCount)
    }

    @Test
    fun devicesPipelineAndDevOutletsCollapseRulesMatchSpec() {
        assertFalse(resolvePipelineExpanded(userOverride = null, hasWarning = false, hasUnconfigured = false))
        assertTrue(resolvePipelineExpanded(userOverride = null, hasWarning = true, hasUnconfigured = false))
        assertTrue(resolvePipelineExpanded(userOverride = null, hasWarning = false, hasUnconfigured = true))
        assertTrue(resolvePipelineExpanded(userOverride = true, hasWarning = false, hasUnconfigured = false))
        assertFalse(resolvePipelineExpanded(userOverride = false, hasWarning = true, hasUnconfigured = true))

        assertFalse(shouldExpandDevOutlets(userOverride = null, safHasError = false, webhookHasError = false))
        assertTrue(shouldExpandDevOutlets(userOverride = null, safHasError = true, webhookHasError = false))
        assertTrue(shouldExpandDevOutlets(userOverride = null, safHasError = false, webhookHasError = true))
        assertTrue(shouldExpandDevOutlets(userOverride = true, safHasError = false, webhookHasError = false))
        assertFalse(shouldExpandDevOutlets(userOverride = false, safHasError = true, webhookHasError = true))
    }

    // ---- 5. Settings Cloud & Membership policy ------------------------------------------------

    @Test
    fun cloudMembershipCardPolicyHidesOfflineAndSelfHostedAndMapsManagedTiers() {
        val P = VitaBridgeCloudMembershipCardPolicy

        assertFalse(P.shouldProbe(internetAccessEnabled = false, hasCloudSession = true, cloudEnabled = true, isCustomServer = true))
        assertFalse(P.shouldProbe(internetAccessEnabled = true, hasCloudSession = false, cloudEnabled = false, isCustomServer = false))
        assertTrue(P.shouldProbe(internetAccessEnabled = true, hasCloudSession = true, cloudEnabled = false, isCustomServer = false))
        assertTrue(P.shouldProbe(internetAccessEnabled = true, hasCloudSession = false, cloudEnabled = true, isCustomServer = false))
        assertTrue(P.shouldProbe(internetAccessEnabled = true, hasCloudSession = false, cloudEnabled = false, isCustomServer = true))

        val selfHosted = P.parseCapabilitiesJson("""{"billing_mode":"none","entitlement":{"tier":"self_hosted","limits":{"retention_days":30}}}""")
        assertNotNull(selfHosted)
        assertEquals("none", selfHosted!!.billingMode)
        assertFalse(P.resolve(true, true, true, false, selfHosted).visible)
        assertFalse(P.resolve(true, true, true, false, null).visible)

        val managedNoAuth = P.parseCapabilitiesJson("""{"billing_mode":"managed","trial_days":14}""")
        assertNotNull(managedNoAuth)
        val signedOutDecision = P.resolve(true, false, false, true, managedNoAuth)
        assertEquals(CloudMembershipCardState.SIGNED_OUT_MANAGED, signedOutDecision.state)
        assertEquals(LampState.OFF, signedOutDecision.lampState)
        assertEquals(14, signedOutDecision.trialDays)

        val managedPro = P.parseCapabilitiesJson(
            """{"billing_mode":"managed","trial_days":14,"entitlement":{"tier":"pro","plan_code":"pro_yearly","period_ends_at":"2027-06-01T00:00:00Z","limits":{"retention_days":90}}}""",
        )
        val proDecision = P.resolve(true, true, true, false, managedPro)
        assertEquals(CloudMembershipCardState.PRO, proDecision.state)
        assertEquals(LampState.OK, proDecision.lampState)
        assertEquals("2027-06-01", proDecision.endDateIso)
        assertEquals(90, proDecision.retentionDays)

        val trialingDecision = P.resolve(
            true, true, true, false,
            CloudMembershipCapability("managed", trialDays = 14, tier = "trialing", trialEndsAt = "2027-01-09T12:00:00Z", retentionDays = 30),
        )
        assertEquals(CloudMembershipCardState.TRIALING, trialingDecision.state)
        assertEquals(LampState.ACTIVE, trialingDecision.lampState)
        assertEquals("2027-01-09", trialingDecision.endDateIso)

        val graceDecision = P.resolve(
            true, true, true, false,
            CloudMembershipCapability("managed", tier = "grace", graceEndsAt = "2027-01-05T00:00:00Z"),
        )
        assertEquals(CloudMembershipCardState.GRACE, graceDecision.state)
        assertEquals(LampState.WARN, graceDecision.lampState)

        val expiredDecision = P.resolve(
            true, true, false, false,
            CloudMembershipCapability("managed", tier = "expired"),
        )
        assertEquals(CloudMembershipCardState.EXPIRED, expiredDecision.state)
        assertEquals(LampState.WARN, expiredDecision.lampState)

        val watchfacePassCap = P.parseCapabilitiesJson(
            """{"billing_mode":"managed","entitlement":{"tier":"expired","period_ends_at":"2027-08-15T00:00:00Z","limits":{"retention_days":30},"features":{"watchface_pro_pass":true}}}""",
        )
        assertNotNull(watchfacePassCap)
        assertTrue(watchfacePassCap!!.watchfaceProPass)
        val watchfacePassDecision = P.resolve(true, true, false, false, watchfacePassCap)
        assertEquals(CloudMembershipCardState.WATCHFACE_PASS, watchfacePassDecision.state)
        assertEquals(LampState.OK, watchfacePassDecision.lampState)
        assertEquals("2027-08-15", watchfacePassDecision.endDateIso)

        // P1-9: degraded entitlement=null responses for signed-in managed accounts must not be cached.
        assertFalse(P.shouldCacheCapability(hasCloudSession = true, CloudMembershipCapability("managed", tier = null)))
        assertTrue(P.shouldCacheCapability(hasCloudSession = true, CloudMembershipCapability("managed", tier = "pro")))
        assertTrue(P.shouldCacheCapability(hasCloudSession = false, CloudMembershipCapability("managed", tier = null)))
        assertTrue(P.shouldCacheCapability(hasCloudSession = true, CloudMembershipCapability("none", tier = null)))
        VitaBridgeSettingsTabFragment.invalidateCapabilityCache()
    }

    // ---- 6. Layout XML structural, clipChildren, and Design System cap invariants -------------

    @Test
    fun fragmentLayoutsEnforceHardwareFirstSwipeRefreshCloudSlotAndClippingInvariants() {
        val layouts = mapOf(
            "fragment_vb_devices.xml" to File(repoRoot, "app/src/main/res/layout/fragment_vb_devices.xml"),
            "fragment_vb_today.xml" to File(repoRoot, "app/src/main/res/layout/fragment_vb_today.xml"),
            "fragment_vb_settings.xml" to File(repoRoot, "app/src/main/res/layout/fragment_vb_settings.xml"),
        )
        val expectedChevCaps = mapOf(
            "fragment_vb_devices.xml" to 0,
            "fragment_vb_today.xml" to 3,
            "fragment_vb_settings.xml" to 1,
        )
        val expectedRoundCaps = mapOf(
            "fragment_vb_devices.xml" to 1,
            "fragment_vb_today.xml" to 2,
            "fragment_vb_settings.xml" to 0,
        )

        for ((name, file) in layouts) {
            val raw = file.readText()
            assertFalse("$name must not contain CJK characters", hanRegex.containsMatchIn(raw))
            val doc = parseXml(file)
            assertNoClipChildrenFalseOnBoundaries(name, doc.documentElement)
            assertEquals(
                "$name ic_vb_chev cap mismatch",
                expectedChevCaps.getValue(name),
                Regex(Regex.escape("@drawable/ic_vb_chev")).findAll(raw).count(),
            )
            assertEquals(
                "$name vb_bg_round_btn cap mismatch",
                expectedRoundCaps.getValue(name),
                Regex(Regex.escape("@drawable/vb_bg_round_btn")).findAll(raw).count(),
            )
        }

        // Devices: hardware card before pipeline card; Cloud & HC outside dev group; JSONL & Webhook collapsed inside dev group.
        val devicesDoc = parseXml(layouts.getValue("fragment_vb_devices.xml"))
        val devicesRaw = layouts.getValue("fragment_vb_devices.xml").readText()
        assertTrue(
            "vb_devices_card must appear before vb_pipeline_card",
            devicesRaw.indexOf("vb_devices_card") < devicesRaw.indexOf("vb_pipeline_card"),
        )
        val devGroup = findById(devicesDoc.documentElement, "vb_outlet_dev_group")
        assertNotNull("Missing vb_outlet_dev_group", devGroup)
        assertEquals("gone", devGroup!!.getAttributeNS(ANDROID_NS, "visibility"))
        assertNotNull(findById(devGroup, "vb_outlet_jsonl_section"))
        assertNotNull(findById(devGroup, "vb_outlet_webhook_section"))
        assertNull(findById(devGroup, "vb_outlet_cloud_section"))
        assertNull(findById(devGroup, "vb_outlet_hc_section"))

        // Today: SwipeRefreshLayout wraps NestedScrollView; baseline strip between week bar and cards container.
        val todayDoc = parseXml(layouts.getValue("fragment_vb_today.xml"))
        val swipe = findById(todayDoc.documentElement, "vb_today_swipe_refresh")
        assertNotNull("Missing vb_today_swipe_refresh", swipe)
        assertTrue(swipe!!.tagName.endsWith("SwipeRefreshLayout"))
        assertNotNull("vb_today_scroll must live inside SwipeRefreshLayout", findById(swipe, "vb_today_scroll"))
        val todayRaw = layouts.getValue("fragment_vb_today.xml").readText()
        assertTrue(todayRaw.indexOf("vb_today_week_bar") < todayRaw.indexOf("vb_today_baseline_strip"))
        assertTrue(todayRaw.indexOf("vb_today_baseline_strip") < todayRaw.indexOf("vb_today_cards_container"))

        // Settings: cloud card slot between profile card and sections container, hidden by default.
        val settingsDoc = parseXml(layouts.getValue("fragment_vb_settings.xml"))
        val cloudSlot = findById(settingsDoc.documentElement, "vb_settings_cloud_card_slot")
        assertNotNull("Missing vb_settings_cloud_card_slot", cloudSlot)
        assertEquals("gone", cloudSlot!!.getAttributeNS(ANDROID_NS, "visibility"))
        val settingsRaw = layouts.getValue("fragment_vb_settings.xml").readText()
        assertTrue(settingsRaw.indexOf("vb_settings_profile_card") < settingsRaw.indexOf("vb_settings_cloud_card_slot"))
        assertTrue(settingsRaw.indexOf("vb_settings_cloud_card_slot") < settingsRaw.indexOf("vb_settings_sections"))
    }

    // ---- 7. Bilingual string parity -----------------------------------------------------------

    @Test
    fun uxPolishStringsHaveExactParityZeroEnCjkEscapedQuotesAndPositionalSpecifiers() {
        val enFile = File(repoRoot, "app/src/main/res/values/vitabridge_strings_ux_polish.xml")
        val zhFile = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings_ux_polish.xml")
        assertTrue("Missing $enFile", enFile.isFile)
        assertTrue("Missing $zhFile", zhFile.isFile)
        assertFalse("Legacy vb_ux_polish_strings.xml must be renamed", File(repoRoot, "app/src/main/res/values/vb_ux_polish_strings.xml").exists())
        assertFalse("Legacy zh vb_ux_polish_strings.xml must be renamed", File(repoRoot, "app/src/main/res/values-zh-rCN/vb_ux_polish_strings.xml").exists())

        val enMap = extractStrings(parseXml(enFile))
        val zhMap = extractStrings(parseXml(zhFile))
        assertEquals("EN/ZH key parity mismatch", enMap.keys, zhMap.keys)

        for ((key, enVal) in enMap) {
            val zhVal = zhMap.getValue(key)
            assertFalse("EN string contains CJK: $key=$enVal", hanRegex.containsMatchIn(enVal))
            assertFalse("EN string has unescaped apostrophe: $key=$enVal", hasUnescapedSingleQuote(enVal))
            assertFalse("ZH string has unescaped apostrophe: $key=$zhVal", hasUnescapedSingleQuote(zhVal))
            assertFalse("Brand leak in $key", enVal.contains("Gadgetbridge", ignoreCase = true) || zhVal.contains("Gadgetbridge", ignoreCase = true))
            val enSpecs = extractRawFormatSpecs(enVal)
            val zhSpecs = extractRawFormatSpecs(zhVal)
            if (enSpecs.size > 1) {
                assertTrue("EN multi-arg must use positional specifiers: $key -> $enSpecs", enSpecs.all { positionalPrefixRegex.matches(it) })
            }
            if (zhSpecs.size > 1) {
                assertTrue("ZH multi-arg must use positional specifiers: $key -> $zhSpecs", zhSpecs.all { positionalPrefixRegex.matches(it) })
            }
            assertEquals("Placeholder parity mismatch for $key", normalizeFormatSpecs(enVal), normalizeFormatSpecs(zhVal))
        }
    }

    private fun assertNoClipChildrenFalseOnBoundaries(fileName: String, element: Element) {
        val simpleTag = element.tagName.substringAfterLast('.')
        if (simpleTag in CLIPPING_BOUNDARIES) {
            assertFalse(
                "$fileName: $simpleTag must never set clipChildren=\"false\"",
                element.getAttributeNS(ANDROID_NS, "clipChildren") == "false",
            )
        }
        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) assertNoClipChildrenFalseOnBoundaries(fileName, child)
        }
    }

    private fun findById(element: Element, targetId: String): Element? {
        val raw = element.getAttributeNS(ANDROID_NS, "id")
        if (raw.substringAfter('/') == targetId) return element
        val children = element.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is Element) {
                findById(child, targetId)?.let { return it }
            }
        }
        return null
    }

    private fun extractStrings(doc: Document): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val list = doc.getElementsByTagName("string")
        for (i in 0 until list.length) {
            val el = list.item(i) as Element
            val name = el.getAttribute("name")
            assertFalse("Duplicate string key: $name", out.containsKey(name))
            out[name] = el.textContent.orEmpty()
        }
        return out
    }

    private fun extractRawFormatSpecs(text: String): List<String> =
        formatSpecRegex.findAll(text.replace("%%", "")).map { it.value }.toList()

    private fun normalizeFormatSpecs(text: String): Set<String> {
        val normalized = sortedSetOf<String>()
        var implicit = 0
        for (match in formatSpecRegex.findAll(text.replace("%%", ""))) {
            val pos = match.groupValues[1]
            val conv = match.groupValues[2]
            val idx = if (pos.isNotEmpty()) pos.toInt() else ++implicit
            normalized += "$idx:$conv"
        }
        return normalized
    }

    private fun hasUnescapedSingleQuote(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) return false
        for (i in text.indices) {
            if (text[i] == '\'') {
                var backslashes = 0
                var j = i - 1
                while (j >= 0 && text[j] == '\\') {
                    backslashes++
                    j--
                }
                if (backslashes % 2 == 0) return true
            }
        }
        return false
    }

    private fun parseXml(file: File): Document = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(file)
        .apply { documentElement.normalize() }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        val CLIPPING_BOUNDARIES = setOf(
            "ScrollView",
            "NestedScrollView",
            "RecyclerView",
            "HorizontalScrollView",
            "CoordinatorLayout",
            "SwipeRefreshLayout",
        )

        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            error("Could not locate VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
