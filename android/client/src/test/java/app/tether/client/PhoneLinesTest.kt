package app.tether.client

import app.tether.client.ui.chooseLineKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneLinesTest {
    @Test fun neverSubstituteAnotherLineForAnUnavailablePreference() {
        val lines = setOf("local:1", "linked:1")
        assertEquals("local:1", chooseLineKey("local:1", "linked:1", lines))
        assertEquals("linked:1", chooseLineKey(null, "linked:1", lines))
        assertNull(chooseLineKey("linked:2", "local:1", lines))
        assertNull(chooseLineKey(null, "ask", lines))
        assertNull(chooseLineKey(null, "local:1", emptySet()))
    }
}
