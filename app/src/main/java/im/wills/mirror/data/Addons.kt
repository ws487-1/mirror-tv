package im.wills.mirror.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** An installed Stremio-style addon. The URL stays on this device only (it can hold personal keys). */
class Addon(val url: String, val name: String, val types: List<String>, val streams: Boolean, val idPrefixes: List<String>?,
    /** Came from the remote list ([RemoteAddons]), which also takes it away again. */
    val remote: Boolean = false) {
    val base get() = url.removeSuffix("/manifest.json").trimEnd('/')
    fun handles(type: String, id: String) = streams && (types.isEmpty() || type in types) && (idPrefixes == null || idPrefixes.any { id.startsWith(it) })
}

/** One stream an addon offers for a title. Only [url] streams can be played here (no torrents). */
class Stream(
    val addon: String,
    val name: String,
    val title: String,
    val url: String?,
    val infoHash: String?,
    val headers: Map<String, String>,
    /** File size in bytes: the addon's videoSize hint, else read from its text ("4.2 GB"); null when unknown. */
    val size: Long? = null,
) {
    /** "4.2 GB" / "850 MB", or "" when unknown. */
    val sizeText: String get() = size?.let { b -> if (b >= 1_000_000_000L) "%.1f GB".format(b / 1e9) else "${b / 1_000_000} MB" } ?: ""

    val playable get() = url != null && (url.startsWith("http://") || url.startsWith("https://"))
}

/**
 * Stremio addon protocol, the parts Mirror uses: a manifest (name, types, resources, idPrefixes) and
 * {base}/stream/{type}/{id}.json, where id is the IMDb id for movies and imdb:season:episode for series.
 */
object Addons {
    private lateinit var prefs: SharedPreferences
    val list = mutableStateListOf<Addon>()

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("addons", Context.MODE_PRIVATE)
        list.clear()
        try { JSONArray(prefs.getString("list", "[]")).forEachObj { fromJson(it)?.let { a -> list += a } } } catch (_: Exception) {}
    }

    private fun fromJson(o: JSONObject): Addon? {
        val url = o.optStr("url") ?: return null
        val types = o.optJSONArray("types")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val prefixes = o.optJSONArray("idPrefixes")?.let { a -> (0 until a.length()).map { a.optString(it) } }
        return Addon(url, o.optString("name", "Addon"), types, o.optBoolean("streams", true), prefixes, o.optBoolean("remote", false))
    }

    private fun save() {
        val a = JSONArray()
        for (x in list) a.put(JSONObject().put("url", x.url).put("name", x.name).put("types", JSONArray(x.types)).put("streams", x.streams).put("remote", x.remote)
            .put("idPrefixes", x.idPrefixes?.let { JSONArray(it) } ?: JSONObject.NULL))
        prefs.edit().putString("list", a.toString()).apply()
    }

    /** stremio://host/manifest.json -> https://host/manifest.json; a bare base gets /manifest.json. */
    fun normalize(raw: String): String {
        var u = raw.trim()
        if (u.startsWith("stremio://")) u = "https://" + u.removePrefix("stremio://")
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
        if (!u.endsWith("/manifest.json")) u = u.trimEnd('/') + "/manifest.json"
        return u
    }

    private suspend fun fetch(url: String, timeoutMs: Long = 12000, fresh: Boolean = false): JSONObject = withContext(Dispatchers.IO) {
        withTimeout(timeoutMs) {
            val rq = Request.Builder().url(url).apply { if (fresh) cacheControl(okhttp3.CacheControl.FORCE_NETWORK) }.build()
            Tmdb.http.newCall(rq).execute().use { r ->
                if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
                JSONObject(r.body.string())
            }
        }
    }

    /** Reads an addon's manifest without installing it. Throws with a short reason. */
    suspend fun load(url: String): Addon {
        val m = fetch(url)
        val name = m.optStr("name") ?: "Addon"
        val types = m.optJSONArray("types")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        var streams = false
        var prefixes: List<String>? = m.optJSONArray("idPrefixes")?.let { a -> (0 until a.length()).map { a.optString(it) } }
        m.optJSONArray("resources")?.let { res ->
            for (i in 0 until res.length()) {
                val r = res.opt(i)
                if (r is String && r == "stream") streams = true
                if (r is JSONObject && r.optString("name") == "stream") {
                    streams = true
                    r.optJSONArray("idPrefixes")?.let { a -> prefixes = (0 until a.length()).map { a.optString(it) } }
                }
            }
        }
        if (!streams) throw IllegalArgumentException("$name doesn't offer streams")
        return Addon(url, name, types, true, prefixes)
    }

    /** Adds (or refreshes) an addon from its manifest URL. Returns its name, or throws with a short reason. */
    suspend fun add(raw: String): String {
        val a = load(normalize(raw))
        withContext(Dispatchers.Main) {
            val i = list.indexOfFirst { it.url == a.url }
            if (i < 0) list += a else if (!list[i].remote) list[i] = a // one from the remote list stays the list's
            save()
        }
        return a.name
    }

    /** Makes the remote list's addons exactly [next], in its order and ahead of those added by hand (main thread). */
    fun setRemote(next: List<Addon>) {
        val urls = next.map { it.url }.toSet()
        val all = next.map { Addon(it.url, it.name, it.types, it.streams, it.idPrefixes, remote = true) } + list.filter { !it.remote && it.url !in urls }
        fun same(a: Addon, b: Addon) = a.url == b.url && a.name == b.name && a.types == b.types && a.idPrefixes == b.idPrefixes && a.remote == b.remote
        if (all.size == list.size && all.indices.all { same(all[it], list[it]) }) return // nothing new: nothing on screen reloads
        androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { list.clear(); list.addAll(all) }
        save()
    }

    /** Delete all data: every addon and the remote list's address. */
    fun clear() { prefs.edit().clear().apply(); list.clear() }

    fun remove(i: Int) {
        if (i in list.indices) { list.removeAt(i); save() }
    }

    fun streamId(type: String, imdb: String, season: Int, episode: Int) = if (type == "tv") "$imdb:$season:$episode" else imdb

    private val asking = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /**
     * Every playable stream for a title, the one to play first in front: from the addon called [prefer] when it has one.
     * Waits for all addons, but once 8 s have passed the first to have something is enough. Empty: nothing found.
     */
    suspend fun find(type: String, imdb: String, season: Int, episode: Int, prefer: String?): List<Stream> {
        val addons = list.toList()
        val id = streamId(type, imdb, season, episode)
        val asked = addons.map { a -> asking.async { runCatching { streams(a, type, id) }.getOrDefault(emptyList()).filter { it.playable } } }
        val t0 = android.os.SystemClock.uptimeMillis()
        while (asked.any { !it.isCompleted }) {
            if (android.os.SystemClock.uptimeMillis() - t0 > 8000 && asked.any { it.isCompleted && it.await().isNotEmpty() }) break
            kotlinx.coroutines.delay(50)
        }
        val ok = asked.filter { it.isCompleted }.flatMap { it.await() }
        val first = ok.firstOrNull { it.addon == prefer } ?: ok.firstOrNull() ?: return emptyList()
        return listOf(first) + ok.filter { it !== first }
    }

    /** Streams from one addon for a title (Stremio calls series "series"). */
    suspend fun streams(a: Addon, type: String, id: String, fresh: Boolean = false): List<Stream> {
        val st = if (type == "tv") "series" else "movie"
        if (!a.handles(st, id)) return emptyList()
        val o = fetch("${a.base}/stream/$st/$id.json", 20000, fresh)
        val out = ArrayList<Stream>()
        o.optJSONArray("streams")?.forEachObj { s ->
            val hint = s.optJSONObject("behaviorHints")?.optLong("videoSize", 0L)?.takeIf { it > 0 }
            val text = (s.optStr("title") ?: "") + " " + (s.optStr("description") ?: "") + " " + (s.optStr("name") ?: "")
            val m = Regex("(\\d+(?:[.,]\\d+)?)\\s?(TB|GB|MB|GiB|MiB)", RegexOption.IGNORE_CASE).find(text)
            val parsed = m?.let {
                val v = it.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@let null
                val mul = when (it.groupValues[2].uppercase()) { "TB" -> 1e12; "GB", "GIB" -> 1e9; else -> 1e6 }
                (v * mul).toLong()
            }
            val headers = HashMap<String, String>()
            s.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.let { h ->
                for (k in h.keys()) headers[k] = h.optString(k)
            }
            out += Stream(
                addon = a.name,
                name = s.optStr("name") ?: a.name,
                title = s.optStr("title") ?: s.optStr("description") ?: "",
                url = s.optStr("url"),
                infoHash = s.optStr("infoHash"),
                headers = headers,
                size = hint ?: parsed,
            )
        }
        return out
    }
}
