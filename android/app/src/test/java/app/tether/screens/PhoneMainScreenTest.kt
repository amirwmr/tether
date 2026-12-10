package app.tether.screens

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import android.view.View
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.Switch
import app.tether.R
import app.tether.adb.Adb
import app.tether.helper.MicPath
import app.tether.link.Hub
import app.tether.screens.PhoneFixture.app
import app.tether.screens.Screens.alert
import app.tether.screens.Screens.byDesc
import app.tether.screens.Screens.dialogTexts
import app.tether.screens.Screens.has
import app.tether.screens.Screens.started
import app.tether.screens.Screens.tap
import app.tether.screens.Screens.texts
import app.tether.ui.DialerActivity
import app.tether.ui.HelpActivity
import app.tether.ui.Language
import app.tether.ui.MainActivity
import app.tether.ui.PairActivity
import app.tether.ui.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController

/**
 * The phone app's main flow (step-by-step setup and Home) and its sub-screens (Pairing, Settings, Help),
 * tap by tap (#40).
 */
@RunWith(ScreenRunner::class)
class PhoneMainScreenTest {
    private fun s(id: Int, vararg args: Any) = app.getString(id, *args)
    private lateinit var c: ActivityController<MainActivity>
    private val a get() = c.get()

    @Before fun setUp() {
        Screens.fresh()
        c = PhoneFixture.open(MainActivity::class.java)
        Screens.clearStarted()
    }

    private fun grantAllSetupPerms() {
        shadowOf(app).grantPermissions(
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.WRITE_CONTACTS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_PHONE_NUMBERS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.ANSWER_PHONE_CALLS,
        )
    }

    private fun openHome(): MainActivity {
        tap(a, s(R.string.ui_later))
        Screens.clearStarted()
        return a
    }

    // REGISTER keeps its own main screen (tested by hand); the original's setup steps and Home are not used.

    // ------------------------------------------------------------------ Pairing

    @Test fun pairShowsTheCodeWithItsTimeAndTheOldAppForm() {
        val pair = PhoneFixture.open(PairActivity::class.java).get()
        assertTrue("a QR code", Screens.all(Screens.root(pair)).filterIsInstance<ImageView>().any { it.isShown && it.drawable != null })
        assertTrue(texts(pair).toString(), has(pair, s(R.string.ui_pair_scan_sub)))
        assertTrue(texts(pair).toString(), has(pair, s(R.string.ui_pair_old_app)))
        tap(pair, s(R.string.ui_pair_old_app))
        assertTrue(texts(pair).toString(), has(pair, s(R.string.pair_hint_old)) && has(pair, s(R.string.pair_new_code)))
    }

    @Test fun aPairedClientIsListedAndCanBeUnpaired() {
        app.keys.addCentral(ByteArray(65) { 4 }, "Test iPhone")
        val pc = PhoneFixture.open(PairActivity::class.java)
        val pair = pc.get()
        assertTrue(texts(pair).toString(), texts(pair).any { it.contains("Test iPhone") })
        tap(pair, s(R.string.unpair))
        val d = alert()!!
        assertTrue(dialogTexts(d).contains(s(R.string.unpair_confirm_named, "Test iPhone")))
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); Screens.idle()
        assertFalse(app.keys.isPaired)
        assertFalse(texts(pair).toString(), texts(pair).any { it.contains("Test iPhone") })
    }

    // ------------------------------------------------------------------ Settings

    @Test fun settingsOffersTheCallAudioFixOnlyWhereThePhoneNeedsIt() {
        try {
            app.hub.helper.module = org.json.JSONObject().put("state", "not-needed")
            val none = PhoneFixture.open(SettingsActivity::class.java).get()
            assertFalse(texts(none).toString(), has(none, s(R.string.fix_title)))

            app.hub.helper.module = org.json.JSONObject().put("state", "available")
            val set = PhoneFixture.open(SettingsActivity::class.java).get()
            assertTrue(texts(set).toString(), has(set, s(R.string.fix_available)))
            tap(set, s(R.string.fix_install))
            val d = alert()!!
            assertTrue(dialogTexts(d).toString(), dialogTexts(d).contains(s(R.string.fix_confirm)))
            d.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); Screens.idle()

            app.hub.helper.module = org.json.JSONObject().put("state", "pending")
            val pending = PhoneFixture.open(SettingsActivity::class.java).get()
            assertTrue(has(pending, s(R.string.fix_pending))); assertTrue(has(pending, s(R.string.fix_reboot))); assertTrue(has(pending, s(R.string.fix_remove)))
            tap(pending, s(R.string.fix_reboot))
            val r = alert()!!
            assertTrue("a restart is confirmed first", dialogTexts(r).contains(s(R.string.fix_reboot_confirm)))
            r.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); Screens.idle()

            app.hub.helper.module = org.json.JSONObject().put("state", "active")
            val on = PhoneFixture.open(SettingsActivity::class.java).get()
            assertTrue(has(on, s(R.string.fix_active))); assertFalse(has(on, s(R.string.fix_install)))
        } finally { app.hub.helper.module = null }
    }

    @Test fun settingsHasMicCallScreenUpdatesAndLanguage() {
        val set = PhoneFixture.open(SettingsActivity::class.java).get()
        assertTrue(texts(set).toString(), has(set, s(R.string.ui_mic_out_choice)))
        assertEquals(MicPath.Setting.AUTO, app.hub.audio.mic)
        tap(set, s(R.string.ui_mic_muted))
        Screens.settle { app.hub.audio.mic == MicPath.Setting.MUTE }
        assertEquals(MicPath.Setting.MUTE, app.hub.audio.mic)

        val callSw = byDesc(set, s(R.string.ui_call_screen)) as Switch
        assertTrue(callSw.isChecked)
        callSw.performClick(); Screens.idle()
        assertFalse(app.prefs.getBoolean(Hub.PREF_CALL_SCREEN, true))

        tap(set, s(R.string.update_check))
        Screens.settle(10_000) { has(set, s(R.string.update_err_network)) }
        assertTrue(texts(set).toString(), has(set, s(R.string.update_err_network)))

        val dailySw = byDesc(set, s(R.string.ui_daily_check)) as Switch
        val beforeDaily = dailySw.isChecked
        dailySw.performClick(); Screens.idle()
        assertFalse(beforeDaily == dailySw.isChecked)

        val language = Screens.require(set, s(R.string.ui_language)).parent as View
        assertEquals(Language.TAGS.size, Screens.all(language).filterIsInstance<RadioButton>().size)
        for (tag in Language.TAGS) assertTrue(tag, has(set, Language.nativeName(tag)))
        tap(set, Language.nativeName("fa"))
        assertEquals("fa", Language.get(set))
    }

    @Test fun samsungCallForwardingIsOffByDefaultAndOnlyOnSamsung() {
        // Other makers never see it (the mode is Samsung's own audio key).
        val other = PhoneFixture.open(SettingsActivity::class.java).get()
        assertFalse(texts(other).toString(), has(other, s(R.string.ui_callfwd_switch)))

        org.robolectric.shadows.ShadowBuild.setManufacturer("samsung")
        val set = PhoneFixture.open(SettingsActivity::class.java).get()
        val sw = byDesc(set, s(R.string.ui_callfwd_switch)) as Switch
        assertFalse("off by default", sw.isChecked)
        assertFalse(app.hub.audio.callFwdAllowed)
        app.prefs.edit().putString("call_fwd:" + android.os.Build.MODEL, "failed").apply()
        sw.performClick(); Screens.idle()
        assertTrue(app.prefs.getBoolean(Hub.PREF_CALL_FWD, false))
        assertTrue(app.hub.audio.callFwdAllowed)
        assertEquals("turning it on tries it anew", null, app.hub.audio.callFwdMemory())
        sw.performClick(); Screens.idle()
        assertFalse(app.hub.audio.callFwdAllowed)
    }

    // ------------------------------------------------------------------ Help and diagnostics

    private fun report(help: HelpActivity): AlertDialog {
        tap(help, s(R.string.report_title))
        Screens.settle(15_000) { alert()?.let { dialogTexts(it).contains(s(R.string.action_close)) } == true }
        return alert() ?: throw AssertionError("no report dialog")
    }

    @Test fun helpHasSelfTestHelperAdbLinkLogAndProblemReport() {
        val help = PhoneFixture.open(HelpActivity::class.java).get()
        assertTrue(texts(help).toString(), has(help, s(R.string.ui_run_selftest)) && texts(help).any { it.contains(s(R.string.step_helper)) })

        // Wireless debugging pairing notification & developer options.
        tap(help, s(R.string.action_pair))
        val n = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications
        assertTrue("the pairing-code notification: $n", n.any { it.actions?.any { act -> act.remoteInputs?.isNotEmpty() == true } == true })
        assertEquals(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, started()?.action)
        Screens.clearStarted()

        // TCP debugging explains first and Cancel leaves it off.
        val tcpSw = byDesc(help, s(R.string.ui_tcp)) as Switch
        tcpSw.performClick(); Screens.idle()
        val tcpDialog = alert()!!
        assertTrue(dialogTexts(tcpDialog).toString(), dialogTexts(tcpDialog).contains(s(R.string.adb_tcp_howto)))
        tcpDialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); Screens.idle()
        assertFalse(app.prefs.getBoolean(Adb.PREF_LEGACY, false))

        tap(help, s(R.string.link_log))
        var d = alert()!!
        assertTrue("a header names the app: ${dialogTexts(d)}", dialogTexts(d).any { it.startsWith("REGISTER ") })
        d.getButton(AlertDialog.BUTTON_NEUTRAL).performClick(); Screens.idle()
        assertTrue(app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.startsWith("REGISTER "))
        tap(help, s(R.string.link_log))
        d = alert()!!
        d.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); Screens.idle()
        assertEquals(Intent.ACTION_CHOOSER, started()?.action)
        Screens.clearStarted()

        val rep = report(help)
        assertTrue(dialogTexts(rep).toString(), dialogTexts(rep).any { it.startsWith(s(R.string.report_ready, 0).substringBefore("(")) })
        rep.getButton(AlertDialog.BUTTON_POSITIVE).performClick(); Screens.idle()
        val chooser = started()
        assertEquals(Intent.ACTION_CHOOSER, chooser?.action)
        @Suppress("DEPRECATION") val send = chooser!!.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        @Suppress("DEPRECATION") assertNotNull("as a file", send.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM))
        report(help).getButton(AlertDialog.BUTTON_NEUTRAL).performClick(); Screens.idle()
        assertTrue(app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.isNotEmpty())
    }
}
