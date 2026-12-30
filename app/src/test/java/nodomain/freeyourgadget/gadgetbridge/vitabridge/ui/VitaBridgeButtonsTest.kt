package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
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
import org.robolectric.Robolectric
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

    @Test
    fun xmlButtonStylesNeverResolveToMagentaInLightOrDarkTheme() {
        assumeTrue(BuildConfig.FLAVOR == "vitabridge")
        val app = RuntimeEnvironment.getApplication()
        val stateSets = listOf(
            "default" to intArrayOf(),
            "enabled" to intArrayOf(android.R.attr.state_enabled),
            "pressed" to intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed),
            "focused" to intArrayOf(android.R.attr.state_enabled, android.R.attr.state_focused),
            "hovered" to intArrayOf(android.R.attr.state_enabled, android.R.attr.state_hovered),
            "checked" to intArrayOf(android.R.attr.state_enabled, android.R.attr.state_checked),
            "disabled" to intArrayOf(-android.R.attr.state_enabled),
        )
        val magentaRgb = Color.MAGENTA and 0x00FFFFFF

        fun assertNoMagenta(label: String, list: ColorStateList?) {
            if (list == null) return
            for ((stateName, states) in stateSets) {
                val resolved = list.getColorForState(states, list.defaultColor)
                assertTrue(
                    "$label [$stateName] resolved to magenta (#${Integer.toHexString(resolved)})",
                    (resolved and 0x00FFFFFF) != magentaRgb,
                )
            }
        }

        fun assertButtonClean(label: String, button: MaterialButton) {
            assertNoMagenta("$label.backgroundTint", button.backgroundTintList)
            assertNoMagenta("$label.rippleColor", button.rippleColor)
            assertNoMagenta("$label.textColors", button.textColors)
            assertNoMagenta("$label.iconTint", button.iconTint)
        }

        val themes = listOf(
            Triple("light", Configuration.UI_MODE_NIGHT_NO, R.style.GadgetbridgeTheme),
            Triple("dark", Configuration.UI_MODE_NIGHT_YES, R.style.GadgetbridgeThemeDark),
        )

        val expectedFilled = mapOf(
            "Widget.VitaBridge.Button.Primary" to (R.color.vb_button_primary_bg to R.color.vb_button_primary_ink),
            "Widget.VitaBridge.Button.Tonal" to (R.color.vb_button_tonal_bg to R.color.vb_button_tonal_ink),
            "Widget.VitaBridge.Button.Secondary" to (R.color.vb_sheet to R.color.vb_ink2),
            "Widget.VitaBridge.Button.Danger" to (R.color.vb_coral to R.color.vb_on_danger),
            "Widget.VitaBridge.Button.DangerTonal" to (R.color.vb_coral_tint to R.color.vb_coral),
            "Widget.VitaBridge.Button.RowCapsule" to (R.color.vb_button_tonal_bg to R.color.vb_button_tonal_ink),
        )
        val expectedTransparent = listOf(
            "Widget.VitaBridge.Button.Text",
            "Widget.VitaBridge.Button.TextQuiet",
            "Widget.VitaBridge.Button.TextInner",
            "Widget.VitaBridge.Button.Dismiss",
        )

        for ((themeName, nightMode, themeRes) in themes) {
            val config = Configuration(app.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
            }
            val themedCtx = ContextThemeWrapper(app.createConfigurationContext(config), themeRes)
            val inflater = LayoutInflater.from(themedCtx)

            val pairingRoot = inflater.inflate(R.layout.activity_device_pairing, null)
            for (id in listOf(
                R.id.pairing_diagnostics,
                R.id.pairing_cancel,
                R.id.pairing_dont_bond,
                R.id.pairing_change_auth_key,
                R.id.pairing_bond,
                R.id.pairing_retry,
            )) {
                val btn = pairingRoot.findViewById<MaterialButton>(id)
                assertNotNull("$themeName pairing button $id missing", btn)
                assertButtonClean("$themeName/activity_device_pairing/${themedCtx.resources.getResourceEntryName(id)}", btn)
            }

            val permissionsRoot = inflater.inflate(R.layout.activity_device_permissions, null)
            val permissionsDone = permissionsRoot.findViewById<MaterialButton>(R.id.device_permissions_done)
            assertButtonClean("$themeName/activity_device_permissions/device_permissions_done", permissionsDone)
            assertEquals(
                "$themeName device_permissions_done background must be transparent",
                Color.TRANSPARENT,
                permissionsDone.backgroundTintList?.defaultColor,
            )

            val noticeRoot = inflater.inflate(R.layout.dashboard_notice, null)
            for (id in listOf(
                R.id.dashboard_notice_dismiss,
                R.id.dashboard_notice_secondary,
                R.id.dashboard_notice_primary,
            )) {
                val btn = noticeRoot.findViewById<MaterialButton>(id)
                assertButtonClean("$themeName/dashboard_notice/${themedCtx.resources.getResourceEntryName(id)}", btn)
                assertEquals(
                    "$themeName dashboard_notice/${themedCtx.resources.getResourceEntryName(id)} background must be transparent",
                    Color.TRANSPARENT,
                    btn.backgroundTintList?.defaultColor,
                )
            }

            val discoveryRoot = inflater.inflate(R.layout.activity_discovery, null)
            val discoveryStart = discoveryRoot.findViewById<MaterialButton>(R.id.discovery_start)
            assertButtonClean("$themeName/activity_discovery/discovery_start", discoveryStart)

            for ((styleName, colorPair) in expectedFilled) {
                val (bgRes, inkRes) = colorPair
                val attrs = Robolectric.buildAttributeSet()
                    .setStyleAttribute("@style/$styleName")
                    .build()
                val btn = MaterialButton(themedCtx, attrs)
                assertButtonClean("$themeName/$styleName", btn)
                assertEquals(
                    "$themeName/$styleName backgroundTint must preserve Direction A token",
                    themedCtx.getColor(bgRes),
                    btn.backgroundTintList?.defaultColor,
                )
                assertEquals(
                    "$themeName/$styleName textColor must preserve Direction A token",
                    themedCtx.getColor(inkRes),
                    btn.currentTextColor,
                )
            }

            for (styleName in expectedTransparent) {
                val attrs = Robolectric.buildAttributeSet()
                    .setStyleAttribute("@style/$styleName")
                    .build()
                val btn = MaterialButton(themedCtx, attrs)
                assertButtonClean("$themeName/$styleName", btn)
                assertEquals(
                    "$themeName/$styleName backgroundTint must be transparent",
                    Color.TRANSPARENT,
                    btn.backgroundTintList?.defaultColor,
                )
            }
        }
    }
}
