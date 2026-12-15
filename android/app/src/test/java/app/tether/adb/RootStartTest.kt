package app.tether.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A rooted Mi 8 restarted away from Wi-Fi had no call audio until it was back on Wi-Fi: the helper can start with root. */
class RootStartTest {
    @Test fun suIsFoundByFileOnTheSearchPathOrTheUsualPlaces() {
        assertTrue(RootStart.suFound("/a:/b") { it == "/b/su" })
        // Magisk's su is not always on an app's PATH.
        assertTrue(RootStart.suFound("/a") { it == "/debug_ramdisk/su" })
        assertTrue(RootStart.suFound(null) { it == "/system/xbin/su" })
        assertFalse(RootStart.suFound("/a:/b:") { false })
        assertFalse("an empty PATH entry is not the root directory", RootStart.suFound(":") { it == "/su" })
    }

    @Test fun theHelperRunsAsTheShellUserTheAudioServerAccepts() {
        val (full, groupsOnly) = RootStart.shellArgs()
        assertEquals("su", full.first()); assertEquals("2000", full.last())
        // A bare `su 2000` had no inet group: the helper's socket was refused (Mi 8, Magisk 31.1).
        assertTrue(full.windowed(2).contains(listOf("-G", "3003")))
        assertTrue(full.windowed(2).contains(listOf("-Z", "u:r:shell:s0")))
        assertFalse("a root tool without -Z", groupsOnly.contains("-Z"))
        assertTrue(groupsOnly.windowed(2).contains(listOf("-G", "3003")))
        assertTrue(RootStart.isShellWithInet("uid=2000(shell) gid=2000(shell) groups=2000(shell),1004(input),3003(inet),3009(readproc) context=u:r:shell:s0"))
        assertFalse("bare su 2000", RootStart.isShellWithInet("uid=2000(shell) gid=2000(shell) groups=2000(shell) context=u:r:magisk:s0"))
        assertEquals(listOf("su"), RootStart.rootArgs())
        assertTrue(RootStart.isShell("uid=2000(shell) gid=2000(shell) groups=2000(shell) context=u:r:magisk:s0"))
        assertFalse("su that ignores the user gives root", RootStart.isShell("uid=0(root) gid=0(root)"))
        assertFalse(RootStart.isShell("uid=20001(u0_a1)"))
        assertFalse(RootStart.isShell(null))
        assertTrue(RootStart.isRoot("uid=0(root) gid=0(root) context=u:r:magisk:s0"))
        assertFalse(RootStart.isRoot("uid=10234(u0_a234)"))
        assertFalse(RootStart.isRoot(null))
    }

    @Test fun theLaunchScriptGoesOnStdinAndEndsTheShell() {
        // The launch command has quotes and `$M`: given on stdin it needs no quoting for `su -c`.
        val cmd = "(M=HelperMain; setsid sh -c \"exec app_process / app.tether.helper.\$M serve 1 t\" &); echo launched"
        assertEquals("$cmd\nexit\n", RootStart.script(cmd))
    }

    @Test fun withRootTheHelperNeedsNoWifi() {
        assertNull(HelperLife.why(running = false, sdk = 33, wifi = false, adbWifi = false, legacy = false, root = true))
        assertFalse(HelperLife.needsWifi(running = true, sdk = 33, usbDebugging = false, root = true))
        assertFalse(HelperLife.stopsOnUnplug(true, 37, true, true, wifi = false, samsung = true, legacy = false, root = true))
        // So no "turn on Wi-Fi" during a call either.
        assertNull(HelperLife.noCallAudio(true, false, HelperLife.why(false, 33, false, false, false, root = true), "full", true))
    }
}
