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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

/** Shared device-details dialog used by both the device sheet and the tile catalog. */
internal object VitaBridgeDeviceDetailsDialog {
    fun show(ctx: Context, device: GBDevice) {
        val items = buildDeviceDetailItems(
            device.name,
            device.address,
            device.firmwareVersion,
            device.model,
            device.getBatteryLevel(0),
            ctx::getString,
        )
        val title = ctx.getString(R.string.vb_devices_drawer_details)
        fun copy(label: String, text: String, confirmation: String) {
            val clipboard = ctx.getSystemService(ClipboardManager::class.java) ?: return
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            Toast.makeText(ctx, confirmation, Toast.LENGTH_SHORT).show()
        }
        VitaBridgeDialogs.showDetailList(
            context = ctx,
            title = title,
            subtitle = ctx.getText(R.string.vb_devices_details_copy_hint),
            items = items.map { VitaBridgeDialogs.ChoiceItem(it.label, it.value) },
            closeLabel = ctx.getText(R.string.vb_devices_details_close),
            copyAllLabel = ctx.getText(R.string.vb_devices_details_copy_all),
            onCopyItem = { index ->
                val item = items[index]
                copy(item.label, item.value, ctx.getString(R.string.vb_devices_detail_copied, item.label))
            },
            onCopyAll = {
                val summary = items.deviceDetailsClipboardText { label, value ->
                    ctx.getString(R.string.vb_devices_detail_line, label, value)
                }
                copy(title, summary, ctx.getString(R.string.vb_devices_details_copied))
            },
        )
    }
}
