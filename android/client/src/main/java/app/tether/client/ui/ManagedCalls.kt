@file:Suppress("DEPRECATION")
package app.tether.client.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.view.Gravity
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.tether.client.Notifier
import app.tether.client.R

/** Managed calls only. Telecom owns the media, ringing and the lifetime of every Call. */
class ManagedCalls : InCallService() {
    companion object {
        internal var current: ManagedCalls? = null
            private set
        private const val CHANNEL = "managed-incoming"
        private const val ID = 32001
    }
    private val callbacks = mutableMapOf<Call, Call.Callback>()
    internal var refresh: (() -> Unit)? = null
    internal val live get() = callbacks.keys.filter { it.state != Call.STATE_DISCONNECTED && it.parent == null }
    private val nm get() = getSystemService(NotificationManager::class.java)
    private fun screen() = Intent(this, ManagedCallActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    override fun onCallAdded(call: Call) {
        current = this
        val callback = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) = update()
            override fun onDetailsChanged(call: Call, details: Call.Details) = update()
            override fun onParentChanged(call: Call, parent: Call?) = update()
        }
        callbacks[call] = callback
        call.registerCallback(callback)
        update()
        if (call.state != Call.STATE_RINGING) onBringToForeground(false)
    }

    override fun onCallRemoved(call: Call) {
        callbacks.remove(call)?.let { call.unregisterCallback(it) }
        update()
    }

    override fun onCallAudioStateChanged(audioState: CallAudioState) { refresh?.invoke() }
    override fun onBringToForeground(showDialpad: Boolean) { startActivity(screen().putExtra("keys", showDialpad)) }

    override fun onDestroy() {
        callbacks.forEach { (call, callback) -> call.unregisterCallback(callback) }
        callbacks.clear()
        if (current === this) { current = null; nm.cancel(ID); refresh?.invoke() }
        refresh = null
        super.onDestroy()
    }

    internal fun line(call: Call): String {
        val account = call.details.accountHandle
        val source = if (account?.componentName?.packageName == packageName) R.string.linked_phone_line else R.string.this_phone
        val label = runCatching { getSystemService(TelecomManager::class.java).getPhoneAccount(account)?.label }.getOrNull()
        return listOfNotNull(getString(source), label).joinToString(" · ")
    }

    internal fun caller(call: Call): String = call.details.callerDisplayName?.takeIf { it.isNotBlank() }
        ?: call.details.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: getString(R.string.unknown)

    @SuppressLint("MissingPermission")
    private fun update() {
        refresh?.invoke()
        val c = live.firstOrNull { it.state == Call.STATE_RINGING } ?: live.firstOrNull()
        if (c == null) { nm.cancel(ID); return }
        val ringing = c.state == Call.STATE_RINGING
        // Android rings the device. Use a high-priority, silent channel for the incoming screen.
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_calls), NotificationManager.IMPORTANCE_HIGH)
            .apply { setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_PRIVATE })
        val open = PendingIntent.getActivity(this, ID, screen(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = Notification.Builder(this, if (ringing) CHANNEL else Notifier.CH_ONGOING)
            .setSmallIcon(R.drawable.ic_call).setCategory(Notification.CATEGORY_CALL)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setContentTitle(caller(c))
            .setContentText(line(c)).setContentIntent(open).setOngoing(true)
        if (ringing) note.setFullScreenIntent(open, true)
        nm.notify(ID, note.build())
    }
}

class ManagedCallActivity : Activity() {
    private var selected: Call? = null
    private var keys = false
    private var service: ManagedCalls? = null
    private val listener = { render() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        keys = intent.getBooleanExtra("keys", false)
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        keys = intent.getBooleanExtra("keys", false)
        render()
    }
    override fun onStart() {
        super.onStart()
        service = ManagedCalls.current
        service?.refresh = listener
        render()
    }
    override fun onStop() {
        if (service?.refresh === listener) service?.refresh = null
        service = null
        super.onStop()
    }

    private fun render() {
        val s = service ?: return finish()
        val live = s.live
        val c = live.firstOrNull { it.state == Call.STATE_RINGING } ?: selected?.takeIf { it in live }
            ?: live.firstOrNull { it.state == Call.STATE_ACTIVE } ?: live.firstOrNull() ?: return finish()
        selected = c
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(48), dp(16), dp(40))
        }
        fun action(id: Int, onClick: () -> Unit) {
            box.addView(button(getString(id), Look.TONAL) { if (c in s.live) onClick() })
        }
        box.addView(label(s.line(c), R.color.accent, 15f))
        box.addView(label(s.caller(c), size = 30f, bold = true).apply { gravity = Gravity.CENTER })
        val status = when (c.state) {
            Call.STATE_RINGING -> R.string.incoming_call
            Call.STATE_HOLDING -> R.string.call_on_hold
            Call.STATE_ACTIVE -> R.string.call_active
            else -> R.string.call_dialing
        }
        box.addView(label(getString(status), R.color.muted).apply { setPadding(0, dp(12), 0, dp(28)) })
        if (c.state == Call.STATE_RINGING) {
            box.addView(answerSwipe { if (c.state == Call.STATE_RINGING) c.answer(VideoProfile.STATE_AUDIO_ONLY) })
            val replies = c.cannedTextResponses.orEmpty().filter { it.isNotBlank() }
            if (replies.isNotEmpty() && c.details.can(Call.Details.CAPABILITY_RESPOND_VIA_TEXT)) action(R.string.decline_text) {
                android.app.AlertDialog.Builder(this).setTitle(R.string.decline_text)
                    .setItems(replies.toTypedArray()) { _, i ->
                        if (c in s.live && c.state == Call.STATE_RINGING) c.reject(true, replies[i])
                    }.show()
            }
            box.addView(actionRow(
                roundAction(R.drawable.ic_call_end, getString(R.string.decline), R.color.bad) {
                    if (c.state == Call.STATE_RINGING) c.reject(false, null)
                },
                roundAction(R.drawable.ic_call, getString(R.string.answer), R.color.ok) {
                    if (c.state == Call.STATE_RINGING) c.answer(VideoProfile.STATE_AUDIO_ONLY)
                }))
        } else {
            for (other in live.filter { it != c }) box.addView(button(s.caller(other), Look.TONAL) {
                selected = other; keys = false; render()
            })
            if (c.state == Call.STATE_SELECT_PHONE_ACCOUNT) {
                val manager = getSystemService(TelecomManager::class.java)
                val offered = c.details.intentExtras?.getParcelableArrayList<android.telecom.PhoneAccountHandle>(
                    android.telecom.Call.AVAILABLE_PHONE_ACCOUNTS).orEmpty()
                for (h in offered) box.addView(button(manager.getPhoneAccount(h)?.label ?: getString(R.string.call_sim), Look.TONAL) {
                    c.phoneAccountSelected(h, false)
                })
            }
            val audio = s.callAudioState
            box.addView(actionRow(
                roundAction(R.drawable.ic_mic_off, getString(R.string.mute_mic), checked = audio?.isMuted == true) {
                    s.setMuted(audio?.isMuted != true)
                },
                roundAction(R.drawable.ic_dialpad, getString(R.string.keypad), checked = keys) { keys = !keys; render() },
                roundAction(R.drawable.ic_speaker, getString(R.string.route_speaker), checked = audio?.route == CallAudioState.ROUTE_SPEAKER) {
                    val routes = listOf(CallAudioState.ROUTE_EARPIECE to R.string.route_earpiece,
                        CallAudioState.ROUTE_WIRED_HEADSET to R.string.route_wired, CallAudioState.ROUTE_BLUETOOTH to R.string.route_bluetooth,
                        CallAudioState.ROUTE_SPEAKER to R.string.route_speaker).filter { (r, _) -> (audio?.supportedRouteMask ?: 0) and r != 0 }
                    android.app.AlertDialog.Builder(this).setItems(routes.map { getString(it.second) }.toTypedArray()) { _, i ->
                        s.setAudioRoute(routes[i].first)
                    }.show()
                }))
            if (keys) {
                val pad = GridLayout(this).apply { columnCount = 3; layoutDirection = android.view.View.LAYOUT_DIRECTION_LTR }
                for (digit in "123456789*0#") pad.addView(dialKey(digit.toString(), null, 64) {
                    c.playDtmfTone(digit)
                    window.decorView.postDelayed({ c.stopDtmfTone() }, 120)
                })
                box.addView(pad)
            }
            if (c.details.can(Call.Details.CAPABILITY_HOLD)) action(if (c.state == Call.STATE_HOLDING) R.string.call_active else R.string.hold) {
                if (c.state == Call.STATE_HOLDING) c.unhold() else c.hold()
            }
            box.addView(roundAction(R.drawable.ic_call_end, getString(R.string.end_call), R.color.bad) { c.disconnect() })
        }
        setContentView(ScrollView(this).apply { isFillViewport = true; setBackgroundColor(col(R.color.background)); addView(box) })
    }
}
