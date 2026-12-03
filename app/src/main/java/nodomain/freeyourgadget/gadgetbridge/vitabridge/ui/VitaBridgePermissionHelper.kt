package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import org.slf4j.LoggerFactory

/** Runtime permission history shared by all GBPermission entry points. */
object VitaBridgePermissionHelper {
    private const val PREF_REQUESTED = "permissions_requested"
    private val log = LoggerFactory.getLogger(VitaBridgePermissionHelper::class.java)

    internal fun recordRequest(permissions: List<String>) {
        val prefs = GBApplication.getPrefs()
        val requested = prefs.getStringSet(PREF_REQUESTED, emptySet()) + permissions
        prefs.preferences.edit { putStringSet(PREF_REQUESTED, requested) }
    }

    internal fun isPermanentlyDenied(activity: Activity, missing: List<String>): Boolean =
        isPermanentlyDenied(activity, missing, GBApplication.getPrefs().getStringSet(PREF_REQUESTED, emptySet()))

    private fun isPermanentlyDenied(activity: Activity, missing: List<String>, requested: Set<String>): Boolean =
        VitaBridgePermissionCatalog.shouldOpenAppSettingsFallback(missing, requested) {
            ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
        }

    internal fun partitionMissing(activity: Activity, missing: List<String>): Pair<List<String>, List<String>> {
        val requested = GBApplication.getPrefs().getStringSet(PREF_REQUESTED, emptySet())
        return missing.partition { !isPermanentlyDenied(activity, listOf(it), requested) }
    }

    internal fun showSettingsFallback(activity: Activity, onAbandon: (() -> Unit)?) {
        if (!VitaBridgeUiMode.isEnabled()) {
            openAppInfo(activity)
            return
        }
        var openedSettings = false
        val dialog = VitaBridgeDialogs.showConfirm(
            context = activity,
            title = activity.getText(R.string.vb_permissions_blocked_title),
            message = activity.getText(R.string.vb_permissions_blocked_message),
            positiveLabel = activity.getText(R.string.vb_permissions_open_settings),
        ) {
            openedSettings = openAppInfo(activity)
        }
        dialog.setOnDismissListener { if (!openedSettings) onAbandon?.invoke() }
    }

    fun openNotificationSettings(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            if (launchSettings(activity, intent)) return
        }
        openAppInfo(activity)
    }

    fun openAppInfo(activity: Activity): Boolean {
        if (launchSettings(activity, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${activity.packageName}".toUri()))) {
            return true
        }
        Toast.makeText(activity, R.string.vb_permissions_settings_unavailable, Toast.LENGTH_LONG).show()
        return false
    }

    private fun launchSettings(activity: Activity, intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        log.warn("Permission settings unavailable: {}", intent.action, e)
        false
    } catch (e: SecurityException) {
        log.warn("Permission settings blocked: {}", intent.action, e)
        false
    }
}
