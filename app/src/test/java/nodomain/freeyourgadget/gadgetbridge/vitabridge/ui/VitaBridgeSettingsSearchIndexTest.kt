package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Destination
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Entry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeSettingsSearchIndexTest {
    @Test
    fun findsChineseEnglishAndFormerNames() {
        val queries = mapOf(
            "通知" to Entry.PUSH_HOURS,
            "勿扰" to Entry.PUSH_HOURS,
            "  DO-NOT-DISTURB " to Entry.PUSH_HOURS,
            "incoming calls" to Entry.CALLS,
            "微信语音" to Entry.VOIP,
            "亮屏不推" to Entry.SCREEN_ON,
            "Webhook" to Entry.WEBHOOK,
            "jsonl" to Entry.JSONL,
            "SAF" to Entry.JSONL,
            "Health Connect" to Entry.HEALTH_CONNECT,
            "保活" to Entry.KEEP_ALIVE,
            "keepalive" to Entry.KEEP_ALIVE,
            "表盘" to Entry.WATCHFACES,
            "watch face" to Entry.WATCHFACES,
            "体脂秤" to Entry.SCALE_POWER,
            "体重秤" to Entry.SCALE_POWER,
            "body fat scale" to Entry.SCALE_POWER,
            "主题" to Entry.THEME,
            "深色" to Entry.THEME,
            "dark" to Entry.THEME,
            "主题色" to Entry.ACCENT,
            "theme color" to Entry.ACCENT,
            "计量单位" to Entry.UNITS,
            "imperial" to Entry.UNITS,
            "Open-Meteo" to Entry.WEATHER_AUTO,
            "opentracks" to Entry.INTEGRATIONS,
            "FAQ" to Entry.FAQ,
        )
        queries.forEach { (query, expected) ->
            assertTrue(query, expected in VitaBridgeSettingsSearchIndex.search(query))
        }
        assertEquals(Entry.THEME, VitaBridgeSettingsSearchIndex.search("主题").first())
        assertEquals(Entry.WEBHOOK, VitaBridgeSettingsSearchIndex.search("Webhook").first())
        assertTrue(VitaBridgeSettingsSearchIndex.search("does not exist at all").isEmpty())
    }

    @Test
    fun weatherSearchOnlyReturnsBuiltInSettings() {
        val builtIn = setOf(Entry.WEATHER_AUTO, Entry.WEATHER_LOCATION, Entry.WEATHER_INTERVAL, Entry.WEATHER_REFRESH)
        assertEquals(builtIn, VitaBridgeSettingsSearchIndex.search("天气").toSet())
        assertEquals(builtIn, VitaBridgeSettingsSearchIndex.search("weather").toSet())
        assertTrue(VitaBridgeSettingsSearchIndex.search("LineageOS").isEmpty())
        assertTrue(VitaBridgeSettingsSearchIndex.search("旧版外部天气").isEmpty())
    }

    @Test
    fun stableIdsResolveToEveryExpectedDestination() {
        val entries = VitaBridgeSettingsSearchIndex.entries
        assertEquals(entries.size, entries.map { it.id }.toSet().size)
        assertEquals(Entry.entries, VitaBridgeSettingsSearchIndex.search(""))
        entries.forEach { assertEquals(it, VitaBridgeSettingsSearchIndex.find(it.id)) }

        val settings = setOf(
            Entry.BLUETOOTH_RECONNECT,
            Entry.WEATHER_AUTO, Entry.WEATHER_LOCATION, Entry.WEATHER_INTERVAL, Entry.WEATHER_REFRESH,
            Entry.THEME, Entry.ACCENT, Entry.LANGUAGE, Entry.UNITS, Entry.SCREENSHOTS,
        )
        val notifications = setOf(Entry.CALLS, Entry.VOIP, Entry.SCREEN_ON, Entry.PUSH_HOURS)
        val advanced = setOf(Entry.BOOT, Entry.SYNC_TIME, Entry.AMOLED, Entry.CONTRAST)
        val pages = setOf(
            Entry.PROFILE, Entry.NOTIFICATIONS, Entry.FORWARDED_APPS, Entry.HEALTH_CONNECT, Entry.OUTLETS, Entry.JSONL, Entry.WEBHOOK,
            Entry.BACKUP, Entry.KEEP_ALIVE, Entry.TODAY_LAYOUT, Entry.WATCHFACES, Entry.SCALE_POWER, Entry.ADVANCED,
            Entry.TILES, Entry.NOTIFICATION_RULES, Entry.AUTOMATIONS, Entry.INTEGRATIONS, Entry.DIAGNOSTICS,
            Entry.ABOUT, Entry.FAQ, Entry.SUPPORTED_DEVICES,
        )
        val byDestination = entries.groupBy { it.destination }.mapValues { it.value.toSet() }
        assertEquals(
            mapOf(
                Destination.SETTINGS_ROW to settings,
                Destination.NOTIFICATION_ROW to notifications,
                Destination.ADVANCED_ROW to advanced,
                Destination.PAGE to pages,
            ),
            byDestination,
        )
    }

    @Test
    fun notificationSearchAndOriginalKeysShareNotificationGroupTargets() {
        assertEquals(Entry.NOTIFICATIONS, VitaBridgeSettingsSearchIndex.search("通知转发").first())
        assertEquals(Entry.NOTIFICATIONS, VitaBridgeSettingsSearchIndex.search("notification forwarding").first())
        val keys = mapOf(
            "notification_mode_calls" to Entry.CALLS,
            "notification_support_voip_calls" to Entry.VOIP,
            "notifications_generic_whenscreenon" to Entry.SCREEN_ON,
            "notification_times_enabled" to Entry.PUSH_HOURS,
            "notification_times_start" to Entry.PUSH_HOURS,
            "notification_times_end" to Entry.PUSH_HOURS,
            "notification_times_category" to Entry.PUSH_HOURS,
        )
        keys.forEach { (key, expected) ->
            val target = VitaBridgeSettingsSearchIndex.originalNotificationEntry(key)
            assertEquals(key, expected, target)
            assertEquals(key, Destination.NOTIFICATION_ROW, target?.destination)
        }
        assertEquals(Entry.FORWARDED_APPS, VitaBridgeSettingsSearchIndex.originalNotificationEntry("pref_key_blacklist"))
        assertNull(VitaBridgeSettingsSearchIndex.originalNotificationEntry("unrelated"))
    }
}
