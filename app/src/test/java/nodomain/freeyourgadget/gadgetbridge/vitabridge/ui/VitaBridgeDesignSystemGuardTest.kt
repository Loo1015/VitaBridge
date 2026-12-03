package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static architecture guard for the Direction A design system.
 *
 * Fails when a VitaBridge screen hand-rolls a button instead of delegating to [VitaBridgeButtons]
 * (tier 1 [VitaBridgeButtons.full], tier 2 [VitaBridgeButtons.rowCapsule], tier 3
 * [VitaBridgeButtons.inline]), hard-codes the slate ink `Color.rgb(15, 34, 48)`, or ships a
 * vitabridge layout button without one of the approved `Widget.VitaBridge.Button.*` styles.
 */
class VitaBridgeDesignSystemGuardTest {
    private val repoRoot: File = locateRepoRoot()

    private val uiSource = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui")
    private val welcomeSource = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/welcome")
    private val vitaLayouts = File(repoRoot, "app/src/vitabridge/res/layout")

    private val buttonConstructors = listOf(
        Regex("""\bAppCompatButton\s*\("""),
        Regex("""\bMaterialButton\s*\("""),
        Regex("""\bAppCompatMaterialButton\s*\("""),
    )

    private val approvedButtonStyles = listOf(
        "Widget.VitaBridge.Button.Primary",
        "Widget.VitaBridge.Button.Tonal",
        "Widget.VitaBridge.Button.Secondary",
        "Widget.VitaBridge.Button.Danger",
        "Widget.VitaBridge.Button.DangerTonal",
        "Widget.VitaBridge.Button.Text",
        "Widget.VitaBridge.Button.TextQuiet",
        "Widget.VitaBridge.Button.TextInner",
        "Widget.VitaBridge.Button.Dismiss",
        "Widget.VitaBridge.Button.RowCapsule",
    )
    private val allowlistedButtonStyles = listOf(
        "Widget.App.DateStep.Primary",
        "Widget.App.DateStep.Primary.End",
        "Widget.VitaBridge.NotificationBatchAction",
    )

    @Test
    fun noScreenHandRollsAppCompatOrMaterialButtons() {
        val offenders = mutableListOf<String>()
        for (file in vitaUiKotlinFiles()) {
            val text = file.readText()
            for (regex in buttonConstructors) {
                regex.findAll(text).forEach { match ->
                    val line = text.substring(0, match.range.first).count { it == '\n' } + 1
                    val lineText = text.lineSequence().elementAt(line - 1).trim()
                    offenders += "${file.relativeTo(repoRoot)}:$line: $lineText"
                }
            }
        }
        assertTrue("Hand-rolled buttons must use VitaBridgeButtons instead:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun noSlateInkIsHardcodedInVitaBridgeUi() {
        val slateRgb = Regex("""Color\.rgb\s*\(\s*15\s*,\s*34\s*,\s*48\s*\)""")
        val offenders = mutableListOf<String>()
        for (file in vitaUiKotlinFiles()) {
            file.readLines().forEachIndexed { index, line ->
                if ((line.contains("\"#0F2230\"") && !line.contains("vb_ink")) || slateRgb.containsMatchIn(line)) {
                    offenders += "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "Use @color/vb_ink / @color/vb_on_accent tokens instead of literal #0F2230 or Color.rgb(15, 34, 48):\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun everyVitabridgeLayoutButtonDeclaresAnApprovedStyle() {
        assertTrue("Vitabridge layout directory missing: ${vitaLayouts.path}", vitaLayouts.isDirectory)
        val buttonTag = Regex(
            """<(Button|AppCompatButton|androidx\.appcompat\.widget\.AppCompatButton|com\.google\.android\.material\.button\.MaterialButton)\b""",
        )
        val styleAttr = Regex("""style="@style/([^"]+)"""")
        val offenders = mutableListOf<String>()
        for (file in vitaLayouts.listFiles().orEmpty().filter { it.extension == "xml" }) {
            val text = file.readText()
            buttonTag.findAll(text).forEach { match ->
                // Button tags live on a single element; read up to the tag's close.
                val start = match.range.first
                val end = text.indexOf('>', start).let { if (it < 0) text.length else it }
                val element = text.substring(start, end)
                val line = text.substring(0, start).count { it == '\n' } + 1
                val style = styleAttr.find(element)?.groupValues?.get(1)
                val id = Regex("""android:id="@\+?id/([^"]+)""").find(element)?.groupValues?.get(1) ?: "?"
                if (style == null || (style !in approvedButtonStyles && style !in allowlistedButtonStyles)) {
                    offenders += "${file.name}:$line ($id) style=${style ?: "<none>"}"
                }
            }
        }
        // The 14 layouts migrated in Batch 1 must each carry at least one Direction A style.
        val migrated = listOf(
            "activity_auth_key.xml",
            "activity_contact_picker.xml",
            "activity_data_management.xml",
            "activity_device_candidate_details.xml",
            "activity_device_pairing.xml",
            "activity_device_permissions.xml",
            "activity_discovery.xml",
            "activity_discovery_requirements.xml",
            "activity_notifications_app_icon_upload.xml",
            "activity_xiaomi_vibration_patterns.xml",
            "dashboard_notice.xml",
            "fragment_heart_rate_settings.xml",
            "fragment_huawei_stress_calibrate.xml",
            "fragment_hydration.xml",
        )
        val missingStyles = migrated.filter { name ->
            val text = File(vitaLayouts, name).readText()
            approvedButtonStyles.none { text.contains("@style/$it") }
        }
        assertTrue("Layouts without any Direction A button style: $missingStyles", missingStyles.isEmpty())
        assertTrue("Unstyled vitabridge layout buttons:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun webhookJsonlBarAndCalendarTodayStayOnTheirTiers() {
        // The "回到今天" trigger is a tier-3 micro-pill, not a row capsule.
        val calendar = File(uiSource, "VitaBridgeCalendarSheet.kt").readText()
        assertTrue("Calendar '回到今天' must use VitaBridgeButtons.inline", calendar.contains("VitaBridgeButtons.inline("))

        // Health Connect top CTA is tier 1; its row action is tier 2.
        val healthConnect = File(uiSource, "VitaBridgeHealthConnectActivity.kt").readText()
        assertTrue(healthConnect.contains("VitaBridgeButtons.full("))
        assertTrue(healthConnect.contains("VitaBridgeButtons.rowCapsule("))

        // Data outlet action bars are tier-2 capsules with a Tone, never raw drawable ids.
        val outlets = File(uiSource, "VitaBridgeDataOutletsActivity.kt").readText()
        assertTrue("DataOutlet buttonBar must build VitaBridgeButtons.rowCapsule", outlets.contains("VitaBridgeButtons.rowCapsule("))
        assertTrue("DataOutlet buttonBar must pass a Tone", outlets.contains("Triple<String, VitaBridgeButtons.Tone, () -> Unit>"))
    }

    // ---------------------------------------------------------------------------------------
    // Batch 2: page scaffold & surface tokens
    // ---------------------------------------------------------------------------------------

    /** Chrome resources every VitaBridge page header must obtain from VitaBridgePageScaffold. */
    private val backChromeResources = listOf(
        "R.drawable.ic_vb_back",
        "R.drawable.vb_bg_round_btn",
    )

    private val cardConstructor = Regex("""\bMaterialCardView\s*\(""")

    /**
     * Files that may still hand-roll a MaterialCardView because the widget is not a content
     * surface. Every other file must go through VitaBridgeSurfaces.card / cardContainer.
     */
    private val cardAllowlist = setOf(
        // 8dp floating decorView overlay banner, pinned over the system chrome.
        "VitaBridgeScaleBanner.kt",
        // 64x64 app-icon squircle (18dp radius) in the About hero, an icon frame, not a card.
        "VitaBridgeAboutActivity.kt",
        // 22dp pill-shaped search field; becomes VitaBridgeSearchBar in Batch 5.
        "VitaBridgeSupportedDevicesActivity.kt",
        // Compact 2-column swatch grid tile; 20dp reads wrong at this size.
        "VitaBridgeAccentColorSheet.kt",
    )

    @Test
    fun noScreenHandRollsBackHeader() {
        val offenders = mutableListOf<String>()
        for (file in vitaUiKotlinFiles()) {
            if (file.name == "VitaBridgePageScaffold.kt") continue
            file.readLines().forEachIndexed { index, line ->
                backChromeResources.forEach { token ->
                    if (line.contains(token)) offenders += "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "Every page header must come from VitaBridgePageScaffold.buildHeader/attach; " +
                "screens must not reference ${backChromeResources.joinToString()} directly:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun noScreenHandRollsMaterialCardView() {
        val offenders = mutableListOf<String>()
        for (file in vitaUiKotlinFiles()) {
            if (file.name in setOf("VitaBridgeSurfaces.kt", "VitaBridgeButtons.kt")) continue
            if (file.name in cardAllowlist) continue
            val text = file.readText()
            cardConstructor.findAll(text).forEach { match ->
                val line = text.substring(0, match.range.first).count { it == '\n' } + 1
                val lineText = text.lineSequence().elementAt(line - 1).trim()
                // Ignore custom XML-inflated subclasses (e.g., `: MaterialCardView(context, attrs)`).
                if (lineText.contains(": MaterialCardView(")) return@forEach
                offenders += "${file.relativeTo(repoRoot)}:$line: $lineText"
            }
        }
        assertTrue(
            "Hand-rolled cards must use VitaBridgeSurfaces.card/cardContainer instead:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun allowlistedCardFilesActuallyStillConstructTheAllowlistedWidgets() {
        // Keeps the allowlist honest: a stale entry hides nothing and should be pruned.
        val stale = cardAllowlist.filter { name ->
            val file = File(uiSource, name)
            !file.isFile || !cardConstructor.containsMatchIn(file.readText())
        }
        assertTrue("Stale card allowlist entries (no MaterialCardView left): $stale", stale.isEmpty())
    }

    @Test
    fun everySecondLevelScreenMountsTheSharedScaffold() {
        val screens = listOf(
            "VitaBridgeAboutActivity.kt",
            "VitaBridgeDataOutletsActivity.kt",
            "VitaBridgeFaqActivity.kt",
            "VitaBridgeKeepAliveActivity.kt",
            "VitaBridgeSupportedDevicesActivity.kt",
            "VitaBridgeEnergyDetailActivity.kt",
            "VitaBridgeWeightDetailActivity.kt",
        )
        val missing = screens.filter { name ->
            !File(uiSource, name).readText().contains("VitaBridgePageScaffold.attach(")
        }
        assertTrue("These screens must mount VitaBridgePageScaffold.attach: $missing", missing.isEmpty())
        // The settings page grammar and the permissions view share the same builders.
        assertTrue(File(uiSource, "VitaBridgeSettingsPage.kt").readText().contains("VitaBridgePageScaffold.attach("))
        assertTrue(File(uiSource, "VitaBridgePermissionsView.kt").readText().contains("VitaBridgePageScaffold.buildHeader("))
    }

    @Test
    fun unreferencedSheetCardDrawableStaysRemoved() {
        val stray = File(repoRoot, "app/src/main/res/drawable/vb_bg_sheet_card.xml")
        assertTrue("vb_bg_sheet_card.xml (22dp) was superseded by the 20dp card surface; keep it deleted", !stray.exists())
    }

    private fun vitaUiKotlinFiles(): List<File> =
        (uiSource.walkTopDown().filter { it.isFile && it.extension == "kt" } +
            welcomeSource.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name.startsWith("VitaBridge") })
            .filterNot { it.name == "VitaBridgeButtons.kt" }
            .toList()

    private companion object {
        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            throw IllegalStateException("Could not locate the VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
