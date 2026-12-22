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
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.withPermit
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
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
 * Speed (Will, v42: the lists must whizz by, whatever is still loading). The lists and the page beside them are two
 * separate things, see [ExploreState]: moving through the words only redraws the words ([WordColumn]), never
 * anything else. The page follows once per press, or when a run of fast steps comes to rest; meanwhile the art
 * and background keep changing with the words, straight from memory.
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
/** Steps closer together than this are a run: the page waits for it to end. */
private const val RUN_MS = 250L
/** How long after the last step of a run the page follows. */
private const val REST_MS = 130L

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
 * Where focus is ([gi], [pick], [type]: read only while drawing the words and handling keys, so a step costs one redraw
 * of the words) and which list the rest of the page shows ([shown]).
 */
private class ExploreState(private val scope: kotlinx.coroutines.CoroutineScope) {
    var gi by mutableIntStateOf(ExploreMem.gi); private set
    var pick by mutableIntStateOf(ExploreMem.pick.coerceAtMost(picks(ExploreMem.gi) - 1)); private set
    var type by mutableIntStateOf(ExploreMem.type); private set
    var zone by mutableStateOf("genres") // genres | types | subs | grid
    var fi by mutableIntStateOf(0)
    /** The first sub-genre on screen: the column moves only when focus nears its top or bottom. */
    var subTop by mutableIntStateOf(topFor(pick, 0, picks(gi))); private set

    var shown by mutableStateOf(Spot(gi, pick, type)); private set
    /** A run of fast steps: [LiveArt] draws the art under focus over the page's own. */
    var run by mutableStateOf(false); private set
    /** The info and the grid: they fade out for a run, and while a list that wasn't ready loads. */
    val content = Animatable(1f)
    private var lastStep = 0L
    /** Which way focus is travelling: what lies ahead is readied first. */
    var dir = 1; private set
    private var job: kotlinx.coroutines.Job? = null

    private val spot get() = Spot(gi, pick, type)

    /** Focus moves to another word; the page follows. */
    fun move(gi: Int = this.gi, pick: Int = this.pick, type: Int = this.type) {
        if (gi !in Genres.all.indices || type !in TYPES.indices || pick !in 0 until picks(gi)) return
        if (gi == this.gi && pick == this.pick && type == this.type) return
        (if (gi != this.gi) gi - this.gi else pick - this.pick).let { if (it != 0) dir = if (it > 0) 1 else -1 }
        subTop = topFor(pick, if (gi == this.gi) subTop else 0, picks(gi))
        this.gi = gi; this.pick = pick; this.type = type
        ExploreMem.gi = gi; ExploreMem.pick = pick; ExploreMem.type = type
        val now = Images.clock()
        val fast = now - lastStep < RUN_MS
        lastStep = now
        job?.cancel()
        job = scope.launch {
            if (fast) {
                run = true
                launch { content.animateTo(0f, tween(80)) }
                delay(REST_MS)
            } else { withFrameNanos { }; withFrameNanos { } } // the word is on screen before the page starts changing
            follow()
        }
    }

    /** The page catches up at once (Right or OK during a run). */
    fun catchUp() {
        if (shown == spot && !run) return
        job?.cancel()
        shown = spot; fi = 0
        job = scope.launch { follow() }
    }

    private suspend fun follow() {
        val s = spot
        val f = ExploreFeeds.of(s.g, s.pick, s.tid)
        // a page that isn't all in memory never shows piece by piece: the old one fades out, the new one comes in whole
        if (f.items.isEmpty() || !Images.postersReady(f.items.take(PER), PW)) content.animateTo(0f, tween(80))
        if (shown != s) { shown = s; fi = 0 }
        if (content.value < 1f) {
            if (f.items.isEmpty()) f.more()
            withTimeoutOrNull(8000) { snapshotFlow { f.items.isNotEmpty() || f.failed || f.done }.first { it } }
            withTimeoutOrNull(700) { Images.warmPostersNow(f.items.take(PER), PW, PH) }
            withFrameNanos { }; withFrameNanos { }
            content.animateTo(1f, tween(140, easing = CssEase))
        }
        if (run) { delay(60); run = false }
    }

    /** Waits while the remote is busy. */
    suspend fun calm() { while (true) { val w = lastStep + 450 - Images.clock(); if (w <= 0) return; delay(w) } }

    companion object {
        fun picks(gi: Int) = Genres.sorts.size + Genres.all[gi].subs.size
        fun topFor(pick: Int, top: Int, picks: Int) =
            (if (pick < top + 2) pick - 2 else if (pick > top + SUBS_SHOWN - 3) pick - SUBS_SHOWN + 3 else top).coerceIn(0, maxOf(0, picks - SUBS_SHOWN))
    }
}

@Composable
fun ExploreScreen(nav: Nav, entry: Entry) {
    val scope = rememberCoroutineScope()
    val st = remember { ExploreState(scope) }
    val art = remember { ArtState() }
    fun snap() = art.snap(ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f)
    fun feed() = st.shown.let { ExploreFeeds.of(it.g, it.pick, it.tid) }

    entry.repeatMs = { if (st.zone == "grid") 90 else 0 }
    entry.putAway = { st.zone = "genres"; st.fi = 0 }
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
                Key.Right -> { st.move(pick = (st.subTop + st.gi).coerceAtMost(ExploreState.picks(st.gi) - 1)); st.zone = "subs" }
                Key.Ok -> st.zone = "subs"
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
                Key.Right, Key.Ok -> { st.catchUp(); if (feed().items.isNotEmpty()) st.zone = "grid" }
                else -> {}
            }
            else -> {
                val f = feed(); val items = f.items; val fi = st.fi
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

/** The picture under focus during a run, drawn straight from memory; the last one stays while the next isn't there. */
private class LiveArt(private val st: ExploreState, private val peek: (String) -> androidx.compose.ui.graphics.ImageBitmap?) {
    private var last: androidx.compose.ui.graphics.ImageBitmap? = null
    fun now(): androidx.compose.ui.graphics.ImageBitmap? {
        if (!st.run) { last = null; return null }
        val s = Spot(st.gi, st.pick, st.type)
        Heads.url(s.g, s.pick, s.tid)?.let(peek)?.let { last = it }
        return last
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.fill(b: androidx.compose.ui.graphics.ImageBitmap, filter: androidx.compose.ui.graphics.ColorFilter? = null) =
    drawImage(b, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()), colorFilter = filter)

@Composable
private fun ExploreBackdrop(st: ExploreState) {
    // the blurred background keeps the last artwork while a list loads: it never drops to black
    val last = remember { arrayOfNulls<String>(1) }
    val url by remember { derivedStateOf {
        val s = st.shown
        val items = ExploreFeeds.of(s.g, s.pick, s.tid).items
        (items.getOrNull(if (st.zone == "grid") st.fi else st.fi / PER * PER)?.backdrop?.let { img(it) } ?: Heads.url(s.g, s.pick, s.tid))?.also { last[0] = it } ?: last[0]
    } }
    val live = remember { LiveArt(st) { Images.peekBlur(it) } }
    BlurBackdrop(url, heavyShade = true, over = Modifier.drawBehind { live.now()?.let { fill(it, blurBgFilter) } })
}

/** The words: everything here only redraws as focus moves. */
@Composable
private fun ExploreLists(nav: Nav, entry: Entry, st: ExploreState) {
    val here by nav.focusOn(entry)
    val genres = remember { Genres.all.map { it.name } }
    val subs = remember { Genres.all.map { g -> Genres.sorts + g.subs.map { it.name } } }
    T("Genres", 40f, weight = 300, modifier = Modifier.offset(72.px, 60.px))
    WordColumn(72f, 240f, { genres }, { st.gi }, { here && st.zone == "genres" })
    // All / Movies / Series: the same look as the lists (outline when focused, a gentle background when chosen)
    Row(Modifier.offset(374.px, 58.px), horizontalArrangement = Arrangement.spacedBy(6.px)) {
        TYPES.forEachIndexed { n, (_, label) ->
            val focused by remember { derivedStateOf { here && st.zone == "types" && n == st.type } }
            val on by remember { derivedStateOf { n == st.type } }
            ListWord(label, on, focused, size = 24f)
        }
    }
    // sorts and sub-genres, level with the genres. The column glides to its place; another genre's starts at its own.
    val top = remember { Animatable(st.subTop.toFloat()) }
    val topOf = remember { intArrayOf(st.gi) }
    LaunchedEffect(Unit) {
        snapshotFlow { st.gi to st.subTop }.collectLatest { (g, t) ->
            if (topOf[0] != g) { top.snapTo(t.toFloat()); topOf[0] = g } else top.animateTo(t.toFloat(), tween(110, easing = RailGlide))
        }
    }
    WordColumn(374f, 296f, { subs[st.gi] }, { st.pick }, { here && st.zone == "subs" }, top = { val a = top.value; if (topOf[0] == st.gi) a else st.subTop.toFloat() })
    val more by remember { derivedStateOf { st.subTop + SUBS_SHOWN < ExploreState.picks(st.gi) } }
    val moreSubs = animateFloatAsState(if (more) 1f else 0f, tween(200, easing = CssEase), label = "subsdn")
    NavChevron(ChevronDir.Down, Modifier.offset((374f + 148f - CHEVRON_BOX / 2).px, (LIST_TOP + SUBS_SHOWN * STEP - 2f).px).graphicsLayer { alpha = moreSubs.value })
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
    (item ?: lastItem)?.let { ArtCard(it, ART, art, hideLogo = nav.logoHeld(entry), radius = 6f, showLogo = false, res = "w780") }
    val live = remember { LiveArt(st) { Images.peekQuick(it) } }
    Box(Modifier.offset(ART.x.px, ART.y.px).size(ART.w.px, ART.h.px).graphicsLayer { shape = RoundedCornerShape(6.spx); clip = true }.drawBehind { live.now()?.let { fill(it) } }.artShade { if (st.run) 1f else 0f })

    Box(Modifier.fillMaxSize().graphicsLayer { alpha = st.content.value }) {
        if (item != null) FocusInfo(item, Settings.logosExplore.value, X0, 72f, ART.x - X0 - 26f, logoW = 440f, logoH = 96f, text = 21f, titleSize = 38f)

        // the grid: 6 x 2, a page at a time, sliding up to the next page as you go down
        if (items.isEmpty()) {
            T(if (feed.failed) "Couldn't load this list" else if (feed.done) "Nothing here" else "", 28f, color = Ink60, modifier = Modifier.offset(X0.px, (GRID_TOP + 40f).px))
        } else {
            val py = key(feed) { animateFloatAsState(page * PAGE_STRIDE, tween(RAIL_MS + 160, easing = RailEase), label = "expg") }
            Box(Modifier.offset((X0 - 16f).px, (GRID_TOP - 16f).px).size((XW + 32f).px, (PAGE_H + 32f).px).graphicsLayer { clip = true }) {
                Box(Modifier.offset(16.px, 16.px).graphicsLayer { translationY = -py.value.spx }) {
                    for (pg in (page - 1)..(if (ahead || grid) page + 1 else page)) {
                        if (pg < 0) continue
                        for (j in 0 until PER) {
                            val n = pg * PER + j
                            val it = items.getOrNull(n) ?: break
                            key(it.key) {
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
 * focused. Focus moving on is one redraw of a few words of text: nothing is composed, measured or laid out, so it keeps
 * up with any remote. Words longer than the column end in "…". [top]: the first word on screen (it may be between two).
 */
@Composable
private fun WordColumn(x: Float, w: Float, words: () -> List<String>, sel: () -> Int, focused: () -> Boolean, top: () -> Float = { 0f }) {
    val face by androidx.compose.ui.platform.LocalFontFamilyResolver.current.resolve(remember { dmSans(400, WORD) }, androidx.compose.ui.text.font.FontWeight(400))
    val paint = remember(face) { android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = face as? android.graphics.Typeface; textSize = WORD.spx
    } }
    val fitted = remember(paint) { HashMap<String, String>() }
    val grey = Ink45.toArgb(); val white = Color.White.toArgb()
    Box(Modifier.offset(x.px, LIST_TOP.px).size(w.px, (SUBS_SHOWN * STEP).px).drawBehind {
        val list = words(); val s = sel(); val foc = focused(); val t = top()
        val h = (STEP - 3f).spx; val r = 6.spx
        val base = h / 2 - (paint.ascent() + paint.descent()) / 2
        for (i in (t.toInt() - 1).coerceAtLeast(0)..(t.toInt() + SUBS_SHOWN + 1).coerceAtMost(list.size - 1)) {
            val at = i - t // its place in the column: whole words only, fading as they pass the ends
            val a = minOf(1f + at, SUBS_SHOWN - at).coerceIn(0f, 1f)
            if (a <= 0f) continue
            val y = (at * STEP).spx
            if (i == s) {
                val at0 = androidx.compose.ui.geometry.Offset(0f, y)
                drawRoundRect(Color.White.copy((if (foc) .06f else .09f) * a), at0, androidx.compose.ui.geometry.Size(size.width, h), androidx.compose.ui.geometry.CornerRadius(r))
                if (foc) { val o = 1.spx; drawRoundRect(OutlineColor.copy(OutlineColor.alpha * a), at0 + androidx.compose.ui.geometry.Offset(o, o), androidx.compose.ui.geometry.Size(size.width - 2 * o, h - 2 * o),
                    androidx.compose.ui.geometry.CornerRadius(r - o), androidx.compose.ui.graphics.drawscope.Stroke(2.spx)) }
            }
            val text = fitted.getOrPut(list[i]) { android.text.TextUtils.ellipsize(list[i], paint, (w - 32f).spx, android.text.TextUtils.TruncateAt.END).toString() }
            paint.color = if (i == s) white else grey
            paint.alpha = (paint.alpha * a).toInt()
            drawContext.canvas.nativeCanvas.drawText(text, 16.spx, y + base, paint)
        }
    })
}
private const val WORD = 26f

/** One of All / Movies / Series, in the look of [WordColumn]. */
@Composable
private fun ListWord(text: String, on: Boolean, focused: Boolean, size: Float) {
    val shape = RoundedCornerShape(6.px)
    Box(Modifier.height((STEP - 3f).px).clip(shape).background(Color.White.copy(if (on && !focused) .09f else if (focused) .06f else 0f))
        .let { if (focused) it.border(2.px, OutlineColor, shape) else it }.padding(horizontal = 16.px), contentAlignment = Alignment.CenterStart) {
        T(text, size, weight = 400, color = if (on || focused) Color.White else Ink45, maxLines = 1)
    }
}
