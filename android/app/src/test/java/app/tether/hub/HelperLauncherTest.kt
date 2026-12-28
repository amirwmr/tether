package app.tether.hub

import android.content.Intent
import android.net.ConnectivityManager
import android.provider.Settings
import app.tether.adb.Adb
import app.tether.adb.RootStart
import app.tether.audio.HelperBridge
import app.tether.screens.ScreenRunner
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowBuild
import java.util.concurrent.CopyOnWriteArrayList

/**
 * "Start call audio with root" is on, and what then really starts the helper: `su`, or adb after `su` refused. The
 * status warnings (needsWifi, stopsOnUnplug, why) follow the helper that runs, not the switch.
 */
@RunWith(ScreenRunner::class)
class HelperLauncherTest {
    private val app get() = Phone.app
    private val realExec = RootStart.exec
    private val helpers = CopyOnWriteArrayList<FakeHelper>()
    private val su = CopyOnWriteArrayList<String>()
    private val adb = CopyOnWriteArrayList<String>()
    private lateinit var bridge: HelperBridge

    @Before fun setUp() {
        Phone.reset()
        // A Samsung away from Wi-Fi with the USB cable in: everything adbd's helper depends on is about to go.
        ShadowBuild.setManufacturer("samsung")
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).clearAllNetworks()
        app.prefs.edit().putBoolean(RootStart.PREF, true).putBoolean(Adb.PREF_LEGACY, false).commit()
        usbDebugging(false)
        bridge = HelperBridge(app)
        bridge.adbShell = { adb += it; helpers += FakeHelper.launched(app, it); "launched" }
        suDenied()
    }

    @After fun tearDown() {
        RootStart.exec = realExec
        helpers.forEach { it.stop() }
        app.prefs.edit().remove(RootStart.PREF).remove(Adb.PREF_LEGACY).commit()
        app.removeStickyBroadcast(Intent(Adb.USB_STATE))
        Phone.tearDown()
    }

    private fun suDenied() { RootStart.exec = { _, cmd, _ -> su += cmd; null } }
    private fun suWorks() { RootStart.exec = { _, cmd, _ -> su += cmd; helpers += FakeHelper.launched(app, cmd); "launched" } }
    private fun usbDebugging(on: Boolean) { Settings.Global.putInt(app.contentResolver, Settings.Global.ADB_ENABLED, if (on) 1 else 0) }
    @Suppress("DEPRECATION") private fun cableIn() = app.sendStickyBroadcast(Intent(Adb.USB_STATE).putExtra("connected", true))
    private fun wifi(on: Boolean) = shadowOf(app.getSystemService(ConnectivityManager::class.java)).run {
        clearAllNetworks()
        if (on) {
            val n = org.robolectric.shadows.ShadowNetwork.newInstance(1)
            val caps = org.robolectric.shadows.ShadowNetworkCapabilities.newInstance()
            shadowOf(caps).addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            @Suppress("DEPRECATION")
            addNetwork(n, org.robolectric.shadows.ShadowNetworkInfo.newInstance(null, ConnectivityManager.TYPE_WIFI, 0, true, true))
            setNetworkCapabilities(n, caps)
        }
    }

    private fun assertNoWarnings(st: JSONObject) {
        for (k in listOf("needsWifi", "stopsOnUnplug", "why")) assertFalse("$k: $st", st.has(k))
    }

    @Test fun deniedRootFallsBackToAdbAndKeepsItsWarnings() {
        wifi(true)
        assertNull(bridge.ensureRunning())
        assertFalse("su was asked first", su.isEmpty()); assertEquals(1, adb.size)
        wifi(false)
        val st = bridge.state()
        assertEquals("running", st.getString("state")); assertEquals("adb", st.getString("via"))
        assertTrue("without USB debugging it goes with Wi-Fi: $st", st.optBoolean("needsWifi"))

        usbDebugging(true); cableIn()
        val cable = bridge.state()
        assertFalse(cable.toString(), cable.has("needsWifi"))
        assertTrue("Samsung ends it at the unplug: $cable", cable.optBoolean("stopsOnUnplug"))
    }

    @Test fun rootThatStartsNothingFallsBackToo() {
        wifi(true)
        RootStart.exec = { _, cmd, _ -> su += cmd; "launched" }   // su says yes, but no helper ever answers
        assertNull(bridge.ensureRunning())
        assertEquals("one su launch", 1, su.size); assertEquals("adb", bridge.state().getString("via"))
        assertTrue(bridge.state().optBoolean("needsWifi"))
    }

    @Test fun startedWithRootItWarnsOfNothing() {
        suWorks()
        assertNull(bridge.ensureRunning())
        assertTrue("adb not needed", adb.isEmpty())
        assertEquals("root", bridge.state().getString("via")); assertNoWarnings(bridge.state())
        usbDebugging(true); cableIn()
        assertNoWarnings(bridge.state())
        // The switch only says how the next one starts: this one still runs outside adbd.
        app.prefs.edit().putBoolean(RootStart.PREF, false).commit(); usbDebugging(false)
        assertEquals("root", bridge.state().getString("via")); assertNoWarnings(bridge.state())
    }

    @Test fun deniedRootWithoutWifiSaysWhatIsMissing() {
        assertNull("root not tried yet: it may well start", bridge.cannotStart())
        assertNotNull(bridge.ensureRunning())
        assertTrue("adb cannot be reached: not tried", adb.isEmpty())
        val st = bridge.state()
        assertEquals("stopped", st.getString("state")); assertEquals("wifi", st.optString("why")); assertFalse(st.has("via"))
        assertEquals("wifi", bridge.cannotStart())

        suWorks()   // allowed in the root manager since
        assertNull(bridge.ensureRunning())
        assertEquals("root", bridge.state().getString("via")); assertNoWarnings(bridge.state())
    }

    @Test fun theLauncherIsKnownAfterTheAppRestarts() {
        for (by in listOf("root", "adb")) {
            if (by == "root") suWorks() else { suDenied(); wifi(true) }
            val first = HelperBridge(app).also { it.adbShell = bridge.adbShell }
            assertNull(first.ensureRunning())
            val cmd = (if (by == "root") su else adb).last()
            helpers.last().stop()
            helpers += FakeHelper.launched(app, cmd)   // the same helper, met by a new app process
            val again = HelperBridge(app)
            assertTrue(again.tryConnect())
            wifi(false)
            assertEquals(by, again.state().getString("via"))
            assertEquals(by == "adb", again.state().optBoolean("needsWifi"))
        }
    }

    @Test fun aHelperFromBeforeThisWasKeptCountsAsAdbs() {
        wifi(true)
        assertNull(bridge.ensureRunning())
        val cmd = adb.last(); helpers.last().stop()
        bridgePrefs().edit().remove("launcher").commit()
        helpers += FakeHelper.launched(app, cmd)
        val updated = HelperBridge(app)
        assertTrue(updated.tryConnect())
        assertFalse("not known", updated.state().has("via")); assertTrue("so it warns", updated.state().optBoolean("needsWifi"))
    }

    private fun bridgePrefs(): android.content.SharedPreferences = org.robolectric.util.ReflectionHelpers.getField(bridge, "prefs")
}
