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

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.R

/** Maps the pure lamp state onto the Android view's colour kind. */
internal fun LampState.toViewKind(): VitaBridgeStatusLampView.Kind = when (this) {
    LampState.OK -> VitaBridgeStatusLampView.Kind.OK
    LampState.WARN -> VitaBridgeStatusLampView.Kind.WARN
    LampState.ACTIVE -> VitaBridgeStatusLampView.Kind.ACTIVE
    LampState.OFF -> VitaBridgeStatusLampView.Kind.OFF
}

/**
 * Localizes a resolved lamp label. Screen-specific wording (e.g. an outlet error code) stays at the
 * call site; everything that only depends on the lamp state lives here.
 */
internal fun LampDecision.text(context: Context): CharSequence = when (label) {
    LampLabel.OFF -> context.getString(R.string.vb_outlet_status_off)
    LampLabel.UNCONFIGURED -> context.getString(R.string.vb_lamp_unconfigured)
    LampLabel.ATTENTION, LampLabel.WARNING -> context.getString(R.string.vb_outlet_status_warn)
    LampLabel.NORMAL -> context.getString(R.string.vb_outlet_status_ok)
    LampLabel.ENABLED -> context.getString(R.string.vb_lamp_enabled)
    LampLabel.DISABLED -> context.getString(R.string.vb_lamp_disabled)
    LampLabel.SYNC_OK -> context.getString(R.string.vb_lamp_sync_ok)
    LampLabel.OUTLETS_OFF -> context.getString(R.string.vb_lamp_outlets_off)
    LampLabel.SETUP_PENDING -> context.getString(R.string.vb_lamp_setup_pending)
    LampLabel.AUTO_PENDING -> context.getString(R.string.vb_lamp_auto_pending, count)
    LampLabel.MANUAL_PENDING -> context.getString(R.string.vb_lamp_manual_pending, count)
    LampLabel.ALL_READY -> context.getString(R.string.vb_lamp_all_ready)
    LampLabel.RUNNING -> context.getString(R.string.vb_settings_enabled_outlets)
    LampLabel.RECONNECT -> context.getString(R.string.vb_settings_notifications_reconnect)
    LampLabel.ENABLE -> context.getString(R.string.vb_settings_notifications_enable)
    LampLabel.UNAVAILABLE -> context.getString(R.string.vb_settings_hc_unavailable)
    LampLabel.NOT_GRANTED -> context.getString(R.string.vb_lamp_not_granted)
    LampLabel.PARTIAL -> context.getString(R.string.vb_lamp_granted_count, count, total)
    LampLabel.ALL_GRANTED -> context.getString(R.string.vb_lamp_granted_count, count, total)
    LampLabel.SYNCING -> context.getString(R.string.vb_devices_syncing_now)
    LampLabel.ONLINE -> context.getString(R.string.vb_devices_online)
    LampLabel.CONNECTING -> context.getString(R.string.vb_devices_connecting)
    LampLabel.WAITING_RECONNECT -> context.getString(R.string.vb_devices_waiting_reconnect)
    LampLabel.OFFLINE -> context.getString(R.string.vb_devices_offline)
    LampLabel.MEASURING -> context.getString(R.string.vb_devices_scale_measuring)
    LampLabel.WAITING_WEIGH_IN -> context.getString(R.string.vb_devices_scale_waiting)
    LampLabel.LISTENING -> context.getString(R.string.vb_lamp_listening)
    LampLabel.SLEEPING -> context.getString(R.string.vb_lamp_sleeping)
    LampLabel.YIELDED_TO_VENDOR -> context.getString(R.string.vb_devices_yielded_short)
}

/** Applies a resolved lamp decision to a status lamp view in one call. */
internal fun VitaBridgeStatusLampView.bind(decision: LampDecision, bold: Boolean = false) {
    setLamp(decision.state.toViewKind(), decision.text(context), bold)
}

/**
 * Shows a short "checking…" placeholder while an async status (Health Connect, keep-alive)
 * is being read, so the row never flashes a green lamp before the real state arrives.
 */
internal fun VitaBridgeStatusLampView.bindChecking() {
    bindState(LampState.OFF, context.getString(R.string.vb_settings_hc_pending))
}

/** Applies only the colour state, keeping a call-site-provided label (metric cards, countdowns). */
internal fun VitaBridgeStatusLampView.bindState(state: LampState, text: CharSequence, bold: Boolean = false) {
    setLamp(state.toViewKind(), text, bold)
}
