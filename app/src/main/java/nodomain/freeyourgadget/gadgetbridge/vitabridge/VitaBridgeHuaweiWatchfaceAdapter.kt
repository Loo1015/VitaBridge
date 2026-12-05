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
import nodomain.freeyourgadget.gadgetbridge.R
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
        require(helper.isWatchface) { context.getString(R.string.vb_r2_dev_wf_adapter_invalid_package) }
        val description = helper.watchfaceDescription
            ?: throw IllegalArgumentException(context.getString(R.string.vb_r2_dev_wf_adapter_invalid_package))
        require(description.isHonor == (expectedExtension == "hnt")) {
            context.getString(R.string.vb_r2_dev_wf_compat_ext_mismatch, expectedExtension)
        }
        val title = description.title?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException(context.getString(R.string.vb_r2_dev_wf_adapter_missing_meta))
        val screen = description.screen?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException(context.getString(R.string.vb_r2_dev_wf_adapter_missing_meta))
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
