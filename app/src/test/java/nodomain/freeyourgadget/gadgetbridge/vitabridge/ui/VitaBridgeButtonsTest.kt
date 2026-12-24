package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.google.android.material.button.MaterialButton
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeButtonsTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun measureAndLayout(view: View) {
        val width = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.AT_MOST)
        val height = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(width, height)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun pillHeight(button: AppCompatButton): Int {
        val background = button.background as InsetDrawable
        background.setBounds(0, 0, button.measuredWidth, button.measuredHeight)
        return background.drawable!!.bounds.height()
    }

    @Test
    fun fullUsesA38DpPillInsideA48DpTouchTarget() {
        val button = VitaBridgeButtons.full(context(), "Sync")
        measureAndLayout(button)
        assertEquals(48, button.measuredHeight)
        assertEquals(48, button.minimumHeight)
        assertEquals(38, pillHeight(button))
    }

    @Test
    fun fullCapsCustomPillsAt40Dp() {
        val button = VitaBridgeButtons.full(context(), "Add device", heightDp = 48)
        measureAndLayout(button)
        assertEquals(48, button.measuredHeight)
        assertEquals(40, pillHeight(button))
    }

    @Test
    fun BackupAndMigrateButtonsUseSlimPills() {
        assumeTrue(BuildConfig.FLAVOR == "vitabridge")
        val layout = LayoutInflater.from(context()).inflate(R.layout.activity_data_management, null)
        val buttonIds = listOf(
            R.id.backupToZipButton, R.id.restoreFromZipButton, R.id.vendorImportButton,
            R.id.showContentDataButton, R.id.exportDataButton, R.id.importDataButton,
        )
        for (id in buttonIds) {
            val button = layout.findViewById<MaterialButton>(id)
            measureAndLayout(button)
            assertEquals(button.resources.getResourceEntryName(id), 48, button.measuredHeight)
            assertEquals(38, button.measuredHeight - button.insetTop - button.insetBottom)
            assertEquals(999, button.cornerRadius)
        }
    }

    @Test
    fun fullIsSentenceCaseWithNoElevation() {
        val button: AppCompatButton = VitaBridgeButtons.full(context(), "Save")
        assertNull(button.transformationMethod)
        assertEquals(0f, button.elevation, 0f)
        assertNull(button.stateListAnimator)
    }

    @Test
    fun fullTextColorsComeFromTheSemanticOnColorTokens() {
        val ctx = context()
        val expected = mapOf(
            Tone.PRIMARY to R.color.vb_button_primary_ink,
            Tone.TONAL to R.color.vb_button_tonal_ink,
            Tone.SECONDARY to R.color.vb_ink2,
            Tone.DANGER_SOLID to R.color.vb_on_danger,
            Tone.DANGER_TONAL to R.color.vb_coral,
        )
        for ((tone, colorRes) in expected) {
            val button = VitaBridgeButtons.full(ctx, "T ${tone.name}", tone)
            assertEquals(tone.name, ctx.getColor(colorRes), button.currentTextColor)
        }
    }

    @Test
    fun raisedActionsCastOneShadowAndClearItOnSelection() {
        for (icon in listOf(null, R.drawable.ic_vb_plus)) {
            val wrapper = VitaBridgeButtons.rowCapsule(context(), "Add", Tone.SECONDARY, leadingIconRes = icon)
            measureAndLayout(wrapper)
            val visual = wrapper.getChildAt(0)
            assertEquals(48, wrapper.measuredHeight)
            assertEquals(2f, visual.elevation, 0f)
            if (icon != null) assertEquals(0f, VitaBridgeButtons.pillOf(wrapper).elevation, 0f)
            VitaBridgeButtons.updateRowCapsule(wrapper, "Selected", Tone.TONAL)
            assertEquals(0f, visual.elevation, 0f)
        }
    }

    @Test
    fun fullButtonsNeverCastOutOfBoundsElevationAndSecondaryIsOutlined() {
        val ctx = context()
        for (tone in Tone.entries) {
            val button = VitaBridgeButtons.full(ctx, "T ${tone.name}", tone)
            assertEquals(tone.name, 0f, button.elevation, 0f)
            if (tone == Tone.SECONDARY) {
                val inset = button.background as InsetDrawable
                assertTrue(
                    "Tier-1 Secondary full() must use GradientDrawable vb_bg_pill_secondary_outlined",
                    inset.drawable is GradientDrawable,
                )
            }
        }
    }

    @Test
    fun authKeySecondaryFetchButtonIsFlatOutlinedAndMatchesSlimPillGeometry() {
        assumeTrue(BuildConfig.FLAVOR == "vitabridge")
        val layout = LayoutInflater.from(context()).inflate(R.layout.activity_auth_key, null)
        val button = layout.findViewById<MaterialButton>(R.id.vb_auth_key_cloud_fetch_button)
        measureAndLayout(button)
        assertEquals(0f, button.elevation, 0f)
        assertTrue("Secondary fetch button must carry a visible stroke", button.strokeWidth > 0)
        assertEquals(48, button.measuredHeight)
        assertEquals(38, button.measuredHeight - button.insetTop - button.insetBottom)
        assertEquals(999, button.cornerRadius)
    }

    @Test
    fun fullUsesAFullPillBackgroundForEveryTone() {
        val ctx = context()
        for (tone in Tone.entries) {
            val button = VitaBridgeButtons.full(ctx, "Pill", tone)
            assertNotNull("${tone.name} must have a pill drawable", button.background)
        }
    }

    @Test
    fun fullInvokesTheClickCallback() {
        var clicks = 0
        val button = VitaBridgeButtons.full(context(), "Go") { clicks++ }
        button.performClick()
        assertEquals(1, clicks)
    }

    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rowCapsulePutsA32DpPillInsideA48DpTouchWrapper() {
        val capsule = VitaBridgeButtons.rowCapsule(context(), "手动拉取", Tone.TONAL)
        measureAndLayout(capsule)
        assertEquals(48, capsule.measuredHeight)
        assertEquals(48, capsule.minimumHeight)
        val pill = VitaBridgeButtons.pillOf(capsule)
        assertEquals(32, pill.measuredHeight)
        assertEquals(VitaBridgeUiMode.dp(context(), 32), pill.minimumHeight)
        assertEquals("手动拉取", capsule.contentDescription)
        assertTrue(capsule.isFocusable)
        assertEquals(android.widget.Button::class.java.name, capsule.accessibilityClassName)
        // The wrapper owns the click; the decorative pill must not intercept it.
        assertFalse(pill.isClickable)
    }

    @Test
    fun rowCapsuleClickFiresFromTheWholeTouchTarget() {
        var clicks = 0
        val capsule = VitaBridgeButtons.rowCapsule(context(), "Connect", onClick = { clicks++ })
        capsule.performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun updateRowCapsuleRewritesLabelToneEnabledAndClick() {
        val ctx = context()
        var clicks = 0
        val capsule = VitaBridgeButtons.rowCapsule(ctx, "Connect", Tone.TONAL, onClick = { clicks += 10 })

        VitaBridgeButtons.updateRowCapsule(capsule, "Disconnect", Tone.SECONDARY, onClick = { clicks += 1 })
        val pill = VitaBridgeButtons.pillOf(capsule)
        assertEquals("Disconnect", pill.text)
        assertEquals("Disconnect", capsule.contentDescription)
        assertEquals(ctx.getColor(R.color.vb_ink2), pill.currentTextColor)
        capsule.performClick()
        assertEquals(1, clicks)

        VitaBridgeButtons.updateRowCapsule(capsule, "Granted", Tone.DANGER_TONAL, enabled = false)
        assertEquals(ctx.getColor(R.color.vb_coral), pill.currentTextColor)
        assertFalse(capsule.isEnabled)
        assertFalse(capsule.isClickable)
        assertEquals(VitaBridgeButtons.DISABLED_ALPHA, capsule.alpha, 0.001f)
    }

    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun inlineUsesACompactPillInsideTheSameTouchWrapper() {
        val capsule: FrameLayout = VitaBridgeButtons.inline(context(), "回到今天", Tone.TONAL)
        measureAndLayout(capsule)
        assertEquals(48, capsule.measuredHeight)
        val pill = VitaBridgeButtons.pillOf(capsule)
        assertEquals(28, pill.measuredHeight)
        var clicks = 0
        val clickable = VitaBridgeButtons.inline(context(), "回到今天", onClick = { clicks++ })
        clickable.performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun disabledRowCapsuleAndInlineBlockClicksWithoutDimmingSelf() {
        val ctx = context()
        var clicks = 0
        val capsule = VitaBridgeButtons.rowCapsule(ctx, "前往", onClick = { clicks++ }, enabled = false)
        assertFalse(capsule.isEnabled)
        assertFalse(capsule.isClickable)
        assertFalse(capsule.isFocusable)
        assertEquals(1f, capsule.alpha, 0.001f)
        capsule.performClick()
        assertEquals(0, clicks)

        val inline = VitaBridgeButtons.inline(ctx, "回到今天", onClick = { clicks++ }, enabled = false)
        assertFalse(inline.isEnabled)
        assertFalse(inline.isClickable)
        assertFalse(inline.isFocusable)
        inline.performClick()
        assertEquals(0, clicks)
    }

    @Test
    @Config(sdk = [35])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rowCapsuleGrowsCleanlyAtLargeFontScaleWithoutClipping() {
        val base = context()
        val largeConfig = Configuration(base.resources.configuration).apply { fontScale = 1.5f }
        val largeCtx = base.createConfigurationContext(largeConfig)
        val capsule = VitaBridgeButtons.rowCapsule(largeCtx, "手动拉取", Tone.TONAL)
        measureAndLayout(capsule)
        val pill = VitaBridgeButtons.pillOf(capsule)
        assertTrue(
            "Pill height (${pill.measuredHeight}) must accommodate text + vertical padding at 1.5x font scale",
            pill.measuredHeight >= pill.lineHeight + pill.paddingTop + pill.paddingBottom,
        )
        assertTrue("Outer touch wrapper must stay at least 48px", capsule.measuredHeight >= 48)

        val extraLargeConfig = Configuration(base.resources.configuration).apply { fontScale = 2.0f }
        val extraLargeCtx = base.createConfigurationContext(extraLargeConfig)
        val extraLargeCapsule = VitaBridgeButtons.rowCapsule(extraLargeCtx, "手动拉取", Tone.TONAL)
        measureAndLayout(extraLargeCapsule)
        val extraLargePill = VitaBridgeButtons.pillOf(extraLargeCapsule)
        assertTrue(
            "Pill height (${extraLargePill.measuredHeight}) must grow past 32px at 2.0x font scale",
            extraLargePill.measuredHeight > 32,
        )
    }

    @Test
    fun pillIsADirectOrGrandChildOfTheWrapper() {
        val capsule = VitaBridgeButtons.rowCapsule(context(), "x")
        val pill = capsule.findViewById<TextView>(R.id.vb_button_pill)
        assertNotNull(pill)
        assertTrue(pill.parent is ViewGroup)
        assertEquals(1, capsule.childCount)
    }
}
