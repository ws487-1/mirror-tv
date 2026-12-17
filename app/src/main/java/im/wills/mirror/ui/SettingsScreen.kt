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
import im.wills.mirror.data.Library
import im.wills.mirror.data.Pref
import im.wills.mirror.data.Settings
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
private val PLAYERS = listOf("exo" to "ExoPlayer", "vlc" to "libVLC", "external" to "External")
private val TRAILER_DELAY = listOf(0 to "Instant") + (1..30).map { it to "$it s" }
private val SOUNDS = listOf("normal" to "Normal", "quiet" to "Quiet", "off" to "Off")
private val SUBS = listOf(0 to "Small", 1 to "Medium", 2 to "Large")

/** A row: a choice (Left/Right or OK steps through [options]) or an action (OK). */
private class SRow(
    val id: String, val label: String, val desc: String = "",
    val value: String = "", val choice: Boolean = false,
    val step: ((Int) -> Unit)? = null, val ok: (() -> Unit)? = null,
)

private fun <T> choice(id: String, label: String, desc: String, pref: Pref<T>, opts: List<Pair<T, String>>, after: (T) -> Unit = {}): SRow {
    val k = opts.indexOfFirst { it.first == pref.value }.coerceAtLeast(0)
    return SRow(id, label, desc, opts[k].second, choice = true, step = { d ->
        val n = opts[((k + d) % opts.size + opts.size) % opts.size].first
        pref.value = n; after(n)
    })
}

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
    val upd = Updater.status.value
    LaunchedEffect(done) { if (done.isNotEmpty()) { delay(2200); done = "" } }
    LaunchedEffect(sec) { cacheMb = Images.cacheMb() }

    fun pickApp() {
        apps = videoApps(ctx); ai = apps!!.indexOfFirst { it.first == Settings.externalPkg.value }.coerceAtLeast(0)
    }
    fun mark(id: String, text: String) { done = "$id|$text" }
    fun doneFor(id: String) = done.takeIf { it.startsWith("$id|") }?.substringAfter("|")

    val sections: List<Pair<String, List<SRow>>> = listOf(
        "Appearance" to listOf(
            choice("greeting", "Greeting", "The welcome message when Mirror opens.", Settings.greeting, ON_OFF),
            choice("logos", "Title logos on artwork", "Logos over the artwork on Home, Explore and Details. Off shows the artwork alone.", Settings.logos, ON_OFF),
            choice("shuffle", "Home artwork changes every", "How long each title stays on Home before the next. Off keeps the first one.", Settings.shuffle, SHUFFLE),
            choice("imdb", "IMDb ratings", "The IMDb score on Details, Explore and Library.", Settings.imdb, ON_OFF),
            choice("epDetails", "Episode details", "Air date, rating and synopsis beside the episode stills.", Settings.epDetails, ON_OFF),
        ),
        "Playback" to buildList {
            add(choice("player", "Player", "ExoPlayer hands over to libVLC by itself when the box can't decode a stream.", Settings.player, PLAYERS) { v ->
                if (v == "external" && Settings.externalPkg.value.isEmpty()) pickApp()
            })
            if (Settings.player.value == "external") add(SRow("app", "External app", "The app sources open in. OK to change.",
                Settings.externalName.value.ifEmpty { "Choose" }, ok = { pickApp() }))
            add(choice("autoSource", "Play the first source", "Skip the source list. Hold OK on Play or an episode to choose yourself.", Settings.autoSource, ON_OFF))
            add(choice("nextAfter", "Try the next source after", "When a source shows nothing for this long, the next one is tried.", Settings.nextAfter, NEXT_AFTER))
            add(choice("playerClock", "Clock in the player", "The time and when the title ends, with the controls.", Settings.playerClock, ON_OFF))
            add(choice("subSize", "Subtitle size", "", Settings.subSize, SUBS))
        },
        "Trailers" to listOf(
            choice("trailersHome", "On Home", "Plays in the artwork while focus rests on a poster.", Settings.trailersHome, ON_OFF),
            choice("trailersExplore", "On Explore", "Plays in the artwork beside the posters.", Settings.trailersExplore, ON_OFF),
            choice("trailersDetails", "On Details", "Plays behind the overview.", Settings.trailersDetails, ON_OFF),
            choice("trailerDelay", "Start after", "How long focus rests on a title before its trailer starts.", Settings.trailerDelay, TRAILER_DELAY),
            choice("trailerMuted", "Sound", "", Settings.trailerMuted, listOf(false to "On", true to "Muted")),
            choice("trailerQuality", "Quality", "4K where the box can play it, otherwise the best it can. 1080p uses less data and memory.", Settings.trailerQuality, listOf(2160 to "4K", 1080 to "1080p")),
        ),
        "Sounds" to listOf(
            choice("sounds", "Navigation sounds", "Normal is full volume, Quiet is half.", Settings.sounds, SOUNDS) { im.wills.mirror.Sound.play(force = it != "off") },
        ),
        "Addons" to listOf(
            SRow("addons", "Manage addons", "Add or remove Stremio addons from your phone or computer.",
                im.wills.mirror.data.Addons.list.size.let { if (it == 0) "None" else "$it installed" }, ok = { nav.push(Screen.Addons) }),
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
                    Library.resetAll(ctx); im.wills.mirror.data.Addons.init(ctx); Images.clearCache()
                    (ctx as? android.app.Activity)?.recreate()
                }
            }),
        ),
        "Profile" to listOf(
            SRow("name", "Your name", "Used in the greeting.", Library.name.value, ok = { draft = Library.name.value; nk = 0; editing = true }),
        ),
        "About" to listOf(
            SRow("update", "Check for updates", "Mirror also checks by itself when it opens.", upd.ifEmpty { Updater.version }, ok = { Updater.check(ctx, manual = true) }),
            SRow("credits", "Credits", "Data and images from TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB. " +
                "Ratings from OMDb. Sounds: Kenney (CC0). Font: DM Sans (OFL). Player: AndroidX Media3 and libVLC (LGPL)."),
        ),
    )
    val rows = sections[sec].second
    if (i >= rows.size) i = rows.size - 1

    fun nameKey(k: String) {
        when (k) {
            "space" -> if (draft.length < 20) draft += " "
            "delete" -> draft = draft.dropLast(1)
            "done" -> { Library.set(ctx, "name", draft.trim().ifEmpty { "Will" }); editing = false }
            else -> if (draft.length < 20) draft += k
        }
    }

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
            Key.Ok -> if (r.choice) r.step?.invoke(1) else r.ok?.invoke()
            else -> {}
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // left: title and sections
        Column(Modifier.offset(96.px, 72.px).width(420.px)) {
            T("Settings", 64f, weight = 200, lineHeight = 1.2f, letterSpacingEm = -.01f)
            Column(Modifier.padding(top = 56.px)) {
                sections.forEachIndexed { n, (name, _) ->
                    val on = n == sec
                    val foc = on && !inRows
                    val c by animateColorAsState(if (foc) Color.White else if (on) Ink80 else Ink45, tween(220, easing = CssEase), label = "sc")
                    val sc by animateFloatAsState(if (foc) 1.06f else 1f, tween(250, easing = Ease), label = "ss")
                    Row(Modifier.height(72.px), verticalAlignment = Alignment.CenterVertically) {
                        // a short bar marks the open section
                        val bar by animateFloatAsState(if (on) 1f else 0f, tween(250, easing = Ease), label = "sb")
                        Box(Modifier.size(3.px, 30.px).graphicsLayer { alpha = bar; scaleY = bar }.clip(RoundedCornerShape(2.px)).background(if (foc) Color.White else Ink45))
                        T(name, 36f, weight = if (on) 400 else 300, colorProducer = { c },
                            modifier = Modifier.padding(start = 22.px).graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
                    }
                }
            }
        }
        // right: the section's settings
        Column(Modifier.offset(640.px, 168.px).width(1184.px)) {
            rows.forEachIndexed { n, r -> SettingRow(r, inRows && n == i, dim = !inRows) }
        }
        if (editing) NameEditor(draft, nk)
        confirm?.let { ConfirmDialog(it, ci) }
        apps?.let { AppPicker(it, ai) }
    }
}

@Composable
private fun SettingRow(r: SRow, on: Boolean, dim: Boolean) {
    val color by animateColorAsState(if (on) Color.White else if (dim) Ink60 else Ink80, tween(200, easing = CssEase), label = "c")
    val bg by animateFloatAsState(if (on) 1f else 0f, tween(220, easing = CssEase), label = "bg")
    Box(Modifier.fillMaxWidth().padding(bottom = 6.px).clip(RoundedCornerShape(8.px)).background(Color.White.copy(.07f * bg))
        .padding(horizontal = 32.px, vertical = 20.px)) {
        if (r.id == "credits") {
            Column {
                T(r.label, 30f, weight = if (on) 400 else 300, colorProducer = { color })
                T(r.desc, 20f, color = Ink45, lineHeight = 1.45f, modifier = Modifier.padding(top = 8.px))
            }
            return@Box
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(r.label, 30f, weight = if (on) 400 else 300, colorProducer = { color })
                if (r.desc.isNotEmpty()) T(r.desc, 20f, color = Ink45, lineHeight = 1.35f, maxLines = 2, modifier = Modifier.padding(top = 6.px).width(760.px))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // a choice shows small arrows either side of its value while focused
                if (r.choice) T("‹", 30f, color = if (on) Ink60 else Color.Transparent, modifier = Modifier.padding(end = 16.px))
                T(r.value, 28f, weight = 400, colorProducer = { color })
                if (r.choice) T("›", 30f, color = if (on) Ink60 else Color.Transparent, modifier = Modifier.padding(start = 16.px))
            }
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
                        modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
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
                T(name, 32f, weight = if (on) 400 else 300, color = if (on) Color.White else Ink60, modifier = Modifier.height(64.px).padding(top = 12.px))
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
                            Box(Modifier.size(80.px, 70.px).graphicsLayer { scaleX = scale; scaleY = scale }, contentAlignment = Alignment.Center) {
                                T(KEY_LABEL[k] ?: k, if (k.length > 1) 24f else 30f, weight = if (on) 500 else 300, color = if (on) Color.White else Ink60)
                            }
                        }
                    }
                }
            }
        }
    }
}

