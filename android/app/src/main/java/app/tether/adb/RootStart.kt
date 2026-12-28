package app.tether.adb

import android.content.SharedPreferences
import app.tether.R
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Starting the shell helper with root instead of through adbd, on a rooted phone whose owner turned it on.
 *
 * Through adbd the helper needs Wi-Fi (Wireless debugging) to start, and it ends when adbd stops (HelperLife): a phone
 * that restarts away from Wi-Fi has no call audio until it is back on Wi-Fi (a Xiaomi Mi 8, 2026-12). With root it is
 * started by `su` as the shell user (uid 2000, the identity the audio server accepts from the helper), outside adbd, so
 * it starts without Wi-Fi and keeps running when Wi-Fi goes or the USB cable is pulled.
 *
 * `su` is run only after the owner turned "Start with root" on in Settings ([PREF]): the switch asks the root manager
 * once (Magisk's prompt, for Tether), and a phone without `su` never shows the switch ([suFound] only looks for the
 * file). The launch falls back to adbd when `su` does not answer.
 */
object RootStart {
    /** The owner turned "Start with root" on and `su` granted it. */
    const val PREF = "helper_root"

    /** Where an `su` may be, besides the PATH. */
    private val SU_DIRS = listOf("/system/bin", "/system/xbin", "/sbin", "/su/bin", "/debug_ramdisk")

    /** Shell user's uid: the helper must run as it (ShellEnv's attribution is uid 2000, "com.android.shell"). */
    const val SHELL_UID = 2000

    fun on(prefs: SharedPreferences?): Boolean = prefs?.getBoolean(PREF, false) ?: false

    /** An `su` binary is on this phone: looked for by file, never run, so no root prompt. */
    fun suFound(path: String? = System.getenv("PATH"), exists: (String) -> Boolean = { runCatching { File(it).exists() }.getOrDefault(false) }): Boolean =
        (path.orEmpty().split(':') + SU_DIRS).filter { it.isNotEmpty() }.distinct().any { exists("$it/su") }

    /** Whether the UI offers "Start with root": [suFound] on the phone; tests replace it. */
    @Volatile var present: () -> Boolean = { suFound() }

    /**
     * adbd's shell groups (an adb shell's `id`): `inet` above all, without which the shell user may not open the
     * helper's 127.0.0.1 socket (Android's network groups; a bare `su 2000` gave "socket: Permission denied" on a
     * Mi 8 with Magisk 31.1), and `log`, `readproc` for its diagnostics.
     */
    val SHELL_GROUPS = listOf(2000, 1004, 1007, 1011, 1015, 1028, 1078, 1079, 3001, 3002, 3003, 3006, 3009, 3011, 3012)

    /** The `inet` group: its socket to the app needs it. */
    const val INET_GID = 3003

    /** adbd's shell context: the helper's own `su` (codec mic, module) and its SELinux checks are as through adb. */
    const val SHELL_CONTEXT = "u:r:shell:s0"

    /**
     * The ways to ask `su` for the shell user, best first; the script goes in on stdin, so nothing in it needs quoting
     * for `su -c`. With adbd's groups and context (Magisk's `-G`, `-Z`), then groups only (a root tool without `-Z`).
     */
    fun shellArgs(): List<List<String>> {
        val groups = listOf("-g", "$SHELL_UID") + SHELL_GROUPS.flatMap { listOf("-G", "$it") }
        return listOf(
            listOf("su") + groups + listOf("-Z", SHELL_CONTEXT, "$SHELL_UID"),
            listOf("su") + groups + "$SHELL_UID")
    }

    /** The [shellArgs] way that answered as the shell user with `inet` ([check]); the first until then. */
    @Volatile private var shellWay = 0

    /** `su` as root (granting Tether's permissions with `pm grant`, as adb does at pairing). */
    fun rootArgs(): List<String> = listOf("su")

    /** The script sent to `su`'s shell: [cmd], then `exit` so the shell ends even if [cmd] leaves it waiting. */
    fun script(cmd: String): String = "$cmd\nexit\n"

    /** Whether `su`'s answer to `id` shows the shell user (a root tool that cannot switch user gives uid 0 or nothing). */
    fun isShell(idOutput: String?): Boolean = idOutput?.contains("uid=$SHELL_UID(") == true || idOutput?.contains("uid=$SHELL_UID ") == true

    /** The shell user with the `inet` group, so the helper can open its socket ([SHELL_GROUPS]). */
    fun isShellWithInet(idOutput: String?): Boolean =
        isShell(idOutput) && Regex("""groups=[^ ]*\b$INET_GID\b""").containsMatchIn(idOutput.orEmpty())

    /** Whether `su`'s answer to `id` shows root. */
    fun isRoot(idOutput: String?): Boolean = idOutput?.contains("uid=0(") == true || idOutput?.contains("uid=0 ") == true

    /** Runs a script through one `su` command line (arguments, command, seconds to wait); tests replace it. */
    @Volatile internal var exec: (List<String>, String, Long) -> String? = { args, cmd, waitS -> runWith(args, cmd, waitS) }

    /** Why "Start with root" cannot be turned on: [log] for the link log, [text] for the owner, in the app's language. */
    enum class Refusal(val log: String, val text: Int) {
        DENIED("root was not granted", R.string.root_err_denied),
        NOT_ROOT("su did not give root", R.string.root_err_not_root),
        NO_SHELL("su cannot start a command as the shell user with its groups", R.string.root_err_no_shell)
    }

    /** Runs [cmd] through `su` ([shell]: as the shell user, else as root); its output, or null (no su, denied, no answer in [waitS] s). */
    fun run(cmd: String, shell: Boolean = true, waitS: Long = 15): String? {
        if (!shell) return exec(rootArgs(), cmd, waitS)
        // The way that worked last first; a root tool refusing an option fails before running [cmd], so the next is tried.
        val ways = shellArgs()
        for (i in listOf(shellWay) + ways.indices.filter { it != shellWay }) {
            exec(ways[i], cmd, waitS)?.let { shellWay = i; return it }
        }
        return null
    }

    private fun runWith(args: List<String>, cmd: String, waitS: Long): String? = runCatching {
        val p = ProcessBuilder(args).redirectErrorStream(true).start()
        val out = StringBuilder()
        val reader = Thread { runCatching { p.inputStream.bufferedReader().forEachLine { out.appendLine(it) } } }.apply { isDaemon = true; start() }
        runCatching { p.outputStream.use { it.write(script(cmd).toByteArray()) } }
        if (!p.waitFor(waitS, TimeUnit.SECONDS)) { p.destroy(); return null }
        reader.join(1000)
        out.toString().takeIf { p.exitValue() == 0 }
    }.getOrNull()

    /**
     * Asks `su` (the root manager's prompt the first time: up to [waitS] s to answer it) whether it gives both root and
     * the shell user with adbd's groups, and remembers which way did. Null when it does, otherwise why not.
     */
    fun check(waitS: Long = 40): Refusal? {
        val root = run("id", shell = false, waitS = waitS) ?: return Refusal.DENIED
        if (!isRoot(root)) return Refusal.NOT_ROOT
        val ways = shellArgs()
        for (i in ways.indices) {
            if (isShellWithInet(exec(ways[i], "id", 10))) { shellWay = i; return null }
        }
        return Refusal.NO_SHELL
    }
}
