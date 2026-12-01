package app.tether.audio

import org.json.JSONObject

/**
 * What this phone model remembers of Samsung's call-forwarding mode, stored as
 * `call_fwd:<Build.MODEL>` = `ok` | `failed` next to the other call-audio memories. Only real bridged calls change it.
 */
object CallForwardMemory {
    enum class Value(val wire: String) {
        OK("ok"), FAILED("failed");
        companion object { fun of(s: String?): Value? = entries.firstOrNull { it.wire == s } }
    }

    fun key(model: String): String = "call_fwd:$model"

    /** START `callFwd`: "first" when the mode carried this phone's last bridged call, else nothing (the usual order). */
    fun startField(v: Value?): String? = if (v == Value.OK) "first" else null

    /**
     * The memory after a call, from the helper's `callFwd` INFO at its end; null leaves it as it is (a short call, a
     * headset, a test-line call).
     */
    fun after(info: JSONObject?, testLine: Boolean): Value? {
        if (testLine || info == null) return null
        if (info.optBoolean("carriedBoth")) return Value.OK
        return when {
            info.optString("state") == "failed" -> Value.FAILED
            info.optString("state") == "off" && info.optString("offReason") == "voice-missing" -> Value.FAILED
            else -> null
        }
    }

    enum class Restore { NONE, ADB, NOTICE }

    /**
     * when a call starts on the phone itself and no helper runs, a phone that has used the mode switches it off
     * through the app's adb connection (`HelperMain callfwd off`); without adb, the main screen says what to do.
     */
    fun restoreAction(helperRunning: Boolean, ownCall: Boolean, usedHere: Boolean, adbReady: Boolean): Restore = when {
        helperRunning || !ownCall || !usedHere -> Restore.NONE
        adbReady -> Restore.ADB
        else -> Restore.NOTICE
    }
}
