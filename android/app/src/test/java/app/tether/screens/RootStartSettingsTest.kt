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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Settings › "Start call audio with root": only on a phone with `su`, and `su` only after the owner confirms. */
@RunWith(ScreenRunner::class)
class RootStartSettingsTest {
    private fun s(id: Int) = app.getString(id)

    @Before fun setUp() = Screens.fresh()
    @After fun tearDown() { RootStart.present = { RootStart.suFound() }; app.prefs.edit().remove(RootStart.PREF).apply() }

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
}
