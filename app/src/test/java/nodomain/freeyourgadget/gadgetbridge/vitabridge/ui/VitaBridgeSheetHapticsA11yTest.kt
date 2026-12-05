package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AccentColor
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P3-03 guard for the two bottom sheets: haptic triggers only on real state changes, screen-reader
 * labels announce action + state, and no scroll container in the two scoped sheets disables
 * clipping. Pure Kotlin where possible; the last test is a source-level architecture guard.
 */
class VitaBridgeSheetHapticsA11yTest {

    @Test
    fun accentTickOnlyWhenTheSelectedColorChanges() {
        assertTrue(VitaBridgeAccentColorSheet.shouldTick(AccentColor.BLUE, AccentColor.CORAL))
        assertFalse(VitaBridgeAccentColorSheet.shouldTick(AccentColor.BLUE, AccentColor.BLUE))
    }

    @Test
    fun accentOptionLabelsAnnounceActionAndCurrentState() {
        assertEquals(
            "松石青，已选中",
            VitaBridgeAccentColorSheet.optionLabel(AccentColor.TEAL, selected = true),
        )
        assertEquals(
            "松石青，点击选择",
            VitaBridgeAccentColorSheet.optionLabel(AccentColor.TEAL, selected = false),
        )
        assertEquals(
            "当前强调色：医疗青（默认）",
            VitaBridgeAccentColorSheet.previewLabel(AccentColor.BLUE),
        )
    }

    @Test
    fun reorderTickOnlyWhenOrderOrEnabledSetChanges() {
        val order = listOf(TodayCardId.HR, TodayCardId.STEPS)
        val enabled = setOf(TodayCardId.HR)
        assertFalse(VitaBridgeTodayManagerSheet.shouldTick(order, order, enabled, enabled))
        assertTrue(
            VitaBridgeTodayManagerSheet.shouldTick(
                order, order.reversed(), enabled, enabled,
            ),
        )
        assertTrue(
            VitaBridgeTodayManagerSheet.shouldTick(
                order, order, enabled, enabled + TodayCardId.STEPS,
            ),
        )
    }

    @Test
    fun scopedSheetsNeverDisableClippingOnScrollContainers() {
        var root = File(System.getProperty("user.dir")).absoluteFile
        while (root != null && !File(root, "settings.gradle.kts").isFile) root = root.parentFile
        checkNotNull(root) { "Could not locate repo root" }
        val ui = File(root, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui")
        val offenders = mutableListOf<String>()
        for (name in listOf("VitaBridgeTodayManagerSheet.kt", "VitaBridgeAccentColorSheet.kt")) {
            File(ui, name).readLines().forEachIndexed { index, line ->
                if (line.contains("clipChildren = false") || line.contains("clipToPadding = false")) {
                    offenders += "$name:${index + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue("Scroll containers and sheets must stay clipped:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }
}
