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

import androidx.annotation.DrawableRes
import nodomain.freeyourgadget.gadgetbridge.R
import java.util.Locale

/**
 * Brand-neutral keyword icon resolver shared by Display items sort dialogs and
 * Device Widget slot mockups.
 */
object VitaBridgeDisplayItemIcons {
    @JvmStatic
    @DrawableRes
    fun resolveIcon(key: String?, label: CharSequence?): Int {
        val text = "${key.orEmpty()} ${label?.toString().orEmpty()}".lowercase(Locale.ROOT)
        return when {
            text.anyOf("heart", "hr_", "pulse", "心率") -> R.drawable.ic_vb_heart
            text.anyOf("sleep", "nap", "睡眠", "小睡") -> R.drawable.ic_vb_moon
            text.anyOf("workout", "sport", "exercise", "training", "run", "运动", "锻炼", "训练") -> R.drawable.ic_vb_run
            text.anyOf("alarm", "闹钟") -> R.drawable.ic_vb_bell
            text.anyOf("calendar", "event", "schedule", "日程", "日历") -> R.drawable.ic_vb_cal
            text.anyOf("battery", "电量", "电池") -> R.drawable.ic_vb_battery
            text.anyOf("find", "查找") -> R.drawable.ic_vb_find
            text.anyOf("music", "media", "audio", "音乐", "媒体") -> R.drawable.ic_music_note
            text.anyOf("weather", "天气") -> R.drawable.ic_vb_cloud
            text.anyOf("timer", "stopwatch", "world", "clock", "计时", "秒表", "世界时钟", "时钟") -> R.drawable.ic_timer
            text.anyOf("spo2", "oxygen", "stress", "breath", "health", "pai", "vital", "血氧", "压力", "呼吸", "健康") -> R.drawable.ic_health
            text.anyOf("step", "status", "activity", "chart", "stat", "calorie", "distance", "步数", "状态", "活动", "统计", "热量", "距离") -> R.drawable.ic_vb_chart
            text.anyOf("notif", "message", "sms", "通知", "消息", "短信") -> R.drawable.ic_notifications
            text.anyOf("setting", "more", "shortcut", "control", "设置", "更多", "快捷") -> R.drawable.ic_vb_sliders
            text.anyOf("watchface", "dial", "表盘") -> R.drawable.ic_vb_watchface
            text.anyOf("flashlight", "camera", "bolt", "compass", "手电", "相机", "指南针") -> R.drawable.ic_vb_bolt
            text.anyOf("contact", "phone", "call", "联系人", "电话", "来电") -> R.drawable.ic_vb_person
            text.anyOf("display", "screen", "显示", "屏幕") -> R.drawable.ic_device_display
            else -> R.drawable.ic_dashboard
        }
    }

    private fun String.anyOf(vararg tokens: String): Boolean = tokens.any { this.contains(it) }
}
