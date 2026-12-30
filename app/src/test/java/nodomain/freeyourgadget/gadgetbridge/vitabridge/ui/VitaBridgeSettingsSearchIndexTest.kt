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
            "停止震动" to Entry.CALL_MUTE_PHONE,
            "来电静音" to Entry.CALL_MUTE_PHONE,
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
            "opentracks" to Entry.OPENTRACKS,
            "MAC" to Entry.DEBUG_CONSOLE,
            "add test device" to Entry.DEBUG_CONSOLE,
            "手动添加" to Entry.DEBUG_CONSOLE,
            "调试" to Entry.DEBUG_CONSOLE,
            "OpenTracks" to Entry.OPENTRACKS,
            "Sleep as Android" to Entry.SLEEP_AS_ANDROID,
            "FAQ" to Entry.FAQ,
            "官方导出包" to Entry.VENDOR_MIGRATION,
            "历史迁移" to Entry.VENDOR_MIGRATION,
            "Zepp Life" to Entry.VENDOR_MIGRATION,
            "小米运动健康" to Entry.VENDOR_MIGRATION,
            "Mi Fitness" to Entry.VENDOR_MIGRATION,
            "华为运动健康" to Entry.VENDOR_MIGRATION,
            "vendor migration" to Entry.VENDOR_MIGRATION,
            "应用通话提醒" to Entry.VOIP,
            "应用语音通话提醒" to Entry.VOIP,
            "高级通知规则" to Entry.NOTIFICATION_RULES,
            "通知细则" to Entry.NOTIFICATION_RULES,
            "定时导出任务" to Entry.AUTOMATIONS,
            "定时任务" to Entry.AUTOMATIONS,
            "天气推送" to Entry.WEATHER_AUTO,
            "位置" to Entry.WEATHER_LOCATION,
            "推送间隔" to Entry.WEATHER_INTERVAL,
            "连接与服务" to Entry.KEEP_ALIVE,
        )
        queries.forEach { (query, expected) ->
            assertTrue(query, expected in VitaBridgeSettingsSearchIndex.search(query))
        }
        assertEquals(Entry.THEME, VitaBridgeSettingsSearchIndex.search("主题").first())
        assertEquals(Entry.WEBHOOK, VitaBridgeSettingsSearchIndex.search("Webhook").first())
        assertEquals(Entry.DEBUG_CONSOLE, VitaBridgeSettingsSearchIndex.search("调试").first())
        assertEquals(Entry.OPENTRACKS, VitaBridgeSettingsSearchIndex.search("OpenTracks").first())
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
            Entry.TODAY_LAYOUT, Entry.THEME, Entry.LANGUAGE, Entry.UNITS, Entry.AMOLED, Entry.CONTRAST,
        )
        val notifications = setOf(Entry.CALLS, Entry.VOIP, Entry.CALL_MUTE_PHONE, Entry.SCREEN_ON, Entry.PHONE_DND, Entry.PUSH_HOURS)
        val weather = setOf(Entry.WEATHER_AUTO, Entry.WEATHER_LOCATION, Entry.WEATHER_INTERVAL, Entry.WEATHER_REFRESH)
        val advanced = setOf(
            Entry.BLUETOOTH_RECONNECT, Entry.SCREENSHOTS, Entry.BOOT, Entry.SYNC_TIME,
        )
        val pages = setOf(
            Entry.PROFILE, Entry.NOTIFICATIONS, Entry.FORWARDED_APPS, Entry.HEALTH_CONNECT, Entry.OUTLETS, Entry.JSONL, Entry.WEBHOOK,
            Entry.BACKUP, Entry.VENDOR_MIGRATION, Entry.HC_HISTORY_RECOVERY, Entry.KEEP_ALIVE, Entry.WATCHFACES, Entry.SCALE_POWER, Entry.ADVANCED,
            Entry.TILES, Entry.NOTIFICATION_RULES, Entry.AUTOMATIONS, Entry.INTEGRATIONS,
            Entry.NAVIGATION_APPS, Entry.OPENTRACKS, Entry.SLEEP_AS_ANDROID, Entry.MAPS_SETTINGS, Entry.ELEVATION_SETTINGS,
            Entry.DIAGNOSTICS, Entry.DIAGNOSTICS_FEEDBACK, Entry.DEBUG_CONSOLE, Entry.DISCOVERY_PAIRING, Entry.DEVELOPER_OPTIONS,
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
            "notification_mute_phone_ringer" to Entry.CALL_MUTE_PHONE,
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

    @Test
    fun legacyChartsSettingsEntryIsRemovedFromSearchIndex() {
        assertNull(VitaBridgeSettingsSearchIndex.find("CHARTS_SETTINGS"))
        assertTrue(VitaBridgeSettingsSearchIndex.search("图表设置").isEmpty())
        assertTrue(VitaBridgeSettingsSearchIndex.search("charts").isEmpty())
        assertTrue(VitaBridgeSettingsSearchIndex.search("chart settings").isEmpty())
    }
}
