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
import android.graphics.drawable.GradientDrawable
import android.view.ViewOutlineProvider
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeUiPolishBatchTest {

    private val repoRoot: File = locateRepoRoot()

    private fun themedContext(locale: Locale, night: Boolean = false): Context {
        val base = RuntimeEnvironment.getApplication()
        val cfg = Configuration(base.resources.configuration).apply {
            setLocale(locale)
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
        return base.createConfigurationContext(cfg)
    }

    @Test
    fun methodologyHelpPage_isStructuredIntoScannableCardsInEnAndZh() {
        val sections = VitaBridgeDataMethodologyActivity.sections()
        assertEquals(5, sections.size)
        assertEquals(14, sections.sumOf { it.items.size })

        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            val ctx = themedContext(locale)
            assertTrue(ctx.getString(R.string.vb_methodology_pill_local).isNotBlank())
            assertTrue(ctx.getString(R.string.vb_methodology_pill_raw).isNotBlank())
            assertTrue(ctx.getString(R.string.vb_methodology_pill_open).isNotBlank())
            for (sec in sections) {
                assertTrue(ctx.getString(sec.titleRes).isNotBlank())
                for (item in sec.items) {
                    val title = ctx.getString(item.titleRes)
                    val tag = ctx.getString(item.tagRes)
                    val desc = ctx.getString(item.descRes)
                    assertTrue(title.isNotBlank())
                    assertTrue(tag.isNotBlank())
                    assertTrue(desc.isNotBlank())
                    assertFalse("Structured item must not contain wall-of-text bullets: $title", desc.contains("\n•"))
                    item.formulaRes?.let { assertTrue(ctx.getString(it).isNotBlank()) }
                }
            }
        }
    }

    @Test
    fun iconTilesAndBrandIconCard_keepRoundedCornersAndClippingInLightAndDark() {
        for (night in listOf(false, true)) {
            val ctx = themedContext(Locale.US, night = night)
            val tile = VitaBridgeRows.iconTile(
                ctx,
                VitaBridgeRows.IconBadge(R.drawable.ic_vb_cloud, R.color.vb_ink2, R.color.vb_sunk),
            )
            val bg = tile.background as? GradientDrawable
            assertNotNull("Expected GradientDrawable on iconTile (night=$night)", bg)
            assertEquals(GradientDrawable.RECTANGLE, bg!!.shape)
            assertEquals(VitaBridgeUiMode.dp(ctx, VitaBridgeRows.ICON_TILE_RADIUS_DP).toFloat(), bg.cornerRadius, 0.01f)
            assertNull(tile.backgroundTintList)
            assertEquals(ViewOutlineProvider.BACKGROUND, tile.outlineProvider)
            assertTrue("iconTile must clipToOutline (night=$night)", tile.clipToOutline)
        }

        val settingsXml = File(repoRoot, "app/src/main/res/layout/fragment_vb_settings.xml").readText()
        val cardBlock = settingsXml.substringAfter("vb_settings_brand_icon_card").substringBefore("</com.google.android.material.card.MaterialCardView>")
        assertTrue("Brand icon card must use crisp white surface so white ic_launcher never shows dark-mode corners", cardBlock.contains("app:cardBackgroundColor=\"@android:color/white\""))
        assertTrue("Brand icon card must declare cardPreventCornerOverlap=true", cardBlock.contains("app:cardPreventCornerOverlap=\"true\""))
        assertTrue("Brand icon ImageView must fill match_parent instead of inset 44dp square", cardBlock.contains("android:layout_width=\"match_parent\"") && cardBlock.contains("android:layout_height=\"match_parent\""))
        assertFalse("Brand icon ImageView must not keep unclipped 44dp inset", cardBlock.contains("android:layout_width=\"44dp\""))
    }

    @Test
    fun largeSecondaryXmlButtons_useNeutralSecondaryInsteadOfTonal() {
        val layouts = listOf(
            "activity_data_management.xml",
            "activity_contact_picker.xml",
            "activity_device_candidate_details.xml",
            "activity_discovery.xml",
            "fragment_hydration.xml",
        )
        for (name in layouts) {
            val xml = File(repoRoot, "app/src/vitabridge/res/layout/$name").readText()
            assertFalse(
                "$name should not use large Widget.VitaBridge.Button.Tonal buttons",
                xml.contains("style=\"@style/Widget.VitaBridge.Button.Tonal\""),
            )
            assertTrue(
                "$name should use neutral Widget.VitaBridge.Button.Secondary",
                xml.contains("style=\"@style/Widget.VitaBridge.Button.Secondary\""),
            )
        }

        val lightCtx = themedContext(Locale.US, night = false)
        assertEquals(0xFFDDF5F1.toInt(), lightCtx.getColor(R.color.vb_nav_indicator))
        assertEquals(0xFFEEF2F5.toInt(), lightCtx.getColor(R.color.vb_teal_tint))
        assertEquals(0xFFEDF1F4.toInt(), lightCtx.getColor(R.color.vb_button_tonal_bg))
        assertEquals(0xFFD6DFE6.toInt(), lightCtx.getColor(R.color.vb_button_tonal_stroke))
    }

    private companion object {
        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            error("Could not locate VitaBridge repo root")
        }
    }
}
