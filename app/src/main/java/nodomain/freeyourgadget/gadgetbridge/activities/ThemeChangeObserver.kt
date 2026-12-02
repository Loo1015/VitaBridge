package nodomain.freeyourgadget.gadgetbridge.activities

import android.app.Activity
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeSettings

/**
 * Recreates an activity when the theme settings differ from [appliedSettings], the ones it was themed with. It only
 * checks while the activity is started, so an activity in the background is recreated when it is shown again.
 *
 * The activity is recreated after the current UI event finishes, not during it. A setting changed from a dialog button
 * would otherwise recreate the activity before the dialog is dismissed, and the recreated activity would show the
 * dialog again.
 *
 * On Android 12+, changing [ThemeSettings.theme] also updates [android.app.UiModeManager.setApplicationNightMode],
 * which triggers an OS configuration-change recreation with updated `values-night` resources. Deferring the fallback
 * recreate avoids double-recreating and flashing stale day/night resources.
 *
 * [ActivityTheme.apply] attaches it with the same settings that it applies.
 */
class ThemeChangeObserver(
    private val activity: Activity,
    private val themeSettings: StateFlow<ThemeSettings>,
    private val appliedSettings: ThemeSettings,
) : DefaultLifecycleObserver {
    private var pendingRecreate: Runnable? = null

    override fun onCreate(owner: LifecycleOwner) {
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val updated = themeSettings.first { it != appliedSettings }
                val decor = activity.window?.decorView ?: return@repeatOnLifecycle
                val runnable = Runnable {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        activity.recreate()
                    }
                }
                pendingRecreate = runnable
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && updated.theme != appliedSettings.theme) {
                    decor.postDelayed(runnable, 220L)
                } else {
                    decor.post(runnable)
                }
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        pendingRecreate?.let { activity.window?.decorView?.removeCallbacks(it) }
        pendingRecreate = null
    }
}
