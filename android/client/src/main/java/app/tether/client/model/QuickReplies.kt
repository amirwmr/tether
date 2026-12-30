package app.tether.client.model

/**
 * Declining a call with a text (#71): three ready replies, each editable in Link › Calls and kept on this phone only.
 * A reply left empty, or set back to its default, is not stored, so it follows the app's language.
 */
object QuickReplies {
    const val COUNT = 3

    /** The replies to offer: the saved one where there is one, else the default in the app's language. */
    fun resolve(saved: List<String?>, defaults: List<String>): List<String> =
        defaults.indices.map { i -> saved.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() } ?: defaults[i] }

    /** What to keep for an edited reply: null (the default) when it is empty or the default itself. */
    fun toSave(edited: String, default: String): String? = edited.trim().takeIf { it.isNotEmpty() && it != default.trim() }

    /**
     * The SIM the text goes out on: the one the call came in on, so the caller gets it from the number they called;
     * [conversation] (the SIM a text to that number takes) only when the call has none.
     */
    fun sim(callSub: Int?, conversation: () -> Int?): Int? = callSub ?: conversation()

    /**
     * Decline first, then the text: the call stops ringing at once, and the text waits in the outbox like any other
     * when the link is down. An empty text only declines. Returns whether a text was sent.
     */
    fun declineWithText(text: String, decline: () -> Unit, send: (String) -> Unit): Boolean {
        decline()
        val body = text.trim()
        if (body.isEmpty()) return false
        send(body)
        return true
    }
}
