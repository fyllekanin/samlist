package app.samlist.data.grocery

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer

enum class GroceryAisle(val key: String, val sortOrder: Int) {
    PRODUCE("produce", 0),
    BAKERY("bakery", 1),
    DAIRY("dairy", 2),
    MEAT_FISH("meat_fish", 3),
    PANTRY("pantry", 4),
    FROZEN("frozen", 5),
    DRINKS("drinks", 6),
    HYGIENE_HOME("hygiene_home", 7),
    OTHER("other", 8);

    companion object {
        fun fromKey(key: String?): GroceryAisle? {
            if (key.isNullOrBlank()) return null
            return entries.firstOrNull { it.key.equals(key.trim(), ignoreCase = true) }
        }
    }
}

/**
 * Supermarket aisle classifier over the generated word list `aisles.json` (an asset taken from
 * `web/public/grocery/`, built by `web/scripts/build-grocery-aisles.mjs` from Wikidata + hand-written
 * overrides), covering all of Samlist's languages.
 *
 * MUST stay behaviour-identical to Web `utils/grocery-aisles.util.ts`
 * (shared cases: `web/scripts/grocery-aisles.parity.cases.json`). Matching, on the normalized item name:
 * 1. `contains` patterns anywhere in the name (aisle order as listed in the file).
 * 2. If the name reads "X de/d'/with/med … Y", X is tried first (the head of the phrase), then the whole name.
 * 3. Longest exact phrase of up to 4 words; for equal length the rightmost wins ("orange juice" -> juice).
 * 4. Per word, right to left: the word minus an inflection ending ("tomater" -> "tomat"), else the longest
 *    known word it ends with ("korvbröd" -> "bröd").
 */
object GroceryAisleClassifier {

    const val ASSET_NAME = "aisles.json"

    private const val MAX_PHRASE_WORDS = 4
    private const val MIN_SUFFIX_LENGTH = 3
    private const val MIN_COMPOUND_PREFIX = 2
    private const val MIN_STEM_LENGTH = 4

    /** Plural / inflection endings in our languages, longest first. */
    private val ENDINGS = listOf("ene", "ien", "es", "en", "er", "ar", "or", "na", "ne", "et", "e", "s", "n", "r", "t", "a", "ä", "i")

    private val HEAD_SEPARATORS = setOf(
        "de", "d", "di", "du", "des", "del", "della", "dello", "delle", "dei", "degli",
        "with", "med", "mit", "met", "avec", "con", "au", "aux", "alla", "al",
    )

    private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")

    class Index(
        val contains: List<Pair<GroceryAisle, List<String>>>,
        val terms: Map<String, GroceryAisle>,
    )

    @Volatile private var index: Index? = null
    @Volatile private var loader: (() -> String)? = null

    /** Called from Application.onCreate; the list is parsed on first use (or by [preload]). */
    fun install(context: Context) {
        val app = context.applicationContext
        loader = { app.assets.open(ASSET_NAME).bufferedReader().use { it.readText() } }
    }

    /** Parse the list ahead of time, off the main thread, so the first grocery list opens without a hitch. */
    fun preload() {
        currentIndex()
    }

    /** Tests: use this JSON instead of the app asset. */
    fun useData(json: String) {
        index = parse(json)
    }

    fun parse(json: String): Index {
        val root = Json.parseToJsonElement(json).jsonObject
        val contains = root["contains"]!!.jsonArray.map { pair ->
            val arr = pair.jsonArray
            val aisle = GroceryAisle.fromKey(arr[0].jsonPrimitive.content) ?: GroceryAisle.OTHER
            aisle to arr[1].jsonArray.map { it.jsonPrimitive.content }
        }
        val terms = HashMap<String, GroceryAisle>(32_768)
        for ((key, words) in root["terms"]!!.jsonObject) {
            val aisle = GroceryAisle.fromKey(key) ?: continue
            for (w in words.jsonArray) terms[w.jsonPrimitive.content] = aisle
        }
        return Index(contains, terms)
    }

    private fun currentIndex(): Index? = index ?: synchronized(this) {
        index ?: loader?.let { load ->
            runCatching { parse(load()) }.getOrNull()?.also { index = it }
        }
    }

    fun normalize(text: String): String =
        NON_WORD.replace(Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(), " ")
            .trim()
            .replace(Regex("""\s+"""), " ")

    fun classify(itemName: String, customOverride: GroceryAisle? = null): GroceryAisle {
        if (customOverride != null) return customOverride
        val idx = currentIndex() ?: return GroceryAisle.OTHER
        return classifyWith(idx, itemName) ?: GroceryAisle.OTHER
    }

    /** A name of several words exactly as in the word list. [phrase] is normalized, as in the functions below. */
    fun isListed(phrase: String): Boolean = currentIndex()?.terms?.containsKey(phrase) == true

    /** A name of several words that always belong together: "peanut butter", "paper towels" */
    fun isFixedName(phrase: String): Boolean = currentIndex()?.contains.orEmpty().any { (_, patterns) ->
        patterns.any { ' ' in it && phrase.startsWith(it) && phrase.count { c -> c == ' ' } == it.count { c -> c == ' ' } }
    }

    /** Of the word patterns, those that only tell how something is kept ("frozen", "tiefkühl…") */
    private val FROZEN_STATES = listOf(
        "fryst", "frozen", "tiefkühl", "tiefgekühlt", "surgel", "congelad", "diepvries", "bevroren", "frossen", "frosne", "frosset", "pakaste"
    )

    /** Three letters are too few to trust as the end of a word ("diesel" is not "sel"), but for these */
    private val SHORT_ENDS = listOf("lök", "løk", "løg", "kål", "ost", "sap", "vin", "öl", "sås", "bär", "bær", "jam")

    /** One word that names a thing by itself. Words such as "frozen" only say which aisle. */
    fun isKnownWord(word: String): Boolean {
        val idx = currentIndex() ?: return false
        return word in idx.terms ||
            idx.contains.any { (_, patterns) -> patterns.any { p -> word.contains(p) && FROZEN_STATES.none { p.startsWith(it) } } } ||
            SHORT_ENDS.any { word.length > it.length + 1 && word.endsWith(it) } ||
            matchWord(idx.terms, word, minSuffix = 4) != null
    }

    /** The aisle for an item name, or null when nothing matched. */
    fun classifyWith(index: Index, itemName: String): GroceryAisle? {
        val name = normalize(itemName)
        if (name.isEmpty()) return null
        for ((aisle, patterns) in index.contains) {
            if (patterns.any { name.contains(it) }) return aisle
        }
        val words = name.split(' ')
        val sep = words.indices.firstOrNull { it > 0 && words[it] in HEAD_SEPARATORS }
        if (sep != null) {
            matchWords(index.terms, words.subList(0, sep))?.let { return it }
        }
        return matchWords(index.terms, words)
    }

    private fun matchWords(terms: Map<String, GroceryAisle>, words: List<String>): GroceryAisle? {
        for (n in minOf(MAX_PHRASE_WORDS, words.size) downTo 1) {
            for (start in words.size - n downTo 0) {
                terms[words.subList(start, start + n).joinToString(" ")]?.let { return it }
            }
        }
        for (i in words.indices.reversed()) {
            matchWord(terms, words[i])?.let { return it }
        }
        return null
    }

    private fun matchWord(terms: Map<String, GroceryAisle>, word: String, minSuffix: Int = MIN_SUFFIX_LENGTH): GroceryAisle? {
        // The word minus an inflection ending: "tomater" -> "tomat", "äpplen" -> "äpple"
        for (ending in ENDINGS) {
            if (word.length - ending.length >= MIN_STEM_LENGTH && word.endsWith(ending)) {
                terms[word.substring(0, word.length - ending.length)]?.let { return it }
            }
        }
        // A compound ending in a known word (the last part names the thing): "korvbröd" -> "bröd"
        var i = MIN_COMPOUND_PREFIX
        while (word.length - i >= minSuffix) {
            terms[word.substring(i)]?.let { return it }
            i++
        }
        return null
    }
}
