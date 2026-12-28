package app.tether.client.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.widget.CheckBox
import android.widget.Toast
import app.tether.client.ClientApp
import app.tether.client.R
import app.tether.client.model.dialable

internal data class PhoneLine(val key: String, val title: String, val handle: PhoneAccountHandle? = null, val sub: Int? = null)

internal fun chooseLineKey(contact: String?, global: String?, available: Set<String>): String? {
    // A missing preference must prompt, never silently move a call to another number.
    return (contact ?: global)?.takeIf { it in available }
}

internal val Context.linePrefs get() = getSharedPreferences("phone-lines", Context.MODE_PRIVATE)
private fun preference(number: String) = "number-" + dialable(number)

@SuppressLint("MissingPermission")
internal fun Activity.availableLines(): List<PhoneLine> {
    val manager = getSystemService(TelecomManager::class.java)
    val local = if (!app.telecom.hasPhonePermissions()) emptyList() else runCatching {
        manager.callCapablePhoneAccounts.mapNotNull { h ->
            val account = manager.getPhoneAccount(h) ?: return@mapNotNull null
            if (!account.hasCapabilities(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION) ||
                h.componentName.packageName == packageName || !account.supportsUriScheme("tel")) return@mapNotNull null
            PhoneLine("local:" + h.componentName.flattenToString() + ":" + h.id,
                getString(R.string.this_phone) + " · " + account.label, h)
        }
    }.getOrDefault(emptyList())
    val linked = if (!app.link.isConnected) emptyList() else app.state.sims.map {
        PhoneLine("linked:" + it.sub, getString(R.string.linked_phone_line) + " · " + simLabel(it), sub = it.sub)
    }
    return local + linked
}

/** Emergency routing belongs to Android, regardless of remembered SIM, link state or pairing. */
internal fun ClientApp.handOffEmergency(number: String): Boolean {
    val n = dialable(number)
    if (n.isEmpty()) return false
    val emergency = runCatching { getSystemService(TelephonyManager::class.java).isEmergencyNumber(n) }
        .getOrElse { @Suppress("DEPRECATION") android.telephony.PhoneNumberUtils.isEmergencyNumber(n) }
    if (!emergency) return false
    val tm = getSystemService(TelecomManager::class.java)
    val uri = Uri.fromParts("tel", n, null)
    runCatching {
        if (tm.defaultDialerPackage == packageName && telecom.hasCallPermission()) {
            tm.placeCall(uri, Bundle())
        } else {
            val system = requireNotNull(tm.systemDialerPackage)
            require(system != packageName)
            startActivity(Intent(Intent.ACTION_DIAL, uri).setPackage(system).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }.onFailure { Toast.makeText(this, R.string.system_local_call, Toast.LENGTH_LONG).show() }
    return true
}

@SuppressLint("MissingPermission")
internal fun Activity.pickLine(number: String, configure: Boolean = false, force: Boolean = false) {
    val n = dialable(number)
    if (!configure && (n.isBlank() || app.handOffEmergency(n))) return
    val lines = availableLines()
    val key = preference(n)
    val contact = linePrefs.getString(key, null)
    val global = linePrefs.getString("default", null)
    val selected = chooseLineKey(contact, global, lines.map { it.key }.toSet())
    fun place(line: PhoneLine) {
        if (line !in availableLines()) {
            Toast.makeText(this, R.string.err_call_failed, Toast.LENGTH_LONG).show()
            return
        }
        if (line.handle == null) app.dial(n, line.sub)
        else runCatching {
            getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", n, null), Bundle().apply {
                putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, line.handle)
            })
        }.onFailure { Toast.makeText(this, R.string.err_call_failed, Toast.LENGTH_LONG).show() }
    }
    if (!configure && !force && selected != null) {
        place(lines.first { it.key == selected })
        return
    }
    val remember = CheckBox(this).apply { setText(R.string.remember_line); isChecked = contact != null }
    val labels = lines.map { it.title } + if (configure) listOf(getString(R.string.call_sim_ask)) else emptyList()
    if (labels.isEmpty()) {
        Toast.makeText(this, R.string.err_not_connected, Toast.LENGTH_LONG).show()
        return
    }
    AlertDialog.Builder(this).setTitle(if (configure) getString(R.string.default_line) else getString(R.string.call_number, app.displayName(n)))
        .setSingleChoiceItems(labels.toTypedArray(), lines.indexOfFirst { it.key == selected }) { dialog, i ->
            dialog.dismiss()
            val line = lines.getOrNull(i)
            if (configure) linePrefs.edit().putString("default", line?.key ?: "ask").apply()
            else if (line != null) {
                linePrefs.edit().putString(key, line.key.takeIf { remember.isChecked }).apply()
                place(line)
            }
        }.apply { if (!configure) setView(remember) }
        .setNegativeButton(android.R.string.cancel, null).show()
}

internal fun Activity.defaultPhoneButton(): android.view.View? {
    val roles = getSystemService(RoleManager::class.java) ?: return null
    if (!roles.isRoleAvailable(RoleManager.ROLE_DIALER) || roles.isRoleHeld(RoleManager.ROLE_DIALER)) return null
    return button(getString(R.string.default_dialer_offer), Look.TONAL) {
        runCatching { startActivity(roles.createRequestRoleIntent(RoleManager.ROLE_DIALER)) }
            .onFailure { Toast.makeText(this, R.string.err_call_failed, Toast.LENGTH_LONG).show() }
    }
}
