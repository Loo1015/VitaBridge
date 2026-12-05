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

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.R
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * VitaBridge-styled floating confirmation bubble when a body scale reading is recorded.
 * - Foreground: animated floating MaterialCardView banner anchored below the status bar.
 * - Background: clean system Toast fallback ("体脂秤数据已记录 · XX.X kg").
 */
object VitaBridgeScaleBanner {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var installed = false
    private var resumedActivityRef: WeakReference<Activity>? = null
    private var activeBannerRef: WeakReference<View>? = null
    private var dismissRunnable: Runnable? = null

    @JvmStatic
    fun install(application: Application) {
        if (installed) return
        installed = true
        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    resumedActivityRef = WeakReference(activity)
                }

                override fun onActivityPaused(activity: Activity) {
                    if (resumedActivityRef?.get() === activity) {
                        removeActiveBanner()
                        resumedActivityRef = null
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            }
        )
    }

    @JvmStatic
    fun showScaleRecorded(context: Context, weightKg: Float) {
        showWeightRecorded(context, weightKg)
    }

    /**
     * Stage 1 banner: stable weight recorded. Shows the weight value.
     */
    @JvmStatic
    fun showWeightRecorded(context: Context, weightKg: Float) {
        showBanner(
            context,
            context.getString(R.string.vb_r2_tdy_scale_weight_recorded),
            if (weightKg > 0f) String.format(Locale.US, "%.1f kg", weightKg) else null,
            isSyncedBadge = false,
        )
    }

    /**
     * Stage 2 banner: full body composition synced. Deliberately does NOT repeat the weight
     * value — the kg number was already shown by the stage-1 banner seconds earlier.
     */
    @JvmStatic
    fun showBodyCompositionRecorded(context: Context) {
        showBanner(
            context,
            context.getString(R.string.vb_r2_tdy_scale_comp_recorded),
            context.getString(R.string.vb_r2_tdy_scale_synced),
            isSyncedBadge = true,
        )
    }

    private fun showBanner(context: Context, title: String, badge: String?, isSyncedBadge: Boolean) {
        mainHandler.post {
            val activity = resumedActivityRef?.get()
            if (activity != null && !activity.isFinishing && !activity.isDestroyed) {
                showInActivity(activity, title, badge)
            } else {
                val fallback = if (badge != null && !isSyncedBadge) "$title · $badge" else title
                Toast.makeText(context.applicationContext, fallback, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showInActivity(activity: Activity, title: String, badge: String?) {
        removeActiveBanner()
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val dp = { v: Int -> VitaBridgeUiMode.dp(activity, v) }
        val numTypeface = ResourcesCompat.getFont(activity, R.font.vb_num)

        val statusBarTop = ViewCompat.getRootWindowInsets(decor)
            ?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            ?.top ?: dp(32)

        val card = MaterialCardView(activity).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(8).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(activity, R.color.vb_sheet))
            strokeWidth = dp(1)
            strokeColor = ContextCompat.getColor(activity, R.color.vb_teal_tint)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = statusBarTop + dp(12)
                marginStart = dp(20)
                marginEnd = dp(20)
            }
            alpha = 0f
            translationY = -dp(24).toFloat()
        }

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(16), dp(11))
        }

        row.addView(
            FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                addView(
                    ImageView(activity).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                        setImageResource(R.drawable.ic_vb_scale)
                        setColorFilter(ContextCompat.getColor(activity, R.color.vb_teal_ink))
                    }
                )
            }
        )

        row.addView(
            TextView(activity).apply {
                text = title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(activity, R.color.vb_ink))
                setPadding(dp(10), 0, if (badge != null) dp(10) else 0, 0)
            }
        )

        if (badge != null) {
            row.addView(
                TextView(activity).apply {
                    text = badge
                    textSize = 13f
                    typeface = Typeface.create(numTypeface, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(activity, R.color.vb_teal_ink))
                    setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                }
            )
        }

        card.addView(row)
        card.setOnClickListener { removeActiveBanner() }
        decor.addView(card)
        activeBannerRef = WeakReference(card)

        card.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(240L)
            .start()

        val dismiss = Runnable {
            val current = activeBannerRef?.get()
            if (current === card) {
                card.animate()
                    .alpha(0f)
                    .translationY(-dp(20).toFloat())
                    .setDuration(200L)
                    .withEndAction {
                        (card.parent as? ViewGroup)?.removeView(card)
                        if (activeBannerRef?.get() === card) activeBannerRef = null
                    }
                    .start()
            }
        }
        dismissRunnable = dismiss
        mainHandler.postDelayed(dismiss, 3200L)
    }

    private fun removeActiveBanner() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        activeBannerRef?.get()?.let { v ->
            v.animate().cancel()
            (v.parent as? ViewGroup)?.removeView(v)
        }
        activeBannerRef = null
    }
}
