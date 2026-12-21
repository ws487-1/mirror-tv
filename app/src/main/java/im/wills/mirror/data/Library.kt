package im.wills.mirror.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject

/** Saved titles, recent searches and settings (the web app's library.js and settings.js, in SharedPreferences). */
object Library {
    private lateinit var prefs: SharedPreferences

    /** Saved titles, newest first. Observable from Compose. */
    val saved = mutableStateListOf<Item>()
    /** Recent searches, newest first (up to 8). */
    val recent = mutableStateListOf<String>()

    // The focus outline is standard from round 8 (no setting). Other settings live in Settings.
    val outline = mutableStateOf(true)
    val name = mutableStateOf("Will")

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("mirror", Context.MODE_PRIVATE)
        saved.clear()
        try {
            JSONArray(prefs.getString("saved", "[]")).forEachObj { saved += fromJson(it) }
        } catch (_: Exception) {
        }
        recent.clear()
        try { val a = JSONArray(prefs.getString("recent", "[]")); for (i in 0 until a.length()) recent += a.optString(i) } catch (_: Exception) {}
        name.value = prefs.getString("name", "Will") ?: "Will"
        progress.value++
    }

    /** Bumped whenever watch progress changes, so pages showing "Resume" refresh. */
    val progress = androidx.compose.runtime.mutableIntStateOf(0)

    /** A series' last-played episode: season, episode and what's needed to open its sources again. */
    class LastEp(val season: Int, val episode: Int, val name: String, val still: String?, val runtime: Int, val done: Boolean = false)
    fun lastEpisode(show: String): LastEp? = runCatching {
        val o = JSONObject(prefs.getString("lastEp", "{}")!!).optJSONObject(show) ?: return null
        LastEp(o.getInt("s"), o.getInt("e"), o.optString("n"), o.optString("still").ifEmpty { null }, o.optInt("rt"), o.optBoolean("f"))
    }.getOrNull()
    @Synchronized fun saveLastEpisode(show: String, e: LastEp) {
        val o = runCatching { JSONObject(prefs.getString("lastEp", "{}")!!) }.getOrDefault(JSONObject())
        o.remove(show)
        o.put(show, JSONObject().put("s", e.season).put("e", e.episode).put("n", e.name).put("still", e.still ?: "").put("rt", e.runtime).put("f", e.done))
        while (o.length() > 200) o.remove(o.keys().next())
        prefs.edit().putString("lastEp", o.toString()).apply()
        progress.intValue++
    }

    /**
     * Watch history for Home's extension (newest first, 60 titles): the title, its show key (imdb id or title, as
     * progress uses), and when it was last played. Removing one hides it from Continue watching.
     */
    class HistoryEntry(val item: Item, val show: String, val at: Long, val hidden: Boolean)
    fun history(): List<HistoryEntry> = runCatching {
        val a = org.json.JSONArray(prefs.getString("history", "[]")!!)
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o -> HistoryEntry(fromJson(o.getJSONObject("i")), o.getString("k"), o.getLong("t"), o.optBoolean("h")) } }
    }.getOrDefault(emptyList())
    private fun saveHistory(l: List<HistoryEntry>) {
        val a = org.json.JSONArray()
        l.take(60).forEach { a.put(JSONObject().put("i", toJson(it.item)).put("k", it.show).put("t", it.at).put("h", it.hidden)) }
        prefs.edit().putString("history", a.toString()).apply()
        progress.intValue++
    }
    fun touchHistory(it: Item, show: String) {
        saveHistory(listOf(HistoryEntry(it, show, System.currentTimeMillis(), false)) + history().filter { h -> h.item.key != it.key })
    }
    /** Adds titles to history with their own play times (the one-off sample data), keeping what's there; newest first. */
    @Synchronized fun addHistory(l: List<HistoryEntry>) {
        val have = history()
        saveHistory((have + l.filter { n -> have.none { it.item.key == n.item.key } }).sortedByDescending { it.at })
    }
    fun flag(name: String) = prefs.getBoolean(name, false)
    fun setFlag(name: String) = prefs.edit().putBoolean(name, true).apply()
    fun hideFromContinue(key: String) { saveHistory(history().map { if (it.item.key == key) HistoryEntry(it.item, it.show, it.at, true) else it }) }

    /** Settings > Data: forget all watch progress. */
    fun clearWatched() {
        prefs.edit().remove("resume").remove("progress").remove("lastEp").remove("history").apply()
        progress.intValue++
    }

    /** Settings > Data: everything (Library, progress, addons, settings, name), as if freshly installed. */
    fun resetAll(ctx: Context) {
        prefs.edit().clear().apply()
        init(ctx)
        Settings.reload()
    }

    /** The progress key of a movie ([season] 0) or an episode. */
    fun progressKey(id: String, season: Int, episode: Int) = if (season > 0) "$id:$season:$episode" else id

    /**
     * Watch progress per movie or episode (the last 400): where it stopped, its length, seconds really played, when,
     * and whether it's finished (see WatchRules). Only started titles are kept.
     */
    class Progress(val pos: Int, val dur: Int, val played: Int, val at: Long, val done: Boolean)

    fun progressOf(key: String): Progress? = runCatching {
        val o = JSONObject(prefs.getString("progress", "{}")!!).optJSONObject(key) ?: return@runCatching null
        Progress(o.optInt("p"), o.optInt("d"), o.optInt("w"), o.optLong("t"), o.optBoolean("f"))
    }.getOrNull()

    @Synchronized fun saveProgress(key: String, p: Progress) {
        val o = runCatching { JSONObject(prefs.getString("progress", "{}")!!) }.getOrDefault(JSONObject())
        o.remove(key)
        o.put(key, JSONObject().put("p", p.pos).put("d", p.dur).put("w", p.played).put("t", p.at).put("f", p.done))
        while (o.length() > 400) o.remove(o.keys().next())
        prefs.edit().putString("progress", o.toString()).apply()
        progress.intValue++
    }

    /**
     * The stream last played for a movie or episode (Settings > Resume with the last stream). Kept on this box only,
     * like the addons themselves; never logged or sent anywhere. Up to 200, oldest dropped.
     */
    fun saveLastStream(key: String, s: Stream) {
        val url = s.url ?: return
        val o = runCatching { JSONObject(prefs.getString("lastStreams", "{}")!!) }.getOrDefault(JSONObject())
        o.remove(key)
        val h = JSONObject(); s.headers.forEach { (k, v) -> h.put(k, v) }
        o.put(key, JSONObject().put("a", s.addon).put("n", s.name).put("t", s.title).put("u", url).put("h", h).put("s", s.size ?: -1L).put("at", System.currentTimeMillis()))
        while (o.length() > 200) o.remove(o.keys().next())
        prefs.edit().putString("lastStreams", o.toString()).apply()
    }
    /** The last stream for this key, if it was played within [maxAgeMs]. */
    fun lastStream(key: String, maxAgeMs: Long): Stream? = runCatching {
        val x = JSONObject(prefs.getString("lastStreams", "{}")!!).optJSONObject(key) ?: return null
        if (System.currentTimeMillis() - x.optLong("at") > maxAgeMs) return null
        val h = x.optJSONObject("h"); val hm = HashMap<String, String>()
        h?.keys()?.forEach { k -> hm[k] = h.optString(k) }
        Stream(x.optString("a"), x.optString("n"), x.optString("t"), x.optString("u"), null, hm, x.optLong("s", -1L).takeIf { it > 0 })
    }.getOrNull()
    fun forgetLastStream(key: String) {
        val o = runCatching { JSONObject(prefs.getString("lastStreams", "{}")!!) }.getOrDefault(JSONObject())
        if (o.remove(key) != null) prefs.edit().putString("lastStreams", o.toString()).apply()
    }

    /** Where to resume, in seconds (0: from the start, or finished). Older builds' resume points are still read. */
    fun resumeAt(key: String): Int {
        progressOf(key)?.let { return if (it.done) 0 else it.pos }
        return runCatching { JSONObject(prefs.getString("resume", "{}")!!).optInt(key, 0) }.getOrDefault(0)
    }

    fun set(ctx: Context, key: String, v: Any) {
        val e = prefs.edit()
        when (key) {
            "name" -> { name.value = v as String; e.putString(key, v) }
        }
        e.apply()
    }

    /** Clear Library (saved titles) and recent searches. */
    fun clearSaved(ctx: Context) {
        saved.clear()
        recent.clear()
        prefs.edit().putString("saved", "[]").putString("recent", "[]").apply()
    }

    fun addRecent(q0: String) {
        val q = q0.trim()
        if (q.isEmpty()) return
        val l = (listOf(q) + recent.filter { !it.equals(q, ignoreCase = true) }).take(8)
        recent.clear(); recent.addAll(l)
        prefs.edit().putString("recent", JSONArray(l).toString()).apply()
    }

    fun isSaved(type: String, id: Int) = saved.any { it.type == type && it.id == id }

    fun toggleSaved(it: Item): Boolean {
        val on = isSaved(it.type, it.id)
        if (on) saved.removeAll { x -> x.type == it.type && x.id == it.id } else saved.add(0, it.copy(genres = it.genres.take(3)))
        val arr = JSONArray()
        saved.forEach { x -> arr.put(toJson(x)) }
        prefs.edit().putString("saved", arr.toString()).apply()
        return !on
    }

    private fun toJson(x: Item) = JSONObject().apply {
        put("id", x.id); put("type", x.type); put("title", x.title); put("year", x.year); put("overview", x.overview)
        put("poster", x.poster ?: JSONObject.NULL); put("backdrop", x.backdrop ?: JSONObject.NULL); put("rating", x.rating)
        put("genres", JSONArray(x.genres))
    }

    private fun fromJson(o: JSONObject) = Item(
        id = o.getInt("id"), type = o.getString("type"), title = o.optString("title"), year = o.optString("year"),
        overview = o.optString("overview"), poster = o.optStr("poster"), backdrop = o.optStr("backdrop"),
        rating = o.optDouble("rating", 0.0), genres = o.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList(),
        genreIds = emptyList(),
    )
}
