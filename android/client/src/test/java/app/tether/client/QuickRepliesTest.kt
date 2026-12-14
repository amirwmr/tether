package app.tether.client

import app.tether.client.model.QuickReplies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Declining a call with a text (#71): the ready replies, the SIM the text takes, and decline before send. */
class QuickRepliesTest {
    private val defaults = listOf("Can't talk", "Driving", "Text me")

    @Test fun savedRepliesReplaceTheirDefaultsOnly() {
        assertEquals(defaults, QuickReplies.resolve(emptyList(), defaults))
        assertEquals(listOf("Can't talk", "In class", "Text me"), QuickReplies.resolve(listOf(null, " In class ", null), defaults))
        assertEquals("an empty saved reply is the default", defaults, QuickReplies.resolve(listOf("", "  ", null), defaults))
    }

    @Test fun anEmptyOrDefaultReplyIsNotKept() {
        assertNull(QuickReplies.toSave("", "Driving"))
        assertNull(QuickReplies.toSave("  ", "Driving"))
        assertNull("the default stays in the app's language", QuickReplies.toSave("Driving ", "Driving"))
        assertEquals("In class", QuickReplies.toSave(" In class", "Driving"))
    }

    @Test fun theTextGoesOutOnTheCallsSim() {
        var asked = false
        assertEquals(3, QuickReplies.sim(3) { asked = true; 2 })
        assertFalse("the conversation's SIM is not looked up when the call has one", asked)
        assertEquals("a call without a SIM: the conversation's", 2, QuickReplies.sim(null) { 2 })
        assertNull(QuickReplies.sim(null) { null })
    }

    @Test fun theCallIsDeclinedBeforeTheTextIsSent() {
        val steps = ArrayList<String>()
        assertTrue(QuickReplies.declineWithText(" On my way ", decline = { steps += "decline" }, send = { steps += "send $it" }))
        assertEquals(listOf("decline", "send On my way"), steps)
    }

    @Test fun anEmptyTextOnlyDeclines() {
        val steps = ArrayList<String>()
        assertFalse(QuickReplies.declineWithText("   ", decline = { steps += "decline" }, send = { steps += "send" }))
        assertEquals(listOf("decline"), steps)
    }
}
