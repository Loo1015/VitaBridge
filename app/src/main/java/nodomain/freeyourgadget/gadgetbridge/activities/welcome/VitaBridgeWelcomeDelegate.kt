package nodomain.freeyourgadget.gadgetbridge.activities.welcome

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityVitabridgeWelcomeBinding
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import kotlin.math.abs
import kotlin.math.roundToInt

class VitaBridgeWelcomeDelegate(private val activity: WelcomeActivity) {
    fun show() {
        activity.supportActionBar?.hide()
        val binding = ActivityVitabridgeWelcomeBinding.inflate(activity.layoutInflater)
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        activity.setContentView(binding.root)
        activity.setTopShade(null)
        // AbstractGBActivity pads this container for system bars and the display cutout.
        VitaBridgeUiMode.applyPaperOrBlackBackground(activity.findViewById(android.R.id.content))
        // ActivityTheme also posts a bar update. Keep the welcome canvas visible behind its icons.
        window.decorView.post {
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Color.TRANSPARENT
            } else {
                // Below API 26 the bar cannot be transparent behind the canvas, so match the canvas.
                VitaBridgeUiMode.canvasColor(activity)
            }
        }

        val pager = binding.welcomePager
        pager.adapter = object : FragmentStateAdapter(activity) {
            override fun getItemCount() = PAGE_COUNT

            override fun createFragment(position: Int): Fragment = when (position) {
                0 -> VitaBridgeWelcomeIntroFragment()
                1 -> VitaBridgeWelcomeOverviewFragment()
                else -> VitaBridgeWelcomeStartFragment()
            }
        }

        val skip = activity.welcomeButton(R.string.vb_welcome_skip, WelcomeButtonStyle.QUIET) {
            pager.setCurrentItem(LAST_PAGE, false)
        }
        binding.welcomeSkipContainer.addView(skip, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        val next = activity.welcomeButton(R.string.vb_welcome_continue, WelcomeButtonStyle.PRIMARY) {
            pager.setCurrentItem(pager.currentItem + 1, animateTransitions())
        }
        binding.welcomeContinueContainer.addView(next, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val dots = List(PAGE_COUNT) {
            View(activity).apply {
                background = GradientDrawable().apply { cornerRadius = activity.dp(4).toFloat() }
                binding.welcomeDots.addView(this, LinearLayout.LayoutParams(activity.dp(7), MATCH_PARENT).apply {
                    marginStart = activity.dp(3)
                    marginEnd = activity.dp(3)
                })
            }
        }
        val inactiveColor = activity.getColor(R.color.vb_hair)
        val activeColor = activity.getColor(R.color.vb_teal)
        fun renderDots(progress: Float) {
            dots.forEachIndexed { index, dot ->
                val selection = 1f - abs(progress - index).coerceAtMost(1f)
                val width = (activity.dp(7) + selection * (activity.dp(22) - activity.dp(7))).roundToInt()
                if (dot.layoutParams.width != width) {
                    dot.layoutParams = dot.layoutParams.apply { this.width = width }
                }
                (dot.background as GradientDrawable).setColor(ColorUtils.blendARGB(inactiveColor, activeColor, selection))
            }
        }

        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                pager.setCurrentItem(pager.currentItem - 1, animateTransitions())
            }
        }
        activity.onBackPressedDispatcher.addCallback(activity, back)
        val callbacks = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                val step = position + 1
                binding.welcomeStep.text = activity.getString(R.string.vb_welcome_step_number, step, PAGE_COUNT)
                binding.welcomeStep.contentDescription = activity.getString(
                    R.string.vb_welcome_step_description, step, PAGE_COUNT
                )
                skip.isInvisible = position == LAST_PAGE
                binding.welcomeContinueContainer.isVisible = position != LAST_PAGE
                back.isEnabled = position > 0
            }

            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
                renderDots(position + positionOffset)
            }
        }
        pager.registerOnPageChangeCallback(callbacks)
        callbacks.onPageSelected(pager.currentItem)
        renderDots(pager.currentItem.toFloat())
    }

    companion object {
        private const val EXTRA_PREVIEW = "vitabridge_welcome_preview"
        private const val PAGE_COUNT = 3
        private const val LAST_PAGE = PAGE_COUNT - 1

        fun previewIntent(context: Context): Intent =
            Intent(context, WelcomeActivity::class.java).putExtra(EXTRA_PREVIEW, true)

        @JvmStatic
        fun isPreview(activity: WelcomeActivity): Boolean =
            activity.intent.getBooleanExtra(EXTRA_PREVIEW, false)

        internal fun finishWelcome(activity: WelcomeActivity) {
            if (!isPreview(activity)) {
                GBApplication.getPrefs().preferences.edit().putBoolean("first_run", false).apply()
            }
            activity.finish()
        }

        @JvmStatic
        fun withThemeConfiguration(base: Context): Context {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return base
            // Before Android 12, theme selection does not update the application's night resource qualifier.
            val settings = runCatching {
                ThemeEntryPoint.themeRepository(base).themeSettings.value
            }.getOrNull() ?: return base
            val baseConfiguration = base.resources.configuration
            val nightMode = if (settings.isDark(baseConfiguration)) {
                Configuration.UI_MODE_NIGHT_YES
            } else {
                Configuration.UI_MODE_NIGHT_NO
            }
            val currentNightMode = baseConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            if (currentNightMode == nightMode) return base
            // Start from the base configuration so the app language and every other qualifier survive.
            val configuration = Configuration(baseConfiguration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
            }
            return base.createConfigurationContext(configuration)
        }

        private fun animateTransitions(): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()
    }
}
