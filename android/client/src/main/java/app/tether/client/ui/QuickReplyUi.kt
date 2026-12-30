package app.tether.client.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import app.tether.client.ClientApp
import app.tether.client.R
import app.tether.client.calls.LocalCall
import app.tether.client.model.QuickReplies

private const val PREFS = "quickReplies"

private fun ClientApp.defaultReplies() = listOf(R.string.quick_reply_1, R.string.quick_reply_2, R.string.quick_reply_3).map(::getString)

/** The ready replies as edited in Link › Calls; null where the default (in the app's language) is used. */
internal var ClientApp.savedQuickReplies: List<String?>
    get() = getSharedPreferences(PREFS, Context.MODE_PRIVATE).let { p -> (0 until QuickReplies.COUNT).map { p.getString("r$it", null) } }
    set(v) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            clear(); v.forEachIndexed { i, s -> if (s != null) putString("r$i", s) }
        }.apply()
        changed()
    }

/** The ready replies offered when declining a call with a text and on the missed-call notification. */
internal val ClientApp.quickReplies: List<String> get() = QuickReplies.resolve(savedQuickReplies, defaultReplies())

/**
 * Declines [call] and texts its caller [text], on the SIM the call came in on (#71). The text goes like any other: a
 * placeholder in the conversation, the outbox while the link is down; a draft to that number stays. Only while this very
 * call still rings: answered (here or on the Android phone) or over while the reply was picked or written, it is left
 * alone, nothing is sent, and a toast says so. Returns whether a text was sent.
 */
internal fun ClientApp.declineWithText(call: LocalCall, text: String): Boolean {
    if (!calls.isRinging(call.local)) { replyTooLate(call.local); return false }
    val sub = QuickReplies.sim(call.sub) { state.preferredSim(call.number, textSim) }
    return QuickReplies.declineWithText(text, decline = {
        telecom.connection(call.local)?.onReject() ?: calls.performEnd(call.local)
        notifier.cancelIncoming(call.local)
    }, send = { body ->
        state.sendSms(call.number, body, sub, keepDraft = true)
        journal.add("call: declined with a text")
    })
}

/** A reply to a call that no longer rings: not sent, and the user is told. */
internal fun ClientApp.replyTooLate(local: String) {
    notifier.cancelIncoming(local)
    journal.add("call: no longer ringing, the text was not sent")
    Toast.makeText(this, R.string.reply_too_late, Toast.LENGTH_LONG).show()
}

/** Texts [number] one of the ready replies or a reply typed in the notification (missed calls), on [sub]; a draft to them stays. */
internal fun ClientApp.textBack(number: String, text: String, sub: Int?) {
    val body = text.trim()
    if (body.isEmpty()) return
    state.sendSms(number, body, QuickReplies.sim(sub) { state.preferredSim(number, textSim) }, keepDraft = true)
}

/** The ringing call's "Message": a ready reply, or one written here; the call is declined and the text sent. */
internal fun Activity.declineWithTextDialog(call: LocalCall) {
    val replies = app.quickReplies
    AlertDialog.Builder(this).setTitle(R.string.decline_with_text)
        .setItems((replies + getString(R.string.write_reply)).toTypedArray()) { _, w ->
            if (w < replies.size) app.declineWithText(call, replies[w]) else writeReply(call)
        }
        .setNegativeButton(android.R.string.cancel, null).show()
}

private fun Activity.writeReply(call: LocalCall) {
    val f = EditText(this).apply {
        hint = getString(R.string.message)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
    }
    AlertDialog.Builder(this).setTitle(R.string.decline_with_text).setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(f) })
        .setPositiveButton(R.string.send) { _, _ -> if (f.text.isNotBlank()) app.declineWithText(call, f.text.toString()) }
        .setNegativeButton(android.R.string.cancel, null).show()
}

/** Link › Calls › Ready replies: the three texts, edited here; an empty one goes back to its default. */
internal fun Activity.quickRepliesRow(): View = row(
    label(getString(R.string.quick_replies), size = 16f).weight(),
    button(getString(R.string.edit), Look.TONAL, iconId = R.drawable.ic_chat) { editQuickReplies() }
        .apply { contentDescription = getString(R.string.quick_replies) + ", " + getString(R.string.edit) },
).apply { setPadding(0, dp(8), 0, dp(4)) }

private fun Activity.editQuickReplies() {
    val defaults = app.defaultReplies()
    val current = app.quickReplies
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
    val fields = current.indices.map { i ->
        EditText(this).apply {
            setText(current[i]); hint = defaults[i]
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }.also { box.addView(it) }
    }
    box.addView(label(getString(R.string.quick_replies_help), R.color.muted, 12f).apply { setPadding(0, dp(8), 0, 0) })
    AlertDialog.Builder(this).setTitle(R.string.quick_replies).setView(box)
        .setPositiveButton(R.string.save) { _, _ ->
            app.savedQuickReplies = fields.mapIndexed { i, f -> QuickReplies.toSave(f.text.toString(), defaults[i]) }
        }
        .setNegativeButton(android.R.string.cancel, null).show()
}
