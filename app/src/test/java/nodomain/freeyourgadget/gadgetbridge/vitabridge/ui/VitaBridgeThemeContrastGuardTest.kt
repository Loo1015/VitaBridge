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

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.appcompat.view.ContextThemeWrapper
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AccentColor
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeSettingsDataSource
import nodomain.freeyourgadget.gadgetbridge.util.ui.swatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Guard tests for AMOLED pure black canvas continuity, WCAG AA (>= 4.5:1) contrast on
 * notification pills / default Medical Teal accent / accent swatch checkmarks, dark splash halo,
 * and semantic blood pressure item tokens.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = VitaBridgeCanvasColorTest.ThemeTestApplication::class, qualifiers = "mdpi")
class VitaBridgeThemeContrastGuardTest {
    private val app: VitaBridgeCanvasColorTest.ThemeTestApplication
        get() = RuntimeEnvironment.getApplication() as VitaBridgeCanvasColorTest.ThemeTestApplication

    private fun withNightMode(nightMode: Int): Context =
        app.createConfigurationContext(Configuration().apply { uiMode = nightMode })

    @Test
    fun notificationAllowPillMeetsWcagAaInDayAndNight() {
        for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val ctx = withNightMode(mode)
            val fg = ContextCompat.getColor(ctx, R.color.vb_on_dark_accent)
            val bg = ContextCompat.getColor(ctx, R.color.vb_notif_pill_active)
            val ratio = ColorUtils.calculateContrast(fg, bg)
            assertTrue(
                "vb_on_dark_accent over vb_notif_pill_active in mode=$mode has contrast $ratio < 4.5",
                ratio >= 4.5,
            )
        }
    }

    @Test
    fun defaultMedicalTealTabPillMeetsWcagAaInLightAndDark() {
        val lightCtx = ContextThemeWrapper(withNightMode(Configuration.UI_MODE_NIGHT_NO), R.style.GadgetbridgeTheme).apply {
            theme.applyStyle(R.style.ThemeOverlay_App_Accent_Blue_Light, true)
        }
        val lightOn = MaterialColors.getColor(lightCtx, R.attr.tab_pill_on, Color.MAGENTA)
        val lightBg = MaterialColors.getColor(lightCtx, R.attr.tab_pill, Color.MAGENTA)
        val lightRatio = ColorUtils.calculateContrast(lightOn, lightBg)
        assertTrue("Light ThemeOverlay_App_Accent_Blue_Light tab_pill_on contrast=$lightRatio < 4.5", lightRatio >= 4.5)

        val darkCtx = ContextThemeWrapper(withNightMode(Configuration.UI_MODE_NIGHT_YES), R.style.GadgetbridgeThemeDark).apply {
            theme.applyStyle(R.style.ThemeOverlay_App_Accent_Blue_Dark, true)
        }
        val darkOn = MaterialColors.getColor(darkCtx, R.attr.tab_pill_on, Color.MAGENTA)
        val darkBg = MaterialColors.getColor(darkCtx, R.attr.tab_pill, Color.MAGENTA)
        val darkRatio = ColorUtils.calculateContrast(darkOn, darkBg)
        assertTrue("Dark ThemeOverlay_App_Accent_Blue_Dark tab_pill_on contrast=$darkRatio < 4.5", darkRatio >= 4.5)
    }

    @Test
    fun accentColorSheetCheckmarkMeetsWcagAaAcrossAllSwatches() {
        for (dark in listOf(false, true)) {
            val ctx = withNightMode(if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            for (accent in AccentColor.entries) {
                val swatch = if (accent == AccentColor.BLUE) {
                    ContextCompat.getColor(ctx, R.color.vb_teal)
                } else {
                    accent.swatch(dark)
                }
                val ink = VitaBridgeAccentColorSheet.checkmarkTint(ctx, swatch)
                val ratio = ColorUtils.calculateContrast(ink, swatch)
                assertTrue(
                    "Accent $accent (dark=$dark) checkmark contrast=$ratio < 4.5",
                    ratio >= 4.5,
                )
            }
        }
    }

    @Test
    fun noVitabridgeFragmentOrActivityLayoutHardcodesOpaquePaperBackground() {
        val root = locateRepoRoot()
        val layouts = File(root, "app/src/main/res/layout")
        val fragmentOffenders = layouts.listFiles().orEmpty().filter { it.name in VitaBridgeMigratedLayouts.names }
            .filter { it.isFile && it.name.startsWith("fragment_") && it.extension == "xml" }
            .filter { file ->
                val text = file.readText()
                text.contains("""android:background="@color/vb_paper"""") ||
                    text.contains("""android:background="@drawable/vb_bg_paper_canvas"""")
            }
            .map { it.name }
        assertTrue(
            "fragment_*.xml layouts must stay transparent so AMOLED #000000 canvas shows through: $fragmentOffenders",
            fragmentOffenders.isEmpty(),
        )

        val activityOffenders = layouts.listFiles().orEmpty().filter { it.name in VitaBridgeMigratedLayouts.names }
            .filter {
                it.isFile &&
                    (it.name.startsWith("activity_") || it.name == "steps_streaks_dashboard.xml") &&
                    it.extension == "xml"
            }
            .filter { file ->
                val text = file.readText()
                text.contains("""android:background="@color/vb_paper"""") ||
                    text.contains("""android:background="@drawable/vb_bg_paper_canvas"""")
            }
            .map { it.name }
        assertTrue(
            "activity_*.xml / steps_streaks_dashboard.xml must use ?android:attr/windowBackground instead of vb_paper: $activityOffenders",
            activityOffenders.isEmpty(),
        )
    }

    @Test
    fun darkSplashVectorExistsWithoutLightHalo() {
        val root = locateRepoRoot()
        val nightSplash = File(root, "app/src/main/res/drawable-night/vb_splash_vector.xml")
        assertTrue("Missing dark splash vector: ${nightSplash.path}", nightSplash.isFile)
        val content = nightSplash.readText()
        assertFalse("drawable-night/vb_splash_vector.xml must not keep light halo #EBF2F5F7", content.contains("#EBF2F5F7"))
        assertTrue("drawable-night/vb_splash_vector.xml should use dark elevated slate #EB14232D", content.contains("#EB14232D"))
    }

    @Test
    fun bloodPressureItemUsesSemanticColorTokens() {
        val root = locateRepoRoot()
        val bpItem = File(root, "app/src/main/res/layout/item_blood_pressure.xml")
        assertTrue("Missing item_blood_pressure.xml", bpItem.isFile)
        val content = bpItem.readText()
        for (hex in listOf("#4CAF50", "#F44336", "#2196F3")) {
            assertFalse("item_blood_pressure.xml must not hardcode $hex", content.contains(hex, ignoreCase = true))
        }
        assertTrue(content.contains("@color/vb_leaf"))
        assertTrue(content.contains("@color/vb_coral"))
        assertTrue(content.contains("@color/vb_sky"))
    }

    @Test
    fun decorativeCustomViewsHideFromAccessibilityAndDetailCardHonorsContrastingSurfaces() {
        val ctx = ContextThemeWrapper(app, R.style.GadgetbridgeTheme)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, VitaBridgeMiniSparkView(ctx).importantForAccessibility)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, VitaBridgeCompactGoalRingsView(ctx).importantForAccessibility)
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, VitaBridgeSegmentedBarView(ctx).importantForAccessibility)

        app.getSharedPreferences("test_theme", Application.MODE_PRIVATE).edit()
            .putString(ThemeSettingsDataSource.PREF_THEME, AppTheme.DARK.value)
            .putBoolean(ThemeSettingsDataSource.PREF_CONTRASTING_SURFACES, true)
            .apply()
        val darkCtx = ContextThemeWrapper(withNightMode(Configuration.UI_MODE_NIGHT_YES), R.style.GadgetbridgeThemeDark)
        val card = VitaBridgeDetailCardView(darkCtx)
        assertTrue(card.background is GradientDrawable)
    }

    private fun locateRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        throw IllegalStateException("Could not locate repo root from ${System.getProperty("user.dir")}")
    }
}
