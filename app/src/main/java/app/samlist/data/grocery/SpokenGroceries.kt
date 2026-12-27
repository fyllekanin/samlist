package app.samlist.data.grocery

/**
 * Speech has no commas: "milk egg bacon" is three things. The grocery word list tells where one ends and the next
 * begins. Descriptions and amounts stay with their thing ("2 frozen pizzas"), as do names of two words ("peanut butter").
 * Only text with at least two known things is split, so "call the milk man" is left alone. Android only: the Web has no mic.
 *
 * Tested with `src/test/resources/spoken-groceries.txt`: add what goes wrong there.
 */
object SpokenGroceries {

    /**
     * What the word list can't tell about a language. [describing]: words that say what something is like, or that mean a
     * thing only in another language. [describedAfter]: they follow the thing ("vino rosso"). [starts] and [ends]: said
     * around the things ("we need …", "… please").
     */
    private class Speech(
        describing: String,
        starts: String,
        ends: String,
        numbers: String = "",
        val describedAfter: Boolean = false
    ) {
        val describing = describing.split(' ').toSet()
        val starts = starts.split('|').sortedByDescending { it.length }
        val ends = ends.split('|').sortedByDescending { it.length }
        val numbers = numbers.split(' ').filter { it.isNotEmpty() }.toSet()
    }

    /** By the language's word for "and" */
    private val SPEECH = mapOf(
        "and" to Speech(
            "sweet sour frozen half fresh dried smoked sliced shredded grated ground minced chopped diced whole skim skimmed low fat free " +
                "organic large small big red green white yellow black brown dark hot cold spicy sparkling still plain salted unsalted heavy " +
                "whipped cottage sharp mild raw cooked roasted canned instant toilet paper dish laundry baking whole wheat diet lean boneless " +
                "ripe baby extra virgin light",
            "i need to buy|we need to buy|i have to buy|we have to buy|i need to get|we need to get|i need|we need|i want|we want|i'd like|we're out of|" +
                "we are out of|i'm out of|buy|get|add|please add|please buy|please get|please|can you add|can you buy|don't forget|remember|also|okay|ok|um|uh|so",
            "please|thank you|thanks|to the list|to my list|to the shopping list|as well|too"
        ),
        "och" to Speech(
            "färsk färska färskt fryst frysta rökt rökta riven rivet rivna krossad krossade hackad hackade skivad skivat skivade röd röda rött " +
                "grön gröna grönt gul gula gult vit vita vitt svart svarta mörk mörkt ljust stor stora stort liten litet små ekologisk " +
                "ekologiska ekologiskt laktosfri glutenfri glutenfritt naturell kokt kokta stekt malen malet malda torkad torkade söt söta sur",
            "vi behöver köpa|jag behöver köpa|vi måste köpa|jag måste köpa|vi ska köpa|jag ska köpa|vi behöver|jag behöver|vi vill ha|jag vill ha|" +
                "vi ska ha|jag ska ha|köp hem|köp|handla|lägg till|skriv upp|glöm inte|kom ihåg|vi har slut på|också|okej|eh|öh|så|kan du köpa|kan du lägga till",
            "tack så mycket|tack|på listan|också|med"
        ),
        "og" to Speech(
            "fersk ferske ferskt frisk friske frossen frosne frosset røkt røkte røget revet hakket hakkede hakkete skåret rød røde rødt grønn " +
                "grønne grønt grøn grønne gul gule gult hvit hvite hvitt hvid hvide hvidt sort sorte mørk mørkt lys lyst stor store stort liten " +
                "lille små økologisk økologiske laktosefri glutenfri naturell malt kokt kogt tørket tørrede søt søte sød søde",
            "vi trenger å kjøpe|jeg trenger å kjøpe|vi må kjøpe|jeg må kjøpe|vi trenger|jeg trenger|vi vil ha|jeg vil ha|kjøp|legg til|husk|" +
                "vi mangler|jeg mangler|vi skal købe|jeg skal købe|vi skal have|jeg skal have|vi skal bruge|jeg skal bruge|køb|tilføj|okay|ok|øh",
            "tusen takk|takk|mange tak|tak|på listen|også"
        ),
        "ja" to Speech(
            "tuore tuoreet tuoretta savustettu savustettua pakaste jäädytetty raastettu raastettua viipaloitu punainen punaista vihreä vihreää " +
                "keltainen keltaista valkoinen valkoista musta mustaa tumma tummaa iso isoa pieni pientä luomu laktoositon laktoositonta " +
                "gluteeniton gluteenitonta kuivattu paahdettu keitetty makea",
            "meidän pitää ostaa|minun pitää ostaa|pitää ostaa|täytyy ostaa|tarvitsemme|tarvitsen|haluan|haluamme|osta|ostetaan|lisää|muista|okei|niin",
            "kiitos|listalle|myös"
        ),
        "und" to Speech(
            "frisch frische frischer frisches frischen gefroren gefrorene geräuchert geräucherter geräucherte gerieben geriebener geriebene " +
                "gehackt gehackte geschnitten rot rote roter rotes grün grüne grüner grünes gelb gelbe weiß weiße weißer weißes schwarz schwarze " +
                "schwarzer dunkel dunkle groß große kleine klein bio laktosefreie laktosefrei glutenfreies glutenfrei saure saurer süße gemahlen " +
                "gemahlener getrocknete gekochter gekochte rohe",
            "wir müssen noch|ich muss noch|wir brauchen noch|ich brauche noch|wir brauchen|ich brauche|wir möchten|ich möchte|ich will|bitte|kaufe|kauf|" +
                "füge|vergiss nicht|okay|ok|äh|ähm|also|noch",
            "bitte|danke schön|danke|kaufen|hinzufügen|auf die liste|hinzu"
        ),
        "en" to Speech(
            "vers verse gerookt gerookte bevroren diepvries geraspte geraspt gehakte gesneden rode rood groene groen gele geel witte wit zwarte " +
                "zwart bruin bruine donkere grote groot kleine klein biologische biologisch lactosevrije glutenvrij glutenvrije halfvolle volle " +
                "magere zure zoete gedroogde gekookte gemalen blauwe",
            "we moeten nog|ik moet nog|we hebben nog|we hebben|ik heb nog|ik heb|we willen|ik wil|koop|haal|voeg toe|voeg|vergeet niet|oké|ok|eh|dus",
            "alsjeblieft|alstublieft|dank je wel|dank je|bedankt|nodig|kopen|halen|toevoegen|op de lijst|toe"
        ),
        "y" to Speech(
            "entera desnatada semidesnatada integral integrales rallado rallada rallados fresco fresca frescos frescas congelado congelada congelados " +
                "congeladas ahumado ahumada picada picado molida molido natural naturales tinto blanco blanca rosado rojo roja rojos rojas verde " +
                "verdes amarillo amarilla negro negra negras morada morado serrano york frito frita fritas cherry grande grandes pequeño pequeña " +
                "dulce dulces salado salada salados secos seco ecológica ecológico ecológicos cocido cocida cortado virgen extra",
            "tenemos que comprar|tengo que comprar|hay que comprar|necesitamos comprar|necesito comprar|necesitamos|necesito|queremos|quiero|compra|" +
                "comprar|añade|agrega|no olvides|nos falta|falta|vale|eh|pues",
            "por favor|gracias|a la lista|también",
            "un una unos unas uno dos tres cuatro cinco seis siete ocho nueve diez doce media medio",
            describedAfter = true
        ),
        "et" to Speech(
            "entier entière écrémé écrémée complet complète râpé râpée frais fraîche fraîches surgelé surgelée surgelés surgelées fumé fumée fumés " +
                "haché hachée hachés moulu rouge rouges blanc blanche blancs verte vert verts vertes jaune jaunes noir noire noirs noires doux douce " +
                "salé salée gazeuse gazeux plate nature grand grande petit petite bio sec secs sèche cuit cuite cru crue liquide",
            "il faut acheter|on doit acheter|je dois acheter|il nous faut|il me faut|il faut|on a besoin de|on a besoin d'|j'ai besoin de|nous avons besoin de|" +
                "je veux|on veut|achète|acheter|ajoute|ajouter|n'oublie pas|d'accord|euh|alors",
            "s'il te plaît|s'il vous plaît|merci|à la liste|aussi",
            "un une deux trois quatre cinq six sept huit neuf dix douze du des",
            describedAfter = true
        ),
        "e" to Speech(
            "intero intera scremato parzialmente integrale integrali grattugiato fresco fresca freschi fresche surgelato surgelata surgelati surgelate " +
                "affumicato macinata macinato rosso rossa rossi rosse bianco bianca bianchi verde verdi giallo gialla gialli nero nera neri nere " +
                "naturale frizzante cotto cotta crudo cruda greco fondente dolce dolci salato salata salati grande grandi piccolo piccola " +
                "biologico biologica secca secco secchi tritata tritato vergine extravergine extra",
            "dobbiamo comprare|devo comprare|bisogna comprare|abbiamo bisogno di|ho bisogno di|ci serve|ci servono|mi serve|mi servono|serve|servono|" +
                "vogliamo|voglio|compra|comprare|aggiungi|non dimenticare|allora|ehm|ok",
            "per favore|per piacere|grazie|alla lista|anche",
            "un uno una due tre quattro cinque sei sette otto nove dieci mezzo mezza",
            describedAfter = true
        )
    )

    /** English writes compounds apart. After another food, these belong to it: "chicken soup", "orange juice". */
    private val ENGLISH_ENDS = setOf(
        "sauce", "soup", "oil", "juice", "powder", "paste", "crisps", "flakes", "cake", "cakes", "pie", "pies", "salad", "sandwich",
        "sandwiches", "syrup", "stock", "broth", "cubes", "dressing", "spread", "seeds", "leaves", "rolls", "buns", "breast", "breasts",
        "thighs", "wings", "legs", "drumsticks", "fillet", "fillets", "mince", "chops", "nuggets", "fingers", "sticks",
        "filter", "filters", "bags", "pudding", "mix", "bars", "extract", "detergent", "bulbs"
    )
    /** Things of their own that nothing is made of: "milk juice" is two */
    private val ENGLISH_ALONE = setOf(
        "milk", "bread", "butter", "bacon", "ham", "yogurt", "beer", "wine", "water", "sugar", "salt", "flour", "ketchup", "mustard",
        "mayo", "mayonnaise", "soap", "shampoo", "toothpaste", "cereal", "pasta", "spaghetti"
    )
    private val ENGLISH_PAIRS = setOf(
        "cream cheese", "goat cheese", "cheddar cheese", "swiss cheese", "garlic bread", "pita bread", "rye bread", "banana bread", "corn bread",
        "almond butter", "cashew butter", "nut butter", "ginger beer", "ginger ale", "rice vinegar", "wine vinegar", "apple vinegar",
        "red wine vinegar", "white wine vinegar", "cider vinegar", "apple cider vinegar", "apple cider", "rice milk", "soy milk", "oat milk",
        "almond milk", "chocolate milk", "milk chocolate", "sweet corn", "cherry tomato", "cherry tomatoes", "egg noodles", "rice noodles",
        "ramen noodles", "udon noodles", "potato chips", "tortilla chips", "corn chips", "banana chips", "kale chips", "chocolate chips",
        "chocolate chip cookies", "chocolate bar", "ham sandwich", "bacon sandwich", "bread rolls", "bread sticks", "butter lettuce",
        "coconut water", "tomato paste", "vanilla extract", "honey mustard", "hot dog buns", "hot dogs", "spaghetti sauce", "pasta sauce",
        "pasta salad", "water bottle", "noodle soup", "chicken noodle soup", "beef jerky", "fruit snacks", "club soda",
        "sandwich bags", "tuna steak", "tuna steaks", "salmon steak", "salmon steaks", "beef steak", "flank steak",
        "pork ribs", "beef ribs", "pork steak", "light bulb", "light bulbs", "tonic water", "ice cubes", "cheese cake", "bread crumbs"
    )

    /** Two things that are one, in the other languages (and names) */
    private val PAIRS = setOf(
        "coca cola", "coca cola zero", "pepsi max", "acqua tonica", "agua tónica", "spa rood", "spa blauw", "queso manchego", "tomates cerises",
        "tomates cherry", "pan de molde", "crème fraîche", "crème fraiche", "creme fraiche"
    )

    /** Join what comes before and after: "bottle of milk", "leche de coco" */
    private val JOINING = setOf(
        "of", "with", "without", "for", "de", "di", "du", "des", "del", "della", "dello", "da", "al", "alla", "au", "aux", "à", "con", "sin",
        "senza", "avec", "sans", "pour", "para", "per", "med", "utan", "uten", "uden", "för", "til", "till", "mit", "ohne", "für", "met",
        "zonder", "voor", "i"
    )

    /** Amounts: more has to follow */
    private val UNITS = setOf(
        "x", "g", "gr", "gram", "grams", "gramm", "kg", "kilo", "kilos", "hg", "hekto", "mg", "l", "liter", "liters", "litre", "litres", "litros",
        "litro", "litri", "dl", "cl", "ml", "st", "stk", "stück", "stuks", "kpl", "oz", "lb", "lbs", "pound", "pounds", "ounces", "pack", "of", "di", "de"
    )

    private class Piece(val words: MutableList<String> = mutableListOf(), var isKnown: Boolean = false, var isCounted: Boolean = false)

    /** What was said, without "we need …" and "… please" around it, when that leaves something we know */
    fun withoutFiller(said: String, andWord: String): String {
        val speech = SPEECH[andWord.lowercase()] ?: return said
        var text = said.trim()
        fun plain(s: String) = s.lowercase().replace('’', '\'')
        for (round in 1..2) {
            val end = speech.ends.firstOrNull { plain(text).trimEnd('.', '!', ' ').endsWith(" $it") } ?: break
            text = text.trimEnd('.', '!', ' ').dropLast(end.length).trimEnd(' ', ',')
        }
        var rest = text
        for (round in 1..3) {
            val start = speech.starts.firstOrNull { plain(rest).startsWith("$it ") || it.endsWith("'") && plain(rest).startsWith(it) || plain(rest).startsWith("$it,") }
                ?: break
            rest = rest.drop(start.length).trimStart(' ', ',')
        }
        if (rest != text && startsWithThing(rest, andWord)) return rest
        // "nodig" alone also says little: without the filler only if something known is left
        return if (text != said.trim() && !startsWithThing(text, andWord)) said else text
    }

    private fun startsWithThing(text: String, andWord: String) = pieces(text.substringBefore(','), andWord).first().isKnown

    fun split(text: String, andWord: String): List<String> {
        val pieces = pieces(text, andWord)
        return if (pieces.count { it.isKnown || it.isCounted } < 2 || pieces.none { it.isKnown }) listOf(text) else pieces.map { it.words.joinToString(" ") }
    }

    private fun pieces(text: String, andWord: String): List<Piece> {
        val words = text.trim().split(Regex("""\s+"""))
        val plain = words.map { GroceryAisleClassifier.normalize(it) }
        val and = andWord.lowercase()
        val speech = SPEECH[and] ?: SPEECH.getValue("and")

        val pieces = mutableListOf(Piece())
        var isJoining = false
        var i = 0
        while (i < words.size) {
            val word = plain[i]
            var piece = pieces.last()
            val isNumber = word.firstOrNull()?.let { it.isDigit() || it in "½¼¾⅓⅔" } == true || word in speech.numbers
            val joinsBefore = piece.words.isNotEmpty() && word in JOINING && !isNumber
            // "jus d'orange"
            val isElided = piece.words.isNotEmpty() && (word.startsWith("d ") || word.startsWith("l "))
            val known = if (joinsBefore || isElided || isNumber) 0 else knownWords(plain, i, speech, isEnglish = and == "and")
            // "2 batteries 500 g flour": something is counted already, known or not
            val isFull = piece.isKnown || isNumber && piece.isCounted
            if (!joinsBefore && !isElided && !isJoining && isFull && (known > 0 || isNumber || !speech.describedAfter)) {
                piece = Piece().also { pieces.add(it) }
            }
            val count = maxOf(1, known)
            if (!isNumber && word !in UNITS && piece.words.firstOrNull()?.first()?.isDigit() == true) piece.isCounted = true
            piece.words += words.subList(i, i + count)
            if (known > 0 || isElided && isThing(word.drop(2), speech)) piece.isKnown = true
            isJoining = joinsBefore
            i += count
        }
        // "milk 2 liters": an amount said last
        val last = pieces.last()
        if (pieces.size > 1 && !last.isKnown && !last.isCounted && last.words.first().first().isDigit()) {
            pieces.removeAt(pieces.lastIndex)
            pieces.last().words += last.words
        }
        return pieces
    }

    /** How many words from [start] are the name of one thing; 0 = not something we know */
    private fun knownWords(words: List<String>, start: Int, speech: Speech, isEnglish: Boolean): Int {
        for (n in minOf(4, words.size - start) downTo 2) {
            val name = words.subList(start, start + n)
            val phrase = name.joinToString(" ")
            if (phrase in PAIRS || isEnglish && phrase in ENGLISH_PAIRS || GroceryAisleClassifier.isFixedName(phrase)) return n
            // The list has oddities such as "egg coffee": two things we know are two things
            if (!GroceryAisleClassifier.isListed(phrase) || name.all { isThing(it, speech) }) continue
            // "honey | red onion", though there is a thing called "honey red"; "cheese | dog food"
            val isTwo = isThing(name.first(), speech) &&
                (!speech.describedAfter && name.last() in speech.describing || knownWords(words, start + 1, speech, isEnglish) >= n)
            if (!isTwo) return n
        }
        if (!isThing(words[start], speech)) return 0
        var end = start + 1
        while (
            isEnglish && end < words.size && words[end] in ENGLISH_ENDS && !isPlural(words[end - 1]) && words[end - 1] !in ENGLISH_ALONE &&
            // "crab | sandwich bags"
            words.subList(end, minOf(end + 2, words.size)).joinToString(" ") !in ENGLISH_PAIRS
        ) end++
        return end - start
    }

    private fun isThing(word: String, speech: Speech) = word !in speech.describing && GroceryAisleClassifier.isKnownWord(word)

    /** "eggs chips" are two things, "egg noodles" one */
    private fun isPlural(word: String) = word.endsWith("s") && !word.endsWith("ss")
}
