package app.samlist.data.markdown

import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownNoteParserTest {

    @Test
    fun `round-trip checklist preserves items and checked state without warnings`() {
        val items = listOf(
            ListItem(text = "Milk", isChecked = false),
            ListItem(text = "Eggs", isChecked = true),
            ListItem(text = "Bread", isChecked = false)
        )
        val markdown = MarkdownNoteParser.serialize(NoteType.CHECKLIST, items = items)
        val parsed = MarkdownNoteParser.parse(markdown)

        assertEquals(NoteType.CHECKLIST, parsed.type)
        assertFalse(parsed.hasWarnings)
        assertEquals(3, parsed.items.size)
        assertEquals("Milk", parsed.items[0].text)
        assertFalse(parsed.items[0].isChecked)
        assertEquals("Eggs", parsed.items[1].text)
        assertTrue(parsed.items[1].isChecked)
    }

    @Test
    fun `round-trip bullet list preserves items without warnings`() {
        val items = listOf(
            ListItem(text = "Dune"),
            ListItem(text = "Past Lives")
        )
        val markdown = MarkdownNoteParser.serialize(NoteType.BULLET_LIST, items = items)
        val parsed = MarkdownNoteParser.parse(markdown)

        assertEquals(NoteType.BULLET_LIST, parsed.type)
        assertFalse(parsed.hasWarnings)
        assertEquals(listOf("Dune", "Past Lives"), parsed.items.map { it.text })
    }

    @Test
    fun `missing header auto-detects checklist from manual markdown`() {
        val manualMd = """
            - [ ] Apples
            * [X] Bananas
            [ ]Coffee
        """.trimIndent()

        val parsed = MarkdownNoteParser.parse(manualMd)

        assertEquals(NoteType.CHECKLIST, parsed.type)
        assertFalse(parsed.hasWarnings)
        assertEquals(3, parsed.items.size)
        assertEquals("Apples", parsed.items[0].text)
        assertFalse(parsed.items[0].isChecked)
        assertEquals("Bananas", parsed.items[1].text)
        assertTrue(parsed.items[1].isChecked)
        assertEquals("Coffee", parsed.items[2].text)
        assertFalse(parsed.items[2].isChecked)
    }

    @Test
    fun `missing header auto-detects bullet list from manual markdown`() {
        val manualMd = """
            * First idea
            - Second idea
            • Third idea
        """.trimIndent()

        val parsed = MarkdownNoteParser.parse(manualMd)

        assertEquals(NoteType.BULLET_LIST, parsed.type)
        assertFalse(parsed.hasWarnings)
        assertEquals(listOf("First idea", "Second idea", "Third idea"), parsed.items.map { it.text })
    }

    @Test
    fun `unexpected manual lines inside checklist are preserved with non-blocking warnings`() {
        val editedMd = """
            <!-- samlist:type=checklist -->
            - [ ] Milk
            Remember to bring reusable bags!
            - [x] Eggs
        """.trimIndent()

        val parsed = MarkdownNoteParser.parse(editedMd)

        assertEquals(NoteType.CHECKLIST, parsed.type)
        assertTrue(parsed.hasWarnings)
        assertFalse(parsed.isCorrupted)
        assertEquals(3, parsed.items.size)
        assertEquals("Remember to bring reusable bags!", parsed.items[1].text)
        assertFalse(parsed.items[1].isChecked)
    }

    @Test
    fun `unknown header tag triggers warning and falls back to inference`() {
        val editedMd = """
            <!-- samlist:type=spreadsheet -->
            - Item one
            - Item two
        """.trimIndent()

        val parsed = MarkdownNoteParser.parse(editedMd)

        assertEquals(NoteType.BULLET_LIST, parsed.type)
        assertTrue(parsed.formatWarnings.any { it.contains("Unknown note type header") })
        assertEquals(2, parsed.items.size)
    }

    @Test
    fun `binary or NUL bytes trigger corrupted safe read-only mode`() {
        val corrupted = "PK\u0003\u0004\u0000\u0000binary-junk"
        val parsed = MarkdownNoteParser.parse(corrupted, fallbackType = NoteType.CHECKLIST)

        assertTrue(parsed.isCorrupted)
        assertTrue(parsed.hasWarnings)
        assertEquals(NoteType.CHECKLIST, parsed.type)
    }

    @Test
    fun `note color round-trips cleanly in markdown metadata and remains backwards compatible`() {
        val md = MarkdownNoteParser.serialize(
            type = NoteType.CHECKLIST,
            items = listOf(ListItem(text = "Oat milk")),
            color = NoteColor.SAGE
        )
        assertTrue(md.startsWith("<!-- samlist:type=checklist color=sage -->"))

        val parsed = MarkdownNoteParser.parse(md)
        assertEquals(NoteType.CHECKLIST, parsed.type)
        assertEquals(NoteColor.SAGE, parsed.color)
        assertFalse(parsed.hasWarnings)

        val defaultMd = MarkdownNoteParser.serialize(
            type = NoteType.TEXT,
            plainText = "Hello",
            color = NoteColor.DEFAULT
        )
        assertTrue(defaultMd.startsWith("<!-- samlist:type=text -->"))
        assertEquals(NoteColor.DEFAULT, MarkdownNoteParser.parse(defaultMd).color)
    }

    @Test
    fun `note category and color round-trip cleanly in markdown metadata`() {
        val md = MarkdownNoteParser.serialize(
            type = NoteType.CHECKLIST,
            items = listOf(ListItem(text = "Mjölk")),
            color = NoteColor.SAGE,
            category = NoteCategory.GROCERY
        )
        assertTrue(md.startsWith("<!-- samlist:type=checklist color=sage category=grocery -->"))

        val parsed = MarkdownNoteParser.parse(md)
        assertEquals(NoteType.CHECKLIST, parsed.type)
        assertEquals(NoteColor.SAGE, parsed.color)
        assertEquals(NoteCategory.GROCERY, parsed.category)
        assertFalse(parsed.hasWarnings)
    }
}
