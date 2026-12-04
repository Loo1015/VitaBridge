package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.view.ContextThemeWrapper
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeCacheLocaleAndContextTest {

    private fun localizedContext(base: Context, locale: Locale): Context {
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return ContextThemeWrapper(base.createConfigurationContext(config), R.style.GadgetbridgeTheme)
    }

    @Suppress("DEPRECATION")
    private fun withAppLocale(locale: Locale, block: (Application) -> Unit) {
        val app = RuntimeEnvironment.getApplication()
        val prevConfig = Configuration(app.resources.configuration)
        val prevDefaultLocale = Locale.getDefault()
        try {
            val nextConfig = Configuration(prevConfig).apply { setLocale(locale) }
            app.resources.updateConfiguration(nextConfig, app.resources.displayMetrics)
            Locale.setDefault(locale)
            block(app)
        } finally {
            app.resources.updateConfiguration(prevConfig, app.resources.displayMetrics)
            Locale.setDefault(prevDefaultLocale)
        }
    }

    @Test
    fun managerSheetSelectionLabelUsesExplicitContextLocale() {
        val base = RuntimeEnvironment.getApplication()
        val enCtx = localizedContext(base, Locale.US)
        val zhCtx = localizedContext(base, Locale.SIMPLIFIED_CHINESE)

        assertEquals("Gym · Body Comp", VitaBridgeTodayManagerSheet.selectionLabel("gym", emptyList(), enCtx))
        assertEquals("Daily Walker", VitaBridgeTodayManagerSheet.selectionLabel("walker", emptyList(), enCtx))
        assertEquals("Sleep · Recovery", VitaBridgeTodayManagerSheet.selectionLabel("recovery", emptyList(), enCtx))

        assertEquals("健身 · 体成分", VitaBridgeTodayManagerSheet.selectionLabel("gym", emptyList(), zhCtx))
        assertEquals("日常散步党", VitaBridgeTodayManagerSheet.selectionLabel("walker", emptyList(), zhCtx))
        assertEquals("睡眠 · 恢复", VitaBridgeTodayManagerSheet.selectionLabel("recovery", emptyList(), zhCtx))
    }

    @Test
    fun legacyCustomMigrationInVitaBridgePrefsAndLayoutEngineUsesLocalizedPlanName() {
        val shared = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication())
        try {
            withAppLocale(Locale.SIMPLIFIED_CHINESE) { app ->
                val enCtx = localizedContext(app, Locale.US)
                shared.edit()
                    .putString(VitaBridgePrefs.PREF_TODAY_PRESET, "custom")
                    .putString(VitaBridgePrefs.PREF_TODAY_CARD_ORDER, "${TodayCardId.STEPS.name},${TodayCardId.HR.name}")
                    .remove(VitaBridgePrefs.PREF_TODAY_SAVED_PLANS)
                    .commit()

                val (enSelection, enPlans) = VitaBridgePrefs(enCtx).readTodayLayout()
                assertEquals("plan:plan_1", enSelection)
                assertEquals("My Plan", enPlans.single().name)

                val zhCtx = localizedContext(app, Locale.SIMPLIFIED_CHINESE)
                shared.edit()
                    .putString(VitaBridgePrefs.PREF_TODAY_PRESET, "custom")
                    .putString(VitaBridgePrefs.PREF_TODAY_CARD_ORDER, "${TodayCardId.STEPS.name},${TodayCardId.HR.name}")
                    .remove(VitaBridgePrefs.PREF_TODAY_SAVED_PLANS)
                    .commit()

                val (zhSelection, zhPlans) = VitaBridgePrefs(zhCtx).readTodayLayout()
                assertEquals("plan:plan_1", zhSelection)
                assertEquals("我的方案", zhPlans.single().name)

                val (_, editedEnPlans) = VitaBridgeTodayLayoutEngine.applyUserEdit(
                    "gym",
                    emptyList(),
                    listOf(TodayCardId.HR),
                    setOf(TodayCardId.HR),
                    enCtx,
                )
                assertEquals("My Plan", editedEnPlans.single().name)

                val resolvedIds = VitaBridgeTodayLayoutEngine.resolveActiveEnabledIds(
                    "custom",
                    emptyList(),
                    listOf(TodayCardId.SLEEP, TodayCardId.HR),
                    context = enCtx,
                )
                assertEquals(listOf(TodayCardId.SLEEP, TodayCardId.HR), resolvedIds)
            }
        } finally {
            shared.edit().clear().commit()
        }
    }

    @Test
    fun localizedAppContextPreservesActivityLocaleWhenApplicationLocaleDiffers() {
        withAppLocale(Locale.SIMPLIFIED_CHINESE) { app ->
            val enActivityCtx = localizedContext(app, Locale.US)
            assertEquals("我的方案", app.getString(R.string.vb_r2_tdy_plan_default_1))

            val localized = VitaBridgeTodaySnapshotLoader.localizedAppContext(enActivityCtx)
            assertNotSame(enActivityCtx, localized)
            assertSame(app, localized.applicationContext)
            assertEquals("My Plan", localized.getString(R.string.vb_r2_tdy_plan_default_1))
            assertEquals(Locale.US.language, localized.resources.configuration.locales[0].language)
        }

        withAppLocale(Locale.US) { app ->
            val zhActivityCtx = localizedContext(app, Locale.SIMPLIFIED_CHINESE)
            assertEquals("My Plan", app.getString(R.string.vb_r2_tdy_plan_default_1))

            val localized = VitaBridgeTodaySnapshotLoader.localizedAppContext(zhActivityCtx)
            assertNotSame(zhActivityCtx, localized)
            assertSame(app, localized.applicationContext)
            assertEquals("我的方案", localized.getString(R.string.vb_r2_tdy_plan_default_1))
            assertEquals(Locale.SIMPLIFIED_CHINESE.language, localized.resources.configuration.locales[0].language)
        }
    }

    @Test
    fun todaySnapshotFingerprintAndMetricDetailCacheKeyIsolateLocaleAndGoals() {
        val fpEn8k = VitaBridgeTodaySnapshotLoader.buildFingerprint(
            deviceAddresses = listOf("AA:BB:CC:DD:EE:FF"),
            stepsGoal = 8000,
            distanceGoalMeters = 5000,
            activeTimeGoalMinutes = 60,
            sleepDurationGoal = 420,
            stepLengthCm = 70,
            heightCm = 175,
            weightKg = 70,
            gender = 1,
            localeTag = "en",
        )
        val fpZh8k = VitaBridgeTodaySnapshotLoader.buildFingerprint(
            deviceAddresses = listOf("AA:BB:CC:DD:EE:FF"),
            stepsGoal = 8000,
            distanceGoalMeters = 5000,
            activeTimeGoalMinutes = 60,
            sleepDurationGoal = 420,
            stepLengthCm = 70,
            heightCm = 175,
            weightKg = 70,
            gender = 1,
            localeTag = "zh-CN",
        )
        val fpEn10k = VitaBridgeTodaySnapshotLoader.buildFingerprint(
            deviceAddresses = listOf("AA:BB:CC:DD:EE:FF"),
            stepsGoal = 10000,
            distanceGoalMeters = 5000,
            activeTimeGoalMinutes = 60,
            sleepDurationGoal = 420,
            stepLengthCm = 70,
            heightCm = 175,
            weightKg = 70,
            gender = 1,
            localeTag = "en",
        )
        assertNotEquals(fpEn8k, fpZh8k)
        assertNotEquals(fpEn8k, fpEn10k)

        val today = LocalDate.of(2026, 12, 5)
        val targets8k = VitaBridgeMetricDetailRepository.buildTargetsFingerprint(
            deviceAddresses = listOf("AA:BB:CC:DD:EE:FF"),
            stepsGoal = 8000,
            distanceGoalMeters = 5000,
            activeTimeGoalMinutes = 60,
            sleepDurationGoal = 420,
            stepLengthCm = 70,
        )
        val targets10k = VitaBridgeMetricDetailRepository.buildTargetsFingerprint(
            deviceAddresses = listOf("AA:BB:CC:DD:EE:FF"),
            stepsGoal = 10000,
            distanceGoalMeters = 5000,
            activeTimeGoalMinutes = 60,
            sleepDurationGoal = 420,
            stepLengthCm = 70,
        )
        val keyEn8k = VitaBridgeMetricDetailRepository.buildCacheKey(
            cardId = TodayCardId.STEPS,
            selectedDate = today,
            range = MetricDetailRange.WEEK,
            today = today,
            localeTag = "en",
            targetsFingerprint = targets8k,
        )
        val keyZh8k = VitaBridgeMetricDetailRepository.buildCacheKey(
            cardId = TodayCardId.STEPS,
            selectedDate = today,
            range = MetricDetailRange.WEEK,
            today = today,
            localeTag = "zh-CN",
            targetsFingerprint = targets8k,
        )
        val keyEn10k = VitaBridgeMetricDetailRepository.buildCacheKey(
            cardId = TodayCardId.STEPS,
            selectedDate = today,
            range = MetricDetailRange.WEEK,
            today = today,
            localeTag = "en",
            targetsFingerprint = targets10k,
        )
        assertNotEquals(keyEn8k, keyZh8k)
        assertNotEquals(keyEn8k, keyEn10k)

        val base = RuntimeEnvironment.getApplication()
        val workoutEnKey = VitaBridgeWorkoutCache.key(today, localizedContext(base, Locale.US))
        val workoutZhKey = VitaBridgeWorkoutCache.key(today, localizedContext(base, Locale.SIMPLIFIED_CHINESE))
        assertNotEquals(workoutEnKey, workoutZhKey)
    }
}
