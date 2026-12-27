package app.samlist.data.grocery

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/**
 * Amounts of list items ("2 liter", "3 burkar"). Same as Web `utils/amount.util.ts`: cases in
 * `web/scripts/amounts.parity.cases.json`.
 */
object Amounts {

    data class Found(val name: String, val amount: String)

    /** The units offered as buttons: for one, and for several */
    private val CHOICES: Map<String, List<Pair<String, String>>> = mapOf(
        "sv" to listOf("st" to "st", "kg" to "kg", "g" to "g", "liter" to "liter", "dl" to "dl", "paket" to "paket", "burk" to "burkar", "flaska" to "flaskor", "påse" to "påsar"),
        "en" to listOf("kg" to "kg", "g" to "g", "liter" to "liters", "pack" to "packs", "can" to "cans", "bottle" to "bottles", "bag" to "bags", "lb" to "lb", "oz" to "oz"),
        "da" to listOf("stk" to "stk", "kg" to "kg", "g" to "g", "liter" to "liter", "dl" to "dl", "pakke" to "pakker", "dåse" to "dåser", "flaske" to "flasker", "pose" to "poser"),
        "nb" to listOf("stk" to "stk", "kg" to "kg", "g" to "g", "liter" to "liter", "dl" to "dl", "pakke" to "pakker", "boks" to "bokser", "flaske" to "flasker", "pose" to "poser"),
        "de" to listOf("Stück" to "Stück", "kg" to "kg", "g" to "g", "Liter" to "Liter", "Packung" to "Packungen", "Dose" to "Dosen", "Flasche" to "Flaschen", "Beutel" to "Beutel", "Glas" to "Gläser"),
        "es" to listOf("kg" to "kg", "g" to "g", "l" to "l", "paquete" to "paquetes", "lata" to "latas", "botella" to "botellas", "bolsa" to "bolsas", "bote" to "botes"),
        "fi" to listOf("kpl" to "kpl", "kg" to "kg", "g" to "g", "l" to "l", "paketti" to "pakettia", "tölkki" to "tölkkiä", "pullo" to "pulloa", "pussi" to "pussia", "purkki" to "purkkia"),
        "fr" to listOf("kg" to "kg", "g" to "g", "l" to "l", "paquet" to "paquets", "boîte" to "boîtes", "bouteille" to "bouteilles", "sachet" to "sachets", "pot" to "pots"),
        "it" to listOf("kg" to "kg", "g" to "g", "l" to "l", "confezione" to "confezioni", "lattina" to "lattine", "bottiglia" to "bottiglie", "sacchetto" to "sacchetti", "vasetto" to "vasetti"),
        "nl" to listOf("stuk" to "stuks", "kg" to "kg", "g" to "g", "liter" to "liter", "pak" to "pakken", "blik" to "blikken", "fles" to "flessen", "zak" to "zakken", "pot" to "potten")
    )

    /** Other ways to write a unit, and what they become */
    private val SAME_AS = mapOf(
        "styck" to "st", "stycken" to "st", "pkt" to "paket", "gram" to "g", "gr" to "g", "grams" to "g", "gramm" to "g", "gramme" to "g", "grammes" to "g",
        "gramos" to "g", "grammi" to "g", "grammaa" to "g", "kilo" to "kg", "kilos" to "kg", "kiloa" to "kg", "chilo" to "kg", "hekto" to "hg"
    )

    /** Understood when typed, but not offered */
    private const val ALSO =
            "förp förpackning förpackningar ask askar pk hg ml cl dl pc pcs lbs pound pounds ounce ounces tin tins jar jars box boxes carton cartons " +
            "pack packs litre litres litro litros litri litraa päckchen becher kiste kisten caja cajas tarro tarros boite boites brique briques " +
            "pacco pacchi scatola scatole pakje pakjes rasia rasiaa"

    /** Things to buy in another language ("pak choi", "pot noodles"), so only a unit in their own */
    private val OWN_LANGUAGE_ONLY = setOf("pak", "pakken", "pot", "pots", "potten", "bote", "botes", "glas")

    private val KNOWN: Set<String> =
        ALSO.split(' ').toSet() + CHOICES.values.flatten().flatMap { listOf(it.first.lowercase(), it.second.lowercase()) } - OWN_LANGUAGE_ONLY

    private const val NUMBER = """\d+(?:[.,]\d+)?"""
    private val LEADING = Regex("""^($NUMBER)(\s*)(.+)$""")
    private val FIRST_WORD = Regex("""^(\S+)\s+(.+)$""")
    private val TRAILING = Regex("""^(.+?)\s+($NUMBER)\s*(\S+)$""")
    private val TRAILING_TIMES = Regex("""^(.+?)\s+[x×]\s*(\d+)$""", RegexOption.IGNORE_CASE)
    private val TIMES = Regex("""^[x×]$""", RegexOption.IGNORE_CASE)

    /** "2 bottles of water", "2 bouteilles d'eau" */
    private val JOINING = Regex("""^(?:(?:of|de|di|du)\s+|d['’]\s*)(?=\S)""", RegexOption.IGNORE_CASE)
    private val PAK_CHOI = Regex("""^pac?k cho[iy]""", RegexOption.IGNORE_CASE)
    private val AMOUNT = Regex("""^($NUMBER)(?:\s*([^\s\d.,/-].*))?$""")
    private val BREAKING = Regex("""[()—\r\n]""")
    private val SPACES = Regex("""\s+""")
    private val SMALL = setOf("g", "ml")

    fun unitChoices(lang: String): List<Pair<String, String>> =
        CHOICES[if (lang == "no") "nb" else lang] ?: CHOICES.getValue("en")

    /** What a bare count is written with ("3 äpplen" → "3 st"); most languages just use the number. */
    fun countUnit(lang: String): String = when (lang) {
        "sv" -> " st"
        "da", "nb", "no" -> " stk"
        else -> ""
    }

    /** The unit as we write it, or null when the word isn't one */
    private fun unitOf(word: String, lang: String): String? {
        val typed = word.lowercase().removeSuffix(".")
        val w = SAME_AS[typed] ?: typed
        val own = unitChoices(lang).flatMap { listOf(it.first, it.second) }
        if (w == "l" || w == "liter") return own.find { it.lowercase() == "l" || it.lowercase() == "liter" } ?: "liter"
        return own.find { it.lowercase() == w } ?: w.takeIf { it in KNOWN }
    }

    /** Finds an amount typed before or after the name: "2 liter mjölk", "nötfärs 800g", "2x milk", "milk x2" */
    fun find(text: String, lang: String): Found? {
        fun count(number: String) = number + countUnit(lang)
        LEADING.find(text)?.let { lead ->
            val (number, space, rest) = lead.destructured
            val words = FIRST_WORD.find(rest)?.groupValues
            if (words != null && TIMES.matches(words[1])) return Found(words[2], count(number))
            val unit = if (words != null && !PAK_CHOI.containsMatchIn(rest)) unitOf(words[1], lang) else null
            if (words != null && unit != null) return Found(words[2].replaceFirst(JOINING, ""), "$number $unit")
            return if (space.isNotEmpty()) Found(rest, count(number)) else null
        }
        TRAILING_TIMES.find(text)?.let { return Found(it.groupValues[1], count(it.groupValues[2])) }
        val (name, number, word) = TRAILING.find(text)?.destructured ?: return null
        if (TIMES.matches(word)) return Found(name, count(number))
        return unitOf(word, lang)?.let { Found(name, "$number $it") }
    }

    /** An amount as typed in its own field, without what would break "name — amount (note)" */
    fun clean(text: String): String {
        val plain = text.replace(BREAKING, " ").replace(SPACES, " ").trim()
        val m = AMOUNT.find(plain)?.groupValues ?: return plain
        return if (m[2].isEmpty()) plain else "${m[1]} ${m[2]}"
    }

    private class Read(val n: Double, val comma: Boolean, val unit: String)

    private fun read(amount: String): Read? =
        AMOUNT.find(clean(amount))?.groupValues?.let { Read(it[1].replace(',', '.').toDouble(), it[1].contains(','), it[2]) }

    /** "1 burk", "2 burkar": the unit follows the number when it is one we know both forms of */
    private fun write(n: Double, unit: String, comma: Boolean, lang: String): String {
        val forms = unitChoices(lang).find { it.first == unit || it.second == unit }
        val rounded = round(n * 100) / 100
        val number = if (rounded % 1.0 == 0.0) rounded.toLong().toString() else rounded.toString()
        val written = if (forms == null) unit else if (n > 1) forms.second else forms.first
        return "${if (comma) number.replace('.', ',') else number} $written".trim()
    }

    /** One more or one less; grams and millilitres in bigger steps. Empty = no amount. */
    fun step(amount: String, up: Boolean, lang: String): String {
        if (clean(amount).isEmpty()) return if (up) "1${countUnit(lang)}" else ""
        val now = read(amount) ?: return amount
        val n = now.n
        val next = when {
            now.unit !in SMALL -> if (up) n + 1 else n - 1
            up -> if (n < 50) 50.0 else if (n < 100) 100.0 else floor(n / 100) * 100 + 100
            else -> if (n > 100) ceil(n / 100) * 100 - 100 else if (n > 50) 50.0 else 0.0
        }
        return if (next > 0) write(next, now.unit, now.comma, lang) else ""
    }

    fun hasUnit(amount: String, choice: Pair<String, String>): Boolean =
        read(amount)?.unit.let { it == choice.first || it == choice.second }

    /** Chooses a unit, or takes it away again when it was chosen already */
    fun withUnit(amount: String, choice: Pair<String, String>, lang: String): String {
        val now = read(amount) ?: Read(1.0, false, "")
        if (now.unit == choice.first || now.unit == choice.second) return write(now.n, "", now.comma, lang)
        val toSmall = choice.first in SMALL
        val n = when {
            toSmall && now.unit !in SMALL && now.n < 10 -> 100.0 // nobody buys 1 g
            !toSmall && now.unit in SMALL -> 1.0
            else -> now.n
        }
        return write(n, choice.first, now.comma, lang)
    }
}
