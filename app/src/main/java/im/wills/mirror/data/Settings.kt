package im.wills.mirror.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf

/** One saved setting, observable from Compose. Setting [value] saves it. */
class Pref<T>(val key: String, val default: T) {
    private val state: MutableState<T> = mutableStateOf(default)
    var value: T
        get() = state.value
        set(v) { state.value = v; Settings.save(key, v) }
    internal fun load(p: SharedPreferences) {
        @Suppress("UNCHECKED_CAST")
        state.value = when (default) {
            is Boolean -> p.getBoolean(key, default)
            is Int -> p.getInt(key, default)
            is String -> p.getString(key, default) ?: default
            else -> default
        } as T
    }
}

/** Every user setting (Settings screen, round 8). */
object Settings {
    private lateinit var prefs: SharedPreferences
    private val all = ArrayList<Pref<*>>()
    private fun <T> p(key: String, d: T) = Pref(key, d).also { all += it }

    // Appearance
    /** Logos drawn over artwork (Home, Explore, Details, the expand animation). Off: artwork only. */
    val logos = p("logos", true)
    val greeting = p("greeting", true)
    /** Seconds each Home artwork stays before the next; 0 = no shuffle (stays on the first). */
    val shuffle = p("shuffle", 15)
    val imdb = p("imdb", true)
    /** Episode overview, air date and ratings beside the episode stills. */
    val epDetails = p("epDetails", false)

    // Playback
    /** "exo" (ExoPlayer; hands over to libVLC when the box can't decode a stream), "vlc", or "external". */
    val player = p("player2", "exo")
    /** The app chosen for External (package name). */
    val externalPkg = p("externalPkg", "")
    val externalName = p("externalName", "")
    /** Play the first source straight away (hold OK on Play or an episode to choose yourself). */
    val autoSource = p("autoSource", false)
    /** Seconds without a picture before trying the next source; 0 = off. */
    val nextAfter = p("nextAfter", 0)
    val playerClock = p("playerClock", true)
    val subSize = p("subSize", 1)

    // Trailers
    val trailersHome = p("trailersHome", true)
    val trailersExplore = p("trailersExplore", true)
    val trailersDetails = p("trailersDetails", true)
    /** Seconds of rest on a title before its trailer starts; 0 = as soon as it's ready. */
    val trailerDelay = p("trailerDelay", 3)
    val trailerMuted = p("trailerMuted", false)
    /** 2160 (4K where the box can decode it) or 1080. */
    val trailerQuality = p("trailerQuality", 2160)

    // Sounds: "normal" (100%), "quiet" (50%), "off"
    val sounds = p("sounds2", "normal")

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("mirror", Context.MODE_PRIVATE)
        // carry over the earlier sound and player settings
        if (!prefs.contains("sounds2") && prefs.contains("sounds")) prefs.edit().putString("sounds2", if (prefs.getBoolean("sounds", true)) "normal" else "off").apply()
        if (!prefs.contains("player2")) prefs.getString("player", null)?.let { old ->
            prefs.edit().putString("player2", when (old) { "vlc" -> "vlc"; "external" -> "external"; else -> "exo" }).apply()
        }
        all.forEach { it.load(prefs) }
    }

    internal fun save(key: String, v: Any?) {
        val e = prefs.edit()
        when (v) {
            is Boolean -> e.putBoolean(key, v)
            is Int -> e.putInt(key, v)
            is String -> e.putString(key, v)
        }
        e.apply()
    }

    /** After a full reset: everything back to defaults. */
    fun reload() = all.forEach { it.load(prefs) }
}
