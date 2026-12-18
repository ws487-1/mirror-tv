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
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import im.wills.mirror.data.Item
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import kotlin.math.abs

val EXPLORE_TABS = listOf("all" to "All", "movie" to "Movies", "tv" to "Series")

// Layout (mockup B): tabs, then the section words, then a 4 x 2 poster grid with the focused title's artwork beside
// it (same top and bottom), and year · runtime · rating · IMDb with the overview under the artwork.
private const val GP_W = 180f
private const val GP_H = 270f
private const val GP_GX = 26f
private const val GP_GY = 34f
private const val GRID_X = 96f
private const val GRID_Y = 246f
private const val PER = 8
private const val GRID_H = 2 * GP_H + GP_GY
val GRID_ART = Rect(960f, GRID_Y, 864f, GRID_H)
private const val PAGE_W = 4 * (GP_W + GP_GX) + 120f

/** One section's results for one tab, kept for the session so going back to it is instant. */
private class SecData {
    val items = mutableStateListOf<Item>()
    var pages by mutableIntStateOf(0)
    var total by mutableIntStateOf(20)
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var fi by mutableIntStateOf(0)
}

private object ExploreState {
    val data = mutableStateMapOf<String, SecData>()
    val tab = mutableIntStateOf(0)
    /** The chosen list and genre, by name, so they survive switching between All / Movies / Series. */
    val list = mutableStateOf("Popular")
    val genre = mutableStateOf<String?>(null) // null = All
    fun of(key: String) = data.getOrPut(key) { SecData() }
}

/** The first page of a list ready to show: its posters and first artwork decoded. */
private suspend fun warmFirst(x: SecData) {
    kotlinx.coroutines.withTimeoutOrNull(4000) { snapshotFlow { x.items.isNotEmpty() || x.failed }.first { it } }
    x.items.firstOrNull()?.let { Images.warm(it) }
    Images.warmPosters(x.items.take(PER), GP_W, GP_H)
}

/**
 * Home's menu rests on Explore: the list you'll land on is loaded and its posters decoded, so Explore opens full.
 * Leaving Explore drops every list but the one you were on (they reload quickly from the network cache).
 */
fun explorePreload(scope: kotlinx.coroutines.CoroutineScope) {
    val tabId = EXPLORE_TABS[ExploreState.tab.intValue].first
    val list = listsFor(tabId).firstOrNull { it.name == ExploreState.list.value } ?: listsFor(tabId).first()
    val genre = Tmdb.genresFor(tabId).firstOrNull { it.name == ExploreState.genre.value }
    val x = ExploreState.of("$tabId:${list.name}:${genre?.name ?: ""}")
    scope.launch {
        if (x.items.isEmpty() && !x.loading) runCatching {
            x.loading = true
            val p = Tmdb.explorePage(Tmdb.exploreDefs(list, genre, tabId), 1)
            x.items += p.items; x.pages = 1; x.total = p.totalPages
        }
        x.loading = false
        warmFirst(x)
    }
}

private fun listsFor(tab: String) = Tmdb.exploreLists.filter { it.defs(tab).isNotEmpty() }

// the filter rows: one text size for all three, words packed into pages the width of the screen
private const val WORD_SIZE = 28f
private const val WORD_GAP = 40f
private const val ROW_W = 1728f

/** Each word's page and x within it (greedy packing into rows [ROW_W] wide). */
private fun packWords(widths: List<Float>): List<Pair<Int, Float>> {
    val out = ArrayList<Pair<Int, Float>>()
    var page = 0; var x = 0f
    for (w in widths) {
        if (x > 0f && x + w > ROW_W) { page++; x = 0f }
        out += page to x
        x += w + WORD_GAP
    }
    return out
}

private fun wordWidths(names: List<String>, measured: Map<String, Float>) = names.map { measured[it] ?: (it.length * 14.5f) }

/**
 * Explore: All / Movies / Series (top), the sections and genres in a row under them, and the selected section as
 * pages of 4 x 2 posters with the focused title's artwork. Up/Down moves between the three; Left/Right moves
 * within one. Right past the last poster column turns the page.
 */
@Composable
fun ExploreScreen(nav: Nav, entry: Entry) {
    var tab by ExploreState.tab
    var listName by ExploreState.list
    var genreName by ExploreState.genre
    var zone by remember { mutableStateOf("grid") } // tabs | lists | genres | grid
    val tabId = EXPLORE_TABS[tab].first
    val lists = listsFor(tabId)
    val li = lists.indexOfFirst { it.name == listName }.coerceAtLeast(0)
    val list = lists[li]
    val genres = Tmdb.genresFor(tabId)
    // 0 = All, then the genres
    val gi = genreName?.let { n -> genres.indexOfFirst { it.name == n } + 1 }?.coerceAtLeast(0) ?: 0
    val genre = genres.getOrNull(gi - 1)
    val dataKey = "$tabId:${list.name}:${genre?.name ?: ""}"
    val d = ExploreState.of(dataKey)
    val scope = rememberCoroutineScope()
    val art = remember { ArtState() }
    // measured word widths (canvas px), shared by the rows and by Up/Down's "closest word"
    val measured = remember { mutableStateMapOf<String, Float>() }
    val listNames = lists.map { it.name }
    val genreNames = listOf("All") + genres.map { it.name }
    val listPos = packWords(wordWidths(listNames, measured))
    val genrePos = packWords(wordWidths(genreNames, measured))
    fun centre(pos: List<Pair<Int, Float>>, names: List<String>, i: Int): Float = pos[i].second + (measured[names[i]] ?: (names[i].length * 14.5f)) / 2
    /** The word in the other row nearest to this one on screen (each row shows the page holding its own choice). */
    fun closest(toPos: List<Pair<Int, Float>>, toNames: List<String>, cx: Float, current: Int): Int {
        val pg = toPos[current].first
        return toNames.indices.filter { toPos[it].first == pg }.minByOrNull { abs(centre(toPos, toNames, it) - cx) } ?: current
    }

    fun loadMore(x: SecData, defs: List<im.wills.mirror.data.RowDef>) {
        if (x.loading || x.pages >= x.total) return
        x.loading = true; x.failed = false
        scope.launch {
            try {
                // a page Mirror's filters empty entirely is skipped, up to 4 in a row (Will, round 15: lists never end early)
                val seen = x.items.map { it.key }.toHashSet()
                var empty = 0
                while (x.pages < x.total && empty < 4) {
                    val p = Tmdb.explorePage(defs, x.pages + 1)
                    val fresh = p.items.filter { seen.add(it.key) }
                    x.items += fresh
                    x.pages++; x.total = minOf(p.totalPages, im.wills.mirror.data.Endless.MAX_PAGE)
                    if (fresh.isNotEmpty()) break
                    empty++
                }
            } catch (_: Exception) { x.failed = true }
            x.loading = false
        }
    }
    val defs = Tmdb.exploreDefs(list, genre, tabId)
    // a short wait, so moving through the words only loads the one you stop on
    // Flicking through the words: the lists either side of the one you're on are fetched ahead (titles, the first
    // page of posters and the first artwork), so each one shows at once when you reach it.
    LaunchedEffect(dataKey, zone) {
        delay(120)
        val near = when (zone) {
            "lists" -> listOf(li - 1, li + 1).mapNotNull { lists.getOrNull(it) }.map { "$tabId:${it.name}:${genre?.name ?: ""}" to Tmdb.exploreDefs(it, genre, tabId) }
            "genres" -> listOf(gi - 1, gi + 1).filter { it in 0..genres.size }.map { g -> genres.getOrNull(g - 1) }
                .map { g -> "$tabId:${list.name}:${g?.name ?: ""}" to Tmdb.exploreDefs(list, g, tabId) }
            else -> emptyList()
        }
        for ((k, df) in near) { val x = ExploreState.of(k); if (x.items.isEmpty()) loadMore(x, df); warmFirst(x) }
    }
    LaunchedEffect(dataKey) {
        if (d.items.isEmpty()) { delay(120); loadMore(d, defs) }
    }
    val fi = d.fi.coerceIn(0, maxOf(0, d.items.size - 1))
    val page = fi / PER
    LaunchedEffect(dataKey, page, d.items.size) { if (d.items.isNotEmpty() && d.items.size < (page + 2) * PER) loadMore(d, defs) }
    val item = d.items.getOrNull(fi)
    // The info line (year · runtime · rating · IMDb) is built whole and shown in one piece, for this title and its
    // neighbours ahead of time, so it never assembles bit by bit while you move.
    var info by remember { mutableStateOf<Tmdb.Info?>(null) }
    LaunchedEffect(item?.key) {
        val it = item ?: return@LaunchedEffect
        info = Tmdb.peekInfo(it)
        if (info == null) info = Tmdb.info(it)
        delay(150)
        for (k in intArrayOf(1, -1, 4)) d.items.getOrNull(fi + k)?.let { n -> Images.warm(n) }
        Images.prefetch(it)
    }

    // the info lines of this page and the pages either side, all at once, so none of them ever pops in late
    LaunchedEffect(dataKey, page, d.items.size) {
        // every title on this page and the next: its small art decoded now, so focus can race across them
        d.items.drop(maxOf(0, (page - 1) * PER)).take(3 * PER).forEach { Images.warmQuick(img(it.backdrop)) }
        val from = maxOf(0, (page - 1) * PER); val to = minOf(d.items.size, (page + 2) * PER)
        if (from < to) {
            Tmdb.warmInfo(d.items.subList(page * PER, minOf(d.items.size, (page + 1) * PER)))
            Tmdb.warmInfo(d.items.subList(from, to))
        }
    }

    entry.cardSnap = { art.snap(GRID_ART) }
    // leaving Explore: keep only the list you were on (less held in memory on small boxes)
    val keepKey by androidx.compose.runtime.rememberUpdatedState(dataKey)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { ExploreState.data.keys.retainAll { it == keepKey } } }

    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { if (zone != "grid") zone = "grid" else nav.pop(); return@handler true }
        when (zone) {
            "tabs" -> when (k) {
                Key.Left, Key.Right -> tab = (tab + if (k == Key.Left) -1 else 1).coerceIn(0, EXPLORE_TABS.size - 1)
                Key.Down, Key.Ok -> zone = "lists"
                else -> {}
            }
            "lists" -> when (k) {
                Key.Left -> if (li > 0) listName = listNames[li - 1]
                Key.Right -> if (li < listNames.size - 1) listName = listNames[li + 1]
                Key.Up -> zone = "tabs"
                // down lands on the genre nearest on screen
                Key.Down -> { val n = closest(genrePos, genreNames, centre(listPos, listNames, li), gi); genreName = if (n == 0) null else genreNames[n]; zone = "genres" }
                Key.Ok -> if (d.items.isNotEmpty()) zone = "grid"
                else -> {}
            }
            "genres" -> when (k) {
                Key.Left -> if (gi > 0) genreName = if (gi - 1 == 0) null else genreNames[gi - 1]
                Key.Right -> if (gi < genreNames.size - 1) genreName = genreNames[gi + 1]
                Key.Up -> { listName = listNames[closest(listPos, listNames, centre(genrePos, genreNames, gi), li)]; zone = "lists" }
                // Will (round 15): OK on a genre opens its genre page (sub-genres, Movies / Series / All)
                Key.Ok -> nav.push(Screen.Genre(genreName, tabId))
                Key.Down -> if (d.items.isNotEmpty()) zone = "grid"
                else -> {}
            }
            else -> {
                val inPage = fi % PER
                val r = inPage / 4
                val c = inPage % 4
                when (k) {
                    Key.Left -> if (c > 0) d.fi = fi - 1 else if (page > 0) d.fi = (fi - PER + 3).coerceAtMost(d.items.size - 1)
                    Key.Right -> if (c < 3 && fi + 1 < d.items.size) d.fi = fi + 1 else if ((page + 1) * PER < d.items.size) d.fi = minOf(d.items.size - 1, (page + 1) * PER + r * 4)
                    Key.Up -> if (r > 0) d.fi = fi - 4 else zone = "genres"
                    Key.Down -> if (r == 0 && fi + 4 < d.items.size) d.fi = fi + 4
                    Key.Ok -> item?.let { nav.open(it, art.snap(GRID_ART)) }
                    else -> {}
                }
            }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // the blurred background keeps the last artwork while a new list loads, never dropping to black
        var lastBg by remember { mutableStateOf<String?>(null) }
        item?.backdrop?.let { lastBg = it }
        BlurBackdrop(img(item?.backdrop ?: lastBg))

        // All / Movies / Series
        Row(Modifier.offset(96.px, 58.px)) {
            EXPLORE_TABS.forEachIndexed { n, (_, label) ->
                if (n > 0) Spacer(Modifier.width(WORD_GAP.px))
                val on = n == tab
                val foc = zone == "tabs" && on
                val c by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "t")
                val sc by animateFloatAsState(if (foc) 1.08f else 1f, tween(250, easing = Ease), label = "ts")
                T(label, WORD_SIZE, weight = if (on) 400 else 300, colorProducer = { c }, maxLines = 1,
                    modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
            }
        }

        // lists (Popular, Trending...) on one row, genres (All first) on the row under it; each row is paged like the
        // poster rows: moving past the last word on screen slides the next set in
        // the rows sit a little higher and closer, so a focused poster's outline keeps clear of the genre row
        WordRow(listNames, li, listPos, zone == "lists", 118f, measured)
        WordRow(genreNames, gi, genrePos, zone == "genres", 174f, measured)

        // posters
        // a new section or tab replaces the posters in place; only turning a page slides
        val pageX = remember(dataKey) { androidx.compose.animation.core.Animatable(-page * PAGE_W) }
        LaunchedEffect(dataKey, page) { pageX.animateTo(-page * PAGE_W, tween(RAIL_MS + 120, easing = RailEase)) }
        Box(Modifier.offset((GRID_X - 20).px, (GRID_Y - 20).px).size((4 * GP_W + 3 * GP_GX + 40).px, (GRID_H + 40).px).graphicsLayer { clip = true }) {
            Box(Modifier.offset(20.px, 20.px).graphicsLayer { translationX = pageX.value.spx }) {
                for (pg in (page - 1)..(page + 1)) {
                    if (pg < 0) continue
                    for (j in 0 until PER) {
                        val n = pg * PER + j
                        val it = d.items.getOrNull(n) ?: break
                        val x = pg * PAGE_W + (j % 4) * (GP_W + GP_GX)
                        val y = (j / 4) * (GP_H + GP_GY)
                        key(it.key) { Box(Modifier.offset(x.px, y.px)) { Poster(it, GP_W, GP_H, lit = n == fi && zone == "grid", near = abs(pg - page) <= 1, litScale = 1.05f) } }
                    }
                }
            }
            if (d.items.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (d.failed) T("Couldn't load this section. Check the connection.", 24f, color = Ink60) else Spinner(28f)
            }
        }
        // arrows beside the grid when there is another page that way
        val midY = GRID_Y + GP_H + GP_GY / 2
        PageArrow(GRID_X / 2, midY, left = true, on = zone == "grid" && page > 0)
        PageArrow(GRID_X + 4 * GP_W + 3 * GP_GX + (GRID_ART.x - (GRID_X + 4 * GP_W + 3 * GP_GX)) / 2, midY, left = false,
            on = zone == "grid" && ((page + 1) * PER < d.items.size || d.pages < d.total))

        // the focused title's artwork and details
        if (item != null) {
            var trailerOn by remember { mutableStateOf(false) }
            val trailerActive = zone == "grid" && nav.top === entry
            ArtCard(item, GRID_ART, art, hideLogo = nav.logoHeld(entry), radius = 6f, fadeLogo = trailerOn, logos = im.wills.mirror.data.Settings.logosExplore.value,
                video = { TrailerLayer(item, trailerActive, im.wills.mirror.data.Settings.trailerExplore.value, onPlaying = { trailerOn = it }) })
            Column(Modifier.offset(GRID_ART.x.px, (GRID_ART.y + GRID_ART.h + 28).px).width(GRID_ART.w.px)) {
                androidx.compose.animation.Crossfade(info, Modifier.height(36.px), tween<Float>(200, easing = CssEase), label = "info") { inf ->
                    if (inf != null) Row(Modifier.height(36.px), verticalAlignment = Alignment.CenterVertically) {
                        T(inf.parts.joinToString(" · "), 24f, weight = 400, color = Ink80)
                        inf.ratings?.let { RatingChips(it, lead = 18f) }
                    }
                }
                T(item.overview, 24f, color = Ink80, lineHeight = 1.5f, maxLines = 3, ellipsis = true, modifier = Modifier.padding(top = 12.px))
            }
        }
    }
}

/**
 * One row of filter words. The chosen word is white and the rest grey (the focused row's choice is also slightly
 * larger). Paged: the row shows the page holding the choice and slides to the next page when the choice moves onto
 * it. Soft fades at an end where more words are out of view.
 */
@Composable
private fun WordRow(names: List<String>, sel: Int, pos: List<Pair<Int, Float>>, focused: Boolean, y: Float, measured: MutableMap<String, Float>) {
    val page = pos.getOrNull(sel)?.first ?: 0
    val last = pos.lastOrNull()?.first ?: 0
    val tx by animateFloatAsState(-page * (ROW_W + 96f), tween(RAIL_MS + 60, easing = RailEase), label = "wx")
    val fadeL by animateFloatAsState(if (page > 0) 1f else 0f, tween(250, easing = CssEase), label = "fl")
    val fadeR by animateFloatAsState(if (page < last) 1f else 0f, tween(250, easing = CssEase), label = "fr")
    // the row's box reaches into the side margins so the fades sit outside the words
    Box(Modifier.offset(48.px, y.px).size((ROW_W + 96f).px, 50.px)
        .graphicsLayer { clip = true; compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val f = 48f.spx
            if (fadeL > 0f) drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(0f to Color.Black.copy(alpha = fadeL), 1f to Color.Transparent, startX = 0f, endX = f),
                size = androidx.compose.ui.geometry.Size(f, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
            if (fadeR > 0f) drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = fadeR), startX = size.width - f, endX = size.width),
                topLeft = androidx.compose.ui.geometry.Offset(size.width - f, 0f), size = androidx.compose.ui.geometry.Size(f, size.height), blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
        }) {
        Box(Modifier.graphicsLayer { translationX = tx.spx }) {
            names.forEachIndexed { n, name ->
                val (pg, x) = pos[n]
                if (abs(pg - page) > 1) return@forEachIndexed
                val on = n == sel
                val c by animateColorAsState(if (on) Color.White else Ink45, tween(220, easing = CssEase), label = "w")
                val sc by animateFloatAsState(if (on && focused) 1.08f else 1f, tween(250, easing = Ease), label = "ws")
                T(name, WORD_SIZE, weight = if (on) 400 else 300, colorProducer = { c }, maxLines = 1,
                    modifier = Modifier.offset((48f + pg * (ROW_W + 96f) + x).px, 4.px)
                        .onSizeChanged { measured[name] = it.width / Canvas.pxPerUnit }
                        .graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
            }
        }
    }
    PageArrow(24f, y + 25f, left = true, on = focused && page > 0)
    PageArrow(1896f, y + 25f, left = false, on = focused && page < last)
}
