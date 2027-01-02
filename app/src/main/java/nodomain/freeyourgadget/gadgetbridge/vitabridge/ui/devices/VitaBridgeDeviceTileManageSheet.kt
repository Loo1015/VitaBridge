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
import android.content.Intent
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeBottomSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeMotion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/**
 * In-place tile management sheet launched from Device Settings -> Shortcut tiles, so users can
 * pin/unpin device card shortcuts without backing out to the Devices tab.
 */
object VitaBridgeDeviceTileManageSheet {
    fun show(
        context: Context,
        device: GBDevice,
        onChanged: () -> Unit = {},
    ): BottomSheetDialog {
        val address = device.address.orEmpty()
        val isScale = runCatching { VitaBridgeScalePowerManager.isScaleDevice(device) }.getOrDefault(false)
        val kind = runCatching { device.deviceCoordinator.getDeviceKind(device) }.getOrNull()
        val category = VitaBridgeDeviceSurfaceTheme.categoryFor(kind, isScale)
        val hasInlineSections = !isScale && (
            VitaBridgeDeviceBatteryMapper.summarize(device).isMultiBattery ||
                runCatching { device.isInitialized && device.deviceCoordinator.getQuickControls(device).isNotEmpty() }.getOrDefault(false)
            )
        val store = VitaBridgeDeviceTileStore()
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(device)
        val supported = snapshot.statuses.filter { it.availability != DeviceTileAvailability.UNSUPPORTED }
        val selected = snapshot.resolveSelection(store.loadSelection(address), category, hasInlineSections)
            .map { it.definition.id }
            .toMutableList()

        val sheet = VitaBridgeBottomSheet.create(
            context = context,
            title = context.getString(R.string.vb_devices_tiles_manage_title),
            subtitle = context.getString(
                R.string.vb_devices_tiles_manage_sheet_sub,
                VitaBridgeDeviceTileCatalog.MAX_TILES,
            ),
            scrollable = true,
        )

        fun persistAndNotify() {
            store.saveSelection(address, selected)
            LocalBroadcastManager.getInstance(context).sendBroadcast(Intent(DeviceManager.ACTION_DEVICES_CHANGED))
            onChanged()
        }

        fun render() {
            sheet.body.removeAllViews()

            fun addGroup(titleRes: Int, items: List<DeviceTileStatus>, collapsible: Boolean = false) {
                if (items.isEmpty()) return
                if (!collapsible) {
                    sheet.body.addView(VitaBridgeSurfaces.sectionHeader(context, context.getString(titleRes), topPaddingDp = 8, bottomPaddingDp = 6))
                }
                val (card, rows) = VitaBridgeSurfaces.cardContainer(
                    context,
                    VitaBridgeSurfaces.Level.NESTED,
                    topMarginDp = if (collapsible) 12 else 0,
                )
                val target: LinearLayout = if (collapsible) {
                    val body = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        isVisible = false
                    }
                    val arrow = VitaBridgeRows.chevron(context, marginStartDp = 6).apply { rotation = 90f }
                    val header = VitaBridgeRows.row(
                        context = context,
                        title = context.getString(titleRes),
                        subtitle = context.getString(R.string.vb_devices_tiles_group_info_collapsed, items.size),
                        trailing = arrow,
                        showChevron = false,
                    ) {
                        val open = !body.isVisible
                        VitaBridgeMotion.toggleExpand(body, open, arrow)
                    }
                    rows.addView(header.root)
                    rows.addView(body)
                    body
                } else {
                    rows
                }
                items.forEachIndexed { index, status ->
                    if (collapsible || index > 0) {
                        target.addView(VitaBridgeSurfaces.divider(context, horizontalInsetDp = 14))
                    }
                    val def = status.definition
                    val isPinned = def.id in selected
                    val row = VitaBridgeRows.switchRow(
                        context = context,
                        title = context.getString(def.titleRes),
                        checked = isPinned,
                        subtitle = context.getString(def.defaultSubtitleRes),
                        badge = VitaBridgeRows.IconBadge(
                            iconRes = def.iconRes,
                            iconColorRes = if (isPinned) R.color.vb_teal_ink else R.color.vb_ink2,
                            bgColorRes = if (isPinned) R.color.vb_teal_tint else R.color.vb_sunk,
                        ),
                    ) { checked ->
                        if (checked) {
                            if (def.id !in selected) {
                                if (selected.size >= VitaBridgeDeviceTileCatalog.MAX_TILES) {
                                    Toast.makeText(
                                        context,
                                        context.getString(
                                            R.string.vb_devices_tiles_manage_max_toast,
                                            VitaBridgeDeviceTileCatalog.MAX_TILES,
                                        ),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                    render()
                                    return@switchRow
                                }
                                selected.add(def.id)
                                persistAndNotify()
                                render()
                            }
                        } else {
                            if (selected.remove(def.id)) {
                                persistAndNotify()
                                render()
                            }
                        }
                    }
                    target.addView(row.root)
                }
                sheet.body.addView(card)
            }

            addGroup(
                R.string.vb_devices_tiles_group_quick,
                supported.filter { VitaBridgeDeviceTileCatalog.categoryFor(it.definition.id) == DeviceTileCategory.QUICK_ACTIONS },
            )
            addGroup(
                R.string.vb_devices_tiles_group_tools,
                supported.filter { VitaBridgeDeviceTileCatalog.categoryFor(it.definition.id) == DeviceTileCategory.SETTINGS_TOOLS },
            )
            addGroup(
                R.string.vb_devices_tiles_group_info,
                supported.filter { VitaBridgeDeviceTileCatalog.categoryFor(it.definition.id) == DeviceTileCategory.INFO_DIAGNOSTICS },
                collapsible = true,
            )

            val resetBtn = VitaBridgeButtons.full(
                context,
                context.getString(R.string.vb_devices_tiles_manage_reset),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) {
                store.clearSelection(address)
                selected.clear()
                selected.addAll(snapshot.defaultSelection(category, hasInlineSections))
                LocalBroadcastManager.getInstance(context).sendBroadcast(Intent(DeviceManager.ACTION_DEVICES_CHANGED))
                onChanged()
                render()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = VitaBridgeUiMode.dp(context, 14) }
            }
            sheet.body.addView(resetBtn)
        }

        render()
        sheet.show()
        return sheet.dialog
    }
}
