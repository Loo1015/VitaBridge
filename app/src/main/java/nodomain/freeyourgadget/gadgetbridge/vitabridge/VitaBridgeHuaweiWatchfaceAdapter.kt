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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import android.net.Uri
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiFwHelper
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiWatchfaceManager
import java.io.File
import java.util.UUID

/**
 * Protocol adapter isolating Honor/Huawei `.hnt`/`.hwt` package inspection and UUID mapping
 * from UI Activities so the Watchface Center UI stays brand-neutral.
 */
object VitaBridgeHuaweiWatchfaceAdapter {
    data class WatchfaceMetadata(
        val title: String,
        val screen: String,
        val isHonor: Boolean,
    )

    @JvmStatic
    fun parseWatchfaceMetadata(
        context: Context,
        file: File,
        expectedExtension: String,
    ): WatchfaceMetadata {
        val helper = HuaweiFwHelper(Uri.fromFile(file), context)
        require(helper.isWatchface) { "文件损坏或表盘格式无法识别" }
        val description = helper.watchfaceDescription
            ?: throw IllegalArgumentException("文件损坏或表盘格式无法识别")
        require(description.isHonor == (expectedExtension == "hnt")) {
            "文件内容与 .$expectedExtension 后缀不符"
        }
        val title = description.title?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("表盘缺少名称或屏幕规格")
        val screen = description.screen?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("表盘缺少名称或屏幕规格")
        return WatchfaceMetadata(
            title = title,
            screen = screen,
            isHonor = description.isHonor,
        )
    }

    @JvmStatic
    fun toWatchfaceUuid(faceId: String): UUID =
        HuaweiWatchfaceManager.toWatchfaceUUID(faceId)
}
