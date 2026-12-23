package im.wills.mirror.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/**
 * The remote addon list: a text file on the web (a secret Gist, say) with one manifest URL per line. Its address is
 * entered once; from then on this box's addons follow the file each time Mirror opens. Addons added by hand are left
 * alone. The address and the links can hold personal keys: they stay on this device and are never logged or shown.
 *
 * Whatever goes wrong, addons that worked stay: a list that can't be read, or holds no links (an error or sign-in
 * page, an emptied file), changes nothing. A file whose only entry is the word "none" removes the list's addons.
 */
object RemoteAddons {
    /** What the last check found. [ok] = the list itself was read. */
    class Result(val ok: Boolean, val text: String, val retry: Boolean = false)

    private lateinit var prefs: SharedPreferences
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var job: Job? = null
    private var lastOpen = 0L

    /** Whether this box follows a list, and how the last check went (never the address). */
    val following = mutableStateOf(false)
    val status = mutableStateOf("")

    /** [preset]: a one-off build's own list. Saved like a pasted one, once, so it outlives an update to a normal build and can be stopped. */
    fun init(ctx: Context, preset: String = im.wills.mirror.BuildConfig.REMOTE_LIST) {
        job?.cancel(); lastOpen = 0
        prefs = ctx.getSharedPreferences("addons", Context.MODE_PRIVATE)
        if (preset.isNotEmpty() && prefs.getInt("preset", 0) != preset.hashCode())
            prefs.edit().putString("remote", preset).putInt("preset", preset.hashCode()).apply()
        following.value = address() != null
        status.value = ""
    }

    private fun address() = prefs.getString("remote", null)

    /** Mirror came to the front: follow the list, trying again while the network wakes up. */
    fun opened() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!following.value || (lastOpen > 0 && now - lastOpen < 15_000)) return
        lastOpen = now
        refresh()
    }

    fun refresh() {
        if (!following.value) return
        job?.cancel()
        job = scope.launch {
            for (wait in listOf(0L, 10_000L, 60_000L)) {
                delay(wait)
                if (!sync().retry) break
            }
        }
    }

    /** Starts following the list at [raw]. Nothing is kept unless it can be read and has links in it. */
    suspend fun follow(raw: String): Result {
        val url = raw.trim().let { if ("://" in it) it else "https://$it" }
        if (url.toHttpUrlOrNull() == null) return Result(false, "That isn't a web address.")
        if (url.substringBefore('?').endsWith("/manifest.json")) return Result(false, "That's an addon's own link. Paste it in the Addons box, or put it in your list.")
        val r = sync(url)
        if (r.ok) withContext(Dispatchers.Main) {
            prefs.edit().putString("remote", url).apply()
            following.value = true
        }
        return r
    }

    /** Stops following. The list's addons go with it; those added by hand stay. */
    fun stop() {
        job?.cancel()
        prefs.edit().remove("remote").apply()
        following.value = false; status.value = ""
        Addons.setRemote(emptyList())
    }

    /** One check. With [newUrl], tries that list instead of the saved one. */
    suspend fun sync(newUrl: String? = null): Result = lock.withLock {
        val url = newUrl ?: address() ?: return Result(false, "")
        val body = candidates(url).firstNotNullOfOrNull { u -> read(u) }
            ?: return report(newUrl, Result(false, "Couldn't read the list. Your addons are unchanged.", retry = true))
        val links = parse(body)
            ?: return report(newUrl, Result(false, "No addon links in the list. Your addons are unchanged."))
        val before = Addons.list.toList()
        // every addon again, so a renamed or changed one is picked up too
        val got = coroutineScope { links.map { l -> async { l to runCatching { Addons.load(l) } } }.awaitAll() }
        kotlinx.coroutines.currentCoroutineContext().let { if (it[Job]?.isActive == false) throw kotlinx.coroutines.CancellationException() }
        val next = ArrayList<Addon>()
        val failed = ArrayList<String>()
        for ((l, r) in got) {
            val a = r.getOrNull() ?: before.firstOrNull { it.url == l } // not answering now: keep it as it was
            if (r.isFailure) failed += l
            if (a != null) next += a
        }
        // a link replaced by one that doesn't answer yet (same site, a new key): keep the old one until it does
        val waiting = failed.filter { l -> before.none { it.url == l } }.mapNotNull { host(it) }
        for (a in before) if (a.remote && a.url !in links && host(a.url) in waiting) next += a
        withContext(Dispatchers.Main) {
            // stopped, or another list chosen, while this one was loading
            if (newUrl == null && address() != url) return@withContext
            Addons.setRemote(next)
        }
        val n = links.size
        report(newUrl, Result(true, when {
            n == 0 -> "The list is empty on purpose."
            failed.isEmpty() -> if (n == 1) "1 addon" else "$n addons"
            else -> "${n - failed.size} of $n addons answered"
        }, retry = failed.isNotEmpty()))
    }

    private suspend fun report(newUrl: String?, r: Result): Result {
        if (newUrl == null || r.ok) withContext(Dispatchers.Main) { status.value = r.text }
        return r
    }

    private fun host(url: String) = url.toHttpUrlOrNull()?.host

    private fun read(url: String): String? = runCatching {
        // GitHub keeps serving the old copy of a Gist for 5 minutes after an edit; an address it hasn't seen gets the new one
        val now = url.toHttpUrlOrNull()!!.let { if (it.host == "gist.githubusercontent.com") it.newBuilder().setQueryParameter("t", "${System.currentTimeMillis()}").build() else it }
        val rq = Request.Builder().url(now).cacheControl(CacheControl.Builder().noCache().noStore().build()).build()
        Tmdb.http.newCall(rq).execute().use { r ->
            if (!r.isSuccessful) return null
            // a list is a few lines: never read more than 256 KB of whatever this is
            r.body.source().let { s -> s.request(256 * 1024L); s.buffer.readUtf8(minOf(s.buffer.size, 256 * 1024L)) }
        }
    }.getOrNull()

    /**
     * Where to read a list from. A Gist can be pasted as its page or as its Raw link; Raw names one revision, which
     * would never change again, so the revision is dropped to always get the newest. If the file was renamed since,
     * the Gist's first file is used.
     */
    internal fun candidates(raw: String): List<String> {
        val u = raw.toHttpUrlOrNull() ?: return emptyList()
        val p = u.pathSegments.filter { it.isNotEmpty() }
        val hex = Regex("[0-9a-f]{20,}")
        if (u.host == "gist.github.com" || u.host == "gist.githubusercontent.com") {
            val at = p.indexOfFirst { hex.matches(it) }
            if (at < 0) return listOf(raw)
            val base = "https://gist.githubusercontent.com/" + p.take(at + 1).joinToString("/") + "/raw"
            var rest = p.drop(at + 1)
            if (rest.firstOrNull() != "raw") return listOf(base)
            rest = rest.drop(1)
            if (rest.firstOrNull()?.let { Regex("[0-9a-f]{40}").matches(it) } == true) rest = rest.drop(1)
            val file = rest.joinToString("/") { android.net.Uri.encode(it) }
            return if (file.isEmpty()) listOf(base) else listOf("$base/$file", base)
        }
        return listOf(raw)
    }

    /**
     * The manifest links in a list, in order. Forgiving: blank lines, # comments, names before a link, quotes, commas
     * and several on one line are all fine. Null when there are none (so nothing changes); empty for the word "none".
     */
    internal fun parse(text: String): List<String>? {
        val t = text.removePrefix("\uFEFF").trim()
        if (t.startsWith("<")) return null // a web page (sign-in, error), not a list
        val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.singleOrNull()?.equals("none", ignoreCase = true) == true) return emptyList()
        val link = Regex("(?:https?|stremio)://[^\\s\"'<>]+|[^\\s\"'<>:/]+\\.[^\\s\"'<>:/]+(?::\\d+)?/(?:[^\\s\"'<>]*/)?manifest\\.json", RegexOption.IGNORE_CASE)
        return lines.map { it.replace(Regex("manifest\\.json(?=(?:https?|stremio)://)"), "manifest.json ") }
            .flatMap { l -> link.findAll(l).map { it.value.trimEnd(',', ';', ')', ']', '.') } }
            .map { Addons.normalize(it) }.filter { it.toHttpUrlOrNull() != null }.distinct().ifEmpty { null }
    }
}
