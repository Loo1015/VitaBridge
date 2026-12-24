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

import android.content.Context
import android.graphics.Typeface
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeBottomSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/** Bottom sheet listing all registered device tiles so the user can pin one to a device. */
object VitaBridgeDeviceTilePickerSheet {
    fun show(
        context: Context,
        snapshot: DeviceTileSnapshot,
        selectedIds: List<DeviceTileId>,
        onAdd: (DeviceTileId) -> Unit,
    ): BottomSheetDialog {
        val sheet = VitaBridgeBottomSheet.create(
            context = context,
            title = context.getString(R.string.vb_devices_tiles_picker_title),
            subtitle = context.getString(
                R.string.vb_devices_tiles_picker_sub,
                VitaBridgeDeviceTileCatalog.MAX_TILES,
            ),
            scrollable = true,
        )
        val (card, rows) = VitaBridgeSurfaces.cardContainer(context, VitaBridgeSurfaces.Level.NESTED)
        val selected = selectedIds.toSet()
        val full = selected.size >= VitaBridgeDeviceTileCatalog.MAX_TILES
        snapshot.statuses.forEachIndexed { index, status ->
            val def = status.definition
            val isSelected = def.id in selected
            val available = status.availability == DeviceTileAvailability.AVAILABLE
            val subtitle = when (status.availability) {
                DeviceTileAvailability.AVAILABLE -> context.getString(def.defaultSubtitleRes)
                DeviceTileAvailability.TEMPORARILY_UNAVAILABLE ->
                    context.getString(R.string.vb_devices_tiles_unavailable_short)
                DeviceTileAvailability.UNSUPPORTED ->
                    context.getString(R.string.vb_devices_tiles_unsupported_short)
            }
            val trailing = if (isSelected) {
                TextView(context).apply {
                    text = context.getString(R.string.vb_devices_tiles_added_tag)
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(context, R.color.vb_teal_ink))
                    setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                    setPadding(
                        VitaBridgeUiMode.dp(context, 10),
                        VitaBridgeUiMode.dp(context, 4),
                        VitaBridgeUiMode.dp(context, 10),
                        VitaBridgeUiMode.dp(context, 4),
                    )
                }
            } else {
                null
            }
            val enabled = available && !isSelected && !full
            val row = VitaBridgeRows.row(
                context = context,
                title = context.getString(def.titleRes),
                subtitle = subtitle,
                badge = VitaBridgeRows.IconBadge(
                    iconRes = def.iconRes,
                    iconColorRes = if (available) R.color.vb_teal_ink else R.color.vb_ink3,
                    bgColorRes = if (available) R.color.vb_teal_tint else R.color.vb_sunk,
                ),
                trailing = trailing,
                showChevron = false,
                enabled = enabled,
                onClick = if (enabled) {
                    {
                        onAdd(def.id)
                        sheet.dialog.dismiss()
                    }
                } else {
                    null
                },
            )
            if (index > 0) {
                rows.addView(VitaBridgeSurfaces.divider(context, horizontalInsetDp = 14))
            }
            rows.addView(row.root)
        }
        sheet.body.addView(card)
        sheet.show()
        return sheet.dialog
    }
}
