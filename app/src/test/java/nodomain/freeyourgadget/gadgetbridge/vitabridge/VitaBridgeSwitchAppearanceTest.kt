package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Application
import android.content.Context
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.materialswitch.MaterialSwitch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.databinding.ItemAlarmBinding
import nodomain.freeyourgadget.gadgetbridge.databinding.QuickControlSwitchBinding
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.actionPill
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.primaryButton
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.newVitaBridgeSlimSwitch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeSwitchAppearanceTest {
    @Test
    fun lightThemeSwitches() {
        checkSwitches(themed(R.style.GadgetbridgeTheme))
    }

    @Test
    @Config(qualifiers = "+night")
    fun darkThemeSwitches() {
        checkSwitches(themed(R.style.GadgetbridgeThemeDark))
    }

    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun grantPillHasSeparateVisualAndTouchHeights() {
        val context = themed(R.style.GadgetbridgeTheme)
        val grant = context.actionPill("Grant") {}
        measureAndLayout(grant)
        assertEquals("Tier-2 touch wrapper", 48, grant.measuredHeight)
        val pill = VitaBridgeButtons.pillOf(grant)
        assertEquals("${pill.lineCount} lines, ${pill.lineHeight}px line height", 32, pill.height)

        val requestAll = context.primaryButton("Request all permissions") {}
        measureAndLayout(requestAll)
        assertEquals(VitaBridgeButtons.DEFAULT_FULL_HEIGHT_DP, requestAll.measuredHeight)
    }

    private fun checkSwitches(context: Context) {
        val inflater = LayoutInflater.from(context)
        val alarmToggle: MaterialSwitch = ItemAlarmBinding.inflate(inflater).alarmItemToggle
        val quickToggle: MaterialSwitch = QuickControlSwitchBinding.inflate(inflater).quickControlSwitch

        assertSlimGeometry(context.newVitaBridgeSlimSwitch())
        if (VitaBridgeUiMode.isEnabled()) {
            assertNull(alarmToggle.trackDecorationDrawable)
            assertSlimGeometry(alarmToggle)
            assertSlimGeometry(SwitchCompat(context))
            assertNull(quickToggle.thumbIconDrawable)
            assertEquals(1f, quickToggle.scaleX, 0f)
            assertEquals(1f, quickToggle.scaleY, 0f)
            assertSlimGeometry(quickToggle)
        }
    }

    private fun assertSlimGeometry(toggle: SwitchCompat) {
        for (checked in listOf(false, true)) {
            toggle.isChecked = checked
            toggle.jumpDrawablesToCurrentState()
            measureAndLayout(toggle)
            toggle.draw(Canvas())

            val track = toggle.trackDrawable.bounds
            val thumb = toggle.thumbDrawable.bounds
            assertEquals(44, track.width())
            assertEquals(22, track.height())
            assertEquals(22, thumb.width())
            assertEquals(track.centerY(), thumb.centerY())
            assertEquals(if (checked) track.right - 11 else track.left + 11, thumb.centerX())
        }
    }

    private fun measureAndLayout(view: View) {
        val width = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.AT_MOST)
        val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(width, height)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun themed(style: Int): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), style)
}
