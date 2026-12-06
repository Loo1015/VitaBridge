package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.PermissionsUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgePermissionDialogsTest {

    @Test
    fun overriddenPermissionStringsAreBrandNeutralAndFormatSafelyInEnglish() {
        assertOverriddenPermissionStrings(themedContext(), "Open settings", "Allow all the time")
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun overriddenPermissionStringsAreBrandNeutralAndFormatSafelyInSimplifiedChinese() {
        assertOverriddenPermissionStrings(themedContext(), "去设置", "始终允许")
    }

    @Test
    fun allFourDialogsExposeTitleIconMessageCancelAndCallbacks() {
        val context = themedContext()
        val cases = listOf(
            DialogCase(
                expectedTitle = context.getString(R.string.vb_perm_title_notify_listener),
                expectedMessage = context.getString(
                    R.string.vb_perm_body_notify_listener,
                    context.getString(R.string.vb_perm_action_open_settings),
                ),
                show = { ctx, onConfirm, onAbandon ->
                    VitaBridgePermissionDialogs.showNotifyListenerPermissionsDialog(ctx, onConfirm, onAbandon)
                },
            ),
            DialogCase(
                expectedTitle = context.getString(R.string.vb_perm_title_notify_policy),
                expectedMessage = context.getString(
                    R.string.vb_perm_body_notify_policy,
                    context.getString(R.string.vb_perm_action_open_settings),
                ),
                show = { ctx, onConfirm, onAbandon ->
                    VitaBridgePermissionDialogs.showNotifyPolicyPermissionsDialog(ctx, onConfirm, onAbandon)
                },
            ),
            DialogCase(
                expectedTitle = context.getString(R.string.vb_perm_title_display_over),
                expectedMessage = context.getString(
                    R.string.vb_perm_body_display_over,
                    context.getString(R.string.vb_perm_action_open_settings),
                ),
                show = { ctx, onConfirm, onAbandon ->
                    VitaBridgePermissionDialogs.showDisplayOverOthersPermissionsDialog(ctx, onConfirm, onAbandon)
                },
            ),
            DialogCase(
                expectedTitle = context.getString(R.string.vb_perm_title_background_location),
                expectedMessage = context.getString(R.string.vb_perm_body_background_location, "Allow all the time"),
                show = { ctx, onConfirm, onAbandon ->
                    VitaBridgePermissionDialogs.showBackgroundLocationPermissionsDialog(
                        ctx,
                        "Allow all the time",
                        onConfirm,
                        onAbandon,
                    )
                },
            ),
        )

        for (item in cases) {
            // Confirm path: positive button invokes confirm once and never triggers onAbandon.
            var confirms = 0
            var abandons = 0
            val confirmDialog = item.show(context, Runnable { confirms++ }, Runnable { abandons++ })
            assertTrue(confirmDialog.isShowing)
            assertDialogChrome(confirmDialog, item.expectedTitle, item.expectedMessage)
            confirmDialog.getButton(DialogInterface.BUTTON_POSITIVE)!!.performClick()
            assertFalse(confirmDialog.isShowing)
            assertEquals(1, confirms)
            assertEquals(0, abandons)

            // Negative button path: triggers onAbandon exactly once, even if cancel() follows.
            confirms = 0
            abandons = 0
            val negativeDialog = item.show(context, Runnable { confirms++ }, Runnable { abandons++ })
            negativeDialog.getButton(DialogInterface.BUTTON_NEGATIVE)!!.performClick()
            negativeDialog.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(negativeDialog.isShowing)
            assertEquals(0, confirms)
            assertEquals(1, abandons)

            // Back / scrim cancel path: triggers onAbandon exactly once.
            confirms = 0
            abandons = 0
            val cancelDialog = item.show(context, Runnable { confirms++ }, Runnable { abandons++ })
            cancelDialog.cancel()
            cancelDialog.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(cancelDialog.isShowing)
            assertEquals(0, confirms)
            assertEquals(1, abandons)
        }
    }

    @Test
    @Config(sdk = [30], application = Application::class)
    fun permissionsUtilsDelegatesBackgroundLocationWithSystemOptionLabel() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        activity.setTheme(R.style.GadgetbridgeTheme)
        val expectedLabel = "Allow all the time"
        val pm = Mockito.spy(activity.packageManager)
        Mockito.doReturn(expectedLabel).`when`(pm).getBackgroundPermissionOptionLabel()
        val spiedActivity = Mockito.spy(activity)
        Mockito.doReturn(pm).`when`(spiedActivity).packageManager

        var continues = 0
        var abandons = 0
        PermissionsUtils.showBackgroundLocationPermissionsDialog(
            spiedActivity,
            Runnable { continues++ },
            Runnable { abandons++ },
        )
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(dialog.isShowing)
        assertTrue(
            dialog.visibleTexts().any { it.contains(expectedLabel) },
        )
        dialog.cancel()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, continues)
        assertEquals(1, abandons)
    }

    private fun assertOverriddenPermissionStrings(context: Context, actionLabel: String, bgLocationLabel: String) {
        val formatted = listOf(
            context.getString(R.string.permission_notification_listener, "VitaBridge", actionLabel),
            context.getString(R.string.permission_notification_policy_access, "VitaBridge", actionLabel),
            context.getString(R.string.permission_display_over_other_apps, "VitaBridge", actionLabel),
            context.getString(R.string.permission_location, "VitaBridge", bgLocationLabel),
        )
        for (text in formatted) {
            assertTrue("Formatted string should not be blank", text.isNotBlank())
            assertTrue("Formatted string should mention VitaBridge: $text", text.contains("VitaBridge"))
            assertFalse("Bangle.js leaked into string: $text", text.contains("Bangle.js", ignoreCase = true))
            assertFalse("Gadgetbridge leaked into string: $text", text.contains("Gadgetbridge", ignoreCase = true))
        }
    }

    private fun assertDialogChrome(dialog: AlertDialog, expectedTitle: String, expectedMessage: String) {
        val iconView = dialog.window!!.decorView.descendants().filterIsInstance<ImageView>().firstOrNull()
        assertNotNull("Expected header badge ImageView", iconView)
        assertTrue(iconView!!.isShown)
        assertNotNull("Expected badge icon drawable", iconView.drawable)

        val texts = dialog.visibleTexts()
        assertTrue("Expected title '$expectedTitle' in $texts", expectedTitle in texts)
        assertTrue("Expected message '$expectedMessage' in $texts", expectedMessage in texts)

        val positive = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        val negative = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
        assertNotNull(positive)
        assertNotNull(negative)
        assertTrue(positive!!.isShown && positive.text.isNotBlank())
        assertTrue(negative!!.isShown && negative.text.isNotBlank())
    }

    private fun themedContext(theme: Int = R.style.GadgetbridgeTheme): Context {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        return ContextThemeWrapper(activity, theme)
    }

    private fun AlertDialog.visibleTexts(): List<String> =
        window!!.decorView.descendants().filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
    }

    private data class DialogCase(
        val expectedTitle: String,
        val expectedMessage: String,
        val show: (Context, Runnable, Runnable) -> AlertDialog,
    )
}
