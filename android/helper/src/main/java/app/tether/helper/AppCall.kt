package app.tether.helper

/**
 * Calls that an app on the phone carries itself: VoLTE through phh IMS on a LineageOS / GSI build (Galaxy S8, Exynos
 * 8895, LineageOS 23.2), where the IMS app encodes and decodes the voice, records the microphone and plays the far
 * end like a VoIP app, and sets the audio mode to IN_COMMUNICATION (Telecom sets IN_CALL for calls the modem carries).
 * None of the usual methods reaches such a call: the interception API answers "PSTN call audio not accessible", the
 * phone has no telephony devices, and the far end hears the IMS app's recording, not anything played into a call.
 *
 * The `app_call` method reroutes that app's own audio with two dynamic audio policies (the helper's
 * MODIFY_AUDIO_ROUTING): its playback is looped back to the helper's capture instead of the earpiece (the far end for
 * the iPhone), and its recording is fed from the helper's track instead of the microphone (the iPhone's voice for the
 * far end). The phone's earpiece and microphone leave the call with it.
 *
 * Pure: [CallAudio] reads the streams and opens the policies.
 */
object AppCall {
    const val METHOD = "app_call"

    /** AudioManager.MODE_IN_COMMUNICATION. */
    const val MODE_IN_COMMUNICATION = 3
    /** MediaRecorder.AudioSource MIC and VOICE_COMMUNICATION: what a call's recording uses. */
    private val VOICE_SOURCES = setOf(1, 7)
    /** AudioAttributes.USAGE_VOICE_COMMUNICATION (legacy STREAM_VOICE_CALL maps to it). */
    private const val USAGE_VOICE_COMMUNICATION = 2
    /**
     * root, shell, audioserver, cameraserver: never the app carrying a call. Not system (1000): phh IMS runs as the
     * system user (LineageOS 23.2 on a Galaxy S8: its call played as uid 1000), and system_server alone never records
     * and plays a call.
     */
    private val NOT_A_CARRIER = setOf(0, 2000, 1041, 1047)

    /** An active recording (its source) or player (its usage), and the uid it belongs to. */
    data class Stream(val uid: Int, val kind: Int)

    /**
     * The uid of the app carrying the active call, or null: the audio mode is IN_COMMUNICATION, and exactly one app
     * (not the helper or Tether itself, [ours]) both records with a call's source and plays voice. Never on the test
     * line, whose VoIP path is Tether's own.
     */
    fun carrier(mode: Int, testLine: Boolean, ours: Set<Int>, recordings: List<Stream>, players: List<Stream>): Int? {
        if (testLine || mode != MODE_IN_COMMUNICATION) return null
        val skip = NOT_A_CARRIER + ours
        val recording = recordings.filter { it.kind in VOICE_SOURCES && it.uid !in skip }.map { it.uid }.toSet()
        val playing = players.filter { it.kind == USAGE_VOICE_COMMUNICATION && it.uid !in skip }.map { it.uid }.toSet()
        return (recording intersect playing).singleOrNull()
    }

    /** [base] with `app_call` first when an app carries the call ([uid] not null). */
    fun order(uid: Int?, base: List<String>): List<String> = if (uid == null) base else listOf(METHOD) + base.filter { it != METHOD }

    /**
     * Whether the phone's own microphone is still in the call with injection [method]: not with `app_call`, whose
     * carrying app records the iPhone's voice while the built-in mic is out of Android's devices. Then no local mic
     * mute is set and no uplink check runs (VOICE_UPLINK is the modem's, which carries nothing of such a call).
     */
    fun usesPhoneMic(method: String?): Boolean = method != METHOD

    /** The marker kept while the built-in microphone is taken away for such a call: its address and name. */
    fun micMarker(address: String, name: String): String = "$address\n$name"

    /** [micMarker] read back, null when it is not one. */
    fun parseMicMarker(text: String): Pair<String, String>? =
        text.split("\n").takeIf { it.size == 2 }?.let { it[0] to it[1] }

    /**
     * Whether a track's reported route says if it reaches the call: not for `app_call`, whose track is a loopback
     * source (remote submix) feeding the carrying app's recording.
     */
    fun trustsRoute(method: String?): Boolean = method != METHOD
}
