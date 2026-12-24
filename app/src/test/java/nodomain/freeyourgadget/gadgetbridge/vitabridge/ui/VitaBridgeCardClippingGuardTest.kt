package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.view.ContextThemeWrapper
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Guardrail tests preventing recurring card stroke/shadow clipping inside scrollable sheets,
 * nested card containers and every VitaBridge XML layout / Kotlin screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], qualifiers = "mdpi")
class VitaBridgeCardClippingGuardTest : TestBase() {

    private fun context(): Context =
        ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private val repoRoot: File = locateRepoRoot()

    @Test
    fun scrollableBottomSheetKeepsViewportClippedAndGivesBodyGuttersForCardStrokes() {
        val ctx = context()
        val sheet = VitaBridgeBottomSheet.create(ctx, title = "设备", scrollable = true)
        val scroller = sheet.scroller
        assertNotNull("Scrollable sheet must expose NestedScrollView", scroller)
        scroller!!

        // Scroll viewport must always clip children/padding (AGENTS.md red line).
        assertTrue("Scrollable sheet scroller must keep clipChildren=true", scroller.clipChildren)
        assertTrue("Scrollable sheet scroller must keep clipToPadding=true", scroller.clipToPadding)

        // Non-scrolling body column inside the scroller must allow card shadows/strokes and have
        // horizontal + bottom padding so the last card's bottom stroke is never flush with the clip edge.
        assertFalse("Sheet body column should not clip nested card shadows", sheet.body.clipChildren)
        assertFalse("Sheet body column should not clip nested card padding", sheet.body.clipToPadding)
        assertTrue("Sheet body must have left/right gutter >= 16dp", sheet.body.paddingLeft >= VitaBridgeUiMode.dp(ctx, 16))
        assertTrue("Sheet body must have right gutter >= 16dp", sheet.body.paddingRight >= VitaBridgeUiMode.dp(ctx, 16))
        assertTrue(
            "Scrollable sheet body must have bottom padding >= 12dp so bottom card strokes are not clipped",
            sheet.body.paddingBottom >= VitaBridgeUiMode.dp(ctx, 12),
        )
    }

    @Test
    fun nestedSurfaceCardContainerPreservesInnerRowClippingWhileLeavingCardStrokeIntact() {
        val ctx = context()
        val (card, rows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.NESTED)

        assertTrue("Card must carry at least 1dp stroke or elevation", card.strokeWidth >= 1 || card.cardElevation > 0f)
        assertTrue("Card must clip inner rows to its rounded corners", card.preventCornerOverlap)
        assertTrue("Inner rows container should clip children cleanly", rows.clipChildren)
    }

    @Test
    fun pageScaffoldGivesContentGuttersInsideClippedScrollViewport() {
        val ctx = context()
        val scaffold = VitaBridgePageScaffold.buildRoot(ctx, "T")

        assertTrue("Scroll viewport must keep clipChildren=true", scaffold.scrollView.clipChildren)
        assertTrue("Scroll viewport must keep clipToPadding=true", scaffold.scrollView.clipToPadding)
        assertFalse("Scaffold content must allow card shadows/strokes", scaffold.content.clipChildren)
        assertFalse("Scaffold content must allow card padding shadows", scaffold.content.clipToPadding)
        assertTrue(
            "Scaffold content must have left gutter >= 16dp",
            scaffold.content.paddingLeft >= VitaBridgeUiMode.dp(ctx, 16),
        )
        assertTrue(
            "Scaffold content must have right gutter >= 16dp",
            scaffold.content.paddingRight >= VitaBridgeUiMode.dp(ctx, 16),
        )
        assertTrue(
            "Scaffold content must have bottom gutter >= 16dp",
            scaffold.content.paddingBottom >= VitaBridgeUiMode.dp(ctx, 16),
        )
    }

    @Test
    fun cardColumnSlotAllowsCardShadowsInsideClippedScaffold() {
        val ctx = context()
        val slot = VitaBridgeSurfaces.cardColumn(ctx)
        assertFalse("Intermediate card slot must not clip card shadows", slot.clipChildren)
        assertFalse("Intermediate card slot must not clip card padding", slot.clipToPadding)
    }

    // ---------------------------------------------------------------------------------------
    // Full-repo XML static scan
    // ---------------------------------------------------------------------------------------

    @Test
    fun everyVitabridgeXmlLayoutProtectsElevatedCardShadows() {
        val offenders = mutableListOf<String>()
        for (file in discoveredLayouts()) {
            val doc = parse(file) ?: run {
                offenders += "${file.name}: <unparseable XML>"
                continue
            }
            val root = doc.documentElement
            val cards = mutableListOf<org.w3c.dom.Element>()
            collectCards(root, cards)

            for (card in cards) {
                if (!isElevated(card)) continue
                val cardId = attr(card, ANDROID_NS, "id")?.substringAfterLast('/') ?: "(no id)"
                val ancestors = ancestors(card)

                // Red line: a scroll viewport / coordinator must never disable child clipping.
                for (ancestor in ancestors) {
                    if (tag(ancestor) in CLIPPING_BOUNDARIES && attr(ancestor, ANDROID_NS, "clipChildren") == "false") {
                        offenders += "${file.name} [$cardId]: ${tag(ancestor)} must keep clipChildren=true"
                    }
                }

                // A root item_* elevated card renders inside a RecyclerView: it needs a full halo.
                if (tag(root) in CARD_TAGS && isElevated(root) && file.name.startsWith("item_")) {
                    val margins = containerMargins(root)
                    if (margins.left < MIN_HALO_DP || margins.right < MIN_HALO_DP) {
                        offenders += "${file.name} [$cardId]: root item card needs >= ${MIN_HALO_DP}dp horizontal margin (left=${margins.left}, right=${margins.right})"
                    }
                    if (margins.top < MIN_HALO_DP || margins.bottom < MIN_HALO_DP) {
                        offenders += "${file.name} [$cardId]: root item card needs >= ${MIN_HALO_DP}dp vertical margin (top=${margins.top}, bottom=${margins.bottom})"
                    }
                    continue
                }

                // Exact shadow-halo geometry. innerClearance is the room already available just
                // inside the current ancestor. For each ancestor we check clipping BEFORE folding
                // its padding in, because a clipping parent's own padding is exactly what slices the
                // card's halo when the card sits flush against the padded content box.
                var innerClearance = containerMargins(card)
                for (ancestor in ancestors) {
                    val ancestorTag = tag(ancestor)
                    val padding = containerPadding(ancestor)
                    val outerMargins = containerMargins(ancestor)
                    val clipChildrenOff = attr(ancestor, ANDROID_NS, "clipChildren") == "false"
                    val clipToPaddingOff = attr(ancestor, ANDROID_NS, "clipToPadding") == "false"

                    if (ancestorTag in CLIPPING_BOUNDARIES) {
                        val effective = if (clipToPaddingOff) innerClearance + padding else innerClearance
                        if (effective.left < MIN_HALO_DP || effective.right < MIN_HALO_DP) {
                            offenders += "${file.name} [$cardId]: $ancestorTag clip boundary needs >= ${MIN_HALO_DP}dp horizontal clearance (left=${effective.left}, right=${effective.right})"
                        }
                        innerClearance = innerClearance + padding + outerMargins
                    } else {
                        val clippedByPadding = !clipToPaddingOff &&
                            ((padding.left > 0 && innerClearance.left < MIN_HALO_DP) ||
                                (padding.right > 0 && innerClearance.right < MIN_HALO_DP) ||
                                (padding.top > 0 && innerClearance.top < MIN_HALO_DP) ||
                                (padding.bottom > 0 && innerClearance.bottom < MIN_HALO_DP))
                        val outer = innerClearance + padding
                        val clippedByBounds = !clipChildrenOff &&
                            (outer.left < MIN_HALO_DP || outer.right < MIN_HALO_DP)
                        if (clippedByPadding || clippedByBounds) {
                            offenders += "${file.name} [$cardId]: $ancestorTag clips nested card shadow (l=${innerClearance.left}, t=${innerClearance.top}, r=${innerClearance.right}, b=${innerClearance.bottom}; padding l=${padding.left}, t=${padding.top}, r=${padding.right}, b=${padding.bottom}) — add clipChildren=false + clipToPadding=false or >= ${MIN_HALO_DP}dp inner margin"
                        }
                        innerClearance = outer + outerMargins
                    }
                }
            }
        }
        assertTrue("Elevated VitaBridge card shadows must not be clipped:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun vitabridgeKotlinScreensNeverDisableScrollClippingAndUseSafeCardContainers() {
        val uiSource = File(repoRoot, "app/src/main/java/nodomain/freeyourgadget/gadgetbridge/vitabridge/ui")
        val files = uiSource.listFiles().orEmpty().filter { it.isFile && it.extension == "kt" }
        assertTrue("Expected Kotlin UI sources under $uiSource", files.isNotEmpty())
        val offenders = mutableListOf<String>()
        val viewportTags = listOf("ScrollView(", "NestedScrollView(", "RecyclerView(", "CoordinatorLayout(")
        for (file in files) {
            file.readLines().forEachIndexed { index, raw ->
                val line = raw.trim()
                if (viewportTags.any { line.contains(it) } && line.contains("clipChildren = false")) {
                    offenders += "${file.name}:${index + 1}: $line"
                }
            }
        }
        val sheet = File(uiSource, "VitaBridgeAlarmEditorSheet.kt")
        assertTrue("Sheet source missing", sheet.isFile)
        val sheetText = sheet.readText()
        if (!sheetText.contains("VitaBridgeBottomSheet.create(")) {
            offenders += "VitaBridgeAlarmEditorSheet.kt: must build the shell via VitaBridgeBottomSheet.create("
        }
        if (!sheetText.contains("VitaBridgeSurfaces.card")) {
            offenders += "VitaBridgeAlarmEditorSheet.kt: must build cards via VitaBridgeSurfaces.card"
        }
        assertTrue("VitaBridge Kotlin screens must not disable scroll clipping and must use shared containers:\n${offenders.joinToString("\n")}", offenders.isEmpty())
    }

    @Test
    fun fullWidthVitabridgeButtonStylesNeverDeclareNonZeroElevation() {
        val styleFile = File(repoRoot, "app/src/vitabridge/res/values/vitabridge_button_styles.xml")
        val doc = parse(styleFile)
        assertNotNull("Could not parse ${styleFile.path}", doc)
        val guardedStyles = setOf(
            "Widget.VitaBridge.Button.Primary",
            "Widget.VitaBridge.Button.Tonal",
            "Widget.VitaBridge.Button.Secondary",
            "Widget.VitaBridge.Button.Danger",
            "Widget.VitaBridge.Button.DangerTonal",
        )
        val offenders = mutableListOf<String>()
        var foundSecondaryStroke = false
        val styleNodes = doc!!.getElementsByTagName("style")
        for (i in 0 until styleNodes.length) {
            val styleEl = styleNodes.item(i) as? org.w3c.dom.Element ?: continue
            val styleName = styleEl.getAttribute("name")
            if (styleName !in guardedStyles) continue
            val items = styleEl.getElementsByTagName("item")
            for (j in 0 until items.length) {
                val itemEl = items.item(j) as? org.w3c.dom.Element ?: continue
                val itemName = itemEl.getAttribute("name")
                val value = itemEl.textContent?.trim().orEmpty()
                if (itemName == "elevation" || itemName == "android:elevation") {
                    if (value != "0dp") {
                        offenders += "$styleName: $itemName=$value (must be 0dp to avoid horizontal shadow clipping)"
                    }
                }
                if (styleName == "Widget.VitaBridge.Button.Secondary" && itemName == "strokeWidth") {
                    val strokeDp = dp(value) ?: 0
                    if (strokeDp > 0) foundSecondaryStroke = true
                }
            }
        }
        assertTrue(
            "Full-width VitaBridge button styles must never cast out-of-bounds elevation shadows:\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )
        assertTrue("Widget.VitaBridge.Button.Secondary must declare a non-zero strokeWidth", foundSecondaryStroke)
    }

    @Test
    fun alarmEditorSheetProtectsEveryNestedCardShadow() {
        val activity = org.robolectric.Robolectric.buildActivity(
            androidx.fragment.app.FragmentActivity::class.java,
        ).setup().get()
        val device = nodomain.freeyourgadget.gadgetbridge.impl.GBDevice(
            "AA:BB:CC:DD:EE:99", "Honor Band 10", null, null,
            nodomain.freeyourgadget.gadgetbridge.model.DeviceType.HONORBAND10,
        ).apply { setState(nodomain.freeyourgadget.gadgetbridge.impl.GBDevice.State.INITIALIZED) }
        val alarm = nodomain.freeyourgadget.gadgetbridge.entities.Alarm(
            1L, 1L, 1, false, false, null, false,
            nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_ONCE.toInt(),
            9, 30, true, "", "", 0, false,
        )
        val dialog = VitaBridgeAlarmEditorSheet.show(
            activity, device, alarm, true,
            Runnable {}, Runnable {}, Runnable {},
        )

        val decor = dialog.window!!.decorView
        val cards = mutableListOf<android.view.View>()
        fun collect(view: android.view.View) {
            if (view is com.google.android.material.card.MaterialCardView) cards += view
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) collect(view.getChildAt(i))
            }
        }
        collect(decor)
        assertTrue(
            "Real alarm editor must mount timeCard + repeatCard + optionsCard (>=3), found ${cards.size}",
            cards.size >= 3,
        )

        for (card in cards) {
            var node: android.view.View = card
            var sawScroller = false
            while (true) {
                val parent = node.parent as? android.view.ViewGroup ?: break
                if (parent is androidx.core.widget.NestedScrollView) {
                    assertTrue("The scrolling viewport must not draw over the fixed header",
                        (parent.parent as android.view.ViewGroup).clipChildren)
                    assertTrue("NestedScrollView must keep clipChildren=true", parent.clipChildren)
                    assertTrue("NestedScrollView must keep clipToPadding=true", parent.clipToPadding)
                    sawScroller = true
                    break
                }
                assertFalse(
                    "Non-scrolling ancestor ${parent.javaClass.simpleName} of card must not clip shadows",
                    parent.clipChildren || parent.clipToPadding,
                )
                node = parent
            }
            assertTrue("Every card must live inside the strictly clipped NestedScrollView", sawScroller)
        }
        dialog.dismiss()
    }

    // ---------------------------------------------------------------------------------------
    // XML helpers
    // ---------------------------------------------------------------------------------------

    private data class Sides(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        operator fun plus(other: Sides): Sides = Sides(
            left + other.left, top + other.top, right + other.right, bottom + other.bottom,
        )
    }

    private fun discoveredLayouts(): List<File> {
        val vita = File(repoRoot, "app/src/vitabridge/res/layout")
        val main = File(repoRoot, "app/src/main/res/layout")
        val vitaFiles = vita.listFiles().orEmpty().filter { it.isFile && it.extension == "xml" }
        val mainFiles = main.listFiles().orEmpty().filter {
            it.isFile && it.extension == "xml" &&
                Regex("""^(activity|fragment|item|view)_vb_.*\.xml$""").matches(it.name)
        }
        return vitaFiles + mainFiles
    }

    private fun parse(file: File): org.w3c.dom.Document? = try {
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        factory.newDocumentBuilder().parse(file)
    } catch (t: Throwable) {
        null
    }

    private fun tag(e: org.w3c.dom.Element): String = e.tagName.substringAfterLast('.')

    private fun attr(e: org.w3c.dom.Element, namespace: String?, name: String): String? =
        if (namespace != null) e.getAttributeNS(namespace, name).takeIf { it.isNotEmpty() }
        else e.getAttribute(name).takeIf { it.isNotEmpty() }

    private fun isElevated(e: org.w3c.dom.Element): Boolean {
        val value = attr(e, APP_NS, "cardElevation") ?: return false
        val dp = dp(value) ?: return false
        return dp > 0f
    }

    private fun collectCards(e: org.w3c.dom.Element, out: MutableList<org.w3c.dom.Element>) {
        if (tag(e) in CARD_TAGS) out += e
        val children = e.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            if (child is org.w3c.dom.Element) collectCards(child, out)
        }
    }

    private fun ancestors(e: org.w3c.dom.Element): List<org.w3c.dom.Element> {
        val out = mutableListOf<org.w3c.dom.Element>()
        var node = e.parentNode
        while (node is org.w3c.dom.Element) {
            out += node
            node = node.parentNode
        }
        return out
    }

    private fun containerMargins(e: org.w3c.dom.Element): Sides {
        val horizontal = dp(attr(e, ANDROID_NS, "layout_marginHorizontal"))
        val vertical = dp(attr(e, ANDROID_NS, "layout_marginVertical"))
        val all = dp(attr(e, ANDROID_NS, "layout_margin"))
        fun side(explicit: String?, fallback: Int?): Int = dp(explicit) ?: fallback ?: 0
        return Sides(
            left = side(attr(e, ANDROID_NS, "layout_marginStart") ?: attr(e, ANDROID_NS, "layout_marginLeft"), horizontal ?: all),
            top = side(attr(e, ANDROID_NS, "layout_marginTop"), vertical ?: all),
            right = side(attr(e, ANDROID_NS, "layout_marginEnd") ?: attr(e, ANDROID_NS, "layout_marginRight"), horizontal ?: all),
            bottom = side(attr(e, ANDROID_NS, "layout_marginBottom"), vertical ?: all),
        )
    }

    private fun containerPadding(e: org.w3c.dom.Element): Sides {
        val horizontal = dp(attr(e, ANDROID_NS, "paddingHorizontal"))
        val vertical = dp(attr(e, ANDROID_NS, "paddingVertical"))
        val all = dp(attr(e, ANDROID_NS, "padding"))
        fun side(explicit: String?, fallback: Int?): Int = dp(explicit) ?: fallback ?: 0
        return Sides(
            left = side(attr(e, ANDROID_NS, "paddingStart") ?: attr(e, ANDROID_NS, "paddingLeft"), horizontal ?: all),
            top = side(attr(e, ANDROID_NS, "paddingTop"), vertical ?: all),
            right = side(attr(e, ANDROID_NS, "paddingEnd") ?: attr(e, ANDROID_NS, "paddingRight"), horizontal ?: all),
            bottom = side(attr(e, ANDROID_NS, "paddingBottom"), vertical ?: all),
        )
    }

    private fun dp(raw: String?): Int? {
        if (raw == null) return null
        val match = Regex("""^(-?\d+(?:\.\d+)?)dp$""").matchEntire(raw.trim()) ?: return null
        return match.groupValues[1].toFloat().toInt()
    }

    private companion object {
        const val MIN_HALO_DP = 4
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val APP_NS = "http://schemas.android.com/apk/res-auto"
        val CARD_TAGS = setOf("MaterialCardView", "CardView")
        val CLIPPING_BOUNDARIES = setOf(
            "ScrollView", "NestedScrollView", "RecyclerView", "HorizontalScrollView",
            "CoordinatorLayout", "SwipeRefreshLayout",
        )

        fun locateRepoRoot(): File {
            var dir: File? = File(System.getProperty("user.dir")).absoluteFile
            while (dir != null) {
                if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
                dir = dir.parentFile
            }
            throw IllegalStateException("Could not locate VitaBridge repo root from ${System.getProperty("user.dir")}")
        }
    }
}
