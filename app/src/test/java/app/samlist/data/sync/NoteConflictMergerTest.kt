package app.samlist.data.sync

import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteConflictMergerTest {

    @Test
    fun `merging checklists combines additions from both sides and preserves checked progress`() {
        val local = """
            <!-- samlist:type=checklist -->
            - [x] Milk
            - [ ] Bread
            - [ ] Apples
        """.trimIndent()

        val remote = """
            <!-- samlist:type=checklist -->
            - [ ] Milk
            - [x] Bread
            - [ ] Coffee
        """.trimIndent()

        val merged = NoteConflictMerger.merge(NoteType.CHECKLIST, local, remote)
        val parsed = MarkdownNoteParser.parse(merged)

        assertEquals(NoteType.CHECKLIST, parsed.type)
        assertEquals(listOf("Milk", "Bread", "Apples", "Coffee"), parsed.items.map { it.text })
        assertTrue(parsed.items[0].isChecked) // Milk checked locally
        assertTrue(parsed.items[1].isChecked) // Bread checked remotely
        assertFalse(parsed.items[2].isChecked) // Apples added locally
        assertFalse(parsed.items[3].isChecked) // Coffee added remotely
    }

    @Test
    fun `merging bullet lists deduplicates case-insensitively while preserving additions`() {
        val local = """
            <!-- samlist:type=bullet -->
            - Dune
            - Past Lives
        """.trimIndent()

        val remote = """
            <!-- samlist:type=bullet -->
            - dune
            - Arrival
        """.trimIndent()

        val merged = NoteConflictMerger.merge(NoteType.BULLET_LIST, local, remote)
        val parsed = MarkdownNoteParser.parse(merged)

        assertEquals(listOf("Dune", "Past Lives", "Arrival"), parsed.items.map { it.text })
    }

    @Test
    fun `merging differing text notes keeps both clearly separated`() {
        val local = "<!-- samlist:type=text -->\nLocal paragraph"
        val remote = "<!-- samlist:type=text -->\nRemote paragraph"

        val merged = NoteConflictMerger.merge(NoteType.TEXT, local, remote)
        val parsed = MarkdownNoteParser.parse(merged)

        assertTrue(parsed.plainText.contains("Local paragraph"))
        assertTrue(parsed.plainText.contains("Remote paragraph"))
    }

    @Test
    fun `merging preserves note color and grocery category metadata`() {
        val local = """
            <!-- samlist:type=checklist color=sage category=grocery -->
            - [ ] Mjölk — 2 liter
        """.trimIndent()
        val remote = """
            <!-- samlist:type=checklist color=sage category=grocery -->
            - [ ] Bröd
        """.trimIndent()

        val merged = NoteConflictMerger.merge(NoteType.CHECKLIST, local, remote)
        val parsed = MarkdownNoteParser.parse(merged)

        assertEquals(NoteColor.SAGE, parsed.color)
        assertEquals(NoteCategory.GROCERY, parsed.category)
        assertEquals(listOf("Mjölk — 2 liter", "Bröd"), parsed.items.map { it.text })
    }
}
