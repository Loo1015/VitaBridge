package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM-only tests for the FAQ instant-search matcher. No Android classes are touched here.
 */
class VitaBridgeFaqSearchTest {
    private data class TestFaq(
        override val question: String,
        override val answer: String,
    ) : FaqSearchItem

    private val items = listOf(
        TestFaq("Notification access is greyed out", "Enable notification access in system settings."),
        TestFaq("Health Connect: read vs write", "Write exports records; read imports steps."),
        TestFaq("Scale shows休眠中", "The scale sleeps to save power and wakes on tap."),
    )

    @Test
    fun emptyQueryReturnsAllItems() {
        assertEquals(items, filterFaqs(items, ""))
        assertEquals(items, filterFaqs(items, "   "))
    }

    @Test
    fun questionMatchIsCaseInsensitive() {
        assertEquals(listOf(items[0]), filterFaqs(items, "NOTIFICATION"))
    }

    @Test
    fun answerBodyMatchReturnsItsCard() {
        assertEquals(listOf(items[2]), filterFaqs(items, "wakes on tap"))
        assertEquals(listOf(items[1]), filterFaqs(items, "EXPORTS"))
    }

    @Test
    fun noMatchYieldsEmptyList() {
        assertTrue(filterFaqs(items, "not present anywhere").isEmpty())
    }

    @Test
    fun matchIsDiacriticInsensitive() {
        val accented = listOf(TestFaq("Café sync", "Résumé of the café sync."))
        assertEquals(accented, filterFaqs(accented, "RÉSUMÉ"))
        assertEquals(accented, filterFaqs(accented, "café"))
    }
}
