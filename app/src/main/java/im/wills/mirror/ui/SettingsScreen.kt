package im.wills.mirror.ui

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import im.wills.mirror.data.Library
import im.wills.mirror.data.Pref
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import im.wills.mirror.update.Updater
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private val NAME_KEYS = ('a'..'z').map { it.toString() } + listOf("space", "delete", "done")
private val KEY_LABEL = mapOf("space" to "Space", "delete" to "Delete", "done" to "Done")
private const val COLS = 9

private val ON_OFF = listOf(true to "On", false to "Off")
private val SHUFFLE = listOf(0 to "Off") + (5..60 step 5).map { it to "$it s" }
private val NEXT_AFTER = listOf(0 to "Off") + (5..60 step 5).map { it to if (it == 60) "1 min" else "$it s" }
private val RESUME_STREAM = listOf(0 to "Off", 24 to "Within a day", 72 to "Within 3 days", 168 to "Within a week", 720 to "Within a month", Settings.RESUME_ALWAYS to "Always")
private val PLAYERS = listOf("exo" to "ExoPlayer", "vlc" to "libVLC", "external" to "External")
private val TRAILER_START = listOf(-1 to "Off", 0 to "Instant") + (1..30).map { it to "After $it s" }
private val SOUNDS = listOf("normal" to "Normal", "quiet" to "Quiet", "off" to "Off")
private val SUBS = listOf(0 to "Small", 1 to "Medium", 2 to "Large", 3 to "Largest")

/** A row: a choice (Left/Right or OK steps through [options]) or an action (OK). */
private class SRow(
    val id: String, val label: String, val desc: String = "",
    val value: String = "", val choice: Boolean = false,
    val step: ((Int) -> Unit)? = null, val ok: (() -> Unit)? = null,
    /** OK opens this list under the row (a drop-down). */
    val menu: Menu? = null,
)

/** A drop-down: single (pick one, closes) or several on/off switches (stays open until Back). */
private class Menu(val title: String, val items: List<MenuItem>, val multi: Boolean)
private class MenuItem(val label: String, val checked: () -> Boolean, val pick: () -> Unit)

private fun <T> choice(id: String, label: String, desc: String, pref: Pref<T>, opts: List<Pair<T, String>>, after: (T) -> Unit = {}): SRow {
    val k = opts.indexOfFirst { it.first == pref.value }.coerceAtLeast(0)
    return SRow(id, label, desc, opts[k].second, choice = true, step = { d ->
        val n = opts[((k + d) % opts.size + opts.size) % opts.size].first
        pref.value = n; after(n)
    })
}

private val LANGS = listOf("en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "it" to "Italian", "pt" to "Portuguese",
    "nl" to "Dutch", "pl" to "Polish", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese", "hi" to "Hindi", "ar" to "Arabic", "ru" to "Russian", "tr" to "Turkish")

private class Confirm(val title: String, val text: String, val action: String, val run: () -> Unit)

/**
 * Settings (round 8): sections on the left, that section's settings on the right. Up/Down moves, Right (or OK)
 * enters a section, Left/Right changes a choice, OK runs an action, Back returns to the sections, then leaves.
 * Deleting anything asks first.
 */
@Composable
fun SettingsScreen(nav: Nav, entry: Entry) {
    val ctx = LocalContext.current
    var sec by remember { mutableIntStateOf(0) }
    var i by remember { mutableIntStateOf(0) }
    var inRows by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var nk by remember { mutableIntStateOf(0) }
    var done by remember { mutableStateOf("") } // brief "Cleared" / "Deleted" on the row just run
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    var ci by remember { mutableIntStateOf(0) } // 0 = Cancel, 1 = the action
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var ai by remember { mutableIntStateOf(0) }
    var cacheMb by remember { mutableIntStateOf(-1) }
    var menu by remember { mutableStateOf<Menu?>(null) }
    var testing by remember { mutableStateOf(false) }
    var devTaps by remember { mutableIntStateOf(0) }
    var crashLines by remember { mutableStateOf<List<String>?>(null) }
    var times by remember { mutableStateOf<List<String>?>(null) }
    val scope = rememberCoroutineScope()
    var mi by remember { mutableIntStateOf(0) }
    // Android's own app picker for External (lists the apps that can really play a video link); its choice is kept
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        val cn = r.data?.component
        if (r.resultCode == android.app.Activity.RESULT_OK && cn != null) {
            Settings.externalPkg.value = cn.packageName
            Settings.externalName.value = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(cn.packageName, 0)).toString() }.getOrDefault(cn.packageName)
            Settings.player.value = "external"
        }
    }
    val upd = Updater.status.value
    LaunchedEffect(done) { if (done.isNotEmpty()) { delay(2200); done = "" } }

    fun pickApp() {
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse("https://example.com/trailer.mp4"), "video/*")
        val pick = android.content.Intent(android.content.Intent.ACTION_PICK_ACTIVITY).putExtra(android.content.Intent.EXTRA_INTENT, view)
            .putExtra(android.content.Intent.EXTRA_TITLE, "Open sources with")
        // the system picker where the box has one; otherwise Mirror's own list of the same apps
        if (pick.resolveActivity(ctx.packageManager) != null && runCatching { picker.launch(pick) }.isSuccess) return
        apps = videoApps(ctx); ai = apps!!.indexOfFirst { it.first == Settings.externalPkg.value }.coerceAtLeast(0)
    }
    fun openMenu(m: Menu) { menu = m; mi = m.items.indexOfFirst { it.checked() }.coerceAtLeast(0) }
    fun mark(id: String, text: String) { done = "$id|$text" }
    fun doneFor(id: String) = done.takeIf { it.startsWith("$id|") }?.substringAfter("|")

    val sections: List<Pair<String, List<SRow>>> = listOfNotNull(
        "Appearance" to listOfNotNull(
            choice("greeting", "Greeting", "The welcome message when Mirror opens.", Settings.greeting, ON_OFF),
            if (Settings.originalHome.value) null else choice("menuIcons", "Menu icons", "Small icons on the left edge while the menu is closed. The one for the page you're on is brighter.", Settings.menuIcons, ON_OFF),
            choice("saverAfter", "Screensaver", "Artwork drifting full screen after this long without a key (not while playing).", Settings.saverAfter, listOf(0 to "Off", 2 to "After 2 min", 5 to "After 5 min", 10 to "After 10 min", 15 to "After 15 min", 30 to "After 30 min")),
            choice("saverEvery", "Screensaver pictures change every", "", Settings.saverEvery, listOf(8 to "8 s", 12 to "12 s", 20 to "20 s", 30 to "30 s", 60 to "1 min")),
            choice("saverArt", "Screensaver artwork", "", Settings.saverArt, listOf("trending" to "Trending", "library" to "My Library")),
            choice("saverClock", "Clock on the screensaver", "", Settings.saverClock, ON_OFF),
            choice("saverTitle", "Titles on the screensaver", "", Settings.saverTitle, ON_OFF),
            choice("clock24", "Clock", if (Settings.originalHome.value) "On Home and in the player." else "In the side menu and the player.", Settings.clock24, listOf(true to "24-hour", false to "12-hour")),
            run {
                val on = listOfNotNull("Home".takeIf { Settings.logosHome.value }, "Explore".takeIf { Settings.logosExplore.value }, "Details".takeIf { Settings.logosDetails.value }, "Search".takeIf { Settings.logosSearch.value })
                val m = Menu("Title logos", listOf(
                    MenuItem("Home", { Settings.logosHome.value }) { Settings.logosHome.value = !Settings.logosHome.value },
                    MenuItem("Explore", { Settings.logosExplore.value }) { Settings.logosExplore.value = !Settings.logosExplore.value },
                    MenuItem("Details", { Settings.logosDetails.value }) { Settings.logosDetails.value = !Settings.logosDetails.value },
                    MenuItem("Search", { Settings.logosSearch.value }) { Settings.logosSearch.value = !Settings.logosSearch.value },
                ), multi = true)
                SRow("logos", "Title logos", "Choose where logos show over artwork. Details without a logo shows the title as text.",
                    if (on.isEmpty()) "Off" else if (on.size == 4) "Everywhere" else on.joinToString(", "), menu = m)
            },
            // only the original Home has a slideshow: on this one the art is always the poster you're on
            if (!Settings.originalHome.value) null else choice("shuffle", "Home artwork changes every", "How long each title stays on Home before the next. Off keeps the first one.", Settings.shuffle, SHUFFLE),
            choice("epDetails", "Episode details", "Air date and synopsis beside the episode stills.", Settings.epDetails, ON_OFF),
        ),
        "Ratings" to listOf(
            choice("imdb", "IMDb", "IMDb's score, shown beside titles on Home, Details, Explore, Library and Search.", Settings.imdb, ON_OFF),
            choice("ratingTmdb", "TMDB", "TMDB users' average score.", Settings.ratingTmdb, ON_OFF),
        ),
        "Playback" to buildList {
            add(SRow("player", "Player", "ExoPlayer plays everything it can, with FFmpeg decoding TrueHD and DTS sound. libVLC takes over by itself only for files ExoPlayer can't open.",
                PLAYERS.first { it.first == Settings.player.value }.second.let { if (Settings.player.value == "external" && Settings.externalName.value.isNotEmpty()) "$it · ${Settings.externalName.value}" else it },
                menu = Menu("Player", PLAYERS.map { (id, name) ->
                    MenuItem(name, { Settings.player.value == id }) { if (id == "external") pickApp() else Settings.player.value = id }
                }, multi = false)))
            if (Settings.player.value == "external") add(SRow("app", "External app", "The app sources open in. OK to change.",
                Settings.externalName.value.ifEmpty { "Choose" }, ok = { pickApp() }))
            add(choice("audioLang", "Audio language", "Picked when a source has more than one.", Settings.audioLang, LANGS))
            add(choice("subLang", "Subtitles", "Off, or a language to turn on by itself. Change them while watching too.", Settings.subLang, listOf("off" to "Off") + LANGS))
            add(choice("skipDetails", "Skip the Details page", "OK on a poster plays it. A series plays the episode you're on, or the next one.", Settings.skipDetails, ON_OFF))
            add(choice("autoSource", "Play the first source", "Skip the source list. Hold OK on Play or an episode to choose yourself.", Settings.autoSource, ON_OFF))
            add(choice("resumeStream", "Resume with the last stream", "Continue watching and Resume play the stream you were watching, straight away, if it was this recent. If it no longer plays, Mirror finds sources as usual. Off always goes to the sources. Hold OK on a poster or on Resume to choose yourself.", Settings.resumeStream, RESUME_STREAM))
            add(choice("skipSegments", "Skip intros and recaps", "Uses IntroDB's community timings, where a title has them.", Settings.skipSegments, listOf("button" to "Show a button", "auto" to "Automatically", "off" to "Off")))
            add(choice("nextAfter", "Try the next source after", "When a source shows nothing for this long, the next one is tried.", Settings.nextAfter, NEXT_AFTER))
            add(choice("playerClock", "Clock in the player", "The time and when the title ends, with the controls.", Settings.playerClock, ON_OFF))
            add(choice("subSize", "Subtitle size", "Also in the player's Subtitles panel, with position and background.", Settings.subSize, SUBS))
            add(choice("audioOut", "Audio output", "Automatic sends Dolby, DTS and TrueHD to your TV or receiver as they are when it takes them, otherwise turns surround into Dolby Digital 5.1 (which HDMI ARC and optical carry), otherwise plain sound. Passthrough never re-encodes. Stereo mixes down to two channels. Also in the player's Audio panel.", Settings.audioOut, im.wills.mirror.ffmpeg.AudioOut.entries.map { it.key to it.label }))
            add(choice("autoNextEp", "Up next", "In an episode's credits, the next episode starts after a 10 second countdown.", Settings.autoNextEp, listOf(true to "Plays by itself", false to "Wait for me")))
        },
        "Trailers" to listOf(
            choice("trailerHome", "On Home", "Plays in the artwork while focus rests on a poster.", Settings.trailerHome, TRAILER_START),
            choice("trailerExplore", "On Explore", "Plays in the artwork beside the posters.", Settings.trailerExplore, TRAILER_START),
            choice("trailerDetails", "On Details", "Plays behind the overview. A trailer already playing on Home, Explore or More like this carries on here, growing into the page as it opens.", Settings.trailerDetails, TRAILER_START),
            choice("trailerMore", "In More like this", "Plays in the artwork above the posters.", Settings.trailerMore, TRAILER_START),
            choice("trailerSound", "Sound", "", Settings.trailerSound, listOf("on" to "On", "quiet" to "Quieter", "mute" to "Mute")),
            choice("trailerQuality", "Quality", "4K where the box can play it, otherwise the best it can. 1080p uses less data and memory.", Settings.trailerQuality, listOf(2160 to "4K", 1080 to "1080p")),
        ),
        "Content" to listOf(
            choice("hideExplicit", "Explicit titles", "Hides films known for explicit sex (Nymphomaniac, for example). R-rated films still show.", Settings.hideExplicit, listOf(true to "Hidden", false to "Shown")) { Tmdb.contentChanged() },
            SRow("watchable", "Only titles you can watch", "Hides everything that isn't out to stream yet: unreleased films and series, and films still only in cinemas. The two settings below do each part on its own.",
                if (Settings.hideUnreleased.value && Settings.hideNotDigital.value) "On" else if (Settings.hideUnreleased.value || Settings.hideNotDigital.value) "Partly" else "Off", choice = true, step = {
                    val on = !(Settings.hideUnreleased.value && Settings.hideNotDigital.value)
                    Settings.hideUnreleased.value = on; Settings.hideNotDigital.value = on; Tmdb.contentChanged()
                }),
            choice("hideUnreleased", "Unreleased titles", "Titles that aren't out yet. Explore's Upcoming list always shows them.", Settings.hideUnreleased, listOf(false to "Shown", true to "Hidden")) { Tmdb.contentChanged() },
            choice("hideAnime", "Anime", "Japanese animation in lists, Explore and recommendations. Search always finds it.", Settings.hideAnime, listOf(false to "Shown", true to "Hidden")) { Tmdb.contentChanged() },
            choice("hideNotDigital", "Cinema-only films", "Recent films with no digital, disc or TV release yet, going by TMDB's release dates. Explore's Upcoming list always shows them.", Settings.hideNotDigital, listOf(false to "Shown", true to "Hidden")) { Tmdb.contentChanged() },
        ),
        "Sounds" to listOf(
            choice("sounds", "Navigation sounds", "Normal is full volume, Quiet is half.", Settings.sounds, SOUNDS) { im.wills.mirror.Sound.play(force = it != "off") },
        ),
        "Addons" to listOfNotNull(
            SRow("addons", "Manage addons", "Add or remove Stremio addons, or follow a remote list, from your phone or computer.",
                im.wills.mirror.data.Addons.list.size.let { if (it == 0) "None" else "$it installed" }, ok = { nav.push(Screen.Addons) }),
            if (!im.wills.mirror.data.RemoteAddons.following.value) null else SRow("remote", "Check the remote list now", "This box follows an online list of addons. Mirror also checks it each time it opens.",
                im.wills.mirror.data.RemoteAddons.status.value, ok = { im.wills.mirror.data.RemoteAddons.status.value = "Checking"; im.wills.mirror.data.RemoteAddons.refresh() }),
        ),
        "Data" to listOf(
            SRow("cache", "Clear image cache", "Frees storage. Images download again as you browse.",
                doneFor("cache") ?: if (cacheMb >= 0) "$cacheMb MB" else "", ok = { Images.clearCache(); cacheMb = 0; mark("cache", "Cleared") }),
            SRow("watched", "Delete watch progress", "Forgets where you stopped in every movie and episode.", doneFor("watched") ?: "", ok = {
                confirm = Confirm("Delete watch progress?", "Resume points for every movie and episode will be forgotten.", "Delete") { Library.clearWatched(); mark("watched", "Deleted") }
            }),
            SRow("saved", "Delete Library", "Removes every saved title, and your recent searches.", doneFor("saved") ?: "${Library.saved.size} saved", ok = {
                confirm = Confirm("Delete your Library?", "Every saved title and your recent searches will be removed.", "Delete") { Library.clearSaved(ctx); mark("saved", "Deleted") }
            }),
            SRow("all", "Delete all data", "Library, progress, addons, settings and your name: Mirror as if just installed.", ok = {
                confirm = Confirm("Delete all of Mirror's data?", "Everything is wiped, as if Mirror had just been installed. This can't be undone.", "Delete everything") {
                    Library.resetAll(ctx); im.wills.mirror.data.Addons.clear(); im.wills.mirror.data.RemoteAddons.init(ctx); Images.clearCache()
                    (ctx as? android.app.Activity)?.recreate()
                }
            }),
        ),
        "Profile" to listOf(
            SRow("name", "Your name", "Used in the greeting.", Library.name.value.ifEmpty { "Not set" }, ok = { draft = Library.name.value; nk = 0; editing = true }),
        ),
        "About" to listOf(
            choice("autoUpdate", "Download updates automatically", "Mirror looks for a new build when it opens and every 6 hours, downloads it in the background, then asks before installing.", Settings.autoUpdate, ON_OFF) { if (it == true) Updater.check(ctx, manual = false) },
            SRow("update", "Check for updates", "Mirror also checks by itself when it opens.", upd.ifEmpty { Updater.version }, ok = { Updater.check(ctx, manual = true) }),
            SRow("crashes", "Crash report", "Why Mirror last closed, according to Android (a crash, running out of memory...), and what the player was doing then. Take a photo and send it over.", "", ok = {
                crashLines = runCatching { im.wills.mirror.data.Crashes.report(ctx) }.getOrElse { listOf("Couldn't read the report: ${it.message}") }
            }),
            SRow("trailertest", "Trailer test", "Plays three known trailers in the background and shows each step, to see why trailers fail.", "", ok = {
                testing = true; scope.launch { runCatching { trailerTest(ctx) }.onFailure { im.wills.mirror.data.Trailers.note("test crashed: ${it.message}") } }
            }),
            SRow("times", "Loading times", "Times what Mirror asks TMDB for, on this box and connection: lists, details, posters and artwork.", "", ok = {
                times = listOf("Measuring, about ten seconds."); scope.launch { runCatching { Tmdb.loadTimes { l -> times = times?.plus(l) } }.onFailure { times = times?.plus("Stopped: ${it.message}") } }
            }),
            SRow("credits", "Credits", "Data and images from TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB. " +
                "IMDb ratings via Stremio's Cinemeta. Sounds: Kenney (CC0). Font: DM Sans (OFL). Icons: Lucide (ISC). Player: AndroidX Media3 (Apache 2.0), FFmpeg audio decoders (LGPL 2.1, built by scripts/build-ffmpeg.sh in the public repo) and libVLC (LGPL).", ok = {
                // seven OKs show the Developer section
                if (++devTaps >= 7) { devTaps = 0; Settings.devMode.value = true }
            }),
        ),
        if (!Settings.devMode.value) null else "Developer" to listOfNotNull(
            if (!im.wills.mirror.BuildConfig.SIDES_SWITCHED) null else choice("sidesSwitched", "Sides switched Home", "The clock and buttons stay large on the left of Home. They shrink into the side menu as you move to another page, and grow back on Home.", Settings.sidesSwitched, ON_OFF) { if (it) Settings.originalHome.value = false },
            choice("originalHome", "Original Home", "The Home Mirror had before the side menu, with the clock and menu beside the art. The side menu is off on every page while this is on.", Settings.originalHome, ON_OFF) { if (it) Settings.sidesSwitched.value = false },
            choice("devMode", "Developer settings", "Hides this section. Press OK seven times on About > Credits to bring it back.", Settings.devMode, listOf(true to "Shown", false to "Hidden")) { if (!it) { sec = 0; inRows = false } },
        ),
    )
    val rows = sections[sec.coerceIn(0, sections.size - 1)].second
    if (i >= rows.size) i = rows.size - 1

    fun nameKey(k: String) {
        when (k) {
            "space" -> if (draft.length < 20) draft += " "
            "delete" -> draft = draft.dropLast(1)
            "done" -> { Library.set(ctx, "name", draft.trim().ifEmpty { im.wills.mirror.BuildConfig.DEFAULT_NAME }); editing = false }
            else -> if (draft.length < 20) draft += k
        }
    }

    entry.putAway = { sec = 0; i = 0; inRows = false; editing = false; confirm = null; menu = null; testing = false; crashLines = null; times = null; apps = null; devTaps = 0 }
    val here by nav.focusOn(entry)
    LaunchedEffect(sec, here) { cacheMb = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Images.cacheMb() } }
    nav.handler(entry.uid) { k ->
        if (editing) {
            when (k) {
                Key.Back -> if (draft.isNotEmpty()) draft = draft.dropLast(1) else editing = false
                Key.Left -> nk = maxOf(0, nk - 1)
                Key.Right -> nk = minOf(NAME_KEYS.size - 1, nk + 1)
                Key.Up -> nk = maxOf(0, nk - COLS)
                Key.Down -> nk = minOf(NAME_KEYS.size - 1, nk + COLS)
                Key.Ok -> nameKey(NAME_KEYS[nk])
                else -> {}
            }
            return@handler true
        }
        if (times != null) { if (k == Key.Back || k == Key.Ok) times = null; return@handler true }
        if (testing) { if (k == Key.Back || k == Key.Ok) testing = false; return@handler true }
        if (crashLines != null) { if (k == Key.Back || k == Key.Ok) crashLines = null; return@handler true }
        confirm?.let { c ->
            when (k) {
                Key.Left -> ci = 0
                Key.Right -> ci = 1
                Key.Back -> confirm = null
                Key.Ok -> { confirm = null; if (ci == 1) c.run() }
                else -> {}
            }
            return@handler true
        }
        menu?.let { m ->
            when (k) {
                Key.Up -> mi = (mi - 1).coerceAtLeast(0)
                Key.Down -> mi = (mi + 1).coerceAtMost(m.items.size - 1)
                Key.Back, Key.Left -> menu = null
                Key.Ok -> { m.items[mi].pick(); if (!m.multi) menu = null else menu = Menu(m.title, m.items, true) }
                else -> {}
            }
            return@handler true
        }
        apps?.let { l ->
            when (k) {
                Key.Up -> ai = (ai - 1).coerceAtLeast(0)
                Key.Down -> ai = (ai + 1).coerceAtMost(maxOf(0, l.size - 1))
                Key.Back -> { apps = null; if (Settings.externalPkg.value.isEmpty()) Settings.player.value = "exo" }
                Key.Ok -> {
                    l.getOrNull(ai)?.let { (pkg, name) -> Settings.externalPkg.value = pkg; Settings.externalName.value = name }
                    if (l.isEmpty()) Settings.player.value = "exo"
                    apps = null
                }
                else -> {}
            }
            return@handler true
        }
        if (!inRows) {
            when (k) {
                Key.Up -> { sec = (sec - 1).coerceAtLeast(0); i = 0 }
                Key.Down -> { sec = (sec + 1).coerceAtMost(sections.size - 1); i = 0 }
                Key.Right, Key.Ok -> inRows = true
                Key.Left -> nav.side.show()
                Key.Back -> nav.pop()
                else -> {}
            }
            return@handler true
        }
        val r = rows[i]
        when (k) {
            Key.Back -> inRows = false
            Key.Up -> i = (i - 1).coerceAtLeast(0)
            Key.Down -> i = (i + 1).coerceAtMost(rows.size - 1)
            Key.Left -> if (r.choice) r.step?.invoke(-1) else inRows = false
            Key.Right -> if (r.choice) r.step?.invoke(1)
            Key.Ok -> if (r.menu != null) openMenu(r.menu) else if (r.choice) r.step?.invoke(1) else r.ok?.invoke()
            else -> {}
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // the same blurred artwork as Explore and Search (Home's first title), instead of plain black
        BlurBackdrop(img(Tmdb.peekHome()?.firstOrNull()?.backdrop))
        // everything but the backdrop makes room for the side menu
        Box(Modifier.fillMaxSize().sidePage(nav).outOfSight { editing || confirm != null || testing || crashLines != null || times != null || apps != null }) {
        // left: title and sections
        Column(Modifier.offset(96.px, 72.px).width(420.px)) {
            T("Settings", 64f, weight = 200, lineHeight = 1.2f, letterSpacingEm = -.01f)
            Column(Modifier.padding(top = 56.px)) {
                sections.forEachIndexed { n, (name, _) ->
                    val on = n == sec
                    val foc = here && on && !inRows
                    val c by animateColorAsState(if (foc) Color.White else if (on) Ink80 else Ink60, tween(220, easing = CssEase), label = "sc")
                    val sc by animateFloatAsState(if (foc) 1.06f else 1f, tween(250, easing = Ease), label = "ss")
                    Row(Modifier.height(72.px).item(name, tab = on) { foc }, verticalAlignment = Alignment.CenterVertically) {
                        T(name, 36f, weight = if (on) 400 else 300, colorProducer = { c },
                            modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
                    }
                }
            }
        }
        // right: the section's settings. A quick fade between sections; the list scrolls to keep the focused row
        // (and its open drop-down) on screen.
        val secNow = sec.coerceIn(0, sections.size - 1)
        androidx.compose.animation.Crossfade(secNow, Modifier.offset(640.px, 0.px).size(1184.px, 1080.px).sideFade(nav), tween(180, easing = CssEase), label = "sec") { sn ->
            val srows = sections.getOrNull(sn)?.second ?: emptyList()
            val scroll = androidx.compose.foundation.rememberScrollState()
            val tops = remember(sn) { HashMap<Int, Pair<Int, Int>>() }
            val active = sn == secNow
            LaunchedEffect(i, menu, active, inRows) {
                if (!active) return@LaunchedEffect
                delay(16)
                val (top, h) = tops[if (inRows) i else 0] ?: return@LaunchedEffect
                val view = scroll.viewportSize.takeIf { it > 0 } ?: return@LaunchedEffect
                val pad = 40f.spx.toInt()
                val target = when {
                    !inRows -> 0
                    top - pad < scroll.value -> top - pad
                    top + h + pad > scroll.value + view -> top + h + pad - view
                    else -> scroll.value
                }.coerceIn(0, scroll.maxValue)
                if (target != scroll.value) scroll.animateScrollTo(target, tween(220, easing = CssEase))
            }
            Column(Modifier.fillMaxSize().verticalScroll(scroll, enabled = false).padding(top = 168.px, bottom = 72.px)) {
                srows.forEachIndexed { n, r ->
                    Column(Modifier.onPlaced { c -> tops[n] = (c.positionInParent().y + 168f.spx).toInt() to c.size.height }) {
                        SettingRow(r, active && inRows && n == i && menu == null, dim = !inRows, open = active && menu != null && n == i)
                        val m = if (active && n == i) menu else null
                        var last by remember { mutableStateOf<Menu?>(null) }
                        if (m != null) last = m
                        androidx.compose.animation.AnimatedVisibility(m != null,
                            enter = androidx.compose.animation.fadeIn(tween(160)) + androidx.compose.animation.expandVertically(tween(180, easing = CssEase)),
                            exit = androidx.compose.animation.fadeOut(tween(120)) + androidx.compose.animation.shrinkVertically(tween(160, easing = CssEase))) {
                            last?.let { DropDown(it, mi, open = m != null && here) }
                        }
                    }
                }
            }
        }
        }
        if (editing) NameEditor(draft, nk)
        confirm?.let { ConfirmDialog(it, ci) }
        if (testing) TrailerLog()
        crashLines?.let { CrashLog(it) }
        times?.let { CrashLog(it, "Loading times") }
        apps?.let { AppPicker(it, ai) }
    }
}

@Composable
private fun SettingRow(r: SRow, on: Boolean, dim: Boolean, open: Boolean = false) {
    val color by animateColorAsState(if (on) Color.White else if (dim) Ink60 else Ink80, tween(200, easing = CssEase), label = "c")
    val bg by animateFloatAsState(if (on) 1f else 0f, tween(220, easing = CssEase), label = "bg")
    val switch = if (r.choice && (r.value == "On" || r.value == "Off")) r.value == "On" else null
    Box(Modifier.fillMaxWidth().padding(bottom = 6.px).item(if (switch != null || r.value.isEmpty()) r.label else "${r.label}: ${r.value}", checked = switch) { on }.clip(RoundedCornerShape(8.px)).background(Color.White.copy(.10f * bg))
        .padding(horizontal = 32.px, vertical = 20.px)) {
        if (r.id == "credits") {
            Column {
                T(r.label, 30f, weight = if (on) 400 else 300, colorProducer = { color })
                T(r.desc, 20f, color = Ink60, lineHeight = 1.45f, modifier = Modifier.padding(top = 8.px))
            }
            return@Box
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(r.label, 30f, weight = if (on) 400 else 300, colorProducer = { color })
                if (r.desc.isNotEmpty()) T(r.desc, 20f, color = Ink60, lineHeight = 1.35f, maxLines = 2, modifier = Modifier.padding(top = 6.px).width(760.px))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // a choice shows small arrows either side of its value while focused
                if (r.choice) NavChevron(ChevronDir.Left, Modifier.padding(end = 8.px).graphicsLayer { alpha = if (on) 1f else 0f })
                T(r.value, 28f, weight = 400, colorProducer = { color })
                if (r.choice) NavChevron(ChevronDir.Right, Modifier.padding(start = 8.px).graphicsLayer { alpha = if (on) 1f else 0f })
                // a drop-down shows a small down chevron, turning up while it's open
                if (r.menu != null) {
                    val rot by animateFloatAsState(if (open) 180f else 0f, tween(180, easing = CssEase), label = "dr")
                    NavChevron(ChevronDir.Down, Modifier.padding(start = 10.px).graphicsLayer { rotationZ = rot; alpha = if (on || open) 1f else .6f })
                }
            }
        }
    }
}

/** The open drop-down, right under its row: a tick (single) or On/Off (switches) beside each choice. */
@Composable
private fun DropDown(m: Menu, mi: Int, open: Boolean) {
    Column(Modifier.fillMaxWidth().padding(start = 32.px, bottom = 10.px).clip(RoundedCornerShape(8.px)).background(Color.White.copy(.05f)).padding(vertical = 8.px)) {
        m.items.forEachIndexed { n, it ->
            val on = n == mi
            val c by animateColorAsState(if (on) Color.White else Ink60, tween(180, easing = CssEase), label = "dd")
            Row(Modifier.fillMaxWidth().height(64.px).item(it.label, checked = it.checked()) { on && open }.background(Color.White.copy(if (on) .07f else 0f)).padding(horizontal = 28.px), verticalAlignment = Alignment.CenterVertically) {
                T(it.label, 28f, weight = if (on) 400 else 300, colorProducer = { c }, modifier = Modifier.weight(1f))
                if (m.multi) T(if (it.checked()) "On" else "Off", 24f, weight = 400, colorProducer = { c })
                else if (it.checked()) Box(Modifier.size(10.px).clip(androidx.compose.foundation.shape.CircleShape).background(Color.White))
            }
        }
    }
}

/** The trailer test's log, newest at the bottom, updated as it runs. */
@Composable
private fun TrailerLog() {
    var lines by remember { mutableStateOf(listOf<String>()) }
    LaunchedEffect(Unit) { while (true) { lines = synchronized(im.wills.mirror.data.Trailers.log) { im.wills.mirror.data.Trailers.log.toList() }; delay(300) } }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.92f))) {
        Column(Modifier.padding(start = 96.px, top = 72.px, end = 96.px)) {
            T("Trailer test", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            T("Take a photo of this screen and send it over. Back closes it.", 26f, color = Ink80, modifier = Modifier.padding(top = 10.px, bottom = 24.px))
            lines.takeLast(22).forEach { T(it, 20f, color = Ink80, maxLines = 2, lineHeight = 1.3f, modifier = Modifier.padding(top = 4.px)) }
        }
    }
}

@Composable
private fun CrashLog(lines: List<String>, title: String = "Crash report") {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.94f))) {
        Column(Modifier.padding(start = 96.px, top = 72.px, end = 96.px)) {
            T(title, 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            T("Take a photo of this screen and send it over. Back closes it.", 26f, color = Ink80, modifier = Modifier.padding(top = 10.px, bottom = 24.px))
            lines.take(26).forEach { T(it, 20f, color = Ink80, maxLines = 2, lineHeight = 1.3f, modifier = Modifier.padding(top = 4.px)) }
        }
    }
}

@Composable
private fun ConfirmDialog(c: Confirm, ci: Int) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.82f)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(860.px)) {
            T("Are you sure?", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            T(c.title, 48f, weight = 400, lineHeight = 1.15f, modifier = Modifier.padding(top = 14.px))
            T(c.text, 26f, color = Ink80, lineHeight = 1.45f, modifier = Modifier.padding(top = 16.px))
            Row(Modifier.padding(top = 48.px), horizontalArrangement = Arrangement.spacedBy(56.px)) {
                listOf("Cancel", c.action).forEachIndexed { n, l ->
                    val on = n == ci
                    val sc by animateFloatAsState(if (on) 1.07f else 1f, tween(250, easing = Ease), label = "cb")
                    T(l, 38f, weight = if (on) 400 else 300, color = if (on) Color.White else Ink45,
                        modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) }.item(l) { on })
                }
            }
        }
    }
}

@Composable
private fun AppPicker(l: List<Pair<String, String>>, ai: Int) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.86f)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(860.px)) {
            T("External player", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            T(if (l.isEmpty()) "No video player apps are installed" else "Which app should play sources?", 44f, weight = 400, modifier = Modifier.padding(top = 14.px, bottom = 30.px))
            if (l.isEmpty()) T("Install one (VLC, MX Player, Just Player...) and choose External again.", 24f, color = Ink60)
            val top = (ai - 5).coerceAtLeast(0)
            l.drop(top).take(7).forEachIndexed { n0, (_, name) ->
                val on = n0 + top == ai
                T(name, 32f, weight = if (on) 400 else 300, color = if (on) Color.White else Ink60, modifier = Modifier.height(64.px).item(name) { on }.padding(top = 12.px))
            }
        }
    }
}

@Composable
private fun NameEditor(draft: String, nk: Int) {
    var caret by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(550); caret = !caret } }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.86f)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(820.px)) {
            T("Your name", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            Row(Modifier.padding(top = 18.px, bottom = 40.px).heightIn(min = 64.px), verticalAlignment = Alignment.CenterVertically) {
                T(draft, 52f, weight = 400, maxLines = 1)
                Box(Modifier.padding(start = 6.px).size(2.px, 50.px).background(if (caret) Color.White else Color.Transparent))
            }
            Column(Modifier.padding(top = 10.px), verticalArrangement = Arrangement.spacedBy(10.px)) {
                NAME_KEYS.chunked(COLS).forEachIndexed { r, keys ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.px)) {
                        keys.forEachIndexed { c, k ->
                            val on = r * COLS + c == nk
                            val scale by animateFloatAsState(if (on) 1.18f else 1f, tween(250, easing = Ease), label = "k")
                            Box(Modifier.size(80.px, 70.px).item(KEY_LABEL[k] ?: k) { on }.graphicsLayer { scaleX = scale; scaleY = scale }, contentAlignment = Alignment.Center) {
                                T(KEY_LABEL[k] ?: k, if (k.length > 1) 24f else 30f, weight = if (on) 500 else 300, color = if (on) Color.White else Ink60)
                            }
                        }
                    }
                }
            }
        }
    }
}

