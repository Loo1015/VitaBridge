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
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControlDialog
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControlSlider
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControlSwitch
import nodomain.freeyourgadget.gadgetbridge.devices.cards.QuickControlToggleGroup
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

/**
 * Brand-neutral mapper turning upstream `DeviceCoordinator.getQuickControls(device)` into
 * pure [StitchedQuickControlUiModel] objects with exception isolation per control.
 */
object VitaBridgeDeviceQuickControlMapper {
    fun map(
        context: Context,
        device: GBDevice,
        onChanged: () -> Unit,
    ): List<StitchedQuickControlUiModel> {
        if (!device.isInitialized) return emptyList()
        val raw = runCatching { device.deviceCoordinator.getQuickControls(device) }
            .getOrDefault(emptyList())
        return raw.mapNotNull { control ->
            runCatching {
                if (!control.isVisible(device)) return@mapNotNull null
                when (control) {
                    is QuickControlToggleGroup -> {
                        val current = control.value(device)
                        val options = control.options.map { opt ->
                            StitchedQuickOptionUiModel(
                                value = opt.value,
                                label = opt.label(context),
                                iconRes = opt.icon,
                            )
                        }
                        val currentLabel = options.firstOrNull { it.value == current }?.label
                        StitchedQuickControlUiModel.ToggleGroup(
                            id = control.id,
                            title = context.getString(control.title),
                            iconRes = control.icon,
                            options = options,
                            selectedValue = current,
                            currentLabel = currentLabel,
                            onSelect = { picked ->
                                runCatching { control.onChange(device, context, picked) }
                                onChanged()
                            },
                        )
                    }

                    is QuickControlSwitch -> StitchedQuickControlUiModel.SwitchControl(
                        id = control.id,
                        title = context.getString(control.title),
                        iconRes = control.icon,
                        checked = control.value(device),
                        onChange = { checked ->
                            runCatching { control.onChange(device, context, checked) }
                            onChanged()
                        },
                    )

                    is QuickControlDialog -> {
                        val current = control.value(device)
                        val options = control.options.map { opt ->
                            StitchedQuickOptionUiModel(
                                value = opt.value,
                                label = opt.label(context),
                                iconRes = opt.icon,
                            )
                        }
                        val currentLabel = options.firstOrNull { it.value == current }?.label ?: current
                        StitchedQuickControlUiModel.PickerControl(
                            id = control.id,
                            title = context.getString(control.title),
                            iconRes = control.icon,
                            options = options,
                            selectedValue = current,
                            currentLabel = currentLabel,
                            onSelect = { picked ->
                                runCatching { control.onChange(device, context, picked) }
                                onChanged()
                            },
                        )
                    }

                    is QuickControlSlider -> {
                        val current = control.value(device)
                        StitchedQuickControlUiModel.SliderControl(
                            id = control.id,
                            title = context.getString(control.title),
                            iconRes = control.icon,
                            min = control.min,
                            max = control.max,
                            step = control.step,
                            value = current,
                            formattedValue = control.formatValue(context, current),
                            formatValue = { v -> control.formatValue(context, v) },
                            onChange = { v ->
                                runCatching { control.onChange(device, context, v) }
                                onChanged()
                            },
                        )
                    }

                    else -> null
                }
            }.getOrNull()
        }
    }
}
