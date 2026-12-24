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

import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppListAdapter
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppListItem
import nodomain.freeyourgadget.gadgetbridge.databinding.ItemNotificationAppDefaultsBinding
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationDefaultAction
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = GBTestApplication::class)
class VitaBridgeNotificationDefaultsUiTest {

    @Test
    fun defaultActionRowIsHiddenAndWhitelistToggleControlsBothStates() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)
        val parent = FrameLayout(context)

        var lastWhitelistEnabled: Boolean? = null
        val adapter = NotificationAppListAdapter(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            onDefaultActionClick = {},
            onWhitelistModeChange = { lastWhitelistEnabled = it },
            onMediaIgnoresListChange = {},
            onCallsIgnoreListChange = {},
            onAppClick = {},
            onAppLongClick = {},
            onAppSwitchChange = { _, _ -> },
            onAppSelectionToggle = {},
        )

        val holder = adapter.onCreateViewHolder(parent, 0)
        val binding = ItemNotificationAppDefaultsBinding.bind(holder.itemView)

        fun submitAndBind(item: NotificationAppListItem.Defaults) {
            var committed = false
            adapter.submitList(listOf(item)) { committed = true }
            val deadline = System.currentTimeMillis() + 5_000L
            while (!committed && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (!committed) Thread.sleep(10L)
            }
            assertTrue("Timed out waiting for AsyncListDiffer commit", committed)
            adapter.onBindViewHolder(holder, 0)
        }

        submitAndBind(
            NotificationAppListItem.Defaults(
                defaultAction = NotificationDefaultAction.SEND,
                mediaIgnoresList = false,
                callsIgnoreList = false,
            ),
        )

        assertEquals(View.GONE, binding.notificationAppDefaultAction.visibility)
        assertEquals(View.VISIBLE, binding.notificationAppWhitelistModeRow.visibility)
        assertFalse(binding.notificationAppWhitelistMode.isChecked)

        binding.notificationAppWhitelistModeRow.performClick()
        assertEquals(true, lastWhitelistEnabled)

        submitAndBind(
            NotificationAppListItem.Defaults(
                defaultAction = NotificationDefaultAction.DO_NOT_SEND,
                mediaIgnoresList = false,
                callsIgnoreList = false,
            ),
        )
        assertTrue(binding.notificationAppWhitelistMode.isChecked)
        binding.notificationAppWhitelistModeRow.performClick()
        assertEquals(false, lastWhitelistEnabled)
    }
}
