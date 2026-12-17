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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import im.wills.mirror.data.Item
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    val sec = mutableIntStateOf(0)
    fun of(tab: String, sec: Int) = data.getOrPut("$tab:$sec") { SecData() }
}

private fun sectionsFor(tab: String) = Tmdb.exploreSections.withIndex().filter { it.value.defs(tab).isNotEmpty() }

/**
 * Explore: All / Movies / Series (top), the sections and genres in a row under them, and the selected section as
 * pages of 4 x 2 posters with the focused title's artwork. Up/Down moves between the three; Left/Right moves
 * within one. Right past the last poster column turns the page.
 */
@Composable
fun ExploreScreen(nav: Nav, entry: Entry) {
    var tab by ExploreState.tab
    var secI by ExploreState.sec
    var zone by remember { mutableStateOf("grid") } // tabs | lists | genres | grid
    val tabId = EXPLORE_TABS[tab].first
    val secs = sectionsFor(tabId)
    val si = secI.coerceIn(0, secs.size - 1)
    val sec = secs[si]
    val d = ExploreState.of(tabId, sec.index)
    val scope = rememberCoroutineScope()
    val art = remember { ArtState() }

    fun loadMore(x: SecData, t: String, s: Tmdb.Section) {
        if (x.loading || x.pages >= x.total) return
        x.loading = true; x.failed = false
        scope.launch {
            try {
                val p = Tmdb.explorePage(s, t, x.pages + 1)
                val seen = x.items.map { it.key }.toHashSet()
                x.items += p.items.filter { seen.add(it.key) }
                x.pages++; x.total = p.totalPages
            } catch (_: Exception) { x.failed = true }
            x.loading = false
        }
    }
    // a short wait, so moving through the section words only loads the one you stop on
    LaunchedEffect(tabId, sec.index) {
        if (d.items.isEmpty()) { delay(220); loadMore(d, tabId, sec.value) }
    }
    val fi = d.fi.coerceIn(0, maxOf(0, d.items.size - 1))
    val page = fi / PER
    LaunchedEffect(tabId, sec.index, page, d.items.size) { if (d.items.isNotEmpty() && d.items.size < (page + 2) * PER) loadMore(d, tabId, sec.value) }
    val item = d.items.getOrNull(fi)
    // The info line (year · runtime · rating · IMDb) is built whole and shown in one piece, for this title and its
    // neighbours ahead of time, so it never assembles bit by bit while you move.
    var info by remember { mutableStateOf<Tmdb.Info?>(null) }
    LaunchedEffect(item?.key) {
        val it = item ?: return@LaunchedEffect
        info = Tmdb.peekInfo(it)
        for (k in intArrayOf(1, -1, 4)) d.items.getOrNull(fi + k)?.let { n -> Images.warm(n) }
        if (info == null) info = Tmdb.info(it)
        for (k in intArrayOf(1, -1, 4, -4, 2)) d.items.getOrNull(fi + k)?.let { n -> runCatching { Tmdb.info(n) } }
        delay(150)
        Images.prefetch(it)
    }

    entry.cardSnap = { art.snap(GRID_ART) }

    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { if (zone != "grid") zone = "grid" else nav.pop(); return@handler true }
        when (zone) {
            "tabs" -> when (k) {
                Key.Left, Key.Right -> {
                    val n = (tab + if (k == Key.Left) -1 else 1).coerceIn(0, EXPLORE_TABS.size - 1)
                    if (n != tab) {
                        val name = sec.value.name
                        tab = n
                        secI = sectionsFor(EXPLORE_TABS[n].first).indexOfFirst { it.value.name == name }.coerceAtLeast(0)
                    }
                }
                Key.Down, Key.Ok -> zone = "lists"
                else -> {}
            }
            "lists", "genres" -> {
                val inRow = secs.withIndex().filter { (it.value.value.isList) == (zone == "lists") }.map { it.index }
                val at = inRow.indexOf(si)
                when (k) {
                    Key.Left -> if (at > 0) secI = inRow[at - 1] else if (at < 0) secI = inRow.first()
                    Key.Right -> if (at in 0 until inRow.size - 1) secI = inRow[at + 1] else if (at < 0) secI = inRow.first()
                    Key.Up -> zone = if (zone == "genres") "lists" else "tabs"
                    Key.Down -> zone = if (zone == "lists") "genres" else if (d.items.isNotEmpty()) "grid" else zone
                    Key.Ok -> { if (at < 0) secI = inRow.first(); zone = "grid" }
                    else -> {}
                }
            }
            else -> {
                val inPage = fi % PER
                val r = inPage / 4
                val c = inPage % 4
                when (k) {
                    Key.Left -> if (c > 0) d.fi = fi - 1 else if (page > 0) d.fi = (fi - PER + 3).coerceAtMost(d.items.size - 1)
                    Key.Right -> if (c < 3 && fi + 1 < d.items.size) d.fi = fi + 1 else if ((page + 1) * PER < d.items.size) d.fi = minOf(d.items.size - 1, (page + 1) * PER + r * 4)
                    Key.Up -> if (r > 0) d.fi = fi - 4 else zone = if (sec.value.isList) "lists" else "genres"
                    Key.Down -> if (r == 0 && fi + 4 < d.items.size) d.fi = fi + 4
                    Key.Ok -> item?.let { nav.open(it, art.snap(GRID_ART)) }
                    else -> {}
                }
            }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(item?.backdrop))

        // All / Movies / Series
        Row(Modifier.offset(96.px, 64.px)) {
            EXPLORE_TABS.forEachIndexed { n, (_, label) ->
                if (n > 0) Spacer(Modifier.width(44.px))
                val on = n == tab
                val foc = zone == "tabs" && on
                val c by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "t")
                val sc by animateFloatAsState(if (foc) 1.08f else 1f, tween(250, easing = Ease), label = "ts")
                Column(Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) }) {
                    T(label, 30f, weight = 400, colorProducer = { c })
                    val bar by animateFloatAsState(if (on) 1f else 0f, tween(300, easing = Ease), label = "tb")
                    Box(Modifier.padding(top = 10.px).size(28.px, 3.px).graphicsLayer { alpha = bar; scaleX = bar; transformOrigin = TransformOrigin(0f, .5f) }.clip(RoundedCornerShape(2.px)).background(Color.White))
                }
            }
        }

        // lists (Popular, Trending...) on one row, genres on the row under it; each slides to keep its selection in view
        SectionRow(secs.withIndex().filter { it.value.value.isList }, si, zone == "lists", 122f)
        SectionRow(secs.withIndex().filter { !it.value.value.isList }, si, zone == "genres", 178f)

        // posters
        // a new section or tab replaces the posters in place; only turning a page slides
        val pageX = remember(tabId, sec.index) { androidx.compose.animation.core.Animatable(-page * PAGE_W) }
        LaunchedEffect(tabId, sec.index, page) { pageX.animateTo(-page * PAGE_W, tween(RAIL_MS + 120, easing = RailEase)) }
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
                        inf.imdb?.let { Spacer(Modifier.width(18.px)); ImdbChip(it) }
                    }
                }
                T(item.overview, 24f, color = Ink80, lineHeight = 1.5f, maxLines = 3, ellipsis = true, modifier = Modifier.padding(top = 12.px))
            }
        }
    }
}

/** One row of section words (lists or genres). The selected word is white; the row slides to keep it in view. */
@Composable
private fun SectionRow(row: List<IndexedValue<IndexedValue<Tmdb.Section>>>, si: Int, focused: Boolean, y: Float) {
    val widths = remember { HashMap<Int, Float>() }
    val at = row.indexOfFirst { it.index == si }
    var startX = 0f
    for (n in 0 until maxOf(0, at)) startX += (widths[n] ?: 120f) + 36f
    val shiftX = maxOf(0f, startX - 600f)
    val tx by animateFloatAsState(-shiftX, tween(RAIL_MS + 60, easing = RailEase), label = "sx")
    Box(Modifier.offset(96.px, y.px).size(1728.px, 46.px).graphicsLayer { clip = true }) {
        Row(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { translationX = tx.spx }) {
            row.forEachIndexed { n, s ->
                if (n > 0) Spacer(Modifier.width(36.px))
                val on = s.index == si
                val foc = focused && on
                val c by animateColorAsState(if (foc) Color.White else if (on) Ink else Ink45, tween(220, easing = CssEase), label = "s")
                val sc by animateFloatAsState(if (foc) 1.08f else 1f, tween(250, easing = Ease), label = "ss")
                T(s.value.value.name, 26f, weight = if (on) 400 else 300, colorProducer = { c }, maxLines = 1,
                    modifier = Modifier.onSizeChanged { widths[n] = it.width / Canvas.pxPerUnit }.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
            }
        }
    }
}
