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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices

import android.content.res.XmlResourceParser
import androidx.annotation.XmlRes
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.GroupSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.ScreenSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.XmlScreenSetting
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.xmlpull.v1.XmlPullParser
import java.util.concurrent.ConcurrentHashMap

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
private val xmlKeyCache = ConcurrentHashMap<Int, Set<String>>()

/** Shared capability helpers for the Devices tab and device settings entry points. */
internal fun hasDeviceSpecificSettings(device: GBDevice): Boolean {
    val coordinator = device.deviceCoordinator
    val spec = coordinator.getDeviceSettings(device)
    val hasDeviceOptions = if (spec != null) {
        spec.items.isNotEmpty()
    } else {
        coordinator.getDeviceSpecificSettings(device)?.allScreens?.isNotEmpty() == true ||
            coordinator.getSupportedLanguageSettings(device) != null
    }
    return hasDeviceOptions ||
        coordinator.supportedDeviceSpecificAuthenticationSettings?.isNotEmpty() == true ||
        coordinator.supportedDeviceSpecificConnectionSettings.isNotEmpty()
}

internal fun hasDeviceSettingsScreen(device: GBDevice, screen: DeviceSpecificSettingsScreen): Boolean {
    val coordinator = device.deviceCoordinator
    val spec = coordinator.getDeviceSettings(device)
    if (spec != null && specHasScreenKey(spec.items, screen.key)) return true
    return coordinator.getDeviceSpecificSettings(device)
        ?.getScreen(screen.key)
        ?.any { it != screen.xml } == true
}

internal fun resolveDeviceSettingsScreenKey(device: GBDevice, candidateKeys: List<String>): String? {
    val coordinator = device.deviceCoordinator
    val spec = coordinator.getDeviceSettings(device)
    val legacy = coordinator.getDeviceSpecificSettings(device)
    for (key in candidateKeys) {
        if (spec != null && specHasScreenKey(spec.items, key)) return key
        val enumXml = DeviceSpecificSettingsScreen.entries.firstOrNull { it.key == key }?.xml
        val legacyScreens = legacy?.getScreen(key)
        if (legacyScreens != null && legacyScreens.any { enumXml == null || it != enumXml }) {
            return key
        }
    }
    return null
}

internal fun resolveHealthSettingsScreenKey(device: GBDevice): String? {
    if (hasDeviceSettingsScreen(device, DeviceSpecificSettingsScreen.HEALTH)) {
        return DeviceSpecificSettingsScreen.HEALTH.key
    }
    val allXml = allDeviceXmlResources(device)
    if (R.xml.devicesettings_heartrate_sleep_alert_activity_stress_spo2 in allXml) {
        return "pref_screen_heartrate_monitoring"
    }
    if (R.xml.devicesettings_heartrate_sleep_alert_activity_stress in allXml ||
        R.xml.devicesettings_heartrate_sleep_activity in allXml
    ) {
        return "heartrate_monitoring_key"
    }
    return null
}

internal fun hasDevicePreferenceKey(device: GBDevice, vararg keys: String): Boolean {
    val coordinator = device.deviceCoordinator
    val spec = coordinator.getDeviceSettings(device)
    if (spec != null) {
        val specKeys = spec.collectAllKeys()
        if (keys.any { it in specKeys }) return true
    }
    val allXml = allDeviceXmlResources(device)
    if (allXml.isEmpty()) return false
    for (xmlRes in allXml) {
        val xmlKeys = xmlPreferenceKeys(xmlRes)
        if (keys.any { it in xmlKeys }) return true
    }
    return false
}

internal fun resolveDevicePreferenceTarget(device: GBDevice, vararg keys: String): Pair<String?, String>? {
    val coordinator = device.deviceCoordinator
    val spec = coordinator.getDeviceSettings(device)
    if (spec != null) {
        for (key in keys) {
            if (spec.containsKey(key)) {
                return spec.findScreenKeyForPreference(key) to key
            }
        }
        val xmlMatch = findKeyInSpecXmlSubScreens(spec.items, keys)
        if (xmlMatch != null) return xmlMatch
    }
    val legacy = coordinator.getDeviceSpecificSettings(device) ?: return null
    val allScreens = legacy.allScreens
    for (key in keys) {
        for (xmlRes in allScreens) {
            if (key in xmlPreferenceKeys(xmlRes)) {
                return legacy.getRootScreenForSubScreen(xmlRes) to key
            }
        }
    }
    return null
}

private fun specHasScreenKey(nodes: List<DeviceSetting>, key: String): Boolean {
    for (node in nodes) {
        when (node) {
            is ScreenSetting -> {
                if (node.key == key) return true
                if (specHasScreenKey(node.children, key)) return true
            }
            is XmlScreenSetting -> {
                if (node.key == key) return true
            }
            is GroupSetting -> {
                if (specHasScreenKey(node.children, key)) return true
            }
            else -> {}
        }
    }
    return false
}

private fun findKeyInSpecXmlSubScreens(nodes: List<DeviceSetting>, keys: Array<out String>): Pair<String?, String>? {
    for (node in nodes) {
        when (node) {
            is XmlScreenSetting -> {
                for (subXml in node.subScreens) {
                    val xmlKeys = xmlPreferenceKeys(subXml)
                    for (key in keys) {
                        if (key in xmlKeys) return node.key to key
                    }
                }
            }
            is ScreenSetting -> {
                for (subXml in node.xmlSubScreens) {
                    val xmlKeys = xmlPreferenceKeys(subXml)
                    for (key in keys) {
                        if (key in xmlKeys) return node.key to key
                    }
                }
                val inner = findKeyInSpecXmlSubScreens(node.children, keys)
                if (inner != null) return inner
            }
            is GroupSetting -> {
                val inner = findKeyInSpecXmlSubScreens(node.children, keys)
                if (inner != null) return inner
            }
            else -> {}
        }
    }
    return null
}

private fun allDeviceXmlResources(device: GBDevice): Set<Int> {
    val out = LinkedHashSet<Int>()
    val coordinator = device.deviceCoordinator
    val spec = coordinator.getDeviceSettings(device)
    if (spec != null) {
        collectSpecXmlResources(spec.items, out)
    }
    coordinator.getDeviceSpecificSettings(device)?.allScreens?.let(out::addAll)
    return out
}

private fun collectSpecXmlResources(nodes: List<DeviceSetting>, out: MutableSet<Int>) {
    for (node in nodes) {
        when (node) {
            is XmlScreenSetting -> out.addAll(node.subScreens)
            is ScreenSetting -> {
                out.addAll(node.xmlSubScreens)
                collectSpecXmlResources(node.children, out)
            }
            is GroupSetting -> collectSpecXmlResources(node.children, out)
            else -> {}
        }
    }
}

private fun xmlPreferenceKeys(@XmlRes xmlRes: Int): Set<String> {
    if (xmlRes == 0) return emptySet()
    xmlKeyCache[xmlRes]?.let { return it }
    val parsed = runCatching {
        val ctx = GBApplication.getContext() ?: return@runCatching emptySet()
        val parser: XmlResourceParser = ctx.resources.getXml(xmlRes)
        val keys = LinkedHashSet<String>()
        try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val key = parser.getAttributeValue(ANDROID_NS, "key")
                    if (!key.isNullOrEmpty()) {
                        keys.add(key)
                    }
                }
                event = parser.next()
            }
        } finally {
            parser.close()
        }
        keys.toSet()
    }.getOrDefault(emptySet())
    xmlKeyCache.putIfAbsent(xmlRes, parsed)
    return xmlKeyCache[xmlRes] ?: parsed
}
