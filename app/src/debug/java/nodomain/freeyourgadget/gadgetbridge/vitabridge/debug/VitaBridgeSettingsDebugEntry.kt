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
import android.widget.LinearLayout
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsPage
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/**
 * Debug-only entry point invoked reflectively from `VitaBridgeSettingsTabFragment` when
 * `BuildConfig.DEBUG` is true. Keeps zero debug UI code or strings in release builds.
 */
object VitaBridgeSettingsDebugEntry {

    @JvmStatic
    fun appendDebugCard(context: Context, settings: Any, footer: LinearLayout) {
        val page = settings as? VitaBridgeSettingsPage
        val badge = VitaBridgeRows.IconBadge(
            iconRes = R.drawable.ic_vb_code,
            iconColorRes = R.color.vb_teal_ink,
            bgColorRes = R.color.vb_teal_tint,
        )
        val openLab: () -> Unit = {
            context.startActivity(VitaBridgeDebugUiLabActivity.createIntent(context))
        }
        if (page != null) {
            val debugCard = page.section(topMarginDp = 0)
            (debugCard.layoutParams as? LinearLayout.LayoutParams)?.apply {
                bottomMargin = VitaBridgeUiMode.dp(context, 12)
                debugCard.layoutParams = this
            }
            page.row(
                parent = debugCard,
                title = context.getString(R.string.vb_debug_lab_entry_title),
                subtitle = context.getString(R.string.vb_debug_lab_entry_sub),
                badge = badge,
                showChevron = true,
                onClick = openLab,
            )
        } else {
            VitaBridgeSurfaces.addDivider(footer)
            footer.addView(
                VitaBridgeRows.row(
                    context = context,
                    title = context.getString(R.string.vb_debug_lab_entry_title),
                    subtitle = context.getString(R.string.vb_debug_lab_entry_sub),
                    badge = badge,
                    showChevron = true,
                    onClick = openLab,
                ).root,
            )
        }
    }
}
