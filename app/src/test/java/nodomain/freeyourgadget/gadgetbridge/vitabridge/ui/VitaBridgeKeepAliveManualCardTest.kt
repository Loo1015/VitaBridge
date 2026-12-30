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
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = VitaBridgeCanvasColorTest.ThemeTestApplication::class, qualifiers = "mdpi")
class VitaBridgeKeepAliveManualCardTest {
    private val app: VitaBridgeCanvasColorTest.ThemeTestApplication
        get() = RuntimeEnvironment.getApplication() as VitaBridgeCanvasColorTest.ThemeTestApplication

    private fun lightContext(): Context =
        ContextThemeWrapper(app.withNightMode(Configuration.UI_MODE_NIGHT_NO), R.style.GadgetbridgeTheme)

    private fun darkContext(): Context =
        ContextThemeWrapper(app.withNightMode(Configuration.UI_MODE_NIGHT_YES), R.style.GadgetbridgeThemeDark)

    private fun topRightBadgeOf(card: MaterialCardView): View {
        val inner = card.getChildAt(0) as ViewGroup
        val topRow = inner.getChildAt(0) as ViewGroup
        return topRow.getChildAt(1)
    }

    private fun bottomButtonsOf(card: MaterialCardView): ViewGroup {
        val inner = card.getChildAt(0) as ViewGroup
        return inner.getChildAt(2) as ViewGroup
    }

    @Test
    fun resolveBadgeStateAndActionCoverAllBranches() {
        val primary: () -> Unit = {}

        assertEquals(
            ManualCardBadgeState.PENDING_ACTIONABLE,
            VitaBridgeKeepAliveManualCardSupport.resolveBadgeState(confirmed = false, hasPrimaryAction = true),
        )
        assertSame(
            primary,
            VitaBridgeKeepAliveManualCardSupport.resolveBadgeAction(confirmed = false, onPrimaryAction = primary),
        )

        assertEquals(
            ManualCardBadgeState.PENDING_READ_ONLY,
            VitaBridgeKeepAliveManualCardSupport.resolveBadgeState(confirmed = false, hasPrimaryAction = false),
        )
        assertNull(
            VitaBridgeKeepAliveManualCardSupport.resolveBadgeAction(confirmed = false, onPrimaryAction = null),
        )

        assertEquals(
            ManualCardBadgeState.CONFIRMED_READ_ONLY,
            VitaBridgeKeepAliveManualCardSupport.resolveBadgeState(confirmed = true, hasPrimaryAction = true),
        )
        assertNull(
            VitaBridgeKeepAliveManualCardSupport.resolveBadgeAction(confirmed = true, onPrimaryAction = primary),
        )
    }

    @Test
    fun unconfirmedCardWithPrimaryActionRoutesTopBadgeToSettingsWithoutAutoConfirm() {
        val ctx = lightContext()
        var primaryClicks = 0
        var confirmClicks = 0

        val card = VitaBridgeKeepAliveManualCardSupport.buildManualCard(
            context = ctx,
            title = "Autostart",
            subtitle = "Review manually",
            tip = "Enable autostart in settings",
            confirmed = false,
            primaryActionLabel = "Open settings",
            onPrimaryAction = { primaryClicks++ },
            confirmLabel = "Mark as done",
            onConfirm = { confirmClicks++ },
        )

        val badge = topRightBadgeOf(card)
        assertTrue(badge.isClickable)
        assertTrue(badge.isFocusable)
        assertEquals(Button::class.java.name, badge.accessibilityClassName)
        assertTrue(badge.minimumHeight >= VitaBridgeButtons.TOUCH_TARGET_DP)
        assertEquals(
            ctx.getString(
                R.string.vb_permissions_action_named,
                ctx.getString(R.string.vb_keepalive_manual_pending),
                "Open settings",
            ),
            badge.contentDescription,
        )

        badge.performClick()
        assertEquals(1, primaryClicks)
        assertEquals(0, confirmClicks)

        // Bottom explicit buttons retain their respective responsibilities.
        val buttons = bottomButtonsOf(card)
        assertEquals(2, buttons.childCount)
        buttons.getChildAt(0).performClick()
        assertEquals(2, primaryClicks)
        assertEquals(0, confirmClicks)

        buttons.getChildAt(1).performClick()
        assertEquals(2, primaryClicks)
        assertEquals(1, confirmClicks)
    }

    @Test
    fun unconfirmedCardWithoutPrimaryActionRendersReadOnlyBadgeAndNeverConfirms() {
        val ctx = lightContext()
        var confirmClicks = 0

        val card = VitaBridgeKeepAliveManualCardSupport.buildManualCard(
            context = ctx,
            title = "Recents lock",
            subtitle = "Review manually",
            tip = "Lock app in recents",
            confirmed = false,
            primaryActionLabel = null,
            onPrimaryAction = null,
            confirmLabel = "Mark as locked",
            onConfirm = { confirmClicks++ },
        )

        val badge = topRightBadgeOf(card)
        assertTrue(badge is TextView)
        assertFalse(badge.isClickable)
        assertFalse(badge.isFocusable)
        assertEquals(ctx.getString(R.string.vb_keepalive_manual_pending), (badge as TextView).text)
        assertEquals(ctx.getString(R.string.vb_keepalive_manual_pending), badge.contentDescription)

        badge.performClick()
        assertEquals(0, confirmClicks)

        val buttons = bottomButtonsOf(card)
        assertEquals(1, buttons.childCount)
        buttons.getChildAt(0).performClick()
        assertEquals(1, confirmClicks)
    }

    @Test
    fun confirmedCardRendersReadOnlyGrantedPillAndKeepsUndoInBottomAction() {
        val ctx = lightContext()
        var primaryClicks = 0
        var confirmClicks = 0

        val card = VitaBridgeKeepAliveManualCardSupport.buildManualCard(
            context = ctx,
            title = "Autostart",
            subtitle = "Review manually",
            tip = "Enable autostart in settings",
            confirmed = true,
            primaryActionLabel = "Open settings",
            onPrimaryAction = { primaryClicks++ },
            confirmLabel = "Undo",
            onConfirm = { confirmClicks++ },
        )

        val badge = topRightBadgeOf(card)
        assertTrue(badge is TextView)
        assertFalse(badge.isClickable)
        assertFalse(badge.isFocusable)
        val badgeText = badge as TextView
        assertEquals(ctx.getString(R.string.vb_keepalive_manual_confirmed), badgeText.text)
        assertEquals(ContextCompat.getColor(ctx, R.color.vb_leaf_ink), badgeText.currentTextColor)

        badge.performClick()
        assertEquals(0, primaryClicks)
        assertEquals(0, confirmClicks)

        val buttons = bottomButtonsOf(card)
        buttons.getChildAt(1).performClick()
        assertEquals(1, confirmClicks)
    }

    @Test
    fun pendingBadgeVisualTokensStayDistinctFromTealTonalAndLeafGrantedAcrossThemes() {
        app.setTheme(AppTheme.LIGHT)
        assertPendingBadgeStylingAndContrast(lightContext(), cardSurfaceFallback = null)

        app.setTheme(AppTheme.DARK, amoledBlack = false)
        assertPendingBadgeStylingAndContrast(darkContext(), cardSurfaceFallback = null)

        app.setTheme(AppTheme.DARK, amoledBlack = true)
        assertPendingBadgeStylingAndContrast(darkContext(), cardSurfaceFallback = Color.BLACK)
    }

    private fun assertPendingBadgeStylingAndContrast(ctx: Context, cardSurfaceFallback: Int?) {
        val actionableCard = VitaBridgeKeepAliveManualCardSupport.buildManualCard(
            context = ctx,
            title = "Autostart",
            subtitle = "Review manually",
            tip = "Enable autostart",
            confirmed = false,
            primaryActionLabel = "Open settings",
            onPrimaryAction = {},
            confirmLabel = "Mark as done",
            onConfirm = {},
        )
        val actionablePill = VitaBridgeButtons.pillOf(topRightBadgeOf(actionableCard))
        val amberInk = ContextCompat.getColor(ctx, R.color.vb_amber_ink)
        val amberTint = ContextCompat.getColor(ctx, R.color.vb_amber_tint)
        val tealInk = ContextCompat.getColor(ctx, R.color.vb_teal_ink)
        val leafInk = ContextCompat.getColor(ctx, R.color.vb_leaf_ink)

        assertEquals(amberInk, actionablePill.currentTextColor)
        assertNotEquals(tealInk, actionablePill.currentTextColor)
        assertNotEquals(leafInk, actionablePill.currentTextColor)

        val drawable = actionablePill.background as GradientDrawable
        assertEquals(amberTint, drawable.color?.defaultColor)

        val readOnlyCard = VitaBridgeKeepAliveManualCardSupport.buildManualCard(
            context = ctx,
            title = "Recents lock",
            subtitle = "Review manually",
            tip = "Lock app",
            confirmed = false,
            primaryActionLabel = null,
            onPrimaryAction = null,
            confirmLabel = "Mark as locked",
            onConfirm = {},
        )
        val readOnlyPill = topRightBadgeOf(readOnlyCard) as TextView
        assertEquals(amberInk, readOnlyPill.currentTextColor)
        assertNotEquals(tealInk, readOnlyPill.currentTextColor)
        assertNotEquals(leafInk, readOnlyPill.currentTextColor)

        val baseSurface = cardSurfaceFallback ?: ContextCompat.getColor(ctx, R.color.vb_sheet)
        val effectiveBg = ColorUtils.compositeColors(amberTint, baseSurface)
        val ratio = ColorUtils.calculateContrast(amberInk, effectiveBg)
        assertTrue(
            "vb_amber_ink over vb_amber_tint (on surface 0x${Integer.toHexString(baseSurface)}) contrast=$ratio < 4.5",
            ratio >= 4.5,
        )
    }

    @Test
    fun recentsLockManualCardHasNoPrimaryActionAndRendersReadOnlyAmberBadge() {
        val ctx = lightContext()
        var confirmClicks = 0

        val card = VitaBridgeKeepAliveManualCardSupport.buildRecentsLockManualCard(
            context = ctx,
            confirmed = false,
            onConfirm = { confirmClicks++ },
        )

        val badge = topRightBadgeOf(card)
        assertTrue(badge is TextView)
        assertFalse(badge.isClickable)
        assertFalse(badge.isFocusable)
        val badgeText = badge as TextView
        assertEquals(ctx.getString(R.string.vb_keepalive_manual_pending), badgeText.text)
        assertEquals(ContextCompat.getColor(ctx, R.color.vb_amber_ink), badgeText.currentTextColor)
        badge.performClick()
        assertEquals(0, confirmClicks)

        // Tip mentions manual recents lock without referencing removed App details settings.
        val inner = card.getChildAt(0) as ViewGroup
        val tipBox = inner.getChildAt(1) as ViewGroup
        val tipView = tipBox.getChildAt(0) as TextView
        assertEquals(ctx.getString(R.string.vb_ui_s_c92e95c4), tipView.text)

        // Only the explicit confirmation button appears in the bottom action row.
        val buttons = bottomButtonsOf(card)
        assertEquals(1, buttons.childCount)
        val confirmButton = buttons.getChildAt(0)
        assertEquals(ctx.getString(R.string.vb_keepalive_lock_mark_done), VitaBridgeButtons.pillOf(confirmButton).text)
        confirmButton.performClick()
        assertEquals(1, confirmClicks)
    }

    @Test
    fun autostartManualCardRetainsSettingsButtonAndRoutesTopBadgeToSettings() {
        val ctx = lightContext()
        var openSettingsClicks = 0
        var confirmClicks = 0

        val card = VitaBridgeKeepAliveManualCardSupport.buildAutostartManualCard(
            context = ctx,
            tip = ctx.getString(R.string.vb_keepalive_autostart_tip_generic),
            confirmed = false,
            onOpenSettings = { openSettingsClicks++ },
            onConfirm = { confirmClicks++ },
        )

        val badge = topRightBadgeOf(card)
        assertTrue(badge.isClickable)
        assertTrue(badge.isFocusable)
        badge.performClick()
        assertEquals(1, openSettingsClicks)
        assertEquals(0, confirmClicks)

        val buttons = bottomButtonsOf(card)
        assertEquals(2, buttons.childCount)
        assertEquals(
            ctx.getString(R.string.vb_keepalive_autostart_go_settings),
            VitaBridgeButtons.pillOf(buttons.getChildAt(0)).text,
        )
        buttons.getChildAt(0).performClick()
        assertEquals(2, openSettingsClicks)
        assertEquals(0, confirmClicks)

        buttons.getChildAt(1).performClick()
        assertEquals(2, openSettingsClicks)
        assertEquals(1, confirmClicks)
    }

    @Test
    fun companionFilterSkipsLeScanForBondedOrConnectedDevices() {
        // Bonded and/or connected BLE wearables generally do not emit advertisements (#7279).
        assertFalse(VitaBridgeKeepAliveHelper.shouldUseLeCompanionFilter(usesBluetoothLe = true, isBonded = true, isConnected = true))
        assertFalse(VitaBridgeKeepAliveHelper.shouldUseLeCompanionFilter(usesBluetoothLe = true, isBonded = true, isConnected = false))
        assertFalse(VitaBridgeKeepAliveHelper.shouldUseLeCompanionFilter(usesBluetoothLe = true, isBonded = false, isConnected = true))
        // Only unbonded, disconnected BLE devices need a BLE advertisement scan.
        assertTrue(VitaBridgeKeepAliveHelper.shouldUseLeCompanionFilter(usesBluetoothLe = true, isBonded = false, isConnected = false))
        // Classic Bluetooth devices never use BluetoothLeDeviceFilter.
        assertFalse(VitaBridgeKeepAliveHelper.shouldUseLeCompanionFilter(usesBluetoothLe = false, isBonded = false, isConnected = false))
    }

    @Test
    fun unconfirmedManualConfirmAndPermissionRowUseHighContrastPrimaryTone() {
        val ctx = lightContext()
        val primaryInk = ContextCompat.getColor(ctx, R.color.vb_button_primary_ink)
        val secondaryInk = ContextCompat.getColor(ctx, R.color.vb_ink2)
        val leafInk = ContextCompat.getColor(ctx, R.color.vb_leaf_ink)

        val unconfirmedCard = VitaBridgeKeepAliveManualCardSupport.buildRecentsLockManualCard(
            context = ctx,
            confirmed = false,
            onConfirm = {},
        )
        val confirmPill = VitaBridgeButtons.pillOf(bottomButtonsOf(unconfirmedCard).getChildAt(0))
        assertEquals(primaryInk, confirmPill.currentTextColor)
        assertNotEquals(leafInk, confirmPill.currentTextColor)

        val confirmedCard = VitaBridgeKeepAliveManualCardSupport.buildRecentsLockManualCard(
            context = ctx,
            confirmed = true,
            onConfirm = {},
        )
        val undoPill = VitaBridgeButtons.pillOf(bottomButtonsOf(confirmedCard).getChildAt(0))
        assertEquals(secondaryInk, undoPill.currentTextColor)

        val row = VitaBridgePermissionViews.PermissionRow(
            ctx,
            nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission.LOCATION,
        ) {}
        val grantedView = row.getChildAt(1) as TextView
        val requestView = row.getChildAt(2)
        assertFalse("Granted pill must stay read-only", grantedView.isClickable)
        assertEquals(leafInk, grantedView.currentTextColor)
        assertEquals(primaryInk, VitaBridgeButtons.pillOf(requestView).currentTextColor)
    }
}
