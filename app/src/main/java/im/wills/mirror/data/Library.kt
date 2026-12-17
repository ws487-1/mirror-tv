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
    class LastEp(val season: Int, val episode: Int, val name: String, val still: String?, val runtime: Int)
    fun lastEpisode(show: String): LastEp? = runCatching {
        val o = JSONObject(prefs.getString("lastEp", "{}")!!).optJSONObject(show) ?: return null
        LastEp(o.getInt("s"), o.getInt("e"), o.optString("n"), o.optString("still").ifEmpty { null }, o.optInt("rt"))
    }.getOrNull()
    fun saveLastEpisode(show: String, e: LastEp) {
        val o = runCatching { JSONObject(prefs.getString("lastEp", "{}")!!) }.getOrDefault(JSONObject())
        o.remove(show)
        o.put(show, JSONObject().put("s", e.season).put("e", e.episode).put("n", e.name).put("still", e.still ?: "").put("rt", e.runtime))
        while (o.length() > 200) o.remove(o.keys().next())
        prefs.edit().putString("lastEp", o.toString()).apply()
        progress.intValue++
    }

    /** Settings > Data: forget all watch progress. */
    fun clearWatched() {
        prefs.edit().remove("resume").remove("lastEp").apply()
        progress.intValue++
    }

    /** Settings > Data: everything (Library, progress, addons, settings, name), as if freshly installed. */
    fun resetAll(ctx: Context) {
        prefs.edit().clear().apply()
        init(ctx)
        Settings.reload()
    }

    /** Where playback stopped, in seconds, per title or episode (the last 200). */
    fun resumeAt(key: String): Int = runCatching { JSONObject(prefs.getString("resume", "{}")!!).optInt(key, 0) }.getOrDefault(0)
    fun saveResume(key: String, sec: Int) {
        val o = runCatching { JSONObject(prefs.getString("resume", "{}")!!) }.getOrDefault(JSONObject())
        o.remove(key)
        if (sec > 0) o.put(key, sec)
        while (o.length() > 400) o.remove(o.keys().next())
        prefs.edit().putString("resume", o.toString()).apply()
        progress.intValue++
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
