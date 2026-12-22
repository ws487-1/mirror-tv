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
import im.wills.mirror.data.Settings as MSettings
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
 * Self update. Each published build is committed to updates/ (Mirror Public: updates/public/) on ws487-1/mirror-tv: the APK and version.json
 * ({ versionCode, versionName, apkUrl }). On launch, and from Settings > Check for updates, the app reads the latest
 * version.json; if it lists a higher versionCode it downloads that APK and asks Android to install it.
 */
object Updater {
    const val VERSION_URL = "https://raw.githubusercontent.com/ws487-1/mirror-tv/main/${BuildConfig.UPDATES_DIR}/version.json"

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
        val keep = keepApk.takeIf { offer.value?.ready != null }
        runCatching { File(ctx.applicationContext.cacheDir, "updates").listFiles()?.forEach { if (it.name != keep) it.delete() } }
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
            val other = ctx.applicationContext.cacheDir.walkTopDown().filter { it.isFile && !it.path.contains("/img/") && !it.path.contains("/updates/") }.sortedBy { it.lastModified() }.toMutableList()
            var total = other.sumOf { it.length() }
            while (total > 40L * 1024 * 1024 && other.isNotEmpty()) { val f = other.removeAt(0); total -= f.length(); f.delete() }
        }
    }

    /**
     * A newer build found by the background check, shown as the update pop-up (outside the player). [ready] is the
     * downloaded APK when "Download updates automatically" is on; otherwise OK downloads it, then installs at once.
     */
    class Offer(val code: Int, val apkUrl: String, val sizeMb: Int, val ready: File?)
    val offer = mutableStateOf<Offer?>(null)
    /** The pop-up's focused button: 0 = install / download, 1 = Later. */
    val choice = androidx.compose.runtime.mutableIntStateOf(0)
    /** Download progress inside the pop-up (null = not downloading). */
    val progress = mutableStateOf<Int?>(null)
    /** "Later" hides that build's pop-up until Mirror next opens. */
    @Volatile private var laterCode = 0
    @Volatile private var keepApk: String? = null

    private suspend fun latest(): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(VERSION_URL).cacheControl(CacheControl.FORCE_NETWORK).build()
        Tmdb.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw RuntimeException("HTTP ${r.code}")
            JSONObject(r.body.string())
        }
    }

    private fun apkFile(app: Context, code: Int) = File(app.cacheDir, "updates").apply { mkdirs() }.let { File(it, "mirror-v$code.apk") }

    /**
     * [manual] (Settings > Check for updates): downloads and installs straight away. Otherwise (launch, every 6 hours,
     * turning automatic downloads on): with automatic downloads it downloads quietly first; either way it then shows
     * the pop-up, unless that build was put off with Later.
     */
    fun check(ctx: Context, manual: Boolean) {
        if (running) return
        running = true
        val app = ctx.applicationContext
        scope.launch {
            try {
                if (manual) status.value = "Checking"
                val info = latest()
                val code = info.getInt("versionCode")
                if (code <= BuildConfig.VERSION_CODE) {
                    if (manual) { status.value = "Up to date"; delay(2500); status.value = "" }
                    return@launch
                }
                val url = info.getString("apkUrl")
                val mb = (info.optLong("size", 49L shl 20) shr 20).toInt()
                if (manual) {
                    offer.value = null
                    if (!installAllowed(app)) return@launch
                    status.value = "Downloading v$code"
                    val apk = fetch(app, code, url) { p -> status.value = "Downloading v$code  $p%" }
                    status.value = "Installing v$code"
                    withContext(Dispatchers.IO) { install(app, apk) }
                    return@launch
                }
                if (code == laterCode || offer.value?.let { it.code == code && (it.ready != null || !MSettings.autoUpdate.value) } == true) return@launch
                val ready = if (MSettings.autoUpdate.value) fetch(app, code, url) {} else null
                choice.intValue = 0
                offer.value = Offer(code, url, mb, ready)
            } catch (e: Exception) {
                if (manual) { status.value = "Can't check right now"; delay(3000); status.value = "" }
            } finally {
                running = false
            }
        }
    }

    private suspend fun fetch(app: Context, code: Int, url: String, progress: (Int) -> Unit): File {
        val apk = apkFile(app, code)
        keepApk = apk.name
        if (apk.exists() && apk.length() > 0) return apk
        cleanUp(app)
        withContext(Dispatchers.IO) { download(url, apk, progress) }
        return apk
    }

    private fun installAllowed(app: Context): Boolean {
        if (Build.VERSION.SDK_INT < 26) {
            // Android 7: one box-wide "Unknown sources" switch instead of a per-app permission
            @Suppress("DEPRECATION")
            val on = Settings.Secure.getInt(app.contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0) == 1
            if (on) return true
            status.value = "Turn on Unknown sources, then try again"
            runCatching { app.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return false
        }
        if (app.packageManager.canRequestPackageInstalls()) return true
        // Android asks once for permission to install updates from Mirror.
        status.value = "Allow installs, then try again"
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(i) }
        return false
    }

    /** The pop-up's main button: install the downloaded build, or download it (progress in the pop-up) and install. */
    fun accept(ctx: Context) {
        val o = offer.value ?: return
        if (progress.value != null || running) return
        val app = ctx.applicationContext
        if (!installAllowed(app)) return
        running = true
        scope.launch {
            try {
                val apk = o.ready?.takeIf { it.exists() } ?: run {
                    progress.value = 0
                    fetch(app, o.code, o.apkUrl) { p -> progress.value = p }
                }
                progress.value = 100
                withContext(Dispatchers.IO) { install(app, apk) }
            } catch (e: Exception) {
                status.value = "Update didn't download"
            } finally {
                progress.value = null
                offer.value = null
                running = false
            }
        }
    }

    fun later() {
        offer.value?.let { laterCode = it.code }
        if (progress.value == null) offer.value = null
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
