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

import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.children
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHcPriorityChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.File

@Config(sdk = [34])
class VitaBridgeAboutAndHcRoutingTest : TestBase() {

    @Test
    fun aboutGadgetbridgeTabOmitsLegacyAboutActivityRow() {
        GBApplication.setLanguage("en")
        val controller = Robolectric.buildActivity(VitaBridgeAboutActivity::class.java).setup()
        try {
            val activity = controller.get()
            val gbTabLabel = activity.getString(R.string.vb_ui_s_419cc973)
            val gbTab = activity.window.decorView.descendants()
                .filterIsInstance<TextView>()
                .first { it.text.toString() == gbTabLabel }
            gbTab.performClick()

            val texts = activity.window.decorView.descendants()
                .filterIsInstance<TextView>()
                .map { it.text.toString() }
                .toList()
            assertFalse(texts.contains(activity.getString(R.string.vb_ui_s_27ad6641)))
            assertTrue(texts.contains("https://gadgetbridge.org"))
            assertTrue(texts.contains("https://codeberg.org/Freeyourgadget/Gadgetbridge"))
            assertTrue(texts.contains(activity.getString(R.string.vb_ui_s_e4092773)))
        } finally {
            controller.pause().stop().destroy()
        }

        val aboutSource = File(
            "src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeAboutActivity.kt",
        ).readText()
        assertFalse(aboutSource.contains("AboutActivity::class.java"))
    }

    @Test
    fun healthConnectFallbacksAlwaysTargetVitaBridgeHealthConnectActivity() {
        val captured = mutableListOf<Intent>()
        val noSystemHcContext = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent) {
                if (intent.component == null) {
                    throw ActivityNotFoundException("No system HC settings")
                }
                captured.add(intent)
            }
        }
        assertTrue(VitaBridgeHcPriorityChecker.openHealthConnectSettings(noSystemHcContext, fallbackToAppPreferences = true))
        val started = captured.singleOrNull()
        assertNotNull(started)
        assertEquals(
            VitaBridgeHealthConnectActivity::class.java.name,
            started!!.component?.className,
        )

        val uiHelpersSource = File(
            "src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/VitaBridgeUiHelpers.kt",
        ).readText()
        assertTrue(uiHelpersSource.contains("VitaBridgeHealthConnectActivity::class.java"))
        assertFalse(uiHelpersSource.contains("HealthConnectPreferencesActivity::class.java"))
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) {
            children.forEach { yieldAll(it.descendants()) }
        }
    }
}
