package app.tether.client.screens

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import app.tether.client.NotificationActions
import app.tether.client.Notifier
import app.tether.client.R
import app.tether.client.model.OutboxItem
import app.tether.client.screens.ClientFixture.ADA
import app.tether.client.screens.ClientFixture.app
import app.tether.client.screens.Screens.byDesc
import app.tether.client.screens.Screens.tap
import app.tether.client.ui.CallActivity
import app.tether.client.ui.quickReplies
import app.tether.client.ui.savedQuickReplies
import app.tether.core.CallEntry
import app.tether.core.T
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * Declining a call with a text (#71): from the call screen (a ready reply or one written), from the incoming call's
 * notification, and a reply from the missed-call notification. The texts go on the SIM the call came in on (Line B,
 * sub 3, not Line A of the conversation with Ada), and wait in the outbox here, where there is no link.
 */
@RunWith(ScreenRunner::class)
class DeclineWithTextTest {
    private fun s(id: Int) = app.getString(id)
    private val notifications get() = shadowOf(app.getSystemService(NotificationManager::class.java))

    @Before fun setUp() {
        Screens.fresh()
        ClientFixture.paired()
        ClientFixture.data()
        app.savedQuickReplies = emptyList()
    }

    private fun ring() = ClientFixture.receive(T.CALL_STATE, JSONObject().put("cid", "c1").put("num", ADA).put("state", "ringing")
        .put("dir", "in").put("sub", 3))

    private fun outbox(text: String) = app.state.outbox.map { it.copy(placeholder = 0) }.also {
        assertEquals(listOf(OutboxItem(ADA, text, 3, 0)), it)
    }

    /** What Android delivers when a notification action's text field is answered with [text]. */
    private fun answer(action: Notification.Action, text: String) {
        val intent = Intent(shadowOf(action.actionIntent).savedIntent)
        RemoteInput.addResultsToIntent(action.remoteInputs, intent, Bundle().apply { putCharSequence(Notifier.KEY_REPLY, text) })
        NotificationActions().onReceive(app, intent)
        Screens.idle()
    }

    @Test fun aReadyReplyDeclinesAndTextsOnTheCallsSim() {
        ring()
        val a = ClientFixture.open(CallActivity::class.java).get()
        tap(byDesc(a, s(R.string.decline_with_text)))
        val d = Screens.alert()!!
        val items = (0 until d.listView.adapter.count).map { d.listView.adapter.getItem(it).toString() }
        assertEquals(app.quickReplies + s(R.string.write_reply), items)
        shadowOf(d).clickOnItem(0)
        Screens.idle()
        assertTrue("the call is declined", app.calls.calls.isEmpty())
        outbox(s(R.string.quick_reply_1))
        assertTrue("the text shows in the conversation", app.state.sms.any { it.id < 0 && it.addr == ADA && it.body == s(R.string.quick_reply_1) })
    }

    @Test fun aWrittenReplyDeclinesAndTextsIt() {
        ring()
        val a = ClientFixture.open(CallActivity::class.java).get()
        tap(byDesc(a, s(R.string.decline_with_text)))
        shadowOf(Screens.alert()!!).clickOnItem(3)
        Screens.idle()
        val w = Screens.alert()!!
        Screens.all(w.window!!.decorView).filterIsInstance<android.widget.EditText>().single().setText("In a lecture")
        w.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
        Screens.idle()
        assertTrue(app.calls.calls.isEmpty())
        outbox("In a lecture")
    }

    @Test fun anEditedReplyIsOffered() {
        app.savedQuickReplies = listOf(null, "In class, call you at 5", null)
        assertEquals(listOf(s(R.string.quick_reply_1), "In class, call you at 5", s(R.string.quick_reply_3)), app.quickReplies)
    }

    @Test fun theIncomingCallNotificationDeclinesWithAText() {
        ring()
        // Telecom shows the incoming call's notification (onShowIncomingCallUi); Robolectric's Telecom does not.
        app.notifier.showIncomingCall(app.calls.calls.single().local)
        val n = notifications.allNotifications.single { it.category == Notification.CATEGORY_CALL }
        val action = n.actions.single { it.title == s(R.string.message) }
        assertEquals(app.quickReplies, action.remoteInputs.single().choices.map { it.toString() })
        answer(action, s(R.string.quick_reply_2))
        assertTrue(app.calls.calls.isEmpty())
        outbox(s(R.string.quick_reply_2))
    }

    @Test fun theMissedCallNotificationRepliesOnTheCallsSim() {
        app.notifier.showMissedCall(CallEntry(41, ADA, null, System.currentTimeMillis(), 0, 3, 3), "Ada Test", "Line B")
        val n = notifications.getNotification(Notifier.TAG_MISSED, 41)
        assertNotNull(n)
        assertEquals(listOf(s(R.string.call_back), s(R.string.reply)), n.actions.map { it.title.toString() })
        answer(n.actions[1], s(R.string.quick_reply_3))
        outbox(s(R.string.quick_reply_3))
    }
}
