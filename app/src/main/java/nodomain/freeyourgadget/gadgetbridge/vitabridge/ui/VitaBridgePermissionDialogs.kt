package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.children
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppListActivity

/**
 * Brand-neutral Direction A permission guide dialogs backing [nodomain.freeyourgadget.gadgetbridge.util.PermissionsUtils].
 *
 * Isolates VitaBridge's styled modal cards, plain-language copy, and one-shot [onAbandon] handling
 * from upstream permission intent wiring.
 */
object VitaBridgePermissionDialogs {
    @JvmStatic
    @JvmOverloads
    fun showNotifyListenerPermissionsDialog(
        context: Context,
        onConfirm: Runnable,
        onAbandon: Runnable? = null,
        sdkInt: Int = Build.VERSION.SDK_INT,
    ): AlertDialog {
        val positiveLabel = context.getString(R.string.vb_perm_action_open_settings)
        val needsRestrictedSettingsGuide = sdkInt >= Build.VERSION_CODES.TIRAMISU
        val message = if (needsRestrictedSettingsGuide) {
            context.getString(R.string.vb_perm_body_notify_listener_api33, positiveLabel)
        } else {
            context.getString(R.string.vb_perm_body_notify_listener, positiveLabel)
        }
        val auxiliaryActions = buildList {
            if (needsRestrictedSettingsGuide) {
                add(
                    context.getString(R.string.vb_perm_action_open_app_info) to {
                        openAppDetailsSettings(context)
                    },
                )
            }
            add(
                context.getString(R.string.vb_perm_action_choose_apps) to {
                    openNotificationAppList(context)
                },
            )
        }
        return showPermissionDialog(
            context = context,
            title = context.getText(R.string.vb_perm_title_notify_listener),
            message = message,
            positiveLabel = positiveLabel,
            badgeIcon = R.drawable.ic_vb_bell,
            auxiliaryActions = auxiliaryActions,
            onAbandon = onAbandon,
            onConfirm = onConfirm,
        )
    }

    @JvmStatic
    @JvmOverloads
    fun showNotifyPolicyPermissionsDialog(
        context: Context,
        onConfirm: Runnable,
        onAbandon: Runnable? = null,
    ): AlertDialog {
        val positiveLabel = context.getString(R.string.vb_perm_action_open_settings)
        return showPermissionDialog(
            context = context,
            title = context.getText(R.string.vb_perm_title_notify_policy),
            message = context.getString(R.string.vb_perm_body_notify_policy, positiveLabel),
            positiveLabel = positiveLabel,
            badgeIcon = R.drawable.ic_vb_moon,
            onAbandon = onAbandon,
            onConfirm = onConfirm,
        )
    }

    @JvmStatic
    @JvmOverloads
    fun showDisplayOverOthersPermissionsDialog(
        context: Context,
        onConfirm: Runnable,
        onAbandon: Runnable? = null,
    ): AlertDialog {
        val positiveLabel = context.getString(R.string.vb_perm_action_open_settings)
        return showPermissionDialog(
            context = context,
            title = context.getText(R.string.vb_perm_title_display_over),
            message = context.getString(R.string.vb_perm_body_display_over, positiveLabel),
            positiveLabel = positiveLabel,
            badgeIcon = R.drawable.ic_vb_sliders,
            onAbandon = onAbandon,
            onConfirm = onConfirm,
        )
    }

    @JvmStatic
    @JvmOverloads
    @RequiresApi(Build.VERSION_CODES.R)
    fun showBackgroundLocationPermissionsDialog(
        activity: Activity,
        onContinue: Runnable,
        onAbandon: Runnable? = null,
    ): AlertDialog = showBackgroundLocationPermissionsDialog(
        context = activity,
        backgroundOptionLabel = activity.packageManager.getBackgroundPermissionOptionLabel(),
        onContinue = onContinue,
        onAbandon = onAbandon,
    )

    @JvmStatic
    @JvmOverloads
    fun showBackgroundLocationPermissionsDialog(
        context: Context,
        backgroundOptionLabel: CharSequence,
        onContinue: Runnable,
        onAbandon: Runnable? = null,
    ): AlertDialog = showPermissionDialog(
        context = context,
        title = context.getText(R.string.vb_perm_title_background_location),
        message = context.getString(R.string.vb_perm_body_background_location, backgroundOptionLabel),
        positiveLabel = context.getText(R.string.vb_perm_action_continue),
        badgeIcon = R.drawable.ic_vb_run,
        onAbandon = onAbandon,
        onConfirm = onContinue,
    )

    private fun showPermissionDialog(
        context: Context,
        title: CharSequence,
        message: CharSequence,
        positiveLabel: CharSequence,
        @DrawableRes badgeIcon: Int,
        auxiliaryActions: List<Pair<CharSequence, () -> Unit>> = emptyList(),
        onAbandon: Runnable?,
        onConfirm: Runnable,
    ): AlertDialog {
        var settled = false
        fun abandonOnce() {
            if (settled) return
            settled = true
            onAbandon?.run()
        }

        val dialog = VitaBridgeDialogs.showConfirm(
            context = context,
            title = title,
            message = message,
            positiveLabel = positiveLabel,
            negativeLabel = context.getText(R.string.vb_perm_action_cancel),
            badgeIcon = badgeIcon,
            onCancel = ::abandonOnce,
            auxiliaryActions = auxiliaryActions.map { (label, action) ->
                // Navigating away leaves the permission flow; settle once so
                // PermissionRequestQueue cancels cleanly instead of popping queued steps on return.
                label to {
                    abandonOnce()
                    action()
                }
            },
            onConfirm = {
                settled = true
                onConfirm.run()
            },
        )
        // VitaBridgeDialogs.showConfirm only wires onCancel to the negative button; bind system cancel too.
        dialog.setOnCancelListener { abandonOnce() }
        findFirstImageView(dialog.window?.decorView)?.apply {
            setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
            setColorFilter(ContextCompat.getColor(context, R.color.vb_teal_ink))
        }
        return dialog
    }

    private fun openNotificationAppList(context: Context) {
        val intent = Intent(context, NotificationAppListActivity::class.java)
        if (context !is Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.vb_permissions_settings_unavailable, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, R.string.vb_permissions_settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun openAppDetailsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.vb_permissions_settings_unavailable, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, R.string.vb_permissions_settings_unavailable, Toast.LENGTH_LONG).show()
        }
    }

    private fun findFirstImageView(view: View?): ImageView? {
        if (view is ImageView) return view
        if (view is ViewGroup) {
            for (child in view.children) {
                findFirstImageView(child)?.let { return it }
            }
        }
        return null
    }
}
