package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Destination
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Entry
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Suggestion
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
            "手机勿扰" to Entry.PHONE_DND,
            "定时勿扰" to Entry.PHONE_DND,
            "zen mode" to Entry.PHONE_DND,
            "do not disturb" to Entry.PHONE_DND,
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
            "计量单位" to Entry.UNITS,
            "imperial" to Entry.UNITS,
            "Open-Meteo" to Entry.WEATHER_AUTO,
            "opentracks" to Entry.INTEGRATIONS,
            "MAC" to Entry.DIAGNOSTICS,
            "add test device" to Entry.DIAGNOSTICS,
            "手动添加" to Entry.DIAGNOSTICS,
            "FAQ" to Entry.FAQ,
            "官方导出包" to Entry.VENDOR_MIGRATION,
            "历史迁移" to Entry.VENDOR_MIGRATION,
            "Zepp Life" to Entry.VENDOR_MIGRATION,
            "小米运动健康" to Entry.VENDOR_MIGRATION,
            "Mi Fitness" to Entry.VENDOR_MIGRATION,
            "华为运动健康" to Entry.VENDOR_MIGRATION,
            "vendor migration" to Entry.VENDOR_MIGRATION,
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
            Entry.THEME, Entry.LANGUAGE, Entry.UNITS,
        )
        val notifications = setOf(Entry.CALLS, Entry.VOIP, Entry.SCREEN_ON, Entry.PHONE_DND, Entry.PUSH_HOURS)
        val weather = setOf(Entry.WEATHER_AUTO, Entry.WEATHER_LOCATION, Entry.WEATHER_INTERVAL, Entry.WEATHER_REFRESH)
        val advanced = setOf(
            Entry.BLUETOOTH_RECONNECT, Entry.SCREENSHOTS, Entry.BOOT, Entry.SYNC_TIME, Entry.AMOLED, Entry.CONTRAST,
        )
        val pages = setOf(
            Entry.PROFILE, Entry.NOTIFICATIONS, Entry.FORWARDED_APPS, Entry.HEALTH_CONNECT, Entry.OUTLETS, Entry.JSONL, Entry.WEBHOOK,
            Entry.BACKUP, Entry.VENDOR_MIGRATION, Entry.KEEP_ALIVE, Entry.TODAY_LAYOUT, Entry.WATCHFACES, Entry.SCALE_POWER, Entry.ADVANCED,
            Entry.TILES, Entry.NOTIFICATION_RULES, Entry.AUTOMATIONS, Entry.INTEGRATIONS, Entry.DIAGNOSTICS,
            Entry.ABOUT, Entry.FAQ, Entry.SUPPORTED_DEVICES,
        )
        val byDestination = entries.groupBy { it.destination }.mapValues { it.value.toSet() }
        assertEquals(
            mapOf(
                Destination.SETTINGS_ROW to settings,
                Destination.NOTIFICATION_ROW to notifications,
                Destination.WEATHER_ROW to weather,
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
            "notification_filter" to Entry.PHONE_DND,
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

    @Test
    fun blankQuerySuggestionsAreExactlyTheFiveBrandNeutralEntries() {
        assertEquals(
            listOf(
                Suggestion.KEEP_ALIVE,
                Suggestion.HEALTH_CONNECT,
                Suggestion.WATCHFACES,
                Suggestion.HEART_RATE,
                Suggestion.PRIVACY,
            ),
            VitaBridgeSettingsSearchIndex.blankQuerySuggestions(),
        )
    }

    @Test
    fun suggestionTapQueriesAreCaseInsensitiveAndNormalized() {
        assertEquals(Suggestion.HEALTH_CONNECT, VitaBridgeSettingsSearchIndex.suggestionForQuery("health connect"))
        assertEquals(Suggestion.HEALTH_CONNECT, VitaBridgeSettingsSearchIndex.suggestionForQuery("  HEALTH   CONNECT  "))
        assertEquals(Suggestion.HEALTH_CONNECT, VitaBridgeSettingsSearchIndex.suggestionForQuery("Health-Connect"))
        assertEquals(Suggestion.HEART_RATE, VitaBridgeSettingsSearchIndex.suggestionForQuery("心率"))
        assertEquals(Suggestion.KEEP_ALIVE, VitaBridgeSettingsSearchIndex.suggestionForQuery("保活"))
        assertEquals(Suggestion.WATCHFACES, VitaBridgeSettingsSearchIndex.suggestionForQuery("表盘"))
        assertEquals(Suggestion.PRIVACY, VitaBridgeSettingsSearchIndex.suggestionForQuery("隐私"))
        assertNull(VitaBridgeSettingsSearchIndex.suggestionForQuery("天气"))
        assertNull(VitaBridgeSettingsSearchIndex.suggestionForQuery("   "))
    }

    @Test
    fun everySuggestionQueryResolvesToARealSettingsEntry() {
        assertTrue(VitaBridgeSettingsSearchIndex.suggestionsResolve())
        VitaBridgeSettingsSearchIndex.blankQuerySuggestions().forEach { suggestion ->
            assertTrue(suggestion.query, VitaBridgeSettingsSearchIndex.search(suggestion.query).isNotEmpty())
        }
    }

    @Test
    fun noResultPredicateOnlyFiresForNonBlankMisses() {
        assertTrue(VitaBridgeSettingsSearchIndex.isNoResult("心率xyz", emptyList()))
        assertTrue(VitaBridgeSettingsSearchIndex.isNoResult("does not exist at all", emptyList()))
        assertTrue(!VitaBridgeSettingsSearchIndex.isNoResult("  ", emptyList()))
        assertTrue(!VitaBridgeSettingsSearchIndex.isNoResult("保活", VitaBridgeSettingsSearchIndex.search("保活")))
        assertTrue(!VitaBridgeSettingsSearchIndex.isNoResult("", emptyList()))
        assertTrue(VitaBridgeSettingsSearchIndex.isNoResult("Health Connect", emptyList()))
    }
}
