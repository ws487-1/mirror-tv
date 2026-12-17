package im.wills.mirror.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import im.wills.mirror.BuildConfig
import im.wills.mirror.data.Tmdb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/**
 * Self update. Each published build is committed to updates/ on ws487-1/mirror-tv: the APK and version.json
 * ({ versionCode, versionName, apkUrl }). On launch, and from Settings > Check for updates, the app reads the latest
 * version.json; if it lists a higher versionCode it downloads that APK and asks Android to install it.
 */
object Updater {
    const val VERSION_URL = "https://raw.githubusercontent.com/ws487-1/mirror-tv/main/updates/version.json"

    /** Shown in Settings next to "Check for updates". Empty = show the version. */
    val status = mutableStateOf("")
    val version: String get() = "v" + BuildConfig.VERSION_CODE

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var running = false

    /**
     * Downloaded update files are only needed until they're installed. Each was ~49 MB and none was ever deleted, so
     * they piled up in the cache (most of the 400+ MB). On every launch, and before each download, all are removed.
     */
    fun cleanUp(ctx: Context) {
        runCatching { File(ctx.applicationContext.cacheDir, "updates").listFiles()?.forEach { it.delete() } }
    }

    /**
     * The cache guard, run at launch and every hour while Mirror is open. Images manage themselves (an 80 MB folder
     * that drops the least recently used first). Everything else in the cache folder is checked here: update files
     * are deleted, and if the rest is over 40 MB the oldest files go first until it's under. Nothing in use is touched.
     */
    @Volatile var guardStarted = false

    fun guardCache(ctx: Context) {
        if (running) return // an update may be downloading
        cleanUp(ctx)
        runCatching {
            val other = ctx.applicationContext.cacheDir.walkTopDown().filter { it.isFile && !it.path.contains("/img/") }.sortedBy { it.lastModified() }.toMutableList()
            var total = other.sumOf { it.length() }
            while (total > 40L * 1024 * 1024 && other.isNotEmpty()) { val f = other.removeAt(0); total -= f.length(); f.delete() }
        }
    }

    fun check(ctx: Context, manual: Boolean) {
        if (running) return
        running = true
        val app = ctx.applicationContext
        scope.launch {
            try {
                if (manual) status.value = "Checking"
                val info = withContext(Dispatchers.IO) {
                    val req = Request.Builder().url(VERSION_URL).cacheControl(CacheControl.FORCE_NETWORK).build()
                    Tmdb.http.newCall(req).execute().use { r ->
                        if (!r.isSuccessful) throw RuntimeException("HTTP ${r.code}")
                        JSONObject(r.body.string())
                    }
                }
                val code = info.getInt("versionCode")
                if (code <= BuildConfig.VERSION_CODE) {
                    if (manual) { status.value = "Up to date"; delay(2500); status.value = "" }
                    return@launch
                }
                if (!app.packageManager.canRequestPackageInstalls()) {
                    // Android asks once for permission to install updates from Mirror.
                    status.value = "Allow installs, then try again"
                    val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { app.startActivity(i) }
                    return@launch
                }
                status.value = "Downloading v$code"
                cleanUp(app)
                val apk = File(app.cacheDir, "updates").apply { mkdirs() }.let { File(it, "mirror-v$code.apk") }
                withContext(Dispatchers.IO) { download(info.getString("apkUrl"), apk) { p -> status.value = "Downloading v$code  $p%" } }
                status.value = "Installing v$code"
                withContext(Dispatchers.IO) { install(app, apk) }
            } catch (e: Exception) {
                if (manual) { status.value = "Can't check right now"; delay(3000); status.value = "" }
            } finally {
                running = false
            }
        }
    }

    private fun download(url: String, to: File, progress: (Int) -> Unit) {
        val req = Request.Builder().url(url).cacheControl(CacheControl.FORCE_NETWORK).build()
        Tmdb.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw RuntimeException("HTTP ${r.code}")
            val total = r.body.contentLength()
            val tmp = File(to.path + ".part")
            r.body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done * 100 / total).toInt()
                            if (p != last) { last = p; scope.launch { progress(p) } }
                        }
                    }
                }
            }
            tmp.renameTo(to)
        }
    }

    private fun install(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("mirror.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val intent = Intent(ctx, InstallReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            s.commit(PendingIntent.getBroadcast(ctx, id, intent, flags).intentSender)
        }
    }
}

/** Receives the install session's status; shows Android's confirmation when it needs the user. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (confirm != null) runCatching { ctx.startActivity(confirm) }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.status.value = ""
            else -> Updater.status.value = "Update didn't install"
        }
    }
}
