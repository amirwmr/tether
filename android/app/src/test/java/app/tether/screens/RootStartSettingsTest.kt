package app.tether.screens

import android.app.AlertDialog
import android.widget.Switch
import app.tether.R
import app.tether.adb.RootStart
import app.tether.screens.PhoneFixture.app
import app.tether.screens.Screens.alert
import app.tether.screens.Screens.byDesc
import app.tether.screens.Screens.dialogTexts
import app.tether.screens.Screens.has
import app.tether.screens.Screens.texts
import app.tether.ui.SettingsActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/** Settings › "Start call audio with root": only on a phone with `su`, and `su` only after the owner confirms. */
@RunWith(ScreenRunner::class)
class RootStartSettingsTest {
    private fun s(id: Int) = app.getString(id)

    private val realExec = RootStart.exec

    @Before fun setUp() = Screens.fresh()
    @After fun tearDown() { RootStart.present = { RootStart.suFound() }; RootStart.exec = realExec; app.prefs.edit().remove(RootStart.PREF).apply() }

    @Test fun aPhoneWithoutSuIsNotOfferedIt() {
        RootStart.present = { false }
        val settings = PhoneFixture.open(SettingsActivity::class.java).get()
        assertFalse(texts(settings).toString(), has(settings, s(R.string.root_start_title)))
    }

    @Test fun turningItOnAsksFirstAndCancelLeavesItOff() {
        RootStart.present = { true }
        val settings = PhoneFixture.open(SettingsActivity::class.java).get()
        assertTrue(texts(settings).toString(), has(settings, s(R.string.root_start_sub)))
        val sw = byDesc(settings, s(R.string.root_start_title)) as Switch
        assertFalse(sw.isChecked)

        sw.performClick(); Screens.idle()
        val d = alert()!!
        assertTrue(dialogTexts(d).toString(), dialogTexts(d).contains(s(R.string.root_start_confirm)))
        d.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); Screens.idle()

        assertFalse("nothing asked of su, nothing saved", RootStart.on(app.prefs))
        assertFalse("the switch shows off again", (byDesc(settings, s(R.string.root_start_title)) as Switch).isChecked)
    }

    @Test fun onItStaysShownAndCanBeTurnedOff() {
        RootStart.present = { false }   // su gone (root removed): still shown, so it can be turned off
        app.prefs.edit().putBoolean(RootStart.PREF, true).apply()
        val settings = PhoneFixture.open(SettingsActivity::class.java).get()
        val sw = byDesc(settings, s(R.string.root_start_title)) as Switch
        assertTrue(sw.isChecked)

        sw.performClick(); Screens.idle()
        assertFalse(RootStart.on(app.prefs))
        assertFalse("off and no su: no longer offered", has(settings, s(R.string.root_start_title)))
    }

    /** Turns the switch on, allows it, and gives what the owner is told when `su` [answers] so. */
    private fun refused(answers: (List<String>) -> String?): String {
        RootStart.present = { true }; RootStart.exec = { args, _, _ -> answers(args) }
        val settings = PhoneFixture.open(SettingsActivity::class.java).get()
        (byDesc(settings, settings.getString(R.string.root_start_title)) as Switch).performClick(); Screens.idle()
        ShadowToast.reset()
        alert()!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        val asking = settings.getString(R.string.root_start_asking)
        Screens.settle(5000) { ShadowToast.getTextOfLatestToast().let { it != null && it != asking } }
        assertFalse("refused: stays off", RootStart.on(app.prefs))
        return ShadowToast.getTextOfLatestToast()
    }

    private val root = "uid=0(root) gid=0(root)"

    @Test fun eachRefusalSaysWhyAndLeavesItOff() {
        assertEquals(app.getString(R.string.root_start_failed, s(R.string.root_err_denied)), refused { null })
        assertEquals(app.getString(R.string.root_start_failed, s(R.string.root_err_not_root)), refused { "uid=10234(u0_a234)" })
        assertEquals(app.getString(R.string.root_start_failed, s(R.string.root_err_no_shell)), refused { root })
    }

    @Test @Config(qualifiers = "fa") fun theRefusalIsInTheAppsLanguage() {
        for (said in listOf(refused { null }, refused { "uid=10234(u0_a234)" }, refused { root })) {
            assertTrue(said, said.contains("روشن نشد"))
            assertFalse("no English reason inside: $said", Regex("(?i)granted|give|start a command|allow").containsMatchIn(said))
        }
    }
}
