package app.tether.core

import app.tether.core.KeypadMatch.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The same examples as TetherCore's KeypadMatchTests (the iPhone app): both keypads must suggest the same contacts. */
class KeypadMatchTest {
    @Test fun searchNormalizesNamesAndLocalNumbers() {
        val names = listOf("علي کاظمی", "Zoë")
        val numbers = listOf("0098 912 000 0001")
        for (q in listOf("علی", "كاظمي", "zoe", "۰۹۱۲", "٩١٢", "+98 912 000 0001", " ")) {
            assertTrue(q, ContactSearch.matches(q, names, numbers))
        }
        for (q in listOf("1", "000", "Bob", "922")) assertTrue(q, !ContactSearch.matches(q, names, numbers))
    }

    @Test fun keysOfLatinAndPersianLetters() {
        assertEquals('7', KeypadMatch.key('s'))
        assertEquals('7', KeypadMatch.key('S'))
        assertEquals('3', KeypadMatch.key('é'))
        assertEquals('7', KeypadMatch.key('ن'))
        assertEquals('7', KeypadMatch.key('ي'))      // Arabic yeh, as ی
        assertEquals('8', KeypadMatch.key('ك'))      // Arabic kaf, as ک
        assertEquals('3', KeypadMatch.key('آ'))
        assertEquals('2', KeypadMatch.key('پ'))
        assertEquals('5', KeypadMatch.key('ژ'))
        assertEquals('9', KeypadMatch.key('غ'))
        assertEquals('5', KeypadMatch.key('۵'))
        assertNull(KeypadMatch.key('-'))
    }

    @Test fun namesMatchFromTheStartOfAWord() {
        assertEquals(0 until 2, KeypadMatch.nameRange("72", "Sara Ahmadi"))
        assertEquals(5 until 7, KeypadMatch.nameRange("24", "Sara Ahmadi"))
        assertEquals("runs on into the next word", 0 until 6, KeypadMatch.nameRange("72722", "Sara Ahmadi"))
        assertNull("never from the middle of a word", KeypadMatch.nameRange("27", "Sara Ahmadi"))
        assertNull("two keys at least", KeypadMatch.nameRange("7", "Sara"))
        assertNull(KeypadMatch.nameRange("+7", "Sara"))
    }

    @Test fun persianNamesMatch() {
        assertEquals(0 until 3, KeypadMatch.nameRange("987", "علی"))
        assertEquals("Arabic yeh in the contact", 0 until 3, KeypadMatch.nameRange("987", "علي"))
        assertEquals(5 until 8, KeypadMatch.nameRange("543", "محمد رضا"))
        assertEquals("a zero-width non-joiner is not a break", 0 until 6, KeypadMatch.nameRange("77873", "نیک‌نام"))
    }

    private val contacts = listOf(
        contact(1, "Sara Ahmadi", "+10000000001"),
        contact(2, "Ali Sarabi", "+10000000002"),
        contact(3, "علی", "+10000000003"),
        contact(4, "Sam"),
        contact(5, "Bob", "+10000000005", "+10000007272"),
        contact(6, "Zed", "+10000000006", starred = true),
    )

    private fun contact(id: Long, name: String, vararg numbers: String, starred: Boolean = false) =
        Contact(id, name, numbers.map { Phone(it, "mobile") }, emptyList(), null, starred)

    @Test fun suggestionsRankNamesBeforeNumbers() {
        val s = KeypadMatch.suggestions("7272", contacts)
        assertEquals(listOf(1L, 2L, 5L), s.map { it.contactId })
        assertEquals(listOf(Kind.NAME, Kind.NAME, Kind.NUMBER), s.map { it.kind })
        assertEquals("+10000000001", s[0].number)
        assertEquals(4 until 8, s[1].nameRange)
        assertEquals("the number that matched", "+10000007272", s[2].number)
        assertNull(s[2].nameRange)
    }

    @Test fun suggestionsByNumberPutFavouritesFirst() {
        val s = KeypadMatch.suggestions("100", contacts)
        assertEquals(listOf(6L, 2L, 5L, 1L, 3L), s.map { it.contactId })
        assertEquals("+10000000005", s[2].number)
    }

    @Test fun suggestionsForPersianAndTooFewKeys() {
        assertEquals(listOf(3L), KeypadMatch.suggestions("987", contacts).map { it.contactId })
        assertTrue(KeypadMatch.suggestions("2", contacts).isEmpty())
        assertTrue(KeypadMatch.suggestions("", contacts).isEmpty())
    }
}
