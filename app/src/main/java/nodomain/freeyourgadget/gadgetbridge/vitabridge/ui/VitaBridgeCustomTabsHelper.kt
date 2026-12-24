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

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent

/**
 * Shared Custom Tabs launcher that resolves an installed Custom Tabs provider explicitly
 * (avoiding fallback to stock browsers without Custom Tabs support on OEM ROMs) and opens a
 * steady full-screen tab with a pinned toolbar so IME open/close never bounces the layout.
 */
object VitaBridgeCustomTabsHelper {
    val PREFERRED_CUSTOM_TAB_PACKAGES: List<String> = listOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.microsoft.emmx",
        "org.mozilla.firefox",
        "com.brave.browser",
        "com.sec.android.app.sbrowser",
    )

    fun resolvePackage(context: Context): String? = runCatching {
        CustomTabsClient.getPackageName(context, PREFERRED_CUSTOM_TAB_PACKAGES, false)
            ?: CustomTabsClient.getPackageName(context, null, false)
    }.getOrNull()

    fun buildPinnedIntent(toolbarColor: Int? = null): CustomTabsIntent {
        val builder = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setUrlBarHidingEnabled(false)
            .setShareState(CustomTabsIntent.SHARE_STATE_OFF)
        if (toolbarColor != null) {
            builder.setDefaultColorSchemeParams(
                CustomTabColorSchemeParams.Builder()
                    .setToolbarColor(toolbarColor)
                    .build(),
            )
        }
        return builder.build()
    }

    /**
     * Launches [uri] in an in-task full-screen pinned Custom Tab when a provider is available.
     * Returns `true` if launched via a resolved Custom Tabs package, `false` if it fell back
     * to the default browser / `ACTION_VIEW`. Throws [ActivityNotFoundException] only if no
     * handler exists at all.
     */
    fun launchPinned(
        context: Context,
        uri: Uri,
        toolbarColor: Int? = null,
        customTabLauncher: ActivityResultLauncher<Intent>? = null,
    ): Boolean {
        val customTabsPkg = resolvePackage(context)
        val customTabsIntent = buildPinnedIntent(toolbarColor)

        if (customTabsPkg != null) {
            customTabsIntent.intent.setPackage(customTabsPkg)
            customTabsIntent.intent.data = uri
            try {
                if (customTabLauncher != null) {
                    customTabLauncher.launch(customTabsIntent.intent)
                } else {
                    customTabsIntent.launchUrl(context, uri)
                }
                return true
            } catch (_: ActivityNotFoundException) {
                // Fall through to default browser handling.
            }
        }

        try {
            buildPinnedIntent(toolbarColor).launchUrl(context, uri)
        } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
        return false
    }
}
