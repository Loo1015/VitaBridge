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
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "en")
class VitaBridgeSettingsOverrideRuntimeTest {

    private fun localizedContext(locale: Locale): Context {
        val base = RuntimeEnvironment.getApplication()
        val cfg = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(cfg)
    }

    @Test
    fun vitabridgeFlavorResolvesOverriddenSettingsStringsWithoutBrandLeaks() {
        val en = localizedContext(Locale.ENGLISH)
        val zh = localizedContext(Locale.SIMPLIFIED_CHINESE)

        assertEquals("General", en.getString(R.string.pref_header_generic))
        assertEquals("通用", zh.getString(R.string.pref_header_generic))

        assertEquals("Legacy Bluetooth compatibility (GATT)", en.getString(R.string.connection_force_legacy_gatt_title))
        assertEquals("传统蓝牙兼容模式（GATT）", zh.getString(R.string.connection_force_legacy_gatt_title))

        assertEquals("Dismiss notifications automatically", en.getString(R.string.pref_title_autoremove_notifications))
        assertEquals("同步清除已读通知", zh.getString(R.string.pref_title_autoremove_notifications))

        assertEquals("Jin (500 g)", en.getString(R.string.weight_scale_jin))
        assertEquals("市斤（500 克）", zh.getString(R.string.weight_scale_jin))

        assertEquals("Fahrenheit (°F)", en.getString(R.string.temperature_scale_fahrenheit))
        assertEquals("华氏度（℉）", zh.getString(R.string.temperature_scale_fahrenheit))

        val enBattery = en.getString(R.string.pref_battery_polling_summary)
        val zhBattery = zh.getString(R.string.pref_battery_polling_summary)
        assertTrue(enBattery.contains("best-effort"))
        assertTrue(zhBattery.contains("省电策略"))

        val enGps = en.getString(R.string.huawei_send_gps_and_time_summary)
        val zhGps = zh.getString(R.string.huawei_send_gps_and_time_summary)
        assertFalse(enGps.contains("stars", ignoreCase = true))
        assertFalse(zhGps.contains("星星"))

        val enCatima = en.getString(R.string.loyalty_cards_app_permissions_summary, "Catima")
        val zhCatima = zh.getString(R.string.loyalty_cards_app_permissions_summary, "Catima")
        assertTrue(enCatima.contains("VitaBridge") && enCatima.contains("Catima"))
        assertTrue(zhCatima.contains("VitaBridge") && zhCatima.contains("Catima"))
        assertFalse(enCatima.contains("Gadgetbridge", ignoreCase = true))
        assertFalse(zhCatima.contains("Gadgetbridge", ignoreCase = true))
    }
}
