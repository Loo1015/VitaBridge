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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/** Persistent floating bar shown while a device's stitched tiles are in edit mode. */
object VitaBridgeDeviceTileEditBar {
    data class Handle(
        val root: View,
        val titleView: TextView,
    )

    fun create(
        context: Context,
        onReset: () -> Unit,
        onDone: () -> Unit,
    ): Handle {
        val card = VitaBridgeSurfaces.card(context, VitaBridgeSurfaces.Level.NESTED).apply {
            radius = VitaBridgeUiMode.dp(context, 20).toFloat()
            cardElevation = VitaBridgeUiMode.dp(context, 6).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
            strokeWidth = VitaBridgeUiMode.dp(context, 1)
            setStrokeColor(ContextCompat.getColor(context, R.color.vb_hair))
            visibility = View.GONE
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                VitaBridgeUiMode.dp(context, 16),
                VitaBridgeUiMode.dp(context, 8),
                VitaBridgeUiMode.dp(context, 10),
                VitaBridgeUiMode.dp(context, 8),
            )
        }
        val title = TextView(context).apply {
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = VitaBridgeUiMode.dp(context, 8)
            }
        }
        row.addView(title)
        row.addView(
            VitaBridgeButtons.rowCapsule(
                context,
                context.getString(R.string.vb_devices_tiles_reset),
                tone = VitaBridgeButtons.Tone.SECONDARY,
                onClick = onReset,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = VitaBridgeUiMode.dp(context, 4) }
            },
        )
        row.addView(
            VitaBridgeButtons.rowCapsule(
                context,
                context.getString(R.string.vb_devices_tiles_done),
                tone = VitaBridgeButtons.Tone.PRIMARY,
                onClick = onDone,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
            },
        )
        card.addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return Handle(card, title)
    }

    fun update(handle: Handle, visible: Boolean, deviceName: String? = null) {
        handle.root.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            handle.titleView.text = handle.root.context.getString(
                R.string.vb_devices_tiles_editing_title,
                deviceName.orEmpty(),
            )
        }
    }
}
