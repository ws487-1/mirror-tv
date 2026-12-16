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

    // Settings (defaults as in settings.js).
    val sounds = mutableStateOf(true)
    val volume = mutableStateOf(0.5f)
    val outline = mutableStateOf(false)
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
        sounds.value = prefs.getBoolean("sounds", true)
        volume.value = prefs.getFloat("volume", 0.5f)
        outline.value = prefs.getBoolean("outline", false)
        name.value = prefs.getString("name", "Will") ?: "Will"
        player.value = prefs.getString("player", "auto") ?: "auto"
        subSize.value = prefs.getInt("subSize", 1)
    }

    /** Which player plays streams: "auto" (ExoPlayer, VLC when it can't), "vlc", or "external" (another app). */
    val player = androidx.compose.runtime.mutableStateOf("auto")
    /** Subtitle text size: 0 small, 1 medium, 2 large. */
    val subSize = androidx.compose.runtime.mutableIntStateOf(1)

    /** Where playback stopped, in seconds, per title or episode (the last 200). */
    fun resumeAt(key: String): Int = runCatching { JSONObject(prefs.getString("resume", "{}")!!).optInt(key, 0) }.getOrDefault(0)
    fun saveResume(key: String, sec: Int) {
        val o = runCatching { JSONObject(prefs.getString("resume", "{}")!!) }.getOrDefault(JSONObject())
        o.remove(key)
        if (sec > 0) o.put(key, sec)
        while (o.length() > 200) o.remove(o.keys().next())
        prefs.edit().putString("resume", o.toString()).apply()
    }

    fun set(ctx: Context, key: String, v: Any) {
        val e = prefs.edit()
        when (key) {
            "sounds" -> { sounds.value = v as Boolean; e.putBoolean(key, v) }
            "outline" -> { outline.value = v as Boolean; e.putBoolean(key, v) }
            "volume" -> { volume.value = v as Float; e.putFloat(key, v) }
            "name" -> { name.value = v as String; e.putString(key, v) }
            "player" -> { player.value = v as String; e.putString(key, v) }
            "subSize" -> { subSize.value = v as Int; e.putInt(key, v) }
        }
        e.apply()
    }

    /** Clear Library and recent searches. */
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
