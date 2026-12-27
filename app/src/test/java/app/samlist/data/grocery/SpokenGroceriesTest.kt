package app.samlist.data.grocery

import app.samlist.data.markdown.AddManyParser
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/** Things said to the mic in all of Samlist's languages: `src/test/resources/spoken-groceries.txt` */
class SpokenGroceriesTest {

    private class Language(val code: String, val and: String, val things: List<List<String>>, val oneThing: Set<String>, val sentences: List<String>)

    companion object {
        private lateinit var languages: List<Language>

        @BeforeClass
        @JvmStatic
        fun load() {
            fun file(path: String) = listOf(File("../$path"), File(path)).first { it.exists() }
            GroceryAisleClassifier.useData(file("web/public/grocery/aisles.json").readText())
            languages = file("app/src/test/resources/spoken-groceries.txt").readText().split(Regex("""(?m)^\[""")).drop(1).map { part ->
                val lines = part.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
                val (code, and) = lines[0].removeSuffix("]").split(' ')
                fun list(line: String, name: String) = line.removePrefix(name).split(',').map { it.trim() }
                val sentences = lines.drop(1).filterNot { it.startsWith("things:") || it.startsWith("one thing:") }
                Language(code, and, lines.filter { it.startsWith("things:") }.map { list(it, "things:") }, lines.filter { it.startsWith("one thing:") }.flatMap { list(it, "one thing:") }.toSet(), sentences)
            }
        }
    }

    private fun lines(said: String, and: String) = AddManyParser.spokenToLines(said, and).replace("\n", "|")

    @Test
    fun allLanguagesAreCovered() = assertTrue(languages.map { it.code }.toSet() == setOf("en", "sv", "nb", "da", "fi", "de", "nl", "es", "fr", "it"))

    @Test
    fun everyThingNextToEveryOther() {
        val report = StringBuilder()
        var wrongInAll = 0
        for (language in languages) {
            var total = 0
            val wrong = mutableListOf<String>()
            for (group in language.things) for (a in group) for (b in group) {
                if (a == b) continue
                total++
                val expected = if ("$a $b" in language.oneThing) "$a $b" else "$a|$b"
                if (lines("$a $b", language.and) != expected) wrong += "$a + $b"
            }
            wrongInAll += wrong.size
            val often = wrong.flatMap { it.split(" + ") }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(25)
            report.append("${language.code}: ${wrong.size} of $total wrong. ${often.joinToString { "${it.key} ${it.value}" }}\n   ${wrong.shuffled(java.util.Random(1)).take(12)}\n")
        }
        println(report)
        assertTrue(report.toString(), wrongInAll == 0)
    }

    @Test
    fun sentences() {
        val wrong = languages.flatMap { language ->
            language.sentences.mapNotNull { case ->
                val said = case.substringBefore(" = ")
                val expected = case.substringAfter(" = ", said)
                val got = lines(said, language.and)
                if (got == expected) null else "${language.code}: $said\n   expected $expected\n   got      $got"
            }
        }
        assertTrue("${wrong.size} wrong:\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }
}
