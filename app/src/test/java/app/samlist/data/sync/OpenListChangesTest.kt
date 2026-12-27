package app.samlist.data.sync

import org.junit.Assert.assertEquals
import org.junit.Test

class OpenListChangesTest {
    private val changes = OpenListChanges()
    private fun list(vararg items: String) =
        ShareContent("Food", "<!-- samlist:type=checklist color=default category=none -->\n" + items.joinToString("") { "- [ ] $it\n" })

    @Test
    fun `a list opened after others changed it is simply saved as edited`() {
        changes.rewritten("n", list("Milk"), list("Milk", "Cheese"))
        changes.shown("n", list("Milk", "Cheese")) // opened now
        assertEquals(list("Milk", "Old cheese"), changes.merge("n", list("Milk", "Cheese"), list("Milk", "Old cheese")))
        changes.rewritten("n", list("Milk"), list("Milk", "Cheese"))
        changes.shown("n", list("Milk", "Cheese"))
        assertEquals(list("Milk"), changes.merge("n", list("Milk", "Cheese"), list("Milk"))) // deleted, and stays so
    }

    @Test
    fun `typing on while others change the list loses nothing, however often`() {
        changes.rewritten("n", list("Milk"), list("Milk", "Cheese"))
        changes.rewritten("n", list("Milk", "Cheese"), list("Milk", "Cheese", "Ham"))
        val first = changes.merge("n", list("Milk", "Cheese", "Ham"), list("Milk", "Bread"))
        assertEquals(setOf("Milk", "Cheese", "Ham", "Bread"), items(first))
        // Saved again before the editor has read that: still nothing lost, and an item removed here is gone
        val second = changes.merge("n", first, list("Bread", "Butter"))
        assertEquals(setOf("Cheese", "Ham", "Bread", "Butter"), items(second))
    }

    private fun items(content: ShareContent) =
        content.rawMarkdown.lines().filter { it.startsWith("- [ ] ") }.map { it.removePrefix("- [ ] ") }.toSet()
}
