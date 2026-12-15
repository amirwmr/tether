package app.tether.helper

import app.tether.helper.AppCall.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Calls an app carries itself (VoLTE through phh IMS on a Galaxy S8 with LineageOS 23.2): when `app_call` is used. */
class AppCallTest {
    private val ims = 1001
    private val helper = 2000
    private val tether = 10188
    private val ours = setOf(helper, tether)
    // The IMS app records the microphone with VOICE_COMMUNICATION (7) and plays the far end as voice (usage 2).
    private val imsRecording = Stream(ims, 7)
    private val imsPlaying = Stream(ims, 2)

    @Test fun anImsAppThatRecordsAndPlaysVoiceCarriesTheCall() {
        assertEquals(ims, AppCall.carrier(AppCall.MODE_IN_COMMUNICATION, false, ours, listOf(imsRecording), listOf(imsPlaying)))
        assertEquals("a MIC recording counts too", ims, AppCall.carrier(3, false, ours, listOf(Stream(ims, 1)), listOf(imsPlaying)))
    }

    @Test fun phhImsRunsAsTheSystemUser() {
        // LineageOS 23.2 on a Galaxy S8: its VoLTE call played as uid 1000, so the system user is no exclusion.
        assertEquals(1000, AppCall.carrier(3, false, ours, listOf(Stream(1000, 7)), listOf(Stream(1000, 2))))
    }

    @Test fun callsTheModemCarriesAreLeftToTheUsualMethods() {
        // Telecom sets IN_CALL for them (2): the interception API, the call recording or Samsung's modes apply.
        assertNull(AppCall.carrier(2, false, ours, listOf(imsRecording), listOf(imsPlaying)))
    }

    @Test fun theTestLineIsNeverRerouted() {
        assertNull(AppCall.carrier(3, true, ours, listOf(imsRecording), listOf(imsPlaying)))
    }

    @Test fun onlyAnAppDoingBothCountsAndNeverTheHelperOrTether() {
        assertNull("recording only", AppCall.carrier(3, false, ours, listOf(imsRecording), emptyList()))
        assertNull("playing only", AppCall.carrier(3, false, ours, emptyList(), listOf(imsPlaying)))
        assertNull("the helper's own capture and track", AppCall.carrier(3, false, ours, listOf(Stream(helper, 7)), listOf(Stream(helper, 2))))
        assertNull("Tether's app", AppCall.carrier(3, false, ours, listOf(Stream(tether, 7)), listOf(Stream(tether, 2))))
        assertNull("root", AppCall.carrier(3, false, ours, listOf(Stream(0, 7)), listOf(Stream(0, 2))))
        assertNull("music is no call", AppCall.carrier(3, false, ours, listOf(imsRecording), listOf(Stream(ims, 1))))
        assertNull("a voice-recognition recording is no call", AppCall.carrier(3, false, ours, listOf(Stream(ims, 6)), listOf(imsPlaying)))
    }

    @Test fun twoAppsInACallAreNotGuessedBetween() {
        val other = 10300
        assertNull(AppCall.carrier(3, false, ours, listOf(imsRecording, Stream(other, 7)), listOf(imsPlaying, Stream(other, 2))))
        assertEquals("an app that only plays does not compete", ims,
            AppCall.carrier(3, false, ours, listOf(imsRecording), listOf(imsPlaying, Stream(other, 2))))
    }

    @Test fun appCallGoesFirstOnlyWhenAnAppCarriesTheCall() {
        val base = listOf("intercept", "telephony_tx", "policy_mix")
        assertEquals(base, AppCall.order(null, base))
        assertEquals(listOf("app_call") + base, AppCall.order(ims, base))
        assertEquals(listOf("app_call") + base, AppCall.order(ims, listOf("app_call") + base))
    }

    @Test fun anAppCallSetsNoMicMuteAndNoUplinkCheck() {
        // On the S8 the Samsung mic key was written and VOICE_UPLINK checked for nothing: the modem has no part in it.
        assertFalse(AppCall.usesPhoneMic("app_call"))
        assertTrue(AppCall.usesPhoneMic("telephony_tx"))
        assertTrue(AppCall.usesPhoneMic(null))
    }

    @Test fun aMicrophoneTakenAwayIsFoundAgainAfterACrash() {
        // The helper may die mid-call: the next one reads the marker and gives the microphone back.
        assertEquals("bottom" to "Built-In Mic", AppCall.parseMicMarker(AppCall.micMarker("bottom", "Built-In Mic")))
        assertEquals("" to "Built-In Mic", AppCall.parseMicMarker(AppCall.micMarker("", "Built-In Mic")))
        assertNull(AppCall.parseMicMarker("garbage"))
    }

    @Test fun theLoopbackTrackIsKeptThoughItsRouteIsNoCall() {
        // Its route is a remote submix: the usual route check would close it and try the next method.
        assertEquals(InjectChoice.Verdict.KEEP, InjectChoice.judge("app_call", InjectChoice.Route.ELSEWHERE))
        assertEquals(InjectChoice.Verdict.NEXT, InjectChoice.judge("telephony_tx", InjectChoice.Route.ELSEWHERE))
        assertFalse(AppCall.trustsRoute("app_call"))
        assertTrue(AppCall.trustsRoute("telephony_tx"))
    }
}
