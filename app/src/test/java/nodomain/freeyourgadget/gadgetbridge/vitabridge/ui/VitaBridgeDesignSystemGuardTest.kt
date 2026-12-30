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
 * Batch 2 adds page scaffold / card surface rules; Batch 3 adds the row grammar rules: trailing
 * chevrons come from [VitaBridgeRows.chevron], and no screen keeps a private switch/action row
 * or sheet-divider factory next to [VitaBridgeRows] / [VitaBridgeSurfaces].
 */
class VitaBridgeDesignSystemGuardTest {
    private val repoRoot: File = locateRepoRoot()

    private val uiSource = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui")
    private val welcomeSource = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/welcome")
    private val notificationAppsSource = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/notifications/apps")
    private val mainLayouts = File(repoRoot, "app/src/main/res/layout")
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
                } else if (style in approvedButtonStyles && element.contains("app:cornerRadius=")) {
                    offenders += "${file.name}:$line ($id) inline app:cornerRadius overrides $style"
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

    private val backChromeXmlTokens = listOf(
        "@drawable/ic_vb_back",
        "@drawable/vb_bg_round_btn",
    )

    /**
     * Top-level tab fragments (owned outside the activity scaffold) have 0 ic_vb_back usages and
     * pre-existing round action buttons / chevrons capped at their exact current baseline counts.
     */
    private val fragmentRoundButtonCaps = mapOf(
        "fragment_vb_devices.xml" to 1,
        "fragment_vb_today.xml" to 2,
        // The calendar and import actions share a raised capsule.
        "fragment_vb_workouts.xml" to 0,
    )

    private val fragmentChevronCaps = mapOf(
        "fragment_vb_devices.xml" to 0,
        "fragment_vb_settings.xml" to 1,
        "fragment_vb_today.xml" to 3,
        "fragment_vb_workouts.xml" to 3,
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
        for (file in mainActivityVbLayouts()) {
            file.readLines().forEachIndexed { index, line ->
                backChromeXmlTokens.forEach { token ->
                    if (line.contains(token)) offenders += "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}"
                }
            }
        }
        for (file in mainFragmentVbLayouts()) {
            val text = file.readText()
            file.readLines().forEachIndexed { index, line ->
                if (line.contains("@drawable/ic_vb_back")) {
                    offenders += "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}"
                }
            }
            val roundBtnCount = Regex(Regex.escape("@drawable/vb_bg_round_btn")).findAll(text).count()
            val roundBtnCap = fragmentRoundButtonCaps[file.name] ?: 0
            if (roundBtnCount > roundBtnCap) {
                offenders += "${file.relativeTo(repoRoot)}: @drawable/vb_bg_round_btn count $roundBtnCount exceeds baseline cap $roundBtnCap"
            }
        }
        assertTrue(
            "Every page header must come from VitaBridgePageScaffold.buildHeader/attach; " +
                "screens and layouts must not hand-roll back chrome:\n${offenders.joinToString("\n")}",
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
            "VitaBridgeMetricDetailActivity.kt",
            "VitaBridgeWorkoutDetailActivity.kt",
        )
        val missing = screens.filter { name ->
            !File(uiSource, name).readText().contains("VitaBridgePageScaffold.attach(")
        }
        assertTrue("These screens must mount VitaBridgePageScaffold.attach: $missing", missing.isEmpty())

        // Dynamic discovery: EVERY *Activity.kt in vitabridge/ui/ must mount the shared scaffold or VitaBridgeSettingsPage.
        val discoveredActivities = kotlinFiles(uiSource).filter { it.name.endsWith("Activity.kt") }
        assertTrue("Expected *Activity.kt files under ${uiSource.path}", discoveredActivities.isNotEmpty())
        val unscaffoldedActivities = discoveredActivities.filter { file ->
            val text = file.readText()
            !text.contains("VitaBridgePageScaffold.attach(") && !text.contains("VitaBridgeSettingsPage(")
        }.map { it.name }
        assertTrue(
            "Every Activity in vitabridge/ui/ must mount VitaBridgePageScaffold.attach or VitaBridgeSettingsPage: $unscaffoldedActivities",
            unscaffoldedActivities.isEmpty(),
        )

        // The settings page grammar and the permissions view share the same builders.
        assertTrue(File(uiSource, "VitaBridgeSettingsPage.kt").readText().contains("VitaBridgePageScaffold.attach("))
        assertTrue(File(uiSource, "VitaBridgePermissionsView.kt").readText().contains("VitaBridgePageScaffold.buildHeader("))
    }

    @Test
    fun buttonStylesPreserveMaterialThemeOverlayAndTransparentTextBackgrounds() {
        val styleFile = File(repoRoot, "app/src/vitabridge/res/values/vitabridge_button_styles.xml")
        assertTrue("Missing button styles file: ${styleFile.path}", styleFile.isFile)
        val xml = styleFile.readText()
        assertTrue(
            "vitabridge_button_styles.xml must not clear materialThemeOverlay to @null (triggers Color.MAGENTA fallback)",
            !Regex("""<item\s+name="materialThemeOverlay">\s*@null\s*</item>""").containsMatchIn(xml),
        )
        for (styleName in listOf("Widget.VitaBridge.Button.Text", "Widget.VitaBridge.Button.Dismiss")) {
            val blockMatch = Regex(
                """<style\s+name="${Regex.escape(styleName)}"[^>]*>(.*?)</style>""",
                setOf(RegexOption.DOT_MATCHES_ALL),
            ).find(xml)
            assertTrue("Missing style $styleName in ${styleFile.name}", blockMatch != null)
            val body = blockMatch!!.groupValues[1]
            assertTrue(
                "$styleName must declare backgroundTint=@android:color/transparent",
                Regex("""<item\s+name="backgroundTint">\s*@android:color/transparent\s*</item>""").containsMatchIn(body),
            )
        }
    }

    @Test
    fun unreferencedSheetCardDrawableStaysRemoved() {
        val stray = File(repoRoot, "app/src/main/res/drawable/vb_bg_sheet_card.xml")
        assertTrue("vb_bg_sheet_card.xml (22dp) was superseded by the 20dp card surface; keep it deleted", !stray.exists())
    }

    // ---------------------------------------------------------------------------------------
    // Batch 3: unified list rows, icon tiles and chevrons
    // ---------------------------------------------------------------------------------------

    /** The only file allowed to reference the raw chevron drawable; everyone goes through [VitaBridgeRows.chevron]. */
    private val rowGrammarFiles = setOf("VitaBridgeRows.kt")

    @Test
    fun noScreenHandRollsChevron() {
        val offenders = mutableListOf<String>()
        for (file in vitaUiKotlinFiles()) {
            if (file.name in rowGrammarFiles) continue
            file.readLines().forEachIndexed { index, line ->
                if (line.contains("R.drawable." + "ic_vb_chev")) offenders += "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}"
            }
        }
        for (file in mainActivityVbLayouts()) {
            file.readLines().forEachIndexed { index, line ->
                if (line.contains("@drawable/ic_vb_chev")) {
                    offenders += "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}"
                }
            }
        }
        for (file in mainFragmentVbLayouts()) {
            val count = Regex(Regex.escape("@drawable/ic_vb_chev")).findAll(file.readText()).count()
            val cap = fragmentChevronCaps[file.name] ?: 0
            if (count > cap) {
                offenders += "${file.relativeTo(repoRoot)}: @drawable/ic_vb_chev count $count exceeds baseline cap $cap"
            }
        }
        assertTrue(
            "Trailing chevrons must use VitaBridgeRows.chevron(...) instead of the raw ic_vb_chev drawable:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
        assertTrue(
            "VitaBridgeRows.kt is the chevron single source of truth",
            File(uiSource, "VitaBridgeRows.kt").readText().contains("R.drawable." + "ic_vb_chev"),
        )
    }

    @Test
    fun fragmentLayoutBaselineCapsStayAccurate() {
        val stale = mutableListOf<String>()
        fragmentRoundButtonCaps.forEach { (name, cap) ->
            val file = File(mainLayouts, name)
            val actual = if (file.isFile) Regex(Regex.escape("@drawable/vb_bg_round_btn")).findAll(file.readText()).count() else -1
            if (actual != cap) stale += "$name vb_bg_round_btn baseline=$cap actual=$actual"
        }
        fragmentChevronCaps.forEach { (name, cap) ->
            val file = File(mainLayouts, name)
            val actual = if (file.isFile) Regex(Regex.escape("@drawable/ic_vb_chev")).findAll(file.readText()).count() else -1
            if (actual != cap) stale += "$name ic_vb_chev baseline=$cap actual=$actual"
        }
        assertTrue("Stale fragment XML baseline caps (tighten or prune):\n${stale.joinToString("\n")}", stale.isEmpty())
    }

    @Test
    fun watchfaceActivityContainsNoHuaweiImports() {
        val watchfaceActivity = File(uiSource, "VitaBridgeWatchfaceActivity.kt")
        val offenders = watchfaceActivity.readLines().mapIndexedNotNull { index, line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("import ") &&
                (trimmed.contains(".devices.huawei.") || trimmed.contains(".service.devices.huawei."))
            ) {
                "${watchfaceActivity.relativeTo(repoRoot)}:${index + 1}: $trimmed"
            } else {
                null
            }
        }
        assertTrue(
            "VitaBridgeWatchfaceActivity must stay brand-neutral and delegate Huawei specifics to an adapter:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun noScreenHandRollsDuplicateRowFactories() {
        val duplicated = listOf("switchRow", "actionRow", "sheetDivider")
        val offenders = mutableListOf<String>()
        for (name in listOf("VitaBridgeDataOutletsActivity.kt", "VitaBridgeDevicesFragment.kt")) {
            val text = File(uiSource, name).readText()
            for (factory in duplicated) {
                val declaration = Regex("""\b(?:private|internal)\s+fun\s+$factory\s*\(""")
                if (declaration.containsMatchIn(text)) offenders += "$name declares $factory("
            }
        }
        assertTrue(
            "Screen-local row factories must delegate to VitaBridgeRows / VitaBridgeSurfaces:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
        assertTrue(
            "VitaBridgeRows.kt must own the switch row grammar",
            File(uiSource, "VitaBridgeRows.kt").readText().contains("fun switchRow("),
        )
    }

    @Test
    fun settingsPageDelegatesRowGrammarToVitaBridgeRows() {
        val text = File(uiSource, "VitaBridgeSettingsPage.kt").readText()
        val required = listOf(
            "VitaBridgeRows.iconTile(",
            "VitaBridgeRows.row(",
            "VitaBridgeRows.switchRow(",
            "VitaBridgeRows.choiceRow(",
            "typealias IconBadge = VitaBridgeRows.IconBadge",
        )
        val missing = required.filterNot { text.contains(it) }
        assertTrue("VitaBridgeSettingsPage must delegate its row grammar to VitaBridgeRows: missing $missing", missing.isEmpty())
    }

    // ---------------------------------------------------------------------------------------
    // Batch 4: segmented controls, filter chips and bottom sheets
    // ---------------------------------------------------------------------------------------

    /** The only file allowed to construct a `BottomSheetDialog`; everyone goes through the shell. */
    private val bottomSheetShellFile = "VitaBridgeBottomSheet.kt"

    @Test
    fun noScreenHandRollsBottomSheetDialog() {
        val offenders = mutableListOf<String>()
        for (file in vitaUiKotlinFiles()) {
            if (file.name == bottomSheetShellFile) continue
            file.readLines().forEachIndexed { index, line ->
                if (line.contains("BottomSheetDialog(") && !line.contains(": BottomSheetDialog")) {
                    offenders += "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "Every VitaBridge sheet must be built with VitaBridgeBottomSheet.create(...) instead of a raw BottomSheetDialog:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
        assertTrue(
            "VitaBridgeBottomSheet.kt is the sheet single source of truth",
            File(uiSource, bottomSheetShellFile).readText().contains("BottomSheetDialog("),
        )
    }

    @Test
    fun noScreenHandRollsAndroidWhiteOnTeal() {
        val offenders = mutableListOf<String>()
        for (file in vitaUiKotlinFiles()) {
            file.readLines().forEachIndexed { index, line ->
                if (line.contains("android.R.color." + "white")) {
                    offenders += "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}"
                }
            }
        }
        assertTrue(
            "Use @color/vb_on_accent for ink on brand teal instead of android.R.color.white:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun batchFourScreensDelegateToTheSharedComponents() {
        val sheetScreens = listOf(
            "VitaBridgeAccentColorSheet.kt",
            "VitaBridgeCalendarSheet.kt",
            "VitaBridgeDeliveryLogSheet.kt",
            "VitaBridgeTodayManagerSheet.kt",
            "VitaBridgeDevicesFragment.kt",
        )
        val notOnShell = sheetScreens.filter { name ->
            !File(uiSource, name).readText().contains("VitaBridgeBottomSheet.create(")
        }
        assertTrue("These sheets must mount VitaBridgeBottomSheet.create: $notOnShell", notOnShell.isEmpty())

        val segmentedScreens = mapOf(
            "VitaBridgeSettingsPage.kt" to "VitaBridgeSegmentedControl.build(",
            "VitaBridgeAboutActivity.kt" to "VitaBridgeSegmentedControl.build(",
            "VitaBridgeDeliveryLogSheet.kt" to "VitaBridgeSegmentedControl.build(",
            "VitaBridgeDevicesFragment.kt" to "VitaBridgeSegmentedControl.build(",
        )
        val notOnSegmented = segmentedScreens.filterNot { (name, token) ->
            File(uiSource, name).readText().contains(token)
        }.keys
        assertTrue("These screens must use VitaBridgeSegmentedControl.build: $notOnSegmented", notOnSegmented.isEmpty())

        val welcome = File(welcomeSource, "VitaBridgeWelcomeFragments.kt").readText()
        assertTrue(
            "The Welcome theme picker must use VitaBridgeSegmentedControl.buildRadioGroup",
            welcome.contains("VitaBridgeSegmentedControl.buildRadioGroup("),
        )

        assertTrue(
            "The supported-devices filter strip must use VitaBridgeFilterChips",
            File(uiSource, "VitaBridgeSupportedDevicesActivity.kt").readText().contains("VitaBridgeFilterChips.build("),
        )
    }

    @Test
    fun unreferencedSheetCardSixteenDrawableStaysRemoved() {
        val stray = File(repoRoot, "app/src/main/res/drawable/vb_bg_sheet_card_16.xml")
        assertTrue("vb_bg_sheet_card_16.xml was superseded by the shared segmented studio; keep it deleted", !stray.exists())
    }

    // Batch 5 closes the dialog, module status, and literal color migrations.
    @Test
    fun noScreenUsesRawMaterialAlertDialogBuilder() {
        val sources = kotlinFiles(uiSource) +
            kotlinFiles(welcomeSource).filter { it.name.startsWith("VitaBridge") } +
            kotlinFiles(notificationAppsSource)
        val rawBuilder = Regex("""\b(?:MaterialAlertDialogBuilder|AlertDialog\s*\.\s*Builder)\s*\(""")
        val offenders = sources.flatMap { sourceMatches(it, rawBuilder) }
        assertTrue("Use VitaBridgeDialogs for screen dialogs:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun noScreenUsesPageDotForModuleStatus() {
        val settingsPage = File(uiSource, "VitaBridgeSettingsPage.kt")
        val dot = Regex("""\bfun\s+dot\s*\(""")
        assertTrue("Module status must use VitaBridgeStatusLampView", sourceMatches(settingsPage, dot).isEmpty())
        val healthConnect = File(uiSource, "VitaBridgeHealthConnectActivity.kt").readText()
        assertTrue("Health Connect must create a VitaBridgeStatusLampView", healthConnect.contains("VitaBridgeStatusLampView("))
    }

    @Test
    fun noScreenHandRollsColorParseColorOrRgb() {
        val literalColor = Regex("""\bColor\s*\.\s*(?:parseColor|rgb)\s*\(""")
        val offenders = kotlinFiles(uiSource).flatMap { sourceMatches(it, literalColor) }
        assertTrue("Use VitaBridge color resources:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun mainManifestContainsNoVitaBridgeComponents() {
        val mainManifest = File(repoRoot, "app/src/main/AndroidManifest.xml").readText()
        val vitaManifest = File(repoRoot, "app/src/vitabridge/AndroidManifest.xml").readText()

        val leakedDeclarations = Regex("""android:name\s*=\s*"[^"]*\.vitabridge\.[^"]*"""")
            .findAll(mainManifest)
            .map { it.value }
            .toList()
        assertTrue(
            "Main AndroidManifest.xml must not declare .vitabridge. components: $leakedDeclarations",
            leakedDeclarations.isEmpty(),
        )

        val requiredVitaComponents = listOf(
            "VitaBridgeSettingsActivity",
            "VitaBridgeSafExportSettingsActivity",
            "VitaBridgeScaleWakeReceiver",
        )
        val missing = requiredVitaComponents.filterNot { vitaManifest.contains(it) }
        assertTrue(
            "vitabridge AndroidManifest.xml is missing required components: $missing",
            missing.isEmpty(),
        )
    }

    @Test
    fun widgetInstanceSettingsFragmentContainsNoHardcodedHan() {
        val file = File(
            repoRoot,
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/dashboard/WidgetInstanceSettingsFragment.kt",
        )
        val hanRegex = Regex("""\p{IsHan}""")
        val offenders = file.readLines().mapIndexedNotNull { index, line ->
            if (hanRegex.containsMatchIn(line)) "${file.relativeTo(repoRoot)}:${index + 1}: ${line.trim()}" else null
        }
        assertTrue(
            "WidgetInstanceSettingsFragment.kt must not contain hardcoded Han characters:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
    }

    @Test
    fun vitaBridgeCodeUsesVitaBridgeDialogsInsteadOfRawAlertDialogBuilder() {
        val rawDialogRegex = Regex("""\b(MaterialAlertDialogBuilder|AlertDialog\.Builder)\s*\(""")
        val vitaRoot = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge")
        val offenders = mutableListOf<String>()
        vitaRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") && it.name != "VitaBridgeDialogs.kt" }
            .forEach { file ->
                offenders += sourceMatches(file, rawDialogRegex)
            }
        assertTrue(
            "VitaBridge package must route dialogs through VitaBridgeDialogs instead of raw builders:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )

        // Upstream Java screens migrated to VitaBridgeDialogs must keep every raw builder guarded by VitaBridgeUiMode.
        val migratedJavaScreens = listOf(
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/DataManagementActivity.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/activities/BackupRestoreProgressActivity.java",
            "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/util/PermissionsUtils.java",
        )
        for (relPath in migratedJavaScreens) {
            val file = File(repoRoot, relPath)
            val text = file.readText()
            assertTrue("$relPath must guard dialogs with VitaBridgeUiMode.isEnabled()", text.contains("VitaBridgeUiMode.isEnabled()"))
            assertTrue(
                "$relPath must delegate VitaBridge dialogs to VitaBridgeDialogs or VitaBridgePermissionDialogs",
                text.contains("VitaBridgeDialogs.") || text.contains("VitaBridgePermissionDialogs."),
            )
            val rawCount = rawDialogRegex.findAll(text).count()
            val guardCount = Regex("""VitaBridgeUiMode\.isEnabled\(\)""").findAll(text).count()
            assertTrue(
                "$relPath has $rawCount raw dialog builders but only $guardCount VitaBridgeUiMode guards",
                guardCount >= rawCount,
            )
        }
    }

    private fun mainActivityVbLayouts(): List<File> =
        mainLayouts.listFiles().orEmpty().filter { it.isFile && it.extension == "xml" && it.name.startsWith("activity_vb_") }

    private fun mainFragmentVbLayouts(): List<File> =
        mainLayouts.listFiles().orEmpty().filter { it.isFile && it.extension == "xml" && it.name.startsWith("fragment_vb_") }

    private fun kotlinFiles(source: File): List<File> =
        source.listFiles().orEmpty().filter { it.isFile && it.extension == "kt" }

    private fun sourceMatches(file: File, pattern: Regex): List<String> {
        val source = file.readText()
        return pattern.findAll(source).map { match ->
            val line = source.take(match.range.first).count { it == '\n' } + 1
            "${file.relativeTo(repoRoot)}:$line"
        }.toList()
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
