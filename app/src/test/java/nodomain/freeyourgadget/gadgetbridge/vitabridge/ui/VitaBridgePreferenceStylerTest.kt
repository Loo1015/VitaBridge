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

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePreferenceStyler.ActionVerb
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePreferenceStyler.RowKind
import org.junit.Assert.assertEquals
import org.junit.Test

class VitaBridgePreferenceStylerTest {

    @Test
    fun fragmentAndSubScreenRowsClassifyAsNavigation() {
        val spec = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = true,
            isPersistent = false,
            key = "pref_debug_notifications",
            dependency = null,
            title = "Notifications",
        )
        assertEquals(RowKind.NAVIGATION, spec.kind)
    }

    @Test
    fun sendAndTestDebugTriggersClassifyAsActionWithVerb() {
        val send = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_debug_notifications_send",
            dependency = null,
            title = "Send NotificationSpec",
        )
        assertEquals(RowKind.ACTION, send.kind)
        assertEquals(ActionVerb.SEND, send.actionVerb)
        assertEquals(R.string.vb_pref_action_send, send.actionVerb?.labelRes)

        val testNotif = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_debug_create_test_notification",
            dependency = null,
            title = "Create test notification",
        )
        assertEquals(RowKind.ACTION, testNotif.kind)
        assertEquals(ActionVerb.TEST, testNotif.actionVerb)
        assertEquals(R.string.vb_pref_action_test, testNotif.actionVerb?.labelRes)

        val addTestDevice = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_debug_add_test_device",
            dependency = null,
            title = "Add test device",
        )
        assertEquals(RowKind.ACTION, addTestDevice.kind)
        assertEquals(ActionVerb.ADD, addTestDevice.actionVerb)
        assertEquals(R.string.vb_pref_action_add, addTestDevice.actionVerb?.labelRes)
    }

    @Test
    fun destructiveActionsClassifyAsDangerAction() {
        val reset = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_debug_notifications_reset",
            dependency = null,
            title = "Reset fields",
        )
        assertEquals(RowKind.DANGER_ACTION, reset.kind)
        assertEquals(ActionVerb.RESET, reset.actionVerb)
        assertEquals(R.string.vb_pref_action_reset, reset.actionVerb?.labelRes)

        val emptyDb = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_debug_empty_database",
            dependency = "dangerous_actions",
            title = "Empty database",
        )
        assertEquals(RowKind.DANGER_ACTION, emptyDb.kind)
        assertEquals(ActionVerb.EMPTY, emptyDb.actionVerb)
        assertEquals(R.string.vb_pref_action_empty, emptyDb.actionVerb?.labelRes)

        val reboot = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_debug_reboot",
            dependency = null,
            title = "Reboot",
        )
        assertEquals(RowKind.DANGER_ACTION, reboot.kind)
        assertEquals(ActionVerb.REBOOT, reboot.actionVerb)
        assertEquals(R.string.vb_pref_action_reboot, reboot.actionVerb?.labelRes)
    }

    @Test
    fun nonSelectableInfoRowHasNoChevronOrPill() {
        val info = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = false,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_debug_database_version",
            dependency = null,
            title = "Database version",
        )
        assertEquals(RowKind.INFO, info.kind)
    }

    @Test
    fun explicitScreenJumpsStayNavigation() {
        val camera = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_debug_activity_camera",
            dependency = null,
            title = "Camera remote",
        )
        assertEquals(RowKind.NAVIGATION, camera.kind)

        val worldClocks = VitaBridgePreferenceStyler.classifyMetadata(
            isCategory = false,
            isInteractiveWidget = false,
            isSelectable = true,
            isNavigationType = false,
            isPersistent = false,
            key = "pref_world_clocks",
            dependency = null,
            title = "World clocks",
        )
        assertEquals(RowKind.NAVIGATION, worldClocks.kind)
    }
}
