package nodomain.freeyourgadget.gadgetbridge.activities

import android.app.Activity
import android.util.TypedValue
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.flow.StateFlow
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.applyOverlays
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeSettings
import nodomain.freeyourgadget.gadgetbridge.util.ui.themeStyle
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

/**
 * Themes activities from the user's theme settings.
 */
object ActivityTheme {
    /**
     * Themes [activity] from the current theme settings, and recreates it whenever they change while it is started.
     * Activities that aren't a [LifecycleOwner] are only themed.
     *
     * Call it in `onCreate`, before `super.onCreate`.
     */
    @JvmStatic
    fun apply(activity: Activity, noActionBar: Boolean) {
        apply(activity, noActionBar, ThemeEntryPoint.themeRepository(activity).themeSettings)
    }

    internal fun apply(activity: Activity, noActionBar: Boolean, themeSettings: StateFlow<ThemeSettings>) {
        val applied = themeSettings.value
        val dark = applied.isDark(activity.resources.configuration)
        val preserveTranslucent = VitaBridgeUiMode.isEnabled() && isWindowTranslucent(activity)
        activity.setTheme(applied.themeStyle(dark, noActionBar || preserveTranslucent))
        applied.applyOverlays(activity.theme, dark)
        if (VitaBridgeUiMode.isEnabled()) {
            if (applied.dynamicColorSelected) {
                // The DynamicColors base theme and its contrasting surfaces are already in place.
                val neutralSurfaces = when {
                    dark && applied.amoledBlack -> R.style.ThemeOverlay_VitaBridge_DynamicNeutralSurfaces_Black
                    dark -> R.style.ThemeOverlay_VitaBridge_DynamicNeutralSurfaces_Dark
                    else -> R.style.ThemeOverlay_VitaBridge_DynamicNeutralSurfaces_Light
                }
                activity.theme.applyStyle(neutralSurfaces, true)
            }
            if (preserveTranslucent) {
                activity.theme.applyStyle(R.style.ThemeOverlay_App_Translucent, true)
            } else {
                VitaBridgeUiMode.syncSystemBars(activity)
                activity.window?.decorView?.post {
                    VitaBridgeUiMode.syncSystemBars(activity)
                }
            }
        }
        if (activity is LifecycleOwner) {
            activity.lifecycle.addObserver(ThemeChangeObserver(activity, themeSettings, applied))
        }
    }

    private fun isWindowTranslucent(activity: Activity): Boolean {
        val out = TypedValue()
        return activity.theme.resolveAttribute(android.R.attr.windowIsTranslucent, out, true) && out.data != 0
    }
}
