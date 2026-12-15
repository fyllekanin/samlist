package app.samlist.data.reminder

import app.samlist.data.model.NoteType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangeAlertDiffTest {

    @Test
    fun detectsAddedRemovedAndCheckedChecklistItems() {
        val oldMd = """
            <!-- samlist:type=checklist color=sage category=grocery -->
            - [ ] Milk
            - [ ] Bread
            - [ ] Coffee
        """.trimIndent()

        val newMd = """
            <!-- samlist:type=checklist color=sage category=grocery -->
            - [x] Milk
            - [ ] Bread
            - [ ] Eggs
        """.trimIndent()

        val diff = ChangeAlertDiff.compute(oldMd, newMd, NoteType.CHECKLIST)
        assertTrue(diff.hasMeaningfulChange)
        assertEquals(listOf("Eggs"), diff.added)
        assertEquals(listOf("Coffee"), diff.removed)
        assertEquals(listOf("Milk"), diff.checked)
    }

    @Test
    fun identicalMarkdownProducesNoChange() {
        val md = "<!-- samlist:type=checklist -->\n- [ ] Milk"
        val diff = ChangeAlertDiff.compute(md, md, NoteType.CHECKLIST)
        assertFalse(diff.hasMeaningfulChange)
    }

    @Test
    fun detectsPlainTextEdit() {
        val oldMd = "<!-- samlist:type=text -->\nHello"
        val newMd = "<!-- samlist:type=text -->\nHello world"
        val diff = ChangeAlertDiff.compute(oldMd, newMd, NoteType.TEXT)
        assertTrue(diff.hasMeaningfulChange)
        assertTrue(diff.textChanged)
    }
}
