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
 */
private object ExploreFeeds {
    private val map = object : LinkedHashMap<String, Endless>(64, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Endless>) = size > 160 // a list is ~40-200 small items; every genre's first list stays warm
    }
    fun of(g: GenreDef, pick: Int, type: String): Endless = synchronized(map) {
        map.getOrPut("${g.name}:$pick:$type") { val defs = Genres.defs(g, pick, type); Endless({ p -> Tmdb.explorePage(defs, p) }) }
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

/** Home's menu rests on Explore: the list you'll land on and every genre's first artwork get ready. */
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

/** The first title's small art for each list, so the blurred background changes the instant you move between them. */
private fun warmLists(scope: kotlinx.coroutines.CoroutineScope, feeds: List<Endless>) {
    for (f in feeds) scope.launch {
        if (f.items.isEmpty()) f.more()
        withTimeoutOrNull(6000) { snapshotFlow { f.items.size }.first { it > 0 } }
        f.items.firstOrNull()?.let { Images.warmQuick(img(it.backdrop)) }
    }
}

@Composable
fun ExploreScreen(nav: Nav, entry: Entry) {
    var gi by remember { mutableIntStateOf(ExploreMem.gi) }
    var pick by remember { mutableIntStateOf(ExploreMem.pick) }
    var type by remember { mutableIntStateOf(ExploreMem.type) }
    var zone by remember { mutableStateOf("genres") } // genres | types | subs | grid
    var fi by remember { mutableIntStateOf(0) }
    val art = remember { ArtState() }
    val scope = rememberCoroutineScope()
    val g = Genres.all[gi]
    val picks = Genres.sorts.size + g.subs.size
    if (pick >= picks) pick = picks - 1
    // the first sub-genre on screen: the column moves only when focus nears its top or bottom
    var subTop by remember { mutableIntStateOf(0) }
    subTop = when { pick < subTop + 2 -> pick - 2; pick > subTop + SUBS_SHOWN - 3 -> pick - SUBS_SHOWN + 3; else -> subTop }.coerceIn(0, maxOf(0, picks - SUBS_SHOWN))
    ExploreMem.gi = gi; ExploreMem.pick = pick; ExploreMem.type = type
    val tid = typeId(g, type)
    val feed = ExploreFeeds.of(g, pick, tid)
    LaunchedEffect(gi, pick, tid) { fi = 0 }
    LaunchedEffect(feed) { if (feed.items.isEmpty()) feed.more() }
    val items = feed.items
    val page = fi / PER

    // Preloading (Will, round 16). Every genre's first list and the sub-genres around focus are fetched
    // (small JSON), with their first title's small art decoded (a few KB each), so the background never goes black.
    // Posters are decoded only for the lists either side of focus, and for the next page of the grid, which keeps
    // memory small on 1.5 GB boxes.
    LaunchedEffect(tid) { warmLists(scope, Genres.all.map { ExploreFeeds.of(it, 0, typeId(it, type)) }) }
    LaunchedEffect(gi, tid, pick / 4) { delay(120); warmLists(scope, (pick / 4 * 4 - 4..pick / 4 * 4 + 9).filter { it in 0 until picks }.map { ExploreFeeds.of(g, it, tid) }) }
    LaunchedEffect(gi, pick, tid, zone) {
        delay(90)
        val near = if (zone == "genres") listOf(gi - 1, gi + 1).mapNotNull { Genres.all.getOrNull(it) }.map { ExploreFeeds.of(it, 0, typeId(it, type)) }
            else listOf(pick - 1, pick + 1).filter { it in 0 until picks }.map { ExploreFeeds.of(g, it, tid) }
        for (f in near + feed) { Images.warmPosters(f.items.take(PER), PW, PH) }
    }
    LaunchedEffect(feed, page, items.size) {
        feed.near(page * PER + PER - 1, 2 * PER) // two pages ahead are always loaded
        Images.warmPosters(items.drop((page + 1) * PER).take(PER), PW, PH) // the next page's posters are decoded before you get there
        items.drop(page * PER).take(2 * PER).forEach { Images.warmQuick(img(it.backdrop)); if (Settings.logosExplore.value) Images.warmLogo(it) }
        Tmdb.warmInfo(items.drop(page * PER).take(2 * PER))
    }
    // the title told about: the focused poster, or the list's first while you're in the lists
    val item = items.getOrNull(if (zone == "grid") fi else page * PER)
    LaunchedEffect(item?.key, zone) { val it = item?.takeIf { zone == "grid" } ?: return@LaunchedEffect; delay(150); Images.prefetch(it) }
    entry.cardSnap = { art.snap(ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f) }
    entry.quick = { item?.takeIf { zone == "grid" }?.let { it ->
        val j = fi % PER
        QuickTarget(it, Rect(X0 + (j % COLS) * (PW + GAP), GRID_TOP + (j / COLS) * (PH + GAP), PW, PH).scaled(1.05f), art.snap(ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f))
    } }

    val here = !nav.side.open
    nav.handler(entry.uid) { k ->
        when (zone) {
            "genres" -> when (k) {
                Key.Back -> nav.pop()
                Key.Up -> if (gi > 0) { gi--; pick = 0 }
                Key.Down -> if (gi < Genres.all.size - 1) { gi++; pick = 0 }
                // the lists behave like a grid: Right lands on the word level with this one, or the nearest
                Key.Right -> { pick = gi.coerceAtMost(Genres.sorts.size + Genres.all[gi].subs.size - 1); zone = "subs" }
                Key.Ok -> zone = "subs"
                Key.Left -> nav.side.show()
                else -> {}
            }
            "types" -> when (k) {
                Key.Back -> zone = "genres"
                Key.Left -> if (type > 0) type-- else { gi = 0.coerceAtLeast(gi); zone = "genres" }
                Key.Right -> if (type < TYPES.size - 1) type++
                Key.Down, Key.Ok -> { pick = 0; zone = "subs" }
                else -> {}
            }
            "subs" -> when (k) {
                Key.Back -> zone = "genres"
                Key.Up -> if (pick > 0) pick-- else zone = "types"
                Key.Down -> if (pick < picks - 1) pick++
                Key.Left -> { val to = (pick - subTop).coerceAtMost(Genres.all.size - 1); if (to != gi) { gi = to; pick = 0 }; zone = "genres" }
                Key.Right, Key.Ok -> if (items.isNotEmpty()) { fi = page * PER; zone = "grid" }
                else -> {}
            }
            else -> {
                val inPage = fi % PER; val r = inPage / COLS; val c = inPage % COLS
                when (k) {
                    Key.Back -> zone = "subs"
                    Key.Ok -> item?.let { nav.open(it, art.snap(ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f)) }
                    Key.Left -> if (c > 0) fi-- else zone = "subs"
                    Key.Right -> if (c < COLS - 1 && fi + 1 < items.size) fi++
                    Key.Up -> if (r > 0) fi -= COLS else if (page > 0) fi -= COLS // the page above slides back
                    Key.Down -> if (fi + COLS < items.size) fi += COLS
                        else if (r == 0 && (page * PER + COLS) < items.size) fi = items.size - 1
                        else feed.more()
                    else -> {}
                }
            }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // the blurred background keeps the last artwork while a list loads: it never drops to black
        var lastBg by remember { mutableStateOf<String?>(null) }
        item?.backdrop?.let { lastBg = it }
        BlurBackdrop(img(item?.backdrop ?: lastBg), heavyShade = true)
        // everything but the backdrop makes room for the side menu
        Box(Modifier.fillMaxSize().sidePage(nav)) {

        // Genres
        T("Genres", 40f, weight = 300, modifier = Modifier.offset(72.px, 60.px))
        Genres.all.forEachIndexed { i, gg ->
            ListWord(gg.name, on = i == gi, focused = here && zone == "genres" && i == gi, w = 240f, modifier = Modifier.offset(72.px, (LIST_TOP + i * STEP).px))
        }
        // All / Movies / Series: the same look as the lists (outline when focused, a gentle background when chosen)
        Row(Modifier.offset(374.px, 58.px), horizontalArrangement = Arrangement.spacedBy(6.px)) {
            TYPES.forEachIndexed { n, (_, label) ->
                ListWord(label, on = n == type, focused = here && zone == "types" && n == type, w = 0f, size = 24f)
            }
        }
        // sorts and sub-genres, level with the genres
        val names = Genres.sorts + g.subs.map { it.name }
        val top by animateFloatAsState(subTop.toFloat(), tween(160, easing = RailGlide), label = "subs")
        for (i in (subTop - 4)..(subTop + SUBS_SHOWN + 3)) {
            val s = names.getOrNull(i) ?: continue
            key(g.name, i) {
                ListWord(s, on = i == pick, focused = here && zone == "subs" && i == pick, w = 254f, modifier = Modifier.offset(374.px, LIST_TOP.px).graphicsLayer {
                    val at = i - top // its place in the column: whole words only, fading as they pass the ends
                    translationY = (at * STEP).spx
                    alpha = minOf(1f + at, SUBS_SHOWN - at).coerceIn(0f, 1f)
                })
            }
        }
        val moreSubs by animateFloatAsState(if (subTop + SUBS_SHOWN < names.size) 1f else 0f, tween(200, easing = CssEase), label = "subsdn")
        NavChevron(ChevronDir.Down, Modifier.offset((374f + 127f - CHEVRON_BOX / 2).px, (LIST_TOP + SUBS_SHOWN * STEP - 2f).px).graphicsLayer { alpha = moreSubs })

        // the focused title, with a quick fade as it changes
        ArtCard(item ?: items.firstOrNull() ?: return@Box, ART, art, hideLogo = nav.logoHeld(entry), radius = 6f, showLogo = false, res = "w780")
        androidx.compose.animation.Crossfade(item, Modifier.offset(X0.px, 72.px).size((ART.x - X0 - 26f).px, 300.px), tween(140, easing = CssEase), label = "exinfo") { it ->
            if (it != null) ExploreInfo(it, (ART.x - X0 - 26f))
        }

        // the grid: 6 x 2, a page at a time, sliding up to the next page as you go down
        if (items.isEmpty()) {
            T(if (feed.failed) "Couldn't load this list" else if (feed.done) "Nothing here" else "", 28f, color = Ink60, modifier = Modifier.offset(X0.px, (GRID_TOP + 40f).px))
        } else {
            val py by animateFloatAsState(page * PAGE_STRIDE, tween(RAIL_MS + 160, easing = RailEase), label = "expg")
            Box(Modifier.offset((X0 - 16f).px, (GRID_TOP - 16f).px).size((XW + 32f).px, (PAGE_H + 32f).px).graphicsLayer { clip = true }) {
                Box(Modifier.offset(16.px, 16.px).graphicsLayer { translationY = -py.spx }) {
                    for (pg in (page - 1)..(page + 1)) {
                        if (pg < 0) continue
                        for (j in 0 until PER) {
                            val n = pg * PER + j
                            val it = items.getOrNull(n) ?: break
                            key(it.key) {
                                Box(Modifier.offset(((j % COLS) * (PW + GAP)).px, (pg * PAGE_STRIDE + (j / COLS) * (PH + GAP)).px)) {
                                    Poster(it, PW, PH, lit = here && zone == "grid" && n == fi, near = abs(pg - page) <= 1, litScale = 1.05f)
                                }
                            }
                        }
                    }
                }
            }
            // more below: a chevron centred under the posters
            val more = (page + 1) * PER < items.size || !feed.done
            val a by animateFloatAsState(if (more) 1f else 0f, tween(200, easing = CssEase), label = "exdn")
            NavChevron(ChevronDir.Down, Modifier.offset((X0 + XW / 2 - CHEVRON_BOX / 2).px, (GRID_TOP + PAGE_H + 26f).px).graphicsLayer { alpha = a })
        }
        }
    }
}

@Composable
private fun ExploreInfo(item: Item, w: Float) {
    val logos = Settings.logosExplore.value
    var info by remember(item.key) { mutableStateOf(Tmdb.peekInfo(item)) }
    LaunchedEffect(item.key) { if (info == null) info = runCatching { Tmdb.info(item) }.getOrNull() }
    var logoPath by remember(item.key) { mutableStateOf(Tmdb.cachedLogo(item)) }
    var logoDone by remember(item.key) { mutableStateOf(Tmdb.logoKnown(item)) }
    LaunchedEffect(item.key, logos) { if (logos && !logoDone) { logoPath = runCatching { Tmdb.logo(item.type, item.id) }.getOrNull(); logoDone = true } }
    Column(Modifier.width(w.px)) {
        Box(Modifier.height(96.px).width(w.px), contentAlignment = Alignment.BottomStart) {
            val lp = logoPath
            if (logos && lp != null) LateLogo(img(lp), show = true, instant = true, maxW = 440f, maxH = 96f, shadowAlpha = 0f)
            else if (!logos || logoDone) T(item.title, 38f, weight = 400, color = Color.White, maxLines = 2, lineHeight = 1.05f, ellipsis = true)
        }
        Row(Modifier.padding(top = 14.px).height(34.px), verticalAlignment = Alignment.CenterVertically) {
            val parts = info?.parts?.let { p -> if (item.type == "tv" && p.size < 3) p.take(1) + "Series" + p.drop(1) else p }
                ?: listOfNotNull(item.year.ifEmpty { null }, if (item.type == "tv") "Series" else "Film")
            T(parts.joinToString(" · "), 22f, weight = 400, color = Ink80)
            info?.ratings?.let { RatingChips(it, 17f, lead = 16f) }
        }
        if (item.overview.isNotBlank()) T(item.overview, 21f, color = Ink60, lineHeight = 1.45f, maxLines = 4, ellipsis = true, modifier = Modifier.padding(top = 10.px))
    }
}

/**
 * A word in Explore's lists: grey; white on a gentle background when chosen; the grey outline when focused. Both
 * appear instantly (no fade), so the outline keeps up however fast you hold Up or Down.
 */
@Composable
private fun ListWord(text: String, on: Boolean, focused: Boolean, w: Float, modifier: Modifier = Modifier, size: Float = 26f) {
    val shape = RoundedCornerShape(6.px)
    val m = if (w > 0f) modifier.size(w.px, (STEP - 3f).px) else modifier.height((STEP - 3f).px)
    Box(m.clip(shape).background(Color.White.copy(if (on && !focused) .09f else if (focused) .06f else 0f))
        .let { if (focused) it.border(2.px, OutlineColor, shape) else it }.padding(horizontal = 16.px), contentAlignment = Alignment.CenterStart) {
        T(text, size, weight = 400, color = if (on || focused) Color.White else Ink45, maxLines = 1)
    }
}
