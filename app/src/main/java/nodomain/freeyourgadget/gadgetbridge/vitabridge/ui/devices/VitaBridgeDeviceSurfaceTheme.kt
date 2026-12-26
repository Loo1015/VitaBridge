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
import android.graphics.Color
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

enum class DeviceSurfaceCategory {
    WEARABLE,
    AUDIO,
    SCALE,
}

data class DeviceSurfacePalette(
    @ColorRes val headerBg: Int,
    @ColorRes val pieceBg: Int,
    @ColorRes val amoledHeaderBg: Int,
    @ColorRes val amoledPieceBg: Int,
    @ColorRes val amoledStroke: Int,
    @ColorRes val orbBg: Int,
    @ColorRes val ink: Int,
    @ColorRes val ink2: Int,
    @ColorRes val ink3: Int,
    @ColorRes val controlTrack: Int,
    @ColorRes val barTrack: Int,
    @ColorRes val barFill: Int,
    @ColorRes val dashStroke: Int,
    @ColorRes val dashBg: Int,
)

data class ResolvedDeviceSurfaceColors(
    @ColorInt val headerBg: Int,
    @ColorInt val pieceBg: Int,
    @ColorInt val strokeColor: Int,
    val strokeWidthPx: Int,
    @ColorInt val orbBg: Int,
    @ColorInt val onOrb: Int,
    @ColorInt val ink: Int,
    @ColorInt val ink2: Int,
    @ColorInt val ink3: Int,
    @ColorInt val controlTrack: Int,
    @ColorInt val barTrack: Int,
    @ColorInt val barFill: Int,
    @ColorInt val batteryStroke: Int,
    @ColorInt val dashStroke: Int,
    @ColorInt val dashBg: Int,
)

object VitaBridgeDeviceSurfaceTheme {
    private val TEAL = DeviceSurfacePalette(
        headerBg = R.color.vb_dev_teal_header,
        pieceBg = R.color.vb_dev_teal_piece,
        amoledHeaderBg = R.color.vb_dev_teal_amoled_header,
        amoledPieceBg = R.color.vb_dev_teal_amoled_piece,
        amoledStroke = R.color.vb_dev_teal_amoled_stroke,
        orbBg = R.color.vb_dev_teal_orb,
        ink = R.color.vb_dev_teal_ink,
        ink2 = R.color.vb_dev_teal_ink2,
        ink3 = R.color.vb_dev_teal_ink3,
        controlTrack = R.color.vb_dev_teal_bar_track,
        barTrack = R.color.vb_dev_teal_bar_track,
        barFill = R.color.vb_dev_teal_bar_fill,
        dashStroke = R.color.vb_dev_teal_dash,
        dashBg = R.color.vb_dev_teal_dash_bg,
    )

    private val BLUE = DeviceSurfacePalette(
        headerBg = R.color.vb_dev_blue_header,
        pieceBg = R.color.vb_dev_blue_piece,
        amoledHeaderBg = R.color.vb_dev_blue_amoled_header,
        amoledPieceBg = R.color.vb_dev_blue_amoled_piece,
        amoledStroke = R.color.vb_dev_blue_amoled_stroke,
        orbBg = R.color.vb_dev_blue_orb,
        ink = R.color.vb_dev_blue_ink,
        ink2 = R.color.vb_dev_blue_ink2,
        ink3 = R.color.vb_dev_blue_ink3,
        controlTrack = R.color.vb_dev_blue_track,
        barTrack = R.color.vb_dev_blue_bar_track,
        barFill = R.color.vb_dev_blue_bar_fill,
        dashStroke = R.color.vb_dev_blue_dash,
        dashBg = R.color.vb_dev_blue_dash_bg,
    )

    private val SLATE = DeviceSurfacePalette(
        headerBg = R.color.vb_dev_slate_header,
        pieceBg = R.color.vb_dev_slate_piece,
        amoledHeaderBg = R.color.vb_dev_slate_amoled_header,
        amoledPieceBg = R.color.vb_dev_slate_amoled_piece,
        amoledStroke = R.color.vb_dev_slate_amoled_stroke,
        orbBg = R.color.vb_dev_slate_orb,
        ink = R.color.vb_dev_slate_ink,
        ink2 = R.color.vb_dev_slate_ink2,
        ink3 = R.color.vb_dev_slate_ink3,
        controlTrack = R.color.vb_dev_slate_bar_track,
        barTrack = R.color.vb_dev_slate_bar_track,
        barFill = R.color.vb_dev_slate_bar_fill,
        dashStroke = R.color.vb_dev_slate_dash,
        dashBg = R.color.vb_dev_slate_dash_bg,
    )

    @JvmStatic
    @JvmOverloads
    fun categoryFor(
        kind: DeviceCoordinator.DeviceKind?,
        isScale: Boolean = false,
    ): DeviceSurfaceCategory = when {
        isScale || kind == DeviceCoordinator.DeviceKind.SCALE -> DeviceSurfaceCategory.SCALE
        kind == DeviceCoordinator.DeviceKind.HEADPHONES ||
            kind == DeviceCoordinator.DeviceKind.EARBUDS ||
            kind == DeviceCoordinator.DeviceKind.SPEAKER -> DeviceSurfaceCategory.AUDIO
        else -> DeviceSurfaceCategory.WEARABLE
    }

    @JvmStatic
    @JvmOverloads
    fun iconResFor(
        kind: DeviceCoordinator.DeviceKind?,
        isScale: Boolean = false,
    ): Int = when {
        isScale || kind == DeviceCoordinator.DeviceKind.SCALE -> R.drawable.ic_vb_scale
        kind == DeviceCoordinator.DeviceKind.EARBUDS -> R.drawable.ic_vb_earbuds
        kind == DeviceCoordinator.DeviceKind.HEADPHONES ||
            kind == DeviceCoordinator.DeviceKind.SPEAKER -> R.drawable.ic_vb_headphones
        else -> R.drawable.ic_vb_tab_devices
    }

    @JvmStatic
    fun resolve(context: Context, category: DeviceSurfaceCategory): ResolvedDeviceSurfaceColors {
        val palette = when (category) {
            DeviceSurfaceCategory.WEARABLE -> TEAL
            DeviceSurfaceCategory.AUDIO -> BLUE
            DeviceSurfaceCategory.SCALE -> SLATE
        }
        val amoled = VitaBridgeUiMode.isAmoledBlack(context)
        val contrasting = VitaBridgeUiMode.isContrastingSurfaces(context)
        val useStroke = amoled || contrasting
        val c = { res: Int -> ContextCompat.getColor(context, res) }
        return ResolvedDeviceSurfaceColors(
            headerBg = c(if (amoled) palette.amoledHeaderBg else palette.headerBg),
            pieceBg = c(if (amoled) palette.amoledPieceBg else palette.pieceBg),
            strokeColor = if (useStroke) c(palette.amoledStroke) else Color.TRANSPARENT,
            strokeWidthPx = if (useStroke) VitaBridgeUiMode.dp(context, 1) else 0,
            orbBg = c(palette.orbBg),
            onOrb = c(R.color.vb_dev_on_orb),
            ink = c(palette.ink),
            ink2 = c(palette.ink2),
            ink3 = c(palette.ink3),
            controlTrack = c(palette.controlTrack),
            barTrack = c(palette.barTrack),
            barFill = c(palette.barFill),
            batteryStroke = c(R.color.vb_dev_battery_stroke),
            dashStroke = c(palette.dashStroke),
            dashBg = c(palette.dashBg),
        )
    }
}
