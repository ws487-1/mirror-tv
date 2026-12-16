package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.Item
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

val EXPLORE_TABS = listOf("all" to "All", "movie" to "Movies", "tv" to "Series")

/** Where the section's artwork sits on the Explore menu, and where it moves to on the grid. */
// Both centred top to bottom with the same height and right edge, so going from the menu to the grid only narrows the art.
val GRID_ART = Rect(960f, (1080f - 574f) / 2, 864f, 574f)
val MENU_ART = Rect(820f, GRID_ART.y, 1004f, GRID_ART.h)
/** All / Movies / Series: top left on the menu, just above the posters on the grid. */
private val TABS_MENU = Offset(96f, 84f)
private val TABS_GRID = Offset(96f, GRID_ART.y - 78f)
private const val GP_W = 180f
private const val GP_H = 270f
private const val GP_GX = 26f
private const val GP_GY = 34f
private const val GRID_X = 96f
private val GRID_Y = GRID_ART.y
private const val PER = 8

/** First pages of each section, shared by the menu and the grid. */
private object ExploreCache {
    val first = mutableStateMapOf<String, List<Item>>()
    /** The chosen tab, shared by the menu and the grid (switching it on the grid carries back to the menu). */
    val tab = mutableIntStateOf(0)
    fun key(tab: String, sec: Int) = "$tab:$sec"
}

private fun sectionsFor(tab: String) = Tmdb.exploreSections.withIndex().filter { it.value.defs(tab).isNotEmpty() }

/**
 * Explore: All / Movies / Series across the top (Left/Right), the sections and genres down the left (Up/Down), and
 * the first title of the focused section as large artwork on the right. OK opens that section's poster grid, with
 * the artwork moving into its place there.
 */
@Composable
fun ExploreScreen(nav: Nav, entry: Entry) {
    var tab by ExploreCache.tab
    var idx by remember { mutableIntStateOf(0) }
    val tabId = EXPLORE_TABS[tab].first
    val secs = sectionsFor(tabId)
    val i = idx.coerceIn(0, secs.size - 1)
    val sec = secs[i]
    val k = ExploreCache.key(tabId, sec.index)
    var failed by remember { mutableStateOf(false) }
    val art = remember { ArtState() }

    LaunchedEffect(k) {
        failed = false
        if (ExploreCache.first[k] != null) return@LaunchedEffect
        delay(200) // only load what you stop on
        try { ExploreCache.first[k] = Tmdb.explorePage(sec.value, tabId, 1).items } catch (e: Exception) { failed = true }
    }
    val first = ExploreCache.first[k]?.firstOrNull()
    LaunchedEffect(first?.key) { first?.let { Images.warm(it) } }

    nav.handler(entry.uid) { key ->
        when (key) {
            Key.Back -> nav.pop()
            Key.Up -> idx = (i - 1).coerceAtLeast(0)
            Key.Down -> idx = (i + 1).coerceAtMost(secs.size - 1)
            Key.Left, Key.Right -> {
                val n = (tab + if (key == Key.Left) -1 else 1).coerceIn(0, EXPLORE_TABS.size - 1)
                if (n != tab) {
                    // keep the same section name if the new tab has it
                    val name = sec.value.name
                    tab = n
                    idx = sectionsFor(EXPLORE_TABS[n].first).indexOfFirst { it.value.name == name }.coerceAtLeast(0)
                }
            }
            Key.Ok -> if (first != null) nav.push(Screen.ExploreGrid(tabId, sec.index, MENU_ART))
        }
        true
    }

    // the grid on top carries the artwork while it is open
    val myIndex = nav.stack.indexOf(entry)
    val above = nav.stack.getOrNull(myIndex + 1)
    val handed = above != null && above.screen is Screen.ExploreGrid && !above.leaving

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(first?.backdrop))
        // tabs (the grid carries them while it is open)
        Tabs(tab, Modifier.offset(TABS_MENU.x.px, TABS_MENU.y.px).graphicsLayer { alpha = if (handed) 0f else 1f })
        // sections: large light words; the focused one turns white (same weight) and grows slightly
        val firstVis = (i - 4).coerceIn(0, maxOf(0, secs.size - 9))
        val ty by animateFloatAsState(-firstVis * 86f, tween(RAIL_MS + 80, easing = RailEase), label = "ml")
        Box(Modifier.offset(96.px, 200.px).size(680.px, 800.px).graphicsLayer { clip = true }) {
            // unbounded so every section is laid out, not just the ones that fit the box
            Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer { translationY = ty.spx }) {
                secs.forEachIndexed { n, s ->
                    val on = n == i
                    val c by animateColorAsState(if (on) Color.White else Ink.copy(.4f), tween(250, easing = CssEase), label = "m")
                    val sc by animateFloatAsState(if (on) 1.06f else 1f, tween(300, easing = Ease), label = "ms")
                    Box(Modifier.height(86.px)) {
                        T(s.value.name, 64f, weight = 200, colorProducer = { c }, modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
                    }
                }
            }
        }
        // the section's first title
        if (first != null) {
            // no logo here: it fades in once the art has moved into place on the grid
            Box(Modifier.graphicsLayer { alpha = if (handed) 0f else 1f }) {
                ArtCard(first, MENU_ART, art, hideLogo = true, radius = 6f)
            }
        } else if (failed) {
            T("Couldn't load this section. Check the connection.", 24f, color = Ink60, modifier = Modifier.offset(MENU_ART.x.px, (MENU_ART.y + 200).px))
        }
    }
}

/**
 * A section as pages of 4 x 2 posters with the focused title's artwork beside them (its top and bottom line up with
 * the grid), and year · runtime · rating · IMDb with the overview underneath. Right past the last column turns the page.
 */
@Composable
private fun Tabs(tab: Int, modifier: Modifier) {
    Row(modifier) {
        EXPLORE_TABS.forEachIndexed { n, (_, label) ->
            if (n > 0) Spacer(Modifier.width(44.px))
            val on = n == tab
            val c by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "t")
            Column {
                T(label, 32f, weight = 400, colorProducer = { c })
                val bar by animateFloatAsState(if (on) 1f else 0f, tween(300, easing = Ease), label = "tb")
                Box(Modifier.padding(top = 10.px).size(28.px, 3.px).graphicsLayer { alpha = bar; scaleX = bar; transformOrigin = TransformOrigin(0f, .5f) }.clip(RoundedCornerShape(2.px)).background(Color.White))
            }
        }
    }
}

@Composable
fun ExploreGridScreen(nav: Nav, entry: Entry, s: Screen.ExploreGrid) {
    val sec = Tmdb.exploreSections[s.section]
    var tab by ExploreCache.tab
    val tabId = EXPLORE_TABS[tab].first
    var onTabs by remember { mutableStateOf(false) }
    val items = remember { mutableStateListOf<Item>().also { l -> ExploreCache.first[ExploreCache.key(s.tab, s.section)]?.let { l += it } } }
    /** Bumped on a tab switch so a page still loading for the old tab is dropped. */
    var gen by remember { mutableIntStateOf(0) }
    var loadedPages by remember { mutableIntStateOf(if (items.isEmpty()) 0 else 1) }
    var totalPages by remember { mutableIntStateOf(20) }
    var loading by remember { mutableStateOf(false) }
    var fi by remember { mutableIntStateOf(0) }
    val art = remember { ArtState() }
    val enter = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun loadMore() {
        if (loading || loadedPages >= totalPages) return
        loading = true
        val g = gen
        scope.launch {
            try {
                val p = Tmdb.explorePage(sec, tabId, loadedPages + 1)
                if (g != gen) return@launch
                val seen = items.map { it.key }.toHashSet()
                items += p.items.filter { seen.add(it.key) }
                loadedPages++
                totalPages = p.totalPages
            } catch (_: Exception) {}
            if (g == gen) loading = false
        }
    }
    fun switchTab(n: Int) {
        if (n == tab || n !in EXPLORE_TABS.indices || sec.defs(EXPLORE_TABS[n].first).isEmpty()) return
        tab = n; gen++; loading = false
        items.clear(); loadedPages = 0; totalPages = 20; fi = 0
        ExploreCache.first[ExploreCache.key(EXPLORE_TABS[n].first, s.section)]?.let { items += it; loadedPages = 1 }
        if (items.isEmpty()) loadMore()
    }
    LaunchedEffect(Unit) {
        if (items.isEmpty()) loadMore()
        enter.animateTo(1f, tween(560, easing = FlyEase))
    }
    val page = fi / PER
    // keep a page of posters in hand ahead of the one you are on
    LaunchedEffect(page, items.size) { if (items.size < (page + 2) * PER) loadMore() }
    val item = items.getOrNull(fi)
    LaunchedEffect(fi) {
        for (d in intArrayOf(1, -1, 4, 2)) items.getOrNull(fi + d)?.let { Images.warm(it) }
        delay(150)
        item?.let { Images.prefetch(it) }
    }
    var info by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(item?.key) {
        info = null
        val it = item ?: return@LaunchedEffect
        delay(150)
        val d = runCatching { Tmdb.details(it.type, it.id) }.getOrNull()
        val imdb = d?.imdbId?.let { id -> Tmdb.peekImdb(id)?.ifEmpty { null } ?: Tmdb.imdbRating(id) }
        info = listOfNotNull(
            it.year.ifEmpty { null },
            d?.runtime?.takeIf { r -> r > 0 }?.let { r -> runtimeText(r) },
            d?.cert?.ifEmpty { null },
            imdb?.let { r -> "IMDb $r" },
        ).joinToString(" · ")
    }

    entry.cardSnap = { art.snap(GRID_ART) }

    nav.handler(entry.uid) { k ->
        if (closing) return@handler true
        if (k == Key.Back) {
            closing = true
            fi = 0
            scope.launch {
                enter.animateTo(0f, tween(480, easing = FlyEase))
                nav.pop()
            }
            return@handler true
        }
        if (enter.isRunning) return@handler true
        if (onTabs) {
            when (k) {
                Key.Left -> switchTab(tab - 1)
                Key.Right -> switchTab(tab + 1)
                Key.Down, Key.Ok -> onTabs = false
                else -> {}
            }
            return@handler true
        }
        val inPage = fi % PER
        val r = inPage / 4
        val c = inPage % 4
        when (k) {
            Key.Left -> if (c > 0) fi-- else if (page > 0) fi = (fi - PER + 3).coerceAtMost(items.size - 1)
            Key.Right -> if (c < 3 && fi + 1 < items.size) fi++ else if ((page + 1) * PER < items.size) fi = minOf(items.size - 1, (page + 1) * PER + r * 4)
            Key.Up -> if (r > 0) fi -= 4 else onTabs = true
            Key.Down -> if (r == 0 && fi + 4 < items.size) fi += 4
            Key.Ok -> item?.let { nav.open(it, art.snap(GRID_ART)) }
            else -> {}
        }
        true
    }

    val e = enter.value
    val from = s.from ?: GRID_ART
    val pageX by animateFloatAsState(-page * (4 * (GP_W + GP_GX) + 120f), tween(RAIL_MS + 120, easing = RailEase), label = "gp")
    Box(Modifier.fillMaxSize()) {
        // the background fades in over the menu; the artwork stays solid and moves
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = e }) {
            Box(Modifier.fillMaxSize().background(Color.Black))
            BlurBackdrop(img(item?.backdrop))
            T(sec.name, 24f, weight = 400, color = Ink60, letterSpacingEm = .02f, modifier = Modifier.offset(TABS_GRID.x.px, (TABS_GRID.y - 56).px))
        }
        // All / Movies / Series travel from the menu's corner to just above the posters
        val tp = TABS_MENU + (TABS_GRID - TABS_MENU) * e
        val tabFocus by animateFloatAsState(if (onTabs) 1.06f else 1f, tween(250, easing = Ease), label = "tf")
        Tabs(tab, Modifier.offset(tp.x.px, tp.y.px).graphicsLayer { scaleX = tabFocus; scaleY = tabFocus; transformOrigin = TransformOrigin(0f, .5f) })
        // posters
        Box(Modifier.offset((GRID_X - 20).px, (GRID_Y - 20).px).size((4 * GP_W + 3 * GP_GX + 40).px, (2 * GP_H + GP_GY + 40).px)
            .graphicsLayer { clip = true; alpha = ((e - .3f) / .7f).coerceIn(0f, 1f) }) {
            Box(Modifier.offset(20.px, 20.px).graphicsLayer { translationX = pageX.spx }) {
                for (pg in (page - 1)..(page + 1)) {
                    if (pg < 0) continue
                    for (j in 0 until PER) {
                        val n = pg * PER + j
                        val it = items.getOrNull(n) ?: break
                        val x = pg * (4 * (GP_W + GP_GX) + 120f) + (j % 4) * (GP_W + GP_GX)
                        val y = (j / 4) * (GP_H + GP_GY)
                        key(n) { Box(Modifier.offset(x.px, y.px)) { Poster(it, GP_W, GP_H, lit = n == fi && !onTabs, near = pg == page || kotlin.math.abs(pg - page) == 1, litScale = 1.05f) } }
                    }
                }
            }
        }
        // page marks
        val pages = maxOf(1, (items.size + PER - 1) / PER).coerceAtMost(12)
        Row(Modifier.offset(GRID_X.px, (GRID_Y + 2 * GP_H + GP_GY + 44).px).graphicsLayer { alpha = e }) {
            for (p in 0 until pages) {
                val w by animateFloatAsState(if (p == page) 34f else 12f, tween(300, easing = Ease), label = "pm")
                if (p > 0) Spacer(Modifier.width(8.px))
                Box(Modifier.size(w.px, 3.px).clip(RoundedCornerShape(2.px)).background(if (p == page) Color.White else Ink.copy(.3f)))
            }
        }
        // artwork, moving from the menu into place
        if (item != null) {
            val rect = from.lerp(GRID_ART, e)
            ArtCard(item, rect, art, hideLogo = nav.logoHeld(entry), radius = 6f)
            Column(Modifier.offset(GRID_ART.x.px, (GRID_ART.y + GRID_ART.h + 30).px).width(GRID_ART.w.px).graphicsLayer { alpha = ((e - .4f) / .6f).coerceIn(0f, 1f) }) {
                T(info ?: item.year, 24f, weight = 400, color = Ink60, letterSpacingEm = .02f, modifier = Modifier.height(32.px))
                T(item.overview, 24f, color = Ink80, lineHeight = 1.5f, maxLines = 3, modifier = Modifier.padding(top = 12.px))
            }
        }
    }
}
