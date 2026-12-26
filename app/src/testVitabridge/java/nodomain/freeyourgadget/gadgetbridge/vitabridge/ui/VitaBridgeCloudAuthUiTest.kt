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

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.text.InputType
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.text.method.SingleLineTransformationMethod
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import io.mockk.every
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.AssistantPromptTemplate
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudAuthCapabilities
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudV1Session
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudClient
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeCloudAuthUiTest : TestBase() {

    private val repoRoot: File = locateRepoRoot()

    private fun localizedContext(locale: Locale): Context {
        val cfg = Configuration(app.resources.configuration).apply { setLocale(locale) }
        return app.createConfigurationContext(cfg)
    }

    @Test
    fun accountPageDisplaysAndCopiesFullEmailOrLegacyMaskedEmail() {
        val legacy = CloudV1Session("https://example.com", "vb_test", "access", "refresh", emailMasked = "a***e@example.com")
        mockkConstructor(VitaBridgeSecretStore::class)
        try {
            for (session in listOf(legacy.copy(emailFull = "alice@example.com"), legacy)) {
                every { anyConstructed<VitaBridgeSecretStore>().cloudV1Session() } returns session
                val activity = Robolectric.buildActivity(VitaBridgeAccountActivity::class.java).setup().get()
                val expected = session.emailFull ?: legacy.emailMasked
                val views = descendants(activity.findViewById(android.R.id.content)).filterIsInstance<TextView>().toList()
                val value = views.single { it.text.toString() == expected }
                if (session.emailFull != null) assertTrue(views.none { it.text.toString() == legacy.emailMasked })
                val row = generateSequence<View>(value) { it.parent as? View }.first { it.isClickable }
                assertTrue(row.performClick())
                val clipboard = activity.getSystemService(ClipboardManager::class.java)
                assertEquals(expected, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
                assertEquals(activity.getString(R.string.vb_cloud_email_copied), ShadowToast.getTextOfLatestToast())
                activity.finish()
            }
        } finally {
            unmockkConstructor(VitaBridgeSecretStore::class)
        }
    }

    private fun descendants(root: View): Sequence<View> = sequence {
        yield(root)
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) yieldAll(descendants(root.getChildAt(index)))
        }
    }

    @Test
    fun passwordField_usesPasswordTransformationByDefaultAndTogglesWithCursorPreserved() {
        val ctx = localizedContext(Locale.US)
        val field = VitaBridgeCloudAuthDialogs.buildInput(
            context = ctx,
            label = "Password",
            hint = "Enter password",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )

        assertTrue(
            "Password field must use PasswordTransformationMethod by default, got ${field.edit.transformationMethod}",
            field.edit.transformationMethod is PasswordTransformationMethod,
        )
        assertFalse(
            "Password field must never fall back to plaintext SingleLineTransformationMethod",
            field.edit.transformationMethod is SingleLineTransformationMethod,
        )
        assertEquals(1, field.edit.maxLines)

        val toggle = field.passwordToggle
        assertNotNull("Password field must provide an eye toggle button", toggle)
        val minTouchPx = VitaBridgeUiMode.dp(ctx, 48)
        assertTrue(toggle!!.minimumWidth >= minTouchPx)
        assertTrue(toggle.minimumHeight >= minTouchPx)
        assertEquals(ctx.getString(R.string.vb_cloud_password_show), toggle.contentDescription)

        field.edit.setText("SecretPass123!")
        field.edit.setSelection(3, 7)

        toggle.performClick()
        assertTrue(field.edit.transformationMethod is HideReturnsTransformationMethod)
        assertEquals(3, field.edit.selectionStart)
        assertEquals(7, field.edit.selectionEnd)
        assertEquals(ctx.getString(R.string.vb_cloud_password_hide), toggle.contentDescription)

        toggle.performClick()
        assertTrue(field.edit.transformationMethod is PasswordTransformationMethod)
        assertEquals(3, field.edit.selectionStart)
        assertEquals(7, field.edit.selectionEnd)
        assertEquals(ctx.getString(R.string.vb_cloud_password_show), toggle.contentDescription)

        val emailField = VitaBridgeCloudAuthDialogs.buildInput(
            context = ctx,
            label = "Email",
            hint = "name@example.com",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        )
        assertNull("Non-password field must not attach an eye toggle", emailField.passwordToggle)
    }

    @Test
    fun cloudAuthActivity_isRegisteredInVitabridgeManifestWithAdjustResize() {
        val vitaManifest = File(repoRoot, "app/src/vitabridge/AndroidManifest.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(vitaManifest)
        val activities = doc.getElementsByTagName("activity")
        var matched: Element? = null
        for (i in 0 until activities.length) {
            val el = activities.item(i) as Element
            if (el.getAttribute("android:name").endsWith(".VitaBridgeCloudAuthActivity")) {
                matched = el
                break
            }
        }
        assertNotNull("VitaBridgeCloudAuthActivity must be registered in app/src/vitabridge/AndroidManifest.xml", matched)
        assertEquals("false", matched!!.getAttribute("android:exported"))
        assertEquals("adjustResize", matched.getAttribute("android:windowSoftInputMode"))

        val mainManifest = File(repoRoot, "app/src/main/AndroidManifest.xml").readText()
        assertFalse(
            "Main AndroidManifest.xml must not register VitaBridgeCloudAuthActivity",
            mainManifest.contains("VitaBridgeCloudAuthActivity"),
        )
    }

    @Test
    fun cloudAuthActivity_rendersRegisterLoginAndResetModesWithMaskedPasswords() {
        val regIntent = VitaBridgeCloudAuthActivity.createIntent(
            context = app,
            mode = VitaBridgeCloudAuthActivity.Mode.REGISTER,
        ).apply {
            putExtra(VitaBridgeCloudAuthActivity.EXTRA_PROBE_CAPABILITIES, false)
        }
        val controller = Robolectric.buildActivity(VitaBridgeCloudAuthActivity::class.java, regIntent).setup()
        val activity = controller.get()

        assertEquals(VitaBridgeCloudAuthActivity.Mode.REGISTER, activity.currentMode)
        assertEquals(VitaBridgePrefs.DEFAULT_CLOUD_SERVER, activity.activeServer)
        assertNotNull(activity.emailField)
        assertNotNull(activity.otpField)
        assertNotNull(activity.inviteField)
        assertEquals("Invite code should stay hidden unless required", View.GONE, activity.inviteField!!.root.visibility)
        assertNotNull("REGISTER must render password field", activity.passwordField)
        assertNotNull("REGISTER must render confirm password field", activity.confirmField)
        assertTrue(activity.passwordField!!.edit.transformationMethod is PasswordTransformationMethod)
        assertTrue(activity.confirmField!!.edit.transformationMethod is PasswordTransformationMethod)
        assertNotNull(activity.passwordField!!.passwordToggle)
        assertNotNull(activity.confirmField!!.passwordToggle)
        assertTrue(activity.otpField!!.spamHintView.text.isNotBlank())
        assertFalse(activity.anonymousSectionVisible)

        // Toggle confirm password visibility directly on the live Activity view.
        activity.confirmField!!.edit.setText("MyPass1234")
        activity.confirmField!!.edit.setSelection(4)
        activity.confirmField!!.passwordToggle!!.performClick()
        assertTrue(activity.confirmField!!.edit.transformationMethod is HideReturnsTransformationMethod)
        assertEquals(4, activity.confirmField!!.edit.selectionStart)

        // Switching mode preserves typed email.
        activity.emailField!!.edit.setText("alice@example.com")
        activity.switchMode(VitaBridgeCloudAuthActivity.Mode.LOGIN)
        assertEquals(VitaBridgeCloudAuthActivity.Mode.LOGIN, activity.currentMode)
        assertEquals("alice@example.com", activity.emailField!!.value)
        assertNull("LOGIN must not render OTP row", activity.otpField)
        assertNotNull(activity.passwordField)
        assertTrue(activity.passwordField!!.edit.transformationMethod is PasswordTransformationMethod)
        assertNull("LOGIN must not render confirm password field", activity.confirmField)
        assertFalse(activity.anonymousSectionVisible)

        // Switching to RESET_PASSWORD preserves email and shows OTP + new/confirm masked passwords.
        activity.switchMode(VitaBridgeCloudAuthActivity.Mode.RESET_PASSWORD)
        assertEquals(VitaBridgeCloudAuthActivity.Mode.RESET_PASSWORD, activity.currentMode)
        assertEquals("alice@example.com", activity.emailField!!.value)
        assertNotNull(activity.otpField)
        assertNotNull(activity.passwordField)
        assertNotNull(activity.confirmField)
        assertTrue(activity.passwordField!!.edit.transformationMethod is PasswordTransformationMethod)
        assertTrue(activity.confirmField!!.edit.transformationMethod is PasswordTransformationMethod)

        controller.pause().stop().destroy()

        // Custom server + server capabilities (anonymous enabled + invite code required).
        val customIntent = VitaBridgeCloudAuthActivity.createIntent(
            context = app,
            mode = VitaBridgeCloudAuthActivity.Mode.LOGIN,
            server = "https://self.example.org",
            capabilities = CloudAuthCapabilities(anonymousEnabled = true, inviteCodeRequired = true),
        ).apply {
            putExtra(VitaBridgeCloudAuthActivity.EXTRA_PROBE_CAPABILITIES, false)
        }
        val customCtrl = Robolectric.buildActivity(VitaBridgeCloudAuthActivity::class.java, customIntent).setup()
        val customAct = customCtrl.get()
        assertEquals("https://self.example.org", customAct.activeServer)
        assertTrue("LOGIN should expose anonymous link when server enables it", customAct.anonymousSectionVisible)
        customAct.switchMode(VitaBridgeCloudAuthActivity.Mode.REGISTER)
        assertEquals(View.VISIBLE, customAct.inviteField!!.root.visibility)
        customCtrl.pause().stop().destroy()
    }

    @Test
    fun inlinePromptPreview_matchesExactCopiedTextAndHandlesMissingToken() {
        val sessionWithToken = CloudV1Session(
            server = "https://api.vitabridge.org",
            accountId = "vb_123456",
            accessToken = "acc",
            refreshToken = "ref",
            mcpToken = "vb_mcp_secret_token_xyz",
            mcpTokenPrefix = "vb_mcp_sec",
            retentionDays = 30,
        )
        for (template in AssistantPromptTemplate.entries) {
            val expected = VitaBridgeCloudClient.buildAssistantPrompt(
                context = app,
                template = template,
                serverBaseUrl = sessionWithToken.server,
                mcpToken = "vb_mcp_secret_token_xyz",
                retentionDays = 30,
            )
            val preview = VitaBridgeDataOutletsActivity.buildInlinePromptPreview(app, sessionWithToken, template)
            assertEquals("Inline preview must match exact copy payload for $template", expected, preview)
        }

        val sessionWithoutToken = sessionWithToken.copy(mcpToken = null)
        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            val ctx = localizedContext(locale)
            val placeholder = ctx.getString(R.string.vb_cloud_preview_token_placeholder)
            for (template in AssistantPromptTemplate.entries) {
                val preview = VitaBridgeDataOutletsActivity.buildInlinePromptPreview(ctx, sessionWithoutToken, template)
                assertTrue(
                    "Preview without cached token should show placeholder ($locale, $template)",
                    preview.contains(placeholder),
                )
            }
        }
    }

    @Test
    @Config(sdk = [33], application = GBTestApplication::class)
    fun copySensitiveToClipboard_marksClipAsSensitiveOnApi33Plus() {
        VitaBridgeCloudAuthDialogs.copySensitiveToClipboard(app, "Test", "vb_mcp_secret")
        val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        assertNotNull(clip)
        assertEquals("vb_mcp_secret", clip!!.getItemAt(0).text.toString())
        assertTrue(clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true)
    }

    @Test
    fun securityNoticeAndMultilineBoxes_avoid99dpPillClipping() {
        for (locale in listOf(Locale.US, Locale.SIMPLIFIED_CHINESE)) {
            val ctx = localizedContext(locale)
            val notice = VitaBridgeCloudAuthDialogs.buildSecurityNoticeSection(ctx, retentionDays = 30)
            assertNull("Security notice must not use a pill background", notice.background)
            assertEquals("Expected dashed divider + 3 concise bullet lines", 4, notice.childCount)
            assertEquals(View.LAYER_TYPE_SOFTWARE, notice.getChildAt(0).layerType)
            for (i in 1..3) {
                val tv = notice.getChildAt(i) as TextView
                assertNull("Bullet line must not carry a pill background", tv.background)
                assertTrue("Bullet line $i should start with bullet mark ($locale)", tv.text.toString().startsWith("• "))
            }
        }

        val boxDrawable = File(repoRoot, "app/src/main/res/drawable/vb_bg_box_sunk_r12.xml").readText()
        assertTrue(boxDrawable.contains("""android:radius="12dp""""))
        assertTrue(boxDrawable.contains("@color/vb_sunk"))

        val dashedDrawable = File(repoRoot, "app/src/main/res/drawable/vb_divider_dashed.xml").readText()
        assertTrue(dashedDrawable.contains("android:dashWidth="))
        assertTrue(dashedDrawable.contains("android:dashGap="))

        val auditedFiles = listOf(
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeCloudAuthDialogs.kt",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeDataOutletsActivity.kt",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeHealthConnectActivity.kt",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeCloudAuthActivity.kt",
        )
        for (rel in auditedFiles) {
            val text = File(repoRoot, rel).readText()
            assertFalse("$rel must not use 99dp vb_bg_pill_sunk on multi-line containers", text.contains("vb_bg_pill_sunk"))
        }
    }

    @Test
    fun settingsScreens_haveNoCloudAccountRowAndOutletsHasSingleTopEntry() {
        val settingsTab = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeSettingsTabFragment.kt",
        ).readText()
        assertTrue(
            "Settings tab cloud card must be gated by VitaBridgeCloudMembershipCardPolicy so self-hosted servers hide it",
            settingsTab.contains("VitaBridgeCloudMembershipCardPolicy"),
        )
        assertFalse(settingsTab.contains("vb_cloud_account"))

        val settingsGroup = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeSettingsGroupActivity.kt",
        ).readText()
        assertFalse(settingsGroup.contains("VitaBridgeAccountActivity"))
        assertFalse(settingsGroup.contains("vb_cloud_account"))

        val outlets = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui/VitaBridgeDataOutletsActivity.kt",
        ).readText()
        val renderAllBlock = outlets.substringAfter("private fun renderAll()").substringBefore("private fun renderAccountEntry()")
        assertTrue(
            "renderAccountEntry() must appear before renderTopStatusCard()",
            renderAllBlock.indexOf("renderAccountEntry()") in 0 until renderAllBlock.indexOf("renderTopStatusCard()"),
        )
        assertFalse("Duplicate inner account manage row must be removed", outlets.contains("vb_cloud_account_row_manage"))
        assertFalse("Verbose policy badge must not appear inside sync card", outlets.contains("vb_cloud_policy_badge_enc"))
    }

    @Test
    fun devicesOutletsCard_ordersCloudLocalWebhookAndUsesFriendlyBilingualCopy() {
        val layoutFile = File(repoRoot, "app/src/main/res/layout/fragment_vb_devices.xml")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(layoutFile)
        val cards = doc.getElementsByTagName("com.google.android.material.card.MaterialCardView")
        var outletsCard: Element? = null
        for (i in 0 until cards.length) {
            val el = cards.item(i) as Element
            if (el.getAttribute("android:id") == "@+id/vb_outlets_card") {
                outletsCard = el
                break
            }
        }
        assertNotNull("vb_outlets_card must exist in fragment_vb_devices.xml", outletsCard)
        val innerLinear = (0 until outletsCard!!.childNodes.length)
            .map { outletsCard.childNodes.item(it) }
            .filterIsInstance<Element>()
            .first()
        val childIds = (0 until innerLinear.childNodes.length)
            .map { innerLinear.childNodes.item(it) }
            .filterIsInstance<Element>()
            .map { it.getAttribute("android:id").removePrefix("@+id/") }
        assertEquals(
            listOf(
                "vb_outlet_cloud_section",
                "vb_outlet_cloud_divider",
                "vb_outlet_hc_section",
                "vb_outlet_dev_divider",
                "vb_outlet_dev_toggle",
                "vb_outlet_dev_group",
            ),
            childIds,
        )
        val devGroup = (0 until innerLinear.childNodes.length)
            .map { innerLinear.childNodes.item(it) }
            .filterIsInstance<Element>()
            .first { it.getAttribute("android:id") == "@+id/vb_outlet_dev_group" }
        val devChildIds = (0 until devGroup.childNodes.length)
            .map { devGroup.childNodes.item(it) }
            .filterIsInstance<Element>()
            .map { it.getAttribute("android:id").removePrefix("@+id/") }
            .filter { it.isNotEmpty() }
        assertEquals(
            listOf(
                "vb_outlet_jsonl_section",
                "vb_outlet_divider",
                "vb_outlet_webhook_section",
            ),
            devChildIds,
        )

        val en = localizedContext(Locale.US)
        val zh = localizedContext(Locale.SIMPLIFIED_CHINESE)
        assertEquals("Local export", en.getString(R.string.vb_outlet_jsonl_title))
        assertEquals("本地导出", zh.getString(R.string.vb_outlet_jsonl_title))
        assertEquals("Local export", en.getString(R.string.vb_outlet_file))
        assertEquals("本地导出", zh.getString(R.string.vb_outlet_file))

        // Sync advanced summary exposes both workout notes and GPS route toggle states.
        val zhAdv = zh.getString(R.string.vb_cloud_sync_advanced_sub, "1 小时", "关", "关")
        assertTrue(zhAdv.contains("手写备注：关"))
        assertTrue(zhAdv.contains("GPS 轨迹：关"))
        val enAdv = en.getString(R.string.vb_cloud_sync_advanced_sub, "1 hr", "off", "off")
        assertTrue(enAdv.contains("Notes: off"))
        assertTrue(enAdv.contains("GPS routes: off"))

        // Jargon guard on cloud v1 strings.
        val enRaw = File(repoRoot, "app/src/main/res/values/vitabridge_strings_cloud_v1.xml").readText()
        val zhRaw = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings_cloud_v1.xml").readText()
        for (jargon in listOf("AES-256-GCM", "gzipped", "TTL", "Encrypted at rest", "Independent from local export")) {
            assertFalse("EN cloud strings should not contain jargon: $jargon", enRaw.contains(jargon))
        }
        for (jargon in listOf("静态密文落盘", "与本地导出、Webhook 互不冲突", "AES-256-GCM", "物理删除", "物理注销", "级联删除", "Gzip", "幂等续传", "白名单")) {
            assertFalse("ZH cloud strings should not contain jargon: $jargon", zhRaw.contains(jargon))
        }
    }

    @Test
    fun cloudAuthActivity_handlesInvalidServerUrlWithoutCrashAndRestoresOtpCooldown() {
        val badIntent = VitaBridgeCloudAuthActivity.createIntent(
            context = app,
            mode = VitaBridgeCloudAuthActivity.Mode.REGISTER,
            server = "http://invalid host with spaces",
        ).apply {
            putExtra(VitaBridgeCloudAuthActivity.EXTRA_PROBE_CAPABILITIES, false)
        }
        val badCtrl = Robolectric.buildActivity(VitaBridgeCloudAuthActivity::class.java, badIntent).setup()
        val badAct = badCtrl.get()
        assertNotNull(badAct.otpField)
        assertEquals(
            badAct.getString(R.string.vb_cloud_code_spam_hint_generic),
            badAct.otpField!!.spamHintView.text.toString(),
        )
        badCtrl.pause().stop().destroy()

        // Start OTP cooldown, save instance state, and recreate activity (simulating screen rotation).
        val intent = VitaBridgeCloudAuthActivity.createIntent(
            context = app,
            mode = VitaBridgeCloudAuthActivity.Mode.REGISTER,
        ).apply {
            putExtra(VitaBridgeCloudAuthActivity.EXTRA_PROBE_CAPABILITIES, false)
        }
        val ctrl1 = Robolectric.buildActivity(VitaBridgeCloudAuthActivity::class.java, intent).setup()
        val act1 = ctrl1.get()
        act1.startCooldown(45)
        assertTrue(act1.countdownRemaining in 1..45)
        val saved = Bundle()
        ctrl1.saveInstanceState(saved).pause().stop().destroy()

        val ctrl2 = Robolectric.buildActivity(VitaBridgeCloudAuthActivity::class.java, intent)
            .create(saved).start().resume().visible()
        val act2 = ctrl2.get()
        assertTrue(
            "OTP cooldown must survive configuration change, got ${act2.countdownRemaining}",
            act2.countdownRemaining in 1..45,
        )
        assertFalse("Send OTP button must stay disabled during restored cooldown", act2.otpField!!.sendButton.isEnabled)
        ctrl2.pause().stop().destroy()
    }

    private companion object {
        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            error("Could not locate VitaBridge repo root")
        }
    }
}
