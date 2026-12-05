package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.DailyBriefInput
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDailyBriefFormatter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeTodayTouchI18nTest {

    private val cjkRegex = Regex("""[\u4e00-\u9fff]""")
    private val placeholderRegex = Regex("""%(?:\d+\$)?[sd%]""")

    private fun themedContext(locale: Locale = Locale.US): Context {
        val base = RuntimeEnvironment.getApplication()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        val localized = base.createConfigurationContext(config)
        return ContextThemeWrapper(localized, R.style.GadgetbridgeTheme)
    }

    private fun locateRepoRoot(): File {
        val start = System.getProperty("user.dir") ?: "."
        var dir: File? = File(start).absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) {
                return dir
            }
            dir = dir.parentFile
        }
        throw IllegalStateException("Could not locate repo root from ${System.getProperty("user.dir")}")
    }

    private fun parseStringResources(xmlFile: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val nodes = doc.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val elem = nodes.item(i) as org.w3c.dom.Element
            val name = elem.getAttribute("name")
            map[name] = elem.textContent
        }
        return map
    }

    @Test
    fun todayLayoutInflatesAllActionTouchTargetsAtLeast48dpWithNoHardcodedCjk() {
        val repoRoot = locateRepoRoot()
        val layoutFile = File(repoRoot, "app/src/main/res/layout/fragment_vb_today.xml")
        assertTrue(layoutFile.isFile)
        val rawXml = layoutFile.readText()
        assertFalse(
            "fragment_vb_today.xml must not contain hardcoded CJK characters",
            cjkRegex.containsMatchIn(rawXml),
        )

        val ctx = themedContext(Locale.US)
        val root = LayoutInflater.from(ctx).inflate(R.layout.fragment_vb_today, null, false)
        val dp48 = VitaBridgeUiMode.dp(ctx, 48)

        val targets = listOf(
            R.id.vb_today_btn_calendar to "vb_today_btn_calendar",
            R.id.vb_today_btn_edit to "vb_today_btn_edit",
            R.id.vb_today_btn_prev_week to "vb_today_btn_prev_week",
            R.id.vb_today_btn_next_week to "vb_today_btn_next_week",
            R.id.vb_today_preset_hint_close to "vb_today_preset_hint_close",
        )
        for ((id, name) in targets) {
            val view = root.findViewById<View>(id)
            assertNotNull("Missing view $name", view)
            val lp = view.layoutParams
            val effectiveW = maxOf(lp.width, view.minimumWidth)
            val effectiveH = maxOf(lp.height, view.minimumHeight)
            assertTrue("$name width $effectiveW < $dp48 (48dp)", effectiveW >= dp48)
            assertTrue("$name height $effectiveH < $dp48 (48dp)", effectiveH >= dp48)
            assertNotNull("$name must have contentDescription", view.contentDescription)
            assertFalse(
                "$name contentDescription must localize cleanly in US locale",
                cjkRegex.containsMatchIn(view.contentDescription),
            )
        }
    }

    @Test
    fun englishAndSimplifiedChineseStringResourcesHaveZeroCjkAndExactParity() {
        val repoRoot = locateRepoRoot()
        val enFile = File(repoRoot, "app/src/main/res/values/vitabridge_strings_r2_today.xml")
        val zhFile = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings_r2_today.xml")
        assertTrue("Missing English resource file", enFile.isFile)
        assertTrue("Missing zh-rCN resource file", zhFile.isFile)

        val enRaw = enFile.readText()
        assertFalse(
            "values/vitabridge_strings_r2_today.xml must contain 0 CJK characters",
            cjkRegex.containsMatchIn(enRaw),
        )

        val enStrings = parseStringResources(enFile)
        val zhStrings = parseStringResources(zhFile)
        assertTrue("Expected non-empty string map", enStrings.isNotEmpty())
        assertEquals("Key parity mismatch between values and values-zh-rCN", enStrings.keys, zhStrings.keys)

        for (key in enStrings.keys) {
            assertTrue("Key must start with vb_r2_tdy_: $key", key.startsWith("vb_r2_tdy_"))
            val enPlaceholders = placeholderRegex.findAll(enStrings.getValue(key)).map { it.value }.sorted().toList()
            val zhPlaceholders = placeholderRegex.findAll(zhStrings.getValue(key)).map { it.value }.sorted().toList()
            assertEquals("Placeholder parity mismatch for $key", enPlaceholders, zhPlaceholders)
        }
    }

    @Test
    fun englishContextProducesLocalizedStringsAcrossLayoutEngineBriefGoalsAndScale() {
        val enCtx = themedContext(Locale.US)
        val E = VitaBridgeTodayLayoutEngine

        val lamps = listOf(
            E.kcalLamp(570, enCtx),
            E.hrLamp(56, enCtx),
            E.sleepLamp(84, enCtx),
            E.stressLamp(36, enCtx),
            E.spo2Lamp(95, enCtx),
            E.goalsLamp(2, 4, enCtx),
            E.activeTimeLamp(55, enCtx),
        )
        assertEquals("Active 570", lamps[0])
        assertEquals("Rest 56", lamps[1])
        assertEquals("84 pts", lamps[2])
        assertEquals("Avg 36", lamps[3])
        assertEquals("Min 95%", lamps[4])
        assertEquals("2/4", lamps[5])
        assertEquals("55 min", lamps[6])
        lamps.forEach {
            assertFalse("English lamp must not contain CJK: $it", cjkRegex.containsMatchIn(it))
            assertTrue(E.isNumericOnlyLamp(it))
        }
        assertEquals("My Plan", E.nextDefaultName(emptyList(), enCtx))

        val day = LocalDate.of(2026, 12, 4)
        val brief = VitaBridgeDailyBriefFormatter.format(
            DailyBriefInput(
                date = day,
                steps = 8432,
                sleepText = "7h 12m",
                restingHr = 58,
                averageHr = 72,
                maxHr = 142,
                minHr = 49,
                spo2Percent = 98,
                stressScore = 32,
                activeKcal = 480,
                restingKcal = 1700,
                totalKcal = 2180,
                workoutSummary = "Run · 07:30 · 30 min",
            ),
            context = enCtx,
        )
        assertFalse("English daily brief must not contain CJK:\n$brief", cjkRegex.containsMatchIn(brief))
        assertTrue(brief.startsWith("VitaBridge Health Brief · 2026-12-04"))
        assertTrue(brief.contains("Steps: 8432"))
        assertTrue(brief.contains("Heart rate: Resting 58 bpm · Avg 72 / Max 142 / Min 49 bpm"))
        assertTrue(brief.contains("Total calories: 2,180 kcal (Active 480 + Resting 1,700)"))

        val emptyBrief = VitaBridgeDailyBriefFormatter.format(DailyBriefInput(date = day), context = enCtx)
        assertEquals("VitaBridge Health Brief · 2026-12-04\nNo synced data for this day", emptyBrief)

        val goals = VitaBridgeTodaySnapshotLoader.buildGoalsData(
            supportsSteps = true,
            supportsSleep = true,
            stepsGoal = 8000,
            distanceGoalMeters = 5000,
            activeTimeGoalMinutes = 30,
            sleepGoalMinutes = 480,
            steps = TodaySnapshot.StepsData(4000, 8000),
            distance = TodaySnapshot.DistanceData(2500f, 5000),
            activeTime = TodaySnapshot.ActiveTimeData(20, 30),
            sleep = TodaySnapshot.SleepData(480, 88, 110, 270, 100, 10),
            context = enCtx,
        )!!
        assertEquals(listOf("Steps", "Distance", "Active", "Sleep"), goals.items.map { it.label })
        assertEquals("/30 min", goals.items[2].targetText)

        val zone = ZoneId.of("UTC")
        val morningMs = day.atTime(7, 30).atZone(zone).toInstant().toEpochMilli()
        val weighLabel = VitaBridgeTodayFragment.formatWeighTime(morningMs, day, zone, day, enCtx)
        assertEquals("This morning 07:30 · Scale", weighLabel)
        assertEquals(
            "Daily Walker",
            VitaBridgeTodayManagerSheet.selectionLabel("walker", emptyList(), enCtx),
        )
    }

    @Test
    fun todayHeaderAndWeekBarInterceptHorizontalSwipes() {
        val ctx = themedContext(Locale.US)
        val root = LayoutInflater.from(ctx).inflate(R.layout.fragment_vb_today, null, false)
        val dateHeader = root.findViewById<VitaBridgeSwipeableHeaderLayout>(R.id.vb_today_date_header)
        val weekBar = root.findViewById<VitaBridgeSwipeableHeaderLayout>(R.id.vb_today_week_bar)
        assertNotNull(dateHeader)
        assertNotNull(weekBar)

        val swipes = mutableListOf<Long>()
        dateHeader.onHorizontalSwipe = { swipes.add(it) }

        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 200f, 40f, 0)
        val move = MotionEvent.obtain(0L, 20L, MotionEvent.ACTION_MOVE, 60f, 44f, 0)
        val up = MotionEvent.obtain(0L, 40L, MotionEvent.ACTION_UP, 40f, 46f, 0)
        try {
            assertFalse(dateHeader.onInterceptTouchEvent(down))
            assertTrue("Horizontal drag must be intercepted", dateHeader.onInterceptTouchEvent(move))
            assertTrue(dateHeader.onTouchEvent(up))
            assertEquals(listOf(1L), swipes)
        } finally {
            down.recycle()
            move.recycle()
            up.recycle()
        }
    }
}
