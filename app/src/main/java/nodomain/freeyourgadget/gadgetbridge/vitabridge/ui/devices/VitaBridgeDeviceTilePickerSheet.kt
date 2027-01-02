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
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.google.android.material.bottomsheet.BottomSheetDialog
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeBottomSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeMotion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/** Bottom sheet listing all supported device tiles grouped by frequency so users can pin/unpin. */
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
        val supported = snapshot.statuses.filter { it.availability != DeviceTileAvailability.UNSUPPORTED }
        val selected = selectedIds.toSet()
        val full = selected.size >= VitaBridgeDeviceTileCatalog.MAX_TILES

        fun addGroup(titleRes: Int, items: List<DeviceTileStatus>) {
            if (items.isEmpty()) return
            sheet.body.addView(VitaBridgeSurfaces.sectionHeader(context, context.getString(titleRes), topPaddingDp = 10, bottomPaddingDp = 6))
            val (card, rows) = VitaBridgeSurfaces.cardContainer(context, VitaBridgeSurfaces.Level.NESTED)
            items.forEachIndexed { index, status ->
                if (index > 0) rows.addView(VitaBridgeSurfaces.divider(context, horizontalInsetDp = 14))
                rows.addView(buildTileRow(context, status, selected, full) { id ->
                    onAdd(id)
                    sheet.dialog.dismiss()
                })
            }
            sheet.body.addView(card)
        }

        val quick = supported.filter { VitaBridgeDeviceTileCatalog.categoryFor(it.definition.id) == DeviceTileCategory.QUICK_ACTIONS }
        val tools = supported.filter { VitaBridgeDeviceTileCatalog.categoryFor(it.definition.id) == DeviceTileCategory.SETTINGS_TOOLS }
        val info = supported.filter { VitaBridgeDeviceTileCatalog.categoryFor(it.definition.id) == DeviceTileCategory.INFO_DIAGNOSTICS }

        addGroup(R.string.vb_devices_tiles_group_quick, quick)
        addGroup(R.string.vb_devices_tiles_group_tools, tools)

        if (info.isNotEmpty()) {
            val (card, rows) = VitaBridgeSurfaces.cardContainer(context, VitaBridgeSurfaces.Level.NESTED, topMarginDp = 12)
            val body = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                isVisible = false
            }
            val arrow = VitaBridgeRows.chevron(context, marginStartDp = 6).apply { rotation = 90f }
            val toggleRow = VitaBridgeRows.row(
                context = context,
                title = context.getString(R.string.vb_devices_tiles_group_info),
                subtitle = context.getString(R.string.vb_devices_tiles_group_info_collapsed, info.size),
                trailing = arrow,
                showChevron = false,
            ) {
                val expanded = !body.isVisible
                VitaBridgeMotion.toggleExpand(body, expanded, arrow)
            }
            rows.addView(toggleRow.root)
            info.forEach { status ->
                body.addView(VitaBridgeSurfaces.divider(context, horizontalInsetDp = 14))
                body.addView(buildTileRow(context, status, selected, full) { id ->
                    onAdd(id)
                    sheet.dialog.dismiss()
                })
            }
            rows.addView(body)
            sheet.body.addView(card)
        }

        sheet.show()
        return sheet.dialog
    }

    private fun buildTileRow(
        context: Context,
        status: DeviceTileStatus,
        selected: Set<DeviceTileId>,
        full: Boolean,
        onPick: (DeviceTileId) -> Unit,
    ): View {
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
        return VitaBridgeRows.row(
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
            onClick = if (enabled) ({ onPick(def.id) }) else null,
        ).root
    }
}
