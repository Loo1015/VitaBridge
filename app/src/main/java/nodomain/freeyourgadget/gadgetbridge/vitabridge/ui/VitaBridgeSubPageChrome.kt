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
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity

/**
 * Wraps any existing Activity layout (preserving ViewBinding references and all view IDs)
 * inside the unified Direction A top chrome, hiding the legacy support ActionBar and top shade.
 */
object VitaBridgeSubPageChrome {

    class Handle internal constructor(
        val headerHandle: VitaBridgePageScaffold.HeaderHandle,
        val trailing: View?,
    ) {
        fun setTitle(title: CharSequence) {
            headerHandle.titleView.text = title
        }

        fun setSubtitle(subtitle: CharSequence?) {
            headerHandle.subtitleView.text = subtitle
            headerHandle.subtitleView.visibility = if (subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
        }
    }

    @JvmStatic
    @JvmOverloads
    fun wrap(
        activity: AppCompatActivity,
        title: CharSequence,
        subtitle: CharSequence? = null,
        trailing: View? = null,
        onBack: () -> Unit = { activity.onBackPressedDispatcher.onBackPressed() },
        avoidKeyboard: Boolean = true,
    ): Handle? {
        if (!VitaBridgeUiMode.isEnabled()) return null

        activity.supportActionBar?.hide()
        if (activity is AbstractGBActivity) {
            activity.setTopShade(null)
        }
        VitaBridgeUiMode.syncSystemBars(activity)

        val contentFrame = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
        if (contentFrame.childCount == 0) return null
        val existingRoot = contentFrame.getChildAt(0)

        // Idempotency guard if wrap() is called twice.
        if (existingRoot.getTag(R.id.vb_pref_styler_tag) == WRAP_TAG) {
            return existingRoot.getTag(R.id.vb_settings_header) as? Handle
        }

        contentFrame.removeView(existingRoot)
        ViewCompat.setOnApplyWindowInsetsListener(contentFrame, null)
        contentFrame.setPadding(0, 0, 0, 0)

        val headerHandle = VitaBridgePageScaffold.buildHeader(
            context = activity,
            title = title,
            subtitle = subtitle,
            trailing = trailing,
            onBack = onBack,
        )

        val canvas = VitaBridgeUiMode.canvasColor(activity)
        val wrapper = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvas)
            clipChildren = true
            clipToPadding = true
            setTag(R.id.vb_pref_styler_tag, WRAP_TAG)
        }

        val baseTypes = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        val insetTypes = if (avoidKeyboard) baseTypes or WindowInsetsCompat.Type.ime() else baseTypes
        ViewCompat.setOnApplyWindowInsetsListener(wrapper) { v, insets ->
            val safeArea: Insets = insets.getInsets(insetTypes)
            v.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }

        wrapper.addView(
            headerHandle.header,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        wrapper.addView(
            existingRoot,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ),
        )

        val handle = Handle(headerHandle, trailing)
        wrapper.setTag(R.id.vb_settings_header, handle)
        contentFrame.addView(
            wrapper,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        return handle
    }

    @JvmStatic
    @JvmOverloads
    fun actionPill(
        context: Context,
        label: CharSequence,
        tone: VitaBridgeButtons.Tone = VitaBridgeButtons.Tone.PRIMARY,
        onClick: Runnable,
    ): View = VitaBridgeButtons.rowCapsule(
        context = context,
        text = label,
        tone = tone,
        horizontalPaddingDp = 14,
        onClick = { onClick.run() },
    )

    @JvmStatic
    fun styleSegmentedTrack(container: ViewGroup, buttons: List<TextView>, selectedIndex: Int) {
        val ctx = container.context
        val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val selectedBg = ContextCompat.getColor(
            ctx,
            if (isDark) R.color.vb_button_primary_bg else R.color.vb_sheet,
        )
        val selectedInk = ContextCompat.getColor(
            ctx,
            if (isDark) R.color.vb_button_primary_ink else R.color.vb_ink,
        )
        val unselectedInk = ContextCompat.getColor(ctx, R.color.vb_ink2)
        val radius = VitaBridgeUiMode.dp(ctx, 999).toFloat()
        val elev = if (isDark) 0f else VitaBridgeUiMode.dp(ctx, 1).toFloat()

        container.setBackgroundResource(R.drawable.vb_bg_pill_sunk)
        buttons.forEachIndexed { index, button ->
            val selected = index == selectedIndex
            button.isSelected = selected
            button.setTextColor(if (selected) selectedInk else unselectedInk)
            button.elevation = if (selected) elev else 0f
            button.background = if (selected) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(selectedBg)
                }
            } else {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = radius
                    setColor(Color.TRANSPARENT)
                }
            }
        }
    }

    private const val WRAP_TAG = "vb_subpage_chrome_wrap"
}
