package app.tether.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** REGISTER: which SMS-app notification belongs to a conversation read on the iPhone. */
class SmsNoticeMatchTest {
    @Test fun theSameNumberWrittenDifferentlyMatches() {
        assertTrue(SmsNoticeListener.matches(listOf("0912 345 6789"), listOf("+989123456789"), emptyList()))
        assertTrue(SmsNoticeListener.matches(listOf("+98 912 345 6789"), listOf("09123456789"), emptyList()))
    }

    @Test fun theContactsNameMatches() {
        assertTrue(SmsNoticeListener.matches(listOf("Ali", "hello"), listOf("+989123456789"), listOf("Ali")))
    }

    @Test fun anotherConversationDoesNot() {
        assertFalse(SmsNoticeListener.matches(listOf("Sara", "see you"), listOf("+989123456789"), listOf("Ali")))
        assertFalse(SmsNoticeListener.matches(listOf("0935 111 2222"), listOf("+989123456789"), emptyList()))
    }

    @Test fun aShortCodeSenderMatchesOnlyItself() {
        assertTrue(SmsNoticeListener.matches(listOf("10002000"), listOf("10002000"), emptyList()))
        assertFalse(SmsNoticeListener.matches(listOf("Your code is 12345"), listOf("10002000"), emptyList()))
    }

    @Test fun aNamedSenderMatches() {
        assertTrue(SmsNoticeListener.matches(listOf("BANK MELLAT"), listOf("Bank Mellat"), emptyList()))
    }
}
