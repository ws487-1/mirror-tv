package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.focused
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withPermit
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.CompositingStrategy
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.snapshotFlow
import im.wills.mirror.data.Endless
import im.wills.mirror.data.GenreDef
import im.wills.mirror.data.Genres
import im.wills.mirror.data.Item
import im.wills.mirror.data.Settings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.Arrangement

/**
 * Explore (round 16: Will's pick, mockup genre-12, with his notes). Genres on the left, then All / Movies / Series over
 * the sorts and sub-genres; the focused title's logo (or name), info and story beside its art top right; a 6 x 2 grid
 * of posters under them that pages downwards and never ends (the next page is loaded and decoded before you reach it).
 * Each sub-genre is one TMDB Discover query (genre + keyword).
 *
 * Speed (Will, v42 and v43: the lists must whizz by, buttery smooth, whatever is still loading). The lists and the page
 * beside them are two separate things, see [ExploreState]: moving through the words only redraws the words ([WordColumn]),
 * gliding ([Glide]), never anything else. The page follows when the words have come to rest. While it isn't there yet,
 * or you're racing past, it's away as a whole with the spinner in its place; it comes back complete.
 */
private object ExploreFeeds {
    private val map = object : LinkedHashMap<String, Endless>(64, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Endless>) = size > 160 // a list is ~40-200 small items; every genre's first list stays warm
    }
    fun key(g: GenreDef, pick: Int, type: String) = "${g.name}:$pick:$type"
    fun of(g: GenreDef, pick: Int, type: String): Endless = synchronized(map) {
        map.getOrPut(key(g, pick, type)) { val defs = Genres.defs(g, pick, type); Endless({ p -> Tmdb.explorePage(defs, p) }) }
    }
    fun peek(g: GenreDef, pick: Int, type: String): Endless? = synchronized(map) { map[key(g, pick, type)] }
}

/**
 * The artwork each list opens on. One small request per list instead of the whole list and its content checks, so every
 * genre and every sub-genre around you can have its art in memory before you get there.
 */
private object Heads {
    private val art = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val gate = kotlinx.coroutines.sync.Semaphore(3)
    fun url(g: GenreDef, pick: Int, type: String): String? =
        img(ExploreFeeds.peek(g, pick, type)?.items?.firstOrNull()?.backdrop ?: art[ExploreFeeds.key(g, pick, type)])
    suspend fun warm(g: GenreDef, pick: Int, type: String) = gate.withPermit {
        val u = url(g, pick, type) ?: runCatching { Tmdb.exploreHead(Genres.defs(g, pick, type)) }.getOrNull()?.backdrop?.let {
            art[ExploreFeeds.key(g, pick, type)] = it; img(it)
        }
        if (u != null && (Images.peekQuick(u) == null || Images.peekBlur(u) == null)) runCatching { Images.quick(u) }
    }
}

private object ExploreMem {
    var gi = 0; var pick = 0; var type = 0
}

private val TYPES = listOf("all" to "All", "movie" to "Movies", "tv" to "Series")
private fun typeId(g: GenreDef, type: Int) = TYPES[type].first.let { if (!g.hasTv) "movie" else if (g.movie == null) "tv" else it }

private const val X0 = 700f
private const val XW = 1920f - 72f - X0 // 1148
private const val COLS = 6
private const val PER = 12
private val GAP = L_GAP
private val PW = (XW - (COLS - 1) * GAP) / COLS // ≈ 166.6, Library's spacing
private val PH = PW * 1.5f
private const val GRID_TOP = 400f
private val PAGE_H = 2 * PH + GAP
private val PAGE_STRIDE = PAGE_H + 160f
private val ART = Rect(1336f, 72f, 512f, 288f)
private const val LIST_TOP = 125f
private const val STEP = 45f
/** Words of the sub-genre column on screen at once (as many as there are genres); the rest scroll. */
private const val SUBS_SHOWN = 20
/** Steps closer together than this are a run: the page stays away until it ends. */
private const val RUN_MS = 380L
/** How long the words must have been at rest before the page follows: after one step, and after a run. */
private const val REST_MS = 60L
private const val RUN_REST_MS = 170L

/** The list you'll land on gets ready (while the side menu, or the original Home's, is near Explore). */
fun explorePreload(scope: kotlinx.coroutines.CoroutineScope) {
    val g = Genres.all[ExploreMem.gi]
    val f = ExploreFeeds.of(g, ExploreMem.pick, typeId(g, ExploreMem.type))
    scope.launch {
        if (f.items.isEmpty()) f.more()
        withTimeoutOrNull(4000) { snapshotFlow { f.items.size }.first { it > 0 } }
        f.items.firstOrNull()?.let { Images.warm(it) }
        Images.warmPosters(f.items.take(PER), PW, PH)
    }
}

/** A list: genre, sort or sub-genre, and All / Movies / Series. */
private data class Spot(val gi: Int, val pick: Int, val type: Int) {
    val g get() = Genres.all[gi]
    val tid get() = typeId(g, type)
}

/**
 * The highlight's place in a column of words, as a number that glides: 3.5 is half way from the fourth word to the fifth.
 * One press: a critically damped spring, moving from the very next frame, carrying its speed into the next press. Held: it
 * runs at its own even pace, by the screen's clock instead of the remote's uneven repeats, and stops on the next word.
 */
private class Glide(start: Int, private val scope: kotlinx.coroutines.CoroutineScope,
                    /** Words on screen at once; 0 = the column never scrolls. */
                    private val window: Int, private val count: () -> Int,
                    /** The highlight has run onto another word. */
                    private val onWord: (Int) -> Unit) {
    var pos by mutableFloatStateOf(start.toFloat()); private set
    /** The first word on screen: moves only when the highlight nears the column's top or bottom. */
    var top by mutableFloatStateOf(0f); private set
    private var v = 0f
    private var target = start
    private var dir = 0
    private var heldFor = 0f
    private var lastRepeat = 0L
    private var job: kotlinx.coroutines.Job? = null
    val moving get() = job?.isActive == true
    val held get() = dir != 0

    init { follow(0f) }

    fun snap(i: Int) { job?.cancel(); dir = 0; v = 0f; target = i; pos = i.toFloat(); top = 0f; follow(0f) }
    fun to(i: Int) { if (i == target && dir == 0) return; dir = 0; target = i; run() }
    fun hold(d: Int) {
        lastRepeat = Images.clock()
        if (dir == d) return
        if (dir == 0) heldFor = 0f
        dir = d; run()
    }
    fun release() {
        if (dir == 0) return
        val d = dir; dir = 0
        // on to the next word that leaves room to slow down, never back
        val to = if (d > 0) kotlin.math.ceil(pos + .35f) else kotlin.math.floor(pos - .35f)
        target = to.toInt().coerceIn(0, count() - 1)
        val max = W * abs(target - pos)
        v = v.coerceIn(-max, max)
        onWord(target)
    }

    private fun run() {
        if (moving) return
        job = scope.launch {
            var last = withFrameNanos { it } - 16_000_000L
            while (true) {
                // a late frame moves it no further than two would: slower for an instant instead of a jump
                val dt = withFrameNanos { val d = (it - last) / 1e9f; last = it; d }.coerceIn(0f, .034f)
                if (dir != 0) {
                    if (Images.clock() - lastRepeat > 700) { release(); continue } // the key-up never came
                    heldFor += dt
                    val want = dir * (15f + 11f * (heldFor / 1.2f).coerceAtMost(1f)) // words a second
                    v += (want - v) * (dt * 14f).coerceAtMost(1f)
                    val end = (count() - 1).toFloat()
                    val p = (pos + v * dt).coerceIn(0f, end)
                    pos = p
                    val on = p.roundToInt()
                    if (on != target) { target = on; onWord(on) }
                    if (p == 0f && dir < 0 || p == end && dir > 0) v = 0f
                } else {
                    // the exact critically damped step, so any frame rate gives the same path
                    val x = pos - target; val e = kotlin.math.exp(-W * dt); val k = (v + W * x) * dt
                    val nx = (x + k) * e
                    v = (v - W * k) * e
                    if (abs(nx) < .004f && abs(v) < .1f) { v = 0f; pos = target.toFloat() } else pos = target + nx
                }
                val rest = follow(dt)
                if (dir == 0 && v == 0f && pos == target.toFloat() && rest) break
            }
        }
    }

    /** Scrolls the column just enough to keep two words of room around the highlight; at rest it lines up with whole words. True: it's still. */
    private fun follow(dt: Float): Boolean {
        val max = (count() - window).toFloat()
        if (window == 0 || max <= 0f) { top = 0f; return true }
        val t = top.coerceIn(minOf(pos - window + 3f, max), maxOf(pos - 2f, 0f)).coerceIn(0f, max)
        val whole = t.roundToInt().toFloat()
        top = if (t != top || dir != 0) t else if (abs(whole - t) < .01f) whole else t + (whole - t) * (dt * 18f).coerceAtMost(1f)
        return top == top.roundToInt().toFloat()
    }
    private companion object { const val W = 40f }
}

/**
 * Where focus is ([gi], [pick], [type]: read only while drawing the words and handling keys, so a step costs one redraw
 * of the words) and which list the rest of the page shows ([shown]).
 */
private class ExploreState(private val scope: kotlinx.coroutines.CoroutineScope) {
    var gi by mutableIntStateOf(ExploreMem.gi); private set
    var pick by mutableIntStateOf(ExploreMem.pick.coerceAtMost(picks(ExploreMem.gi) - 1)); private set
    var type by mutableIntStateOf(ExploreMem.type); private set
    var zone by mutableStateOf("genres") // genres | types | subs | grid
    var fi by mutableIntStateOf(0)

    /** The two columns' highlights. */
    val genres = Glide(gi, scope, 0, { Genres.all.size }) { i -> tick(); move(gi = i, pick = 0) }
    val subs = Glide(pick, scope, SUBS_SHOWN, { picks(gi) }) { i -> tick(); move(pick = i) }
    val subTop get() = subs.top.roundToInt()
    /** Whose sub-genres the second column shows, and how visible it is: another genre's fade in once you rest on it. */
    var subsOf by mutableIntStateOf(gi); private set
    val subsAlpha = Animatable(1f)

    var shown by mutableStateOf(Spot(gi, pick, type)); private set
    /** The page's art, info and grid, and whether the spinner stands in for them. */
    val content = Animatable(1f)
    var waiting by mutableStateOf(false); private set
    private var lastStep = 0L
    private var lastTick = 0L
    /** Which way focus is travelling: what lies ahead is readied first. */
    var dir = 1; private set
    private var job: kotlinx.coroutines.Job? = null
    private var subsJob: kotlinx.coroutines.Job? = null

    private val spot get() = Spot(gi, pick, type)
    private val held get() = genres.held || subs.held

    /** The sound of a word going by while an arrow is held (single presses play theirs in MainActivity). */
    private fun tick() { val now = Images.clock(); if (held && now - lastTick >= 45) { lastTick = now; im.wills.mirror.Sound.play() } }

    /** An arrow is held (or let go): its column runs by itself. */
    fun hold(k: Key, down: Boolean): Boolean {
        if (!down) { genres.release(); subs.release(); return true }
        val d = if (k == Key.Down) 1 else if (k == Key.Up) -1 else return false
        val c = when (zone) { "genres" -> genres; "subs" -> subs; else -> return false }
        c.hold(d)
        return true
    }

    /** Focus moves to another word; its highlight glides there and the page follows. */
    fun move(gi: Int = this.gi, pick: Int = this.pick, type: Int = this.type) {
        if (gi !in Genres.all.indices || type !in TYPES.indices || pick !in 0 until picks(gi)) return
        if (gi == this.gi && pick == this.pick && type == this.type) return
        (if (gi != this.gi) gi - this.gi else pick - this.pick).let { if (it != 0) dir = if (it > 0) 1 else -1 }
        val now = Images.clock()
        val fast = held || now - lastStep < RUN_MS
        lastStep = now
        val otherGenre = gi != this.gi
        this.gi = gi; this.pick = pick; this.type = type
        ExploreMem.gi = gi; ExploreMem.pick = pick; ExploreMem.type = type
        if (!genres.held) genres.to(gi)
        if (otherGenre) otherSubs(fast) else if (!subs.held && subsOf == gi) subs.to(pick)
        job?.cancel()
        job = scope.launch {
            val s = spot
            if (fast || !ready(s)) { waiting = true; content.animateTo(0f, tween(90)) }
            still(if (fast) RUN_REST_MS else REST_MS)
            follow(s)
        }
    }

    /** Waits until the words have stopped, and for [ms] after the last press. */
    private suspend fun still(ms: Long) {
        while (true) {
            val w = lastStep + ms - Images.clock()
            if (genres.moving || subs.moving) withFrameNanos { } else if (w > 0) delay(w) else return
        }
    }

    private fun otherSubs(fast: Boolean) {
        subsJob?.cancel()
        subsJob = scope.launch {
            subsAlpha.animateTo(0f, tween(70))
            if (fast) still(90)
            place()
            subsAlpha.animateTo(1f, tween(150, easing = CssEase))
        }
    }
    private fun place() { if (subsOf != gi) { subsOf = gi; subs.snap(pick) } }
    /** The sub-genres are wanted now (Right or OK on a genre). */
    fun showSubs() { subsJob?.cancel(); place(); subsJob = scope.launch { subsAlpha.animateTo(1f, tween(90)) } }

    /** The page catches up at once (Right or OK into the grid). */
    fun catchUp() {
        if (shown == spot && !waiting) return
        job?.cancel()
        waiting = true
        job = scope.launch { follow(spot) }
    }

    private fun first(s: Spot) = ExploreFeeds.of(s.g, s.pick, s.tid).items.take(PER)
    /** All of it is in memory. */
    private fun ready(s: Spot): Boolean { val l = first(s); return l.isNotEmpty() && (l[0].backdrop == null || Images.peekQuick(img(l[0].backdrop)) != null) && Images.postersReady(l, PW) }

    /** Swaps the page over while it's away, and brings it back whole. */
    private suspend fun follow(s: Spot) {
        val f = ExploreFeeds.of(s.g, s.pick, s.tid)
        if (!ready(s)) {
            waiting = true
            content.animateTo(0f, tween(90))
            if (f.items.isEmpty()) f.more()
            withTimeoutOrNull(12_000) { snapshotFlow { f.items.isNotEmpty() || f.failed || f.done }.first { it } }
            val l = first(s)
            // the posters, the art and the first title's logo and line
            l.firstOrNull()?.let { one -> withTimeoutOrNull(6000) { kotlinx.coroutines.coroutineScope {
                launch { Images.warmPostersNow(l, PW, PH) }
                launch { img(one.backdrop)?.let { runCatching { Images.quick(it) } } }
                launch { withTimeoutOrNull(2500) { runCatching { Tmdb.info(one) } } }
                if (Settings.logosExplore.value) launch { withTimeoutOrNull(2500) { runCatching { img(Tmdb.logo(one.type, one.id))?.let { Images.logo(it) } } } }
            } } }
        }
        if (shown != s) {
            if (content.value > 0f) content.animateTo(0f, tween(70))
            shown = s; fi = 0
            withFrameNanos { }; withFrameNanos { } // built, unseen
        }
        waiting = false
        if (content.value < 1f) content.animateTo(1f, tween(170, easing = CssEase))
    }

    /** Waits while the remote is busy. */
    suspend fun calm() { while (true) { val w = lastStep + 450 - Images.clock(); if (held) delay(100) else if (w <= 0) return else delay(w) } }

    companion object { fun picks(gi: Int) = Genres.sorts.size + Genres.all[gi].subs.size }
}

@Composable
fun ExploreScreen(nav: Nav, entry: Entry) {
    val scope = rememberCoroutineScope()
    val st = remember { ExploreState(scope) }
    val art = remember { ArtState() }
    fun snap() = art.snap(ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f)
    fun feed() = st.shown.let { ExploreFeeds.of(it.g, it.pick, it.tid) }

    entry.hold = { k, down -> st.hold(k, down) }
    entry.putAway = { st.hold(Key.Up, false); st.zone = "genres"; st.fi = 0 }
    entry.cardSnap = { snap() }
    entry.quick = { feed().items.getOrNull(st.fi)?.takeIf { st.zone == "grid" }?.let { it ->
        val j = st.fi % PER
        QuickTarget(it, Rect(X0 + (j % COLS) * (PW + GAP), GRID_TOP + (j / COLS) * (PH + GAP), PW, PH).scaled(1.05f), snap())
    } }
    nav.handler(entry.uid) { k ->
        when (st.zone) {
            "genres" -> when (k) {
                Key.Back -> nav.pop()
                Key.Up -> st.move(gi = st.gi - 1, pick = 0)
                Key.Down -> st.move(gi = st.gi + 1, pick = 0)
                // the lists behave like a grid: Right lands on the word level with this one, or the nearest
                Key.Right -> { st.showSubs(); st.move(pick = (st.subTop + st.gi).coerceAtMost(ExploreState.picks(st.gi) - 1)); st.zone = "subs" }
                Key.Ok -> { st.showSubs(); st.zone = "subs" }
                Key.Left -> nav.side.show()
                else -> {}
            }
            "types" -> when (k) {
                Key.Back -> st.zone = "genres"
                Key.Left -> if (st.type > 0) st.move(type = st.type - 1) else st.zone = "genres"
                Key.Right -> st.move(type = st.type + 1)
                Key.Down, Key.Ok -> { st.move(pick = 0); st.zone = "subs" }
                else -> {}
            }
            "subs" -> when (k) {
                Key.Back -> st.zone = "genres"
                Key.Up -> if (st.pick > 0) st.move(pick = st.pick - 1) else st.zone = "types"
                Key.Down -> st.move(pick = st.pick + 1)
                Key.Left -> { val to = (st.pick - st.subTop).coerceAtMost(Genres.all.size - 1); if (to != st.gi) st.move(gi = to, pick = 0); st.zone = "genres" }
                Key.Right, Key.Ok -> { st.catchUp(); st.zone = "grid" }
                else -> {}
            }
            else -> {
                val f = feed(); val items = f.items; val fi = st.fi
                // the page is still on its way: only the way back works
                if (st.waiting || items.isEmpty()) { if (k == Key.Back || k == Key.Left) st.zone = "subs"; return@handler true }
                val page = fi / PER; val inPage = fi % PER; val r = inPage / COLS; val c = inPage % COLS
                when (k) {
                    Key.Back -> st.zone = "subs"
                    Key.Ok -> items.getOrNull(fi)?.let { nav.open(it, snap()) }
                    Key.Left -> if (c > 0) st.fi-- else st.zone = "subs"
                    Key.Right -> if (c < COLS - 1 && fi + 1 < items.size) st.fi++
                    Key.Up -> if (fi >= COLS) st.fi -= COLS // from a page's top row the page above slides back
                    Key.Down -> if (fi + COLS < items.size) st.fi += COLS
                        else if (r == 0 && (page * PER + COLS) < items.size) st.fi = items.size - 1
                        else f.more()
                    else -> {}
                }
            }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        ExploreBackdrop(st)
        // everything but the backdrop makes room for the side menu
        Box(Modifier.fillMaxSize().sidePage(nav)) {
            ExploreLists(nav, entry, st)
            ExplorePage(nav, entry, st, art)
        }
    }
}

@Composable
private fun ExploreBackdrop(st: ExploreState) {
    // the blurred background keeps the last artwork while a list loads: it never drops to black
    val last = remember { arrayOfNulls<String>(1) }
    val url by remember { derivedStateOf {
        val s = st.shown
        val items = ExploreFeeds.of(s.g, s.pick, s.tid).items
        (items.getOrNull(if (st.zone == "grid") st.fi else st.fi / PER * PER)?.backdrop?.let { img(it) } ?: Heads.url(s.g, s.pick, s.tid))?.also { last[0] = it } ?: last[0]
    } }
    BlurBackdrop(url, heavyShade = true)
}

/** The words: everything here only redraws as focus moves. */
@Composable
private fun ExploreLists(nav: Nav, entry: Entry, st: ExploreState) {
    val here by nav.focusOn(entry)
    val genres = remember { Genres.all.map { it.name } }
    val subs = remember { Genres.all.map { g -> Genres.sorts + g.subs.map { it.name } } }
    T("Genres", 40f, weight = 300, modifier = Modifier.offset(72.px, 60.px))
    WordColumn(72f, 240f, { genres }, st.genres, { st.gi }, { here && st.zone == "genres" })
    // All / Movies / Series: the same look as the lists (outline when focused, a gentle background when chosen)
    Row(Modifier.offset(374.px, 58.px), horizontalArrangement = Arrangement.spacedBy(6.px)) {
        TYPES.forEachIndexed { n, (_, label) ->
            val focused by remember { derivedStateOf { here && st.zone == "types" && n == st.type } }
            val on by remember { derivedStateOf { n == st.type } }
            ListWord(label, on, focused, size = 24f)
        }
    }
    // sorts and sub-genres, level with the genres
    WordColumn(374f, 296f, { subs[st.subsOf] }, st.subs, { if (st.subsOf == st.gi) st.pick else -1 }, { here && st.zone == "subs" }, alpha = { st.subsAlpha.value })
    val more by remember { derivedStateOf { st.subTop + SUBS_SHOWN < ExploreState.picks(st.subsOf) } }
    val moreSubs = animateFloatAsState(if (more) 1f else 0f, tween(200, easing = CssEase), label = "subsdn")
    NavChevron(ChevronDir.Down, Modifier.offset((374f + 148f - CHEVRON_BOX / 2).px, (LIST_TOP + SUBS_SHOWN * STEP - 2f).px).graphicsLayer { alpha = moreSubs.value * st.subsAlpha.value })
}

/** The title's art and info, and the grid, for the list the page shows. */
@Composable
private fun ExplorePage(nav: Nav, entry: Entry, st: ExploreState, art: ArtState) {
    val spot = st.shown
    val g = spot.g; val pick = spot.pick; val tid = spot.tid; val type = spot.type
    val feed = ExploreFeeds.of(g, pick, tid)
    val items = feed.items
    val grid by remember { derivedStateOf { st.zone == "grid" } }
    val fi = st.fi
    val page = fi / PER
    val here by nav.focusOn(entry)
    LaunchedEffect(feed) { if (feed.items.isEmpty()) feed.more() }

    // Getting ready (Will, round 16; v42), in the direction you're going, nearest first, and only while the remote rests:
    // 1. the next lists, whole and decoded; 2. the art every other list opens on; 3. the rest of this genre's lists and
    // the other genres', their posters kept on the box's storage. Boxes have 1.5 GB of memory or so: hence the two tiers.
    LaunchedEffect(spot) {
        snapshotFlow { entry in nav.stack || nav.side.peek === entry }.first { it } // not for a page that's only waiting
        delay(200)
        fun ahead(i: Int, from: Int): Float { val o = (i - from) * st.dir; return if (o > 0) o.toFloat() else -o * 2.5f }
        val genres = Genres.all.indices.filter { it != spot.gi }.sortedBy { ahead(it, spot.gi) }.map { Spot(it, 0, type) }
        val subs = (0 until ExploreState.picks(spot.gi)).filter { it != pick }.sortedBy { ahead(it, pick) }.map { Spot(spot.gi, it, type) }
        val inSubs = st.zone != "genres"
        val order = if (inSubs) subs + genres else genres.take(6) + subs + genres.drop(6)
        suspend fun ready(s: Spot, decode: Boolean) {
            st.calm()
            val f = ExploreFeeds.of(s.g, s.pick, s.tid)
            if (f.items.isEmpty()) { f.more(); withTimeoutOrNull(6000) { snapshotFlow { f.items.isNotEmpty() || f.failed || f.done }.first { it } } }
            val first = f.items.take(PER)
            first.firstOrNull()?.let { if (Settings.logosExplore.value) { if (decode) Images.warmLogo(it) else runCatching { Tmdb.logo(it.type, it.id) } }; Tmdb.warmInfo(listOf(it)) }
            if (decode) Images.warmPostersNow(first, PW, PH)
            else Images.stockPosters(first, PW, PH)
            Heads.warm(s.g, s.pick, s.tid)
        }
        suspend fun all(l: List<Spot>, decode: Boolean) = kotlinx.coroutines.coroutineScope {
            val q = java.util.concurrent.ConcurrentLinkedQueue(l)
            repeat(2) { launch { while (true) ready(q.poll() ?: break, decode) } }
        }
        all(order.take(5), decode = true)
        kotlinx.coroutines.coroutineScope { order.forEach { s -> launch { Heads.warm(s.g, s.pick, s.tid) } } }
        all(order.drop(5), decode = false)
    }
    // the grid's next pages: titles two pages ahead, posters one. Not in the way of a list that has just come up.
    var ahead by remember { mutableStateOf(false) }
    LaunchedEffect(feed, page, items.size) {
        if (page == 0 && st.zone != "grid") { ahead = false; delay(250) }
        feed.near(page * PER + PER - 1, 2 * PER)
        ahead = true
        Images.warmPosters(items.drop((page + 1) * PER).take(PER), PW, PH)
        items.drop(page * PER).take(2 * PER).forEach { Images.warmQuick(img(it.backdrop)); if (Settings.logosExplore.value) Images.warmLogo(it) }
        Tmdb.warmInfo(items.drop(page * PER).take(2 * PER))
    }
    // the title told about: the focused poster, or the list's first while you're in the lists
    val item = items.getOrNull(if (grid) fi else page * PER)
    LaunchedEffect(item?.key, grid) { val it = item?.takeIf { grid } ?: return@LaunchedEffect; delay(150); Images.prefetch(it) }

    // the focused title, with a quick fade as it changes; the last one's art stays until a list that's loading is there
    var lastItem by remember { mutableStateOf<Item?>(null) }
    if (item != null && lastItem != item) lastItem = item
    Spinner(st.waiting, Modifier.offset((X0 + XW / 2 - SPINNER / 2).px, (Canvas.H / 2 - SPINNER / 2).px))

    Box(Modifier.fillMaxSize().graphicsLayer { alpha = st.content.value; compositingStrategy = CompositingStrategy.ModulateAlpha }) {
        (item ?: lastItem)?.let { ArtCard(it, ART, art, hideLogo = nav.logoHeld(entry), radius = 6f, showLogo = false, res = "w780") }
        if (item != null) FocusInfo(item, Settings.logosExplore.value, X0, 72f, ART.x - X0 - 26f, logoW = 440f, logoH = 96f, text = 21f, titleSize = 38f)

        // the grid: 6 x 2, a page at a time, sliding up to the next page as you go down
        if (items.isEmpty()) {
            T(if (feed.failed) "Couldn't load this list" else if (feed.done) "Nothing here" else "", 28f, color = Ink60, modifier = Modifier.offset(X0.px, (GRID_TOP + 40f).px))
        } else {
            val py = key(feed) { animateFloatAsState(page * PAGE_STRIDE, tween(RAIL_MS + 160, easing = RailEase), label = "expg") }
            Box(Modifier.offset((X0 - 16f).px, (GRID_TOP - 16f).px).size((XW + 32f).px, (PAGE_H + 32f).px).graphicsLayer { clip = true }) {
                Box(Modifier.offset(16.px, 16.px).stands().graphicsLayer { translationY = -py.value.spx }) {
                    for (pg in (page - 1)..(if (ahead || grid) page + 1 else page)) {
                        if (pg < 0) continue
                        for (j in 0 until PER) {
                            val n = pg * PER + j
                            val it = items.getOrNull(n) ?: break
                            key(n) { // by place, not by title: another list only changes the pictures
                                Box(Modifier.offset(((j % COLS) * (PW + GAP)).px, (pg * PAGE_STRIDE + (j / COLS) * (PH + GAP)).px)) {
                                    Poster(it, PW, PH, lit = here && grid && n == fi, near = abs(pg - page) <= 1, litScale = 1.05f)
                                }
                            }
                        }
                    }
                }
            }
            // more below: a chevron centred under the posters
            val more = (page + 1) * PER < items.size || !feed.done
            val a = animateFloatAsState(if (more) 1f else 0f, tween(200, easing = CssEase), label = "exdn")
            NavChevron(ChevronDir.Down, Modifier.offset((X0 + XW / 2 - CHEVRON_BOX / 2).px, (GRID_TOP + PAGE_H + 26f).px).graphicsLayer { alpha = a.value })
        }
    }
}

/**
 * A column of words drawn as one picture: grey; white on a gentle background when chosen; the grey outline when
 * focused. The highlight and the words follow [at] frame by frame: nothing is composed, measured or laid out, so it keeps
 * up with any remote. Words longer than the column end in "…".
 */
@Composable
private fun WordColumn(x: Float, w: Float, words: () -> List<String>, at: Glide, chosen: () -> Int, focused: () -> Boolean, alpha: () -> Float = { 1f }) {
    val face by androidx.compose.ui.platform.LocalFontFamilyResolver.current.resolve(remember { dmSans(400, WORD) }, androidx.compose.ui.text.font.FontWeight(400))
    val paint = remember(face) { android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = face as? android.graphics.Typeface; textSize = WORD.spx
    } }
    val fitted = remember(paint) { HashMap<String, String>() }
    val on by remember { derivedStateOf { focused() } }
    val focus = animateFloatAsState(if (on) 1f else 0f, tween(130, easing = CssEase), label = "wc")
    // a layer of its own: only this column is drawn again as it moves
    Box(Modifier.offset(x.px, LIST_TOP.px).size(w.px, (SUBS_SHOWN * STEP).px).graphicsLayer { this.alpha = alpha(); compositingStrategy = CompositingStrategy.ModulateAlpha }.drawBehind {
        val list = words(); val p = at.pos; val t = at.top; val f = focus.value
        val h = (STEP - 3f).spx; val r = 6.spx
        // whole pixels: every word moves by the same amount in every frame
        val scroll = (t * STEP).spx.roundToInt().toFloat()
        fun edge(i: Float) = minOf(1f + i - t, SUBS_SHOWN - (i - t)).coerceIn(0f, 1f) // whole words only, fading as they pass the ends
        run {
            val y = (p * STEP).spx - scroll; val a = edge(p)
            val at0 = androidx.compose.ui.geometry.Offset(0f, y)
            drawRoundRect(Color.White.copy((.09f - .03f * f) * a), at0, androidx.compose.ui.geometry.Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(r))
            if (f > 0f) { val o = 1.spx; drawRoundRect(OutlineColor.copy(OutlineColor.alpha * a * f), at0 + androidx.compose.ui.geometry.Offset(o, o), androidx.compose.ui.geometry.Size(size.width - 2 * o, h - 2 * o),
                androidx.compose.ui.geometry.CornerRadius(r - o), androidx.compose.ui.graphics.drawscope.Stroke(2.spx)) }
        }
        val base = h / 2 - (paint.ascent() + paint.descent()) / 2
        for (i in (t.toInt() - 1).coerceAtLeast(0)..(t.toInt() + SUBS_SHOWN + 1).coerceAtMost(list.size - 1)) {
            val a = edge(i.toFloat())
            if (a <= 0f) continue
            val text = fitted.getOrPut(list[i]) { android.text.TextUtils.ellipsize(list[i], paint, (w - 32f).spx, android.text.TextUtils.TruncateAt.END).toString() }
            // whiter the closer the highlight is
            paint.color = androidx.compose.ui.graphics.lerp(Ink45, Color.White, (1f - abs(i - p)).coerceIn(0f, 1f)).toArgb()
            paint.alpha = (paint.alpha * a).toInt()
            drawContext.canvas.nativeCanvas.drawText(text, 16.spx, ((i * STEP).spx - scroll + base).roundToInt().toFloat(), paint)
        }
    }) {
        // the picture has no words for Android to read: a still, empty box over each place says which one is there
        val first by remember { derivedStateOf { at.top.roundToInt() } }
        for (j in 0 until SUBS_SHOWN) Box(Modifier.offset(0.px, (j * STEP).px).size(w.px, (STEP - 3f).px).place {
            val i = first + j
            words().getOrNull(i)?.let { Triple(it, chosen() == i, on) }
        })
    }
}

/** [item] for a place whose word changes: null while it's empty. */
private fun Modifier.place(word: () -> Triple<String, Boolean, Boolean>?) = semantics {
    val (name, chosen, here) = word() ?: return@semantics
    contentDescription = name
    focused = chosen && here
    role = Role.Tab
    selected = chosen
}
private const val WORD = 26f

/** One of All / Movies / Series, in the look of [WordColumn]. */
@Composable
private fun ListWord(text: String, on: Boolean, focused: Boolean, size: Float) {
    val shape = RoundedCornerShape(6.px)
    Box(Modifier.height((STEP - 3f).px).item(text, tab = on) { focused }.clip(shape).background(Color.White.copy(if (on && !focused) .09f else if (focused) .06f else 0f))
        .let { if (focused) it.border(2.px, OutlineColor, shape) else it }.padding(horizontal = 16.px), contentAlignment = Alignment.CenterStart) {
        T(text, size, weight = 400, color = if (on || focused) Color.White else Ink45, maxLines = 1)
    }
}
