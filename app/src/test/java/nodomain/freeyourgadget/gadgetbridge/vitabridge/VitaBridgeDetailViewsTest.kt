package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Application
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Spanned
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeConclusionView
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDetailCardView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeDetailViewsTest {
    private val context get() = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    @Test
    fun detailCardUsesTokensAndFormatsHeroAndOptionalRows() {
        val card = VitaBridgeDetailCardView(context)
        val resources = card.resources
        val heroRow = card.getChildAt(1) as LinearLayout
        val hero = heroRow.getChildAt(0) as TextView
        val spacer = heroRow.getChildAt(1) as Space
        val delta = heroRow.getChildAt(2) as TextView
        val tags = card.getChildAt(card.childCount - 3) as LinearLayout
        val divider = card.getChildAt(card.childCount - 2)
        val stats = card.getChildAt(card.childCount - 1) as LinearLayout

        assertEquals(1f, (spacer.layoutParams as LinearLayout.LayoutParams).weight, 0f)
        assertEquals(resources.getDimensionPixelSize(R.dimen.vb_detail_card_padding), card.paddingTop)
        assertEquals(resources.getDimension(R.dimen.vb_detail_card_radius), (card.background as GradientDrawable).cornerRadius, 0f)
        assertEquals(resources.getDimensionPixelSize(R.dimen.vb_detail_section_gap), heroRow.paddingTop)
        assertEquals(resources.getDimension(R.dimen.vb_detail_hero_size), hero.textSize, 0f)
        assertEquals(resources.getDimension(R.dimen.vb_detail_delta_text), delta.textSize, 0f)
        assertEquals(Typeface.BOLD, delta.typeface.style and Typeface.BOLD)

        card.setContent("Weight", heroValue = "71.2", heroUnit = "kg", deltaText = "-0.4 kg", deltaPositive = true,
            tags = listOf("Scale"), stats = listOf(VitaBridgeDetailCardView.Stat("23.1", "BMI")))
        assertEquals(View.VISIBLE, delta.visibility)
        assertEquals("-0.4 kg", delta.text.toString())
        assertEquals(ContextCompat.getColor(card.context, R.color.vb_leaf_ink), delta.currentTextColor)
        val positivePill = delta.background as GradientDrawable
        assertEquals(ColorStateList.valueOf(ContextCompat.getColor(card.context, R.color.vb_leaf_tint)), positivePill.color)
        assertEquals(99f * resources.displayMetrics.density, positivePill.cornerRadius, 0f)
        assertEquals("71.2 kg", hero.text.toString())
        val spanned = hero.text as Spanned
        val sizeSpan = spanned.getSpans(5, 7, AbsoluteSizeSpan::class.java).single()
        assertEquals(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics).toInt(), sizeSpan.size)
        assertEquals(ContextCompat.getColor(card.context, R.color.vb_ink3),
            spanned.getSpans(5, 7, ForegroundColorSpan::class.java).single().foregroundColor)
        assertEquals(View.VISIBLE, tags.visibility)
        assertEquals("Scale", (tags.getChildAt(0) as TextView).text.toString())
        assertEquals(View.VISIBLE, stats.visibility)
        assertEquals(View.VISIBLE, divider.visibility)
        assertEquals(1, divider.layoutParams.height)
        assertEquals(ContextCompat.getColor(card.context, R.color.vb_hair), (divider.background as ColorDrawable).color)
        val statLabel = (stats.getChildAt(0) as LinearLayout).getChildAt(1) as TextView
        assertEquals(resources.getDimension(R.dimen.vb_detail_stat_label), statLabel.textSize, 0f)

        card.setContent("Weight", heroValue = "71.5", deltaText = "+0.3 kg", deltaPositive = false)
        assertEquals(View.VISIBLE, delta.visibility)
        assertEquals(ContextCompat.getColor(card.context, R.color.vb_amber_ink), delta.currentTextColor)
        assertEquals(
            ColorStateList.valueOf(ContextCompat.getColor(card.context, R.color.vb_amber_tint)),
            (delta.background as GradientDrawable).color,
        )

        card.setContent("Weight", heroValue = "71.5")
        assertEquals("71.5", hero.text.toString())
        assertEquals(View.GONE, delta.visibility)
        assertEquals(View.GONE, tags.visibility)
        assertEquals(View.GONE, stats.visibility)
        assertEquals(View.GONE, divider.visibility)
    }

    @Test
    fun detailStringsXmlHasNoCjkInDefaultValuesAndFullParityWithZhCn() {
        val hanRegex = Regex("""\p{IsHan}""")
        val specRegex = Regex("""%(?:\d+\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?[sdfboxXeEgGaAcChH]""")
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null && !(File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile)) {
            dir = dir.parentFile
        }
        val repoRoot = checkNotNull(dir) { "Could not locate repo root" }
        val enFile = File(repoRoot, "app/src/main/res/values/vitabridge_strings_r2_detail.xml")
        val zhFile = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings_r2_detail.xml")
        assertTrue(enFile.isFile)
        assertTrue(zhFile.isFile)

        fun loadStrings(file: File): Map<String, String> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).apply {
                documentElement.normalize()
            }
            val out = linkedMapOf<String, String>()
            val nodes = doc.getElementsByTagName("string")
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                out[el.getAttribute("name")] = el.textContent
            }
            return out
        }

        val en = loadStrings(enFile)
        val zh = loadStrings(zhFile)
        assertTrue(en.isNotEmpty())
        val cjkOffenders = en.filterValues { hanRegex.containsMatchIn(it) }
        assertTrue("Default values/vitabridge_strings_r2_detail.xml contains CJK: $cjkOffenders", cjkOffenders.isEmpty())
        assertEquals(en.keys, zh.keys)
        for ((key, enText) in en) {
            val enSpecs = specRegex.findAll(enText).map { it.value }.distinct().sorted().toList()
            val zhSpecs = specRegex.findAll(zh.getValue(key)).map { it.value }.distinct().sorted().toList()
            assertEquals("Placeholder mismatch for $key", enSpecs, zhSpecs)
        }
    }

    @Test
    fun conclusionBindsEitherPartAndClearsTheRow() {
        val root = LinearLayout(context)
        val row = VitaBridgeConclusionView(root.context).apply { id = R.id.vb_detail_conclusion }
        root.addView(row)
        val primary = row.getChildAt(0) as TextView
        val secondary = row.getChildAt(1) as TextView
        assertEquals(View.GONE, row.visibility)

        VitaBridgeConclusionView.bind(root, "Average 71.2 kg", "+0.2 kg", positive = false)
        assertEquals(View.VISIBLE, row.visibility)
        assertEquals("Average 71.2 kg", primary.text.toString())
        assertEquals("+0.2 kg", secondary.text.toString())
        assertEquals(TextUtils.TruncateAt.END, primary.ellipsize)
        assertEquals("tnum", primary.fontFeatureSettings)
        assertEquals(1, primary.maxLines)
        assertEquals(row.resources.getDimension(R.dimen.vb_detail_delta_text), primary.textSize, 0f)
        assertEquals(ContextCompat.getColor(row.context, R.color.vb_amber_ink), secondary.currentTextColor)

        VitaBridgeConclusionView.bind(root, " ", "Last night 43 ms")
        assertEquals(View.VISIBLE, row.visibility)
        assertEquals(View.GONE, primary.visibility)
        assertEquals(View.VISIBLE, secondary.visibility)
        VitaBridgeConclusionView.clear(root)
        assertEquals(View.GONE, row.visibility)
        assertTrue(primary.text.isEmpty())
        assertTrue(secondary.text.isEmpty())
    }

    @Test
    fun conclusionBindingToleratesMainlineLayoutsAndNullFragmentView() {
        val root = LinearLayout(context)
        VitaBridgeConclusionView.bind(root, "Average")
        VitaBridgeConclusionView.clear(root)
        VitaBridgeConclusionView.bind(null, "Average")
        VitaBridgeConclusionView.clear(null)
        assertEquals(0, root.childCount)
    }
}
