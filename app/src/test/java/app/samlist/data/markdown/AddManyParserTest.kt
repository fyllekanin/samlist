package app.samlist.data.markdown

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AddManyParserTest {

    /** Shared with the Web (`src/app/utils/parity.spec.ts`) */
    @Test
    fun parsesLikeTheWeb() {
        val name = "add-many.parity.cases.json"
        val file = listOf(File("../web/scripts/$name"), File("web/scripts/$name")).first { it.exists() }
        val cases = Json.parseToJsonElement(file.readText()).jsonArray.map { it.jsonObject }
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            fun str(key: String) = c.getValue(key).jsonPrimitive.content
            assertEquals(
                str("name"),
                c.getValue("rows").jsonArray.map { it.jsonPrimitive.content },
                AddManyParser.parse(str("raw"), str("and")).map { (if (it.on) "+" else "-") + it.text }
            )
        }
    }

    @Test
    fun speechIsSplitAtAnd() {
        assertEquals("mjölk\nägg\n2 liter juice", AddManyParser.spokenToLines("mjölk och ägg Och 2 liter juice", "och"))
        assertEquals("sand\nbrandy", AddManyParser.spokenToLines("sand, brandy.", "and"))
    }

    @Test
    fun amountsInTheirOwnColumnJoinTheirIngredient() {
        val lines = listOf(
            PhotoLine("Pannkakor", 10, 0, 300, 40),
            PhotoLine("3 dl", 10, 60, 80, 90), PhotoLine("6 dl", 10, 100, 80, 130), PhotoLine("3", 10, 140, 30, 170),
            PhotoLine("vetemjöl", 120, 62, 300, 92), PhotoLine("mjölk", 120, 101, 250, 131), PhotoLine("ägg", 120, 139, 200, 171),
            PhotoLine("2 lökar", 10, 180, 120, 210)
        )
        assertEquals("Pannkakor\n3 dl vetemjöl\n6 dl mjölk\n3 ägg\n2 lökar", AddManyParser.photoToText(lines))
    }

    @Test
    fun columnsWithoutAmountsStayApart() {
        val lines = listOf(PhotoLine("Smör", 10, 0, 90, 30), PhotoLine("Vispa ihop allt", 200, 0, 500, 30))
        assertEquals("Smör\nVispa ihop allt", AddManyParser.photoToText(lines))
    }

    /** What the reader really returned for a slightly crooked recipe, scrambled order included */
    @Test
    fun aCrookedRecipeIsReadInOrder() {
        val lines = listOf(
            PhotoLine("Köttbullar med gräddsås", 99, 154, 1081, 262), PhotoLine("500 g", 108, 320, 142, 335),
            PhotoLine("1", 108, 359, 111, 369), PhotoLine("1 dl", 114, 396, 128, 409), PhotoLine("2 dl", 105, 434, 127, 446),
            PhotoLine("½ tsk", 104, 473, 138, 484), PhotoLine("1", 104, 511, 108, 521), PhotoLine("blandfärs", 347, 326, 406, 339),
            PhotoLine("pressgurka", 109, 841, 305, 884), PhotoLine("gul lök", 347, 365, 390, 378),
            PhotoLine("- kokt potatis", 94, 934, 319, 987), PhotoLine("ströbröd", 346, 403, 398, 415),
            PhotoLine("mjölk", 345, 441, 380, 455), PhotoLine("kryddpeppar", 343, 476, 423, 495),
            PhotoLine("Till servering:", 109, 602, 500, 683), PhotoLine("ägg", 343, 517, 365, 531),
            PhotoLine("- rårörda lingon", 85, 735, 371, 790)
        )
        assertEquals(
            "Köttbullar med gräddsås\n500 g blandfärs\n1 gul lök\n1 dl ströbröd\n2 dl mjölk\n½ tsk kryddpeppar\n1 ägg\n" +
                "Till servering:\n- rårörda lingon\npressgurka\n- kokt potatis",
            AddManyParser.photoToText(lines, tilt = 1.5)
        )
    }

    @Test
    fun columnsUnderAHeadingAreNotMixed() {
        val lines = listOf(
            PhotoLine("Mjöl", 0, 50, 90, 80), PhotoLine("Smör", 0, 90, 90, 120), PhotoLine("Rör ihop", 200, 50, 400, 80),
            PhotoLine("Grädda", 200, 90, 400, 120), PhotoLine("Kaka", 0, 0, 400, 40)
        )
        assertEquals("Kaka\nMjöl\nSmör\nRör ihop\nGrädda", AddManyParser.photoToText(lines))
    }
}
