package app.tether.data

import android.app.Notification
import android.os.Build
import android.os.Process
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import app.tether.core.Sms

/** Optional access. Never retain notification content or act on a summary or another app/profile. */
class SmsAlerts : NotificationListenerService() {
    override fun onListenerConnected() { active = this }
    override fun onListenerDisconnected() { if (active === this) active = null }
    override fun onDestroy() { onListenerDisconnected(); super.onDestroy() }

    @Suppress("DEPRECATION")
    private fun matches(entry: StatusBarNotification, latest: Sms, pkg: String): Boolean {
        if (Build.VERSION.SDK_INT < 30 || entry.packageName != pkg || entry.user != Process.myUserHandle() ||
            !entry.isClearable || entry.isOngoing) return false
        val note = entry.notification
        if (note.flags and Notification.FLAG_GROUP_SUMMARY != 0 || note.category != Notification.CATEGORY_MESSAGE ||
            note.extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) return false
        val messages = note.extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return false
        val rows = Notification.MessagingStyle.Message.getMessagesFromBundleArray(messages)
        if (rows.size != messages.size || rows.isEmpty()) return false
        // Match every sender and the newest row. A title alone can name multiple conversations.
        val sender = android.telephony.PhoneNumberUtils.normalizeNumber(latest.addr)
        if (sender.isBlank() || rows.any {
                val uri = it.senderPerson?.uri ?: return false
                !uri.startsWith("tel:") || android.telephony.PhoneNumberUtils.normalizeNumber(uri.drop(4)) != sender
            }) return false
        val last = rows.maxByOrNull { it.timestamp } ?: return false
        return sameMessage(latest, last.timestamp, last.text?.toString())
    }

    companion object {
        @Volatile private var active: SmsAlerts? = null

        internal fun sameMessage(row: Sms, timestamp: Long, text: String?) =
            row.box == 1 && row.read && row.date == timestamp && row.body.isNotBlank() && row.body == text

        /** Only called on the hub worker after the SMS provider confirmed the read. */
        fun clearRead(repo: SmsRepo, thread: Long, upTo: Long) {
            val service = active ?: return
            if (Build.VERSION.SDK_INT < 30) return
            runCatching {
                val pkg = Telephony.Sms.getDefaultSmsPackage(service) ?: return
                val latest = repo.query("thread_id = ? AND type = 1", arrayOf(thread.toString()), "_id DESC", 1)
                    .singleOrNull()?.takeIf { it.read && it.id <= upTo } ?: return
                for (entry in service.activeNotifications.orEmpty()) {
                    if (!service.matches(entry, latest, pkg)) continue
                    val current = service.getActiveNotifications(arrayOf(entry.key))?.singleOrNull() ?: continue
                    if (current.postTime == entry.postTime && service.matches(current, latest, pkg) &&
                        repo.unreadCount(thread) == 0) service.cancelNotification(entry.key)
                }
            }
        }
    }
}
