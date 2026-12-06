package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.view.children
import nodomain.freeyourgadget.gadgetbridge.R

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
    ): AlertDialog {
        val positiveLabel = context.getString(R.string.vb_perm_action_open_settings)
        return showPermissionDialog(
            context = context,
            title = context.getText(R.string.vb_perm_title_notify_listener),
            message = context.getString(R.string.vb_perm_body_notify_listener, positiveLabel),
            positiveLabel = positiveLabel,
            badgeIcon = R.drawable.ic_vb_bell,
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
