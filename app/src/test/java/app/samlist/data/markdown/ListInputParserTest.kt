package app.samlist.data.markdown

import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.sync.NoteConflictMerger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListInputParserTest {

    @Test
    fun `splits multi-line recipe text and strips bullets, checkboxes, and numbering`() {
        val pasted = """
            - 500 g nötfärs
            • 2 dl grädde
            1. 1 gul lök
            - [ ] Krossade tomater
            ☐ Salt & peppar
            
            * Pasta
        """.trimIndent()

        val result = ListInputParser.splitPastedItems(pasted)
        assertEquals(
            listOf("500 g nötfärs", "2 dl grädde", "1 gul lök", "Krossade tomater", "Salt & peppar", "Pasta"),
            result
        )
    }

    @Test
    fun `formats checklist as clean shareable text with unchecked items first`() {
        val formatted = ListInputParser.formatShareableText(
            title = "Inköpslista",
            type = NoteType.CHECKLIST,
            plainText = "",
            items = listOf(
                ListItem(text = "Ägg — 12 st", isChecked = true),
                ListItem(text = "Mjölk — 2 liter", isChecked = false),
                ListItem(text = "Bröd", isChecked = false)
            )
        )
        assertEquals(
            "Inköpslista\n☐ Mjölk — 2 liter\n☐ Bröd\n☑ Ägg — 12 st",
            formatted
        )
    }

    @Test
    fun `extracts distinct clean urls from plain text notes`() {
        val urls = ListInputParser.extractUrls(
            "Recept: https://www.ica.se/recept/tacos/. Och boka på https://airbnb.com/rooms/123, samt https://www.ica.se/recept/tacos/!"
        )
        assertEquals(
            listOf("https://www.ica.se/recept/tacos/", "https://airbnb.com/rooms/123"),
            urls
        )
    }

    @Test
    fun `round-trips archived flag in markdown header`() {
        val raw = MarkdownNoteParser.serialize(
            type = NoteType.CHECKLIST,
            items = listOf(ListItem(text = "Skidor", isChecked = true)),
            color = NoteColor.SKY,
            category = NoteCategory.NONE,
            isArchived = true
        )
        assertTrue(raw.contains("archived=true"))
        val parsed = MarkdownNoteParser.parse(raw)
        assertTrue(parsed.isArchived)
        assertEquals(1, parsed.items.size)
    }

    @Test
    fun `conflict merger preserves archived flag and color`() {
        val local = MarkdownNoteParser.serialize(
            type = NoteType.CHECKLIST,
            items = listOf(ListItem(text = "Mjölk", isChecked = true)),
            color = NoteColor.SAGE,
            category = NoteCategory.GROCERY,
            isArchived = true
        )
        val remote = MarkdownNoteParser.serialize(
            type = NoteType.CHECKLIST,
            items = listOf(ListItem(text = "Bröd", isChecked = false)),
            color = NoteColor.DEFAULT,
            category = NoteCategory.GROCERY,
            isArchived = false
        )
        val merged = NoteConflictMerger.merge(NoteType.CHECKLIST, local, remote)
        val parsed = MarkdownNoteParser.parse(merged)
        assertTrue(parsed.isArchived)
        assertEquals(NoteColor.SAGE, parsed.color)
        assertEquals(2, parsed.items.size)
    }
}
