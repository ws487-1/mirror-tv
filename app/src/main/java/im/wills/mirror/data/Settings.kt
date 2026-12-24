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
    /** "Resume with the last stream": however long ago (hours). */
    const val RESUME_ALWAYS = 10 * 365 * 24
    private lateinit var prefs: SharedPreferences
    private val all = ArrayList<Pref<*>>()
    private fun <T> p(key: String, d: T) = Pref(key, d).also { all += it }

    // Appearance
    val greeting = p("greeting", true)
    /** The side menu's icons stay on the left edge while the menu is away. */
    val menuIcons = p("menuIcons", true)
    /** Seconds each Home artwork stays before the next; 0 = no shuffle (stays on the first). */
    val shuffle = p("shuffle", 15)
    /** Ratings shown beside titles (Settings > Ratings): IMDb on by default, the rest off; all off hides ratings. */
    val imdb = p("imdb", true)
    val ratingTmdb = p("ratingTmdb", false)
    /** Episode overview, air date and ratings beside the episode stills. */
    val epDetails = p("epDetails", false)

    /** Settings > Developer, shown after seven OKs on About > Credits. */
    val devMode = p("devMode2", false)
    /** The Home and menu Mirror had up to v39 (ui/HomeOriginal.kt), instead of the side menu. */
    val originalHome = p("originalHome", false)
    /** Home with the clock and buttons large on its left: the side menu, enlarged (Will, round 25). */
    val sidesSwitched = p("sidesSwitched", false)

    // Playback
    /** "exo" (ExoPlayer; hands over to libVLC when the box can't decode a stream), "vlc", or "external". */
    val player = p("player2", "exo")
    /** The app chosen for External (package name). */
    val externalPkg = p("externalPkg", "")
    val externalName = p("externalName", "")
    /** Play the first source straight away (hold OK on Play or an episode to choose yourself). */
    val autoSource = p("autoSource", false)
    /** OK on a poster plays it (Sources, or the player with autoSource) instead of opening its Details page. */
    val skipDetails = p("skipDetails", false)
    /** Preferred audio language (ISO 639-1) and subtitles ("off" or a language). */
    val audioLang = p("audioLang", "en")
    val subLang = p("subLang", "off")
    /** Clock: true = 24-hour (21:40), false = 12-hour (9:40 pm). */
    val clock24 = p("clock24", true)
    /** Screensaver: minutes without a key before it starts (0 = off), seconds per picture, art, clock, titles. */
    val saverAfter = p("saverAfter", 5)
    /** Download new builds by themselves (checked at launch and every 6 hours); the pop-up then only asks to install. */
    val autoUpdate = p("autoUpdate", false)
    val saverEvery = p("saverEvery", 12)
    val saverArt = p("saverArt", "trending")
    val saverClock = p("saverClock", true)
    val saverTitle = p("saverTitle", true)
    /** Seconds without a picture before trying the next source; 0 = off. */
    val nextAfter = p("nextAfter", 0)
    /** Resume plays the stream you last used for that movie or episode, if it was this recent (hours; 0 = off). */
    val resumeStream = p("resumeStream", RESUME_ALWAYS)
    /** IntroDB intros and recaps: "button" (Skip intro shows), "auto" (skipped by itself), "off". */
    val skipSegments = p("skipSegments", "button")
    val playerClock = p("playerClock", true)
    val subSize = p("subSize", 1)
    /** Subtitles panel: lift from the bottom edge in steps (0-10) and background ("shadow", "box", "none"). */
    val subPos = p("subPos", 0)
    val subBg = p("subBg", "shadow")
    /**
     * Audio output (ffmpeg.AudioOut): "auto" (passthrough when the TV or receiver takes the original, else Dolby
     * Digital 5.1 when it takes that, else PCM), "passthrough", "dd" or "stereo". New key in v37: everyone starts on auto.
     */
    val audioOut = p("audioOutput", "auto")
    /** Audio panel: ms, remembered on this box; negative = sound earlier (soundbars that lag). */
    val audioDelay = p("audioDelay", 0)
    /** Up next: the next episode starts by itself after the countdown in the credits. */
    val autoNextEp = p("autoNextEp", true)

    // Trailers: per place, seconds of rest before the trailer starts (-1 = off, 0 = as soon as it's ready).
    // Off everywhere until you turn them on (Will, v43); a choice made before stays
    val trailerHome = p("trailerHome", -1)
    val trailerExplore = p("trailerExplore", -1)
    val trailerDetails = p("trailerDetails", -1)
    val trailerMore = p("trailerMore", -1)
    /** "on", "quiet" (50%) or "mute". */
    val trailerSound = p("trailerSound", "on")
    /** 2160 (4K where the box can decode it) or 1080. */
    val trailerQuality = p("trailerQuality", 2160)

    // Title logos over artwork, per place (Details falls back to the title as text)
    val logosHome = p("logosHome", true)
    val logosExplore = p("logosExplore", true)
    val logosDetails = p("logosDetails", true)
    val logosSearch = p("logosSearch", true)

    /** Hide explicit titles (see Tmdb.explicit for what counts). */
    val hideExplicit = p("hideExplicit", true)
    /** Hide titles that aren't out yet (Explore's Upcoming list still shows them). */
    val hideUnreleased = p("hideUnreleased", false)
    /** Hide recent films with no digital, disc or TV release yet (cinema-only). */
    val hideNotDigital = p("hideNotDigital", false)
    /** Hide anime: Japanese-language animation (TMDB genre 16 + original language ja). */
    val hideAnime = p("hideAnime", false)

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
