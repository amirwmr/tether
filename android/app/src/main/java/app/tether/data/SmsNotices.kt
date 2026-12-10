package app.tether.data

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * REGISTER: a text read (or deleted) on the iPhone also takes its notification off this phone. The default SMS app
 * (Samsung Messages) keeps its own list, so marking the row read is not enough to clear what it shows; this listener
 * removes that app's notification for the conversation. Access is granted through adb ([app.tether.adb.Adb.allowNotices]).
 */
class SmsNoticeListener : NotificationListenerService() {
    override fun onListenerConnected() { instance = this; Log.i(TAG, "sms notices: listener connected") }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    companion object {
        private const val TAG = "Tether"
        @Volatile private var instance: SmsNoticeListener? = null

        val connected: Boolean get() = instance != null

        fun component(ctx: Context) = ComponentName(ctx, SmsNoticeListener::class.java)

        /** The last 9 digits of a number, enough to match "+98 912…" against "0912…". */
        internal fun key(number: String): String = number.filter { it.isDigit() }.takeLast(9)

        /** True when a notification's texts name this conversation (its number or its contact's name). */
        internal fun matches(texts: List<String>, numbers: List<String>, names: List<String>): Boolean {
            val keys = numbers.map(::key).filter { it.length >= 5 }
            for (t in texts) {
                val digits = key(t.filter { it.isDigit() }.let { if (it.length > 15) "" else it })
                if (digits.length >= 5 && digits in keys) return true
                if (keys.any { k -> t.filter { it.isDigit() }.contains(k) }) return true
                // Senders with a name instead of a number (banks, carriers).
                if (numbers.any { n -> n.isNotBlank() && t.trim().equals(n.trim(), ignoreCase = true) }) return true
                if (names.any { n -> n.isNotBlank() && t.trim().equals(n.trim(), ignoreCase = true) }) return true
            }
            return false
        }

        /**
         * Clears the default SMS app's notifications for [numbers] / [names]; with [all], every one of them (nothing
         * unread is left). Returns how many were cleared, or -1 when the listener is not connected.
         */
        fun clear(ctx: Context, numbers: List<String>, names: List<String>, all: Boolean): Int {
            val l = instance ?: return -1
            val pkg = runCatching { Telephony.Sms.getDefaultSmsPackage(ctx) }.getOrNull() ?: return 0
            if (pkg == ctx.packageName) return 0
            var n = 0
            val active: Array<StatusBarNotification> = runCatching { l.activeNotifications }.getOrNull() ?: return 0
            for (sbn in active) {
                if (sbn.packageName != pkg || sbn.isOngoing) continue
                val e = sbn.notification.extras
                val texts = listOfNotNull(
                    e.getCharSequence(Notification.EXTRA_TITLE), e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE),
                    e.getCharSequence(Notification.EXTRA_TEXT), e.getCharSequence(Notification.EXTRA_SUB_TEXT),
                    sbn.notification.tickerText,
                ).map { it.toString() } + listOfNotNull(sbn.tag, sbn.notification.shortcutId)
                if (all || matches(texts, numbers, names)) {
                    runCatching { l.cancelNotification(sbn.key) }.onSuccess { n++ }
                }
            }
            return n
        }
    }
}
