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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.debug

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/**
 * Debug-only entry points invoked reflectively from `VitaBridgeDevicesFragment` when
 * `BuildConfig.DEBUG` is true. Keeps zero debug UI code or strings in release builds.
 */
object VitaBridgeDevicesDebugEntry {
    private const val HEADER_TAG = "vb_dev_sandbox_header_btn"

    @JvmStatic
    fun attachHeaderButton(addButton: View) {
        val parent = addButton.parent as? LinearLayout ?: return
        if (parent.findViewWithTag<View>(HEADER_TAG) != null) return
        val ctx = addButton.context
        val chip = VitaBridgeButtons.rowCapsule(
            ctx,
            ctx.getString(R.string.vb_dev_sandbox_chip),
            tone = VitaBridgeButtons.Tone.TONAL,
            horizontalPaddingDp = 12,
            onClick = {
                ctx.startActivity(
                    VitaBridgeDevicesSandboxActivity.createIntent(
                        ctx,
                        VitaBridgeDevicesSandboxActivity.PRESET_ALL,
                    ),
                )
            },
        ).apply {
            tag = HEADER_TAG
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = VitaBridgeUiMode.dp(ctx, 8)
            }
        }
        val insertIndex = parent.indexOfChild(addButton).coerceAtLeast(0)
        parent.addView(chip, insertIndex)
    }

    @JvmStatic
    fun buildEmptyStateCard(context: Context): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val (card, rows) = VitaBridgeSurfaces.cardContainer(context, VitaBridgeSurfaces.Level.SURFACE)
        card.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
            topMargin = dp(14)
        }

        rows.addView(
            TextView(context).apply {
                text = context.getString(R.string.vb_dev_sandbox_card_header)
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                setPadding(dp(16), dp(14), dp(16), dp(4))
            },
        )

        val entries = listOf(
            Triple(
                R.string.vb_debug_lab_entry_title,
                R.string.vb_debug_lab_entry_sub,
                Triple(R.drawable.ic_vb_code, R.color.vb_teal_ink, R.color.vb_teal_tint) to {
                    context.startActivity(VitaBridgeDebugUiLabActivity.createIntent(context))
                },
            ),
            Triple(
                R.string.vb_dev_sandbox_preset_all,
                R.string.vb_dev_sandbox_preset_all_sub,
                Triple(R.drawable.ic_vb_tab_devices, R.color.vb_teal_ink, R.color.vb_teal_tint) to {
                    context.startActivity(
                        VitaBridgeDevicesSandboxActivity.createIntent(
                            context,
                            VitaBridgeDevicesSandboxActivity.PRESET_ALL,
                        ),
                    )
                },
            ),
            Triple(
                R.string.vb_dev_sandbox_preset_tiles,
                R.string.vb_dev_sandbox_preset_tiles_sub,
                Triple(R.drawable.ic_vb_edit, R.color.vb_teal_ink, R.color.vb_teal_tint) to {
                    context.startActivity(
                        VitaBridgeDevicesSandboxActivity.createIntent(
                            context,
                            VitaBridgeDevicesSandboxActivity.PRESET_TILES,
                        ),
                    )
                },
            ),
            Triple(
                R.string.vb_dev_sandbox_preset_audio,
                R.string.vb_dev_sandbox_preset_audio_sub,
                Triple(R.drawable.ic_vb_earbuds, R.color.vb_dev_blue_ink, R.color.vb_dev_blue_header) to {
                    context.startActivity(
                        VitaBridgeDevicesSandboxActivity.createIntent(
                            context,
                            VitaBridgeDevicesSandboxActivity.PRESET_AUDIO,
                        ),
                    )
                },
            ),
            Triple(
                R.string.vb_dev_sandbox_preset_edges,
                R.string.vb_dev_sandbox_preset_edges_sub,
                Triple(R.drawable.ic_vb_battery, R.color.vb_amber_ink, R.color.vb_amber_wash) to {
                    context.startActivity(
                        VitaBridgeDevicesSandboxActivity.createIntent(
                            context,
                            VitaBridgeDevicesSandboxActivity.PRESET_EDGES,
                        ),
                    )
                },
            ),
            Triple(
                R.string.vb_dev_sandbox_appearance,
                R.string.vb_dev_sandbox_appearance_sub,
                Triple(R.drawable.ic_vb_sliders, R.color.vb_ink2, R.color.vb_sunk) to {
                    context.startActivity(
                        VitaBridgeSettingsGroupActivity.createIntent(
                            context,
                            VitaBridgeSettingsGroupActivity.MODE_APPEARANCE,
                        ),
                    )
                },
            ),
        )

        entries.forEachIndexed { index, (titleRes, subRes, iconAndAction) ->
            val (iconSpec, onClick) = iconAndAction
            if (index > 0) {
                rows.addView(VitaBridgeSurfaces.divider(context))
            }
            rows.addView(
                VitaBridgeRows.row(
                    context = context,
                    title = context.getString(titleRes),
                    subtitle = context.getString(subRes),
                    badge = VitaBridgeRows.IconBadge(
                        iconRes = iconSpec.first,
                        iconColorRes = iconSpec.second,
                        bgColorRes = iconSpec.third,
                    ),
                    showChevron = true,
                    onClick = onClick,
                ).root,
            )
        }
        return card
    }
}
