package app.tether.core

import java.text.Normalizer

/** Shared normalization and search for both Android dialers. */
object ContactSearch {
    private val variants = listOf("ي" to "ی", "ى" to "ی", "ك" to "ک", "ة" to "ه", "أ" to "ا", "إ" to "ا", "آ" to "ا", "\u200C" to "", "\u200F" to "")

    fun fold(s: String): String {
        var t = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        t = Normalizer.normalize(t, Normalizer.Form.NFKC)
        for ((a, b) in variants) t = t.replace(a, b)
        return t
    }

    fun digits(s: String) = s.map { c -> if (c in '۰'..'۹') '0' + (c - '۰') else if (c in '٠'..'٩') '0' + (c - '٠') else c }
        .filter { it in '0'..'9' }.joinToString("")

    /** Digits of a typed number without a trunk prefix ("0") or the Iranian country code, so notations meet. */
    fun numberCore(s: String): String {
        var d = digits(s)
        if (d.startsWith("0098")) d = d.substring(4) else if (d.startsWith("98") && d.length > 10) d = d.substring(2)
        return d.trimStart('0')
    }

    fun matches(query: String, names: List<String>, numbers: List<String>): Boolean {
        val q = fold(query.trim())
        if (q.isEmpty()) return true
        // Decomposing folds Persian letters too (آ → ا + mark): compare folded with folded only.
        if (names.any { fold(it).contains(q) }) return true
        val qd = numberCore(query)
        if (qd.length < 2 || query.none { it.isDigit() }) return false
        return numbers.any { numberCore(it).contains(qd) }
    }
}

/**
 * Contacts suggested while a number is typed on the keypad, like TetherCore's KeypadMatch (the iPhone app): by the
 * number itself, or by the name spelled on the keys (T9: 2 = ABC, 7 = PQRS…), with the Persian letters on the keys
 * as on Persian phone keypads (2 = ب پ ت ث, 3 = ا, 4 = س ش ص ض, 5 = د ذ ر ز ژ, 6 = ج چ ح خ, 7 = ن و ه ی,
 * 8 = ف ق ک گ ل م, 9 = ط ظ ع غ).
 *
 * Letters are compared folded like [ContactSearch] (case, accents, Arabic / Persian variants such as ي and ی). A name
 * matches from the start of any of its words and may run on into the next word ("Sara Ahmadi" for 72722); a number
 * matches anywhere, in any notation ("0912…" finds "+98 912…"). Two keys at least. Both apps pass the same examples.
 */
object KeypadMatch {
    enum class Kind { NAME, NUMBER }

    /** A contact to offer: the number to put on the keypad; [nameRange] is the matched part of [name] (a name match). */
    data class Suggestion(val contactId: Long, val name: String, val number: String, val kind: Kind, val nameRange: IntRange?)

    private val keyOf: Map<Char, Char> = HashMap<Char, Char>().apply {
        val keys = listOf('2' to "abcبپتث", '3' to "defاء", '4' to "ghiسشصض", '5' to "jklدذرزژ",
            '6' to "mnoجچحخ", '7' to "pqrsنوهی", '8' to "tuvفقکگلم", '9' to "wxyzطظعغ")
        for ((k, letters) in keys) for (c in letters) put(c, k)
        for (d in '0'..'9') put(d, d)
        "۰۱۲۳۴۵۶۷۸۹".forEachIndexed { i, d -> put(d, '0' + i) }
        "٠١٢٣٤٥٦٧٨٩".forEachIndexed { i, d -> put(d, '0' + i) }
    }

    /** The key a letter or digit is on ('s' and 'ن' → '7'), null for anything else. */
    fun key(c: Char): Char? = ContactSearch.fold(c.toString()).firstOrNull()?.let { keyOf[it] }

    /** The part of [name] matched by [keys] typed from the start of one of its words (UTF-16 indices), or null. */
    fun nameRange(keys: String, name: String): IntRange? {
        val typed = typedKeys(keys) ?: return null
        return match(typed, spell(name, HashMap()))?.first
    }

    /** The suggestions for [keys] among [contacts]. For a keypad, keep an [Index] of the contacts instead: it does the
     *  slow part (folding every name) once, not on every key press. */
    fun suggestions(keys: String, contacts: List<Contact>): List<Suggestion> = Index(contacts).suggestions(keys)

    /** The contacts prepared for matching: each name spelled on the keys and each number reduced to its digits, once. */
    class Index(contacts: List<Contact>) {
        private class Entry(val contact: Contact, val first: String, val spelled: Spelled, val numbers: List<Pair<String, String>>, val folded: String)
        private val entries: List<Entry>

        init {
            val letters = HashMap<Char, ByteArray>()   // names share their letters: each is folded once
            entries = contacts.mapNotNull { c ->
                val first = c.phones.firstOrNull { it.n.isNotEmpty() } ?: return@mapNotNull null
                Entry(c, first.n, spell(c.name, letters), c.phones.map { it.n to ContactSearch.numberCore(it.n) }, ContactSearch.fold(c.name))
            }
        }

        /**
         * The contacts to offer for the typed [keys], best first: names matched from their first word, then from a later
         * word, then numbers that start with the keys, then numbers that contain them; favourites first among equals,
         * then by name. One suggestion per contact, and none for contacts without a number.
         */
        fun suggestions(keys: String): List<Suggestion> {
            val typed = typedKeys(keys)
            val core = ContactSearch.numberCore(keys)
            class Found(val rank: Int, val e: Entry, val s: Suggestion)
            val found = ArrayList<Found>()
            for (e in entries) {
                val c = e.contact
                val m = typed?.let { match(it, e.spelled) }
                if (m != null) {
                    found += Found(if (m.second) 0 else 1, e, Suggestion(c.id, c.name, e.first, Kind.NAME, m.first))
                    continue
                }
                if (core.length < 2) continue
                var best: Pair<Int, String>? = null
                for ((raw, n) in e.numbers) {
                    val rank = if (n.startsWith(core)) 2 else if (n.contains(core)) 3 else continue
                    if (best == null || rank < best.first) best = rank to raw
                }
                best?.let { found += Found(it.first, e, Suggestion(c.id, c.name, it.second, Kind.NUMBER, null)) }
            }
            return found.sortedWith(compareBy<Found> { it.rank }.thenBy { !it.e.contact.starred }.thenBy { it.e.folded }.thenBy { it.e.contact.id })
                .map { it.s }
        }
    }

    /** A name spelled on the keys: per entry its key (0 marks a break between words) and where it is in the name. */
    private class Spelled(val keys: ByteArray, val at: IntArray)

    /** [letters] remembers the keys of each character already folded (empty when it folds to nothing). */
    private fun spell(name: String, letters: HashMap<Char, ByteArray>): Spelled {
        val keys = ArrayList<Byte>(); val at = ArrayList<Int>()
        name.forEachIndexed { i, c ->
            val ks = letters.getOrPut(c) {
                val f = ContactSearch.fold(c.toString())
                val k = f.mapNotNull { keyOf[it]?.code?.toByte() }
                if (f.isEmpty()) ByteArray(0) else if (k.isEmpty()) byteArrayOf(0) else k.toByteArray()
            }
            for (k in ks) { keys += k; at += i }
        }
        return Spelled(keys.toByteArray(), at.toIntArray())
    }

    /** The keys typed, when they can spell a name (two digits at least, nothing else). */
    private fun typedKeys(keys: String): ByteArray? =
        if (keys.length < 2 || keys.any { it !in '0'..'9' }) null else ByteArray(keys.length) { keys[it].code.toByte() }

    /** Where [typed] spells the name from the start of one of its words, and whether that is its first word. */
    private fun match(typed: ByteArray, sp: Spelled): Pair<IntRange, Boolean>? {
        val n = sp.keys.size
        var words = 0
        for (start in 0 until n) {
            if (sp.keys[start] == 0.toByte() || (start > 0 && sp.keys[start - 1] != 0.toByte())) continue
            words++
            var matched = 0; var last = start; var j = start
            while (matched < typed.size && j < n) {
                val k = sp.keys[j]
                if (k != 0.toByte()) {
                    if (k != typed[matched]) break
                    matched++; last = j
                }
                j++
            }
            if (matched == typed.size) return (sp.at[start]..sp.at[last]) to (words == 1)
        }
        return null
    }
}
