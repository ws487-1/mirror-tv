package im.wills.mirror.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Settings > About > Crash report: why Mirror last closed (Android's own record: crash, native crash, out of memory,
 * killed for memory...), how much memory it held then, what the player was doing, and the last Java crash.
 * Nothing here ever holds a stream link (they can carry addon keys).
 */
object Crashes {
    private lateinit var dir: File
    private val fmt = SimpleDateFormat("d MMM HH:mm:ss", Locale.UK)

    fun install(ctx: Context) {
        dir = ctx.filesDir
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                File(dir, "crash.txt").writeText(fmt.format(Date()) + " on " + t.name + "\n" + e.stackTraceToString().lines().take(40).joinToString("\n"))
            }
            prev?.uncaughtException(t, e)
        }
    }

    /** What the player is doing now (engine, size, codecs), kept on disk so it survives a crash. */
    fun player(what: String) {
        if (!::dir.isInitialized) return
        runCatching { File(dir, "lastplay.txt").writeText(fmt.format(Date()) + " · " + what) }
    }

    private fun reason(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "Crashed (Java)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crashed (native code: a decoder or VLC)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by Android: the box ran out of memory"
        ApplicationExitInfo.REASON_ANR -> "Froze and was closed (not responding)"
        ApplicationExitInfo.REASON_EXIT_SELF -> "Closed itself"
        ApplicationExitInfo.REASON_SIGNALED -> "Killed by a signal"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "Closed by you / force stop"
        ApplicationExitInfo.REASON_USER_STOPPED -> "Stopped by you"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Closed for using too much"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "A part it needed died"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Failed to start"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "A permission changed"
        16 /* REASON_PACKAGE_UPDATED, Android 14 */ -> "Closed to install an update"
        ApplicationExitInfo.REASON_OTHER -> "Other"
        else -> "Unknown ($r)"
    }

    /** A freeze: the top of the main thread's stack as Android saved it, which names the call Mirror was waiting on. */
    @androidx.annotation.RequiresApi(30)
    private fun stuckAt(x: ApplicationExitInfo): String? = runCatching {
        x.traceInputStream?.bufferedReader()?.useLines { l ->
            l.dropWhile { !it.startsWith("\"main\"") }.drop(1).takeWhile { it.isNotBlank() }
                .map { it.trim() }.filter { it.startsWith("at ") || it.startsWith("native: ") }
                .map { it.removePrefix("at ").replace(Regex("native: #\\d+ pc [0-9a-f]+ +"), "").substringAfterLast('/').take(70) }
                .take(9).joinToString(" < ")
        }?.ifEmpty { null }
    }.getOrNull()

    fun report(ctx: Context): List<String> {
        val out = ArrayList<String>()
        val am = ctx.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        out += "This box: ${mi.totalMem / 1_000_000} MB memory, ${mi.availMem / 1_000_000} MB free now, Mirror may use ${am.memoryClass} MB (large ${am.largeMemoryClass} MB)"
        // Android 11+ keeps a record of why the app closed; older boxes only have Mirror's own notes below
        val exits = if (android.os.Build.VERSION.SDK_INT >= 30) runCatching { am.getHistoricalProcessExitReasons(ctx.packageName, 0, 6) }.getOrDefault(emptyList()) else emptyList()
        if (android.os.Build.VERSION.SDK_INT < 30) out += "Android ${android.os.Build.VERSION.RELEASE} keeps no record of why apps close."
        else if (exits.isEmpty()) out += "Android has no record of Mirror closing."
        var traced = false
        if (android.os.Build.VERSION.SDK_INT >= 30) for (x in exits) {
            out += fmt.format(Date(x.timestamp)) + "  " + reason(x.reason) +
                (x.description?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") +
                "  · memory then ${x.pss / 1024} MB (rss ${x.rss / 1024} MB)"
            if (x.reason == ApplicationExitInfo.REASON_ANR && !traced) stuckAt(x)?.let { traced = true; out += "    stuck in: $it" }
        }
        File(ctx.filesDir, "lastplay.txt").takeIf { it.exists() }?.let { out += ""; out += "Player, last note: " + it.readText() }
        File(ctx.filesDir, "crash.txt").takeIf { it.exists() }?.let { out += ""; out += "Last Java crash:"; out += it.readLines().take(14) }
        return out
    }
}
