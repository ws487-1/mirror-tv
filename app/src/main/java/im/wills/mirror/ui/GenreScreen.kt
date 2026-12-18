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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.mutableStateMapOf
import im.wills.mirror.data.Endless
import im.wills.mirror.data.GenreDef
import im.wills.mirror.data.Genres
import im.wills.mirror.data.Item
import im.wills.mirror.data.Settings

/** Loaded genre lists, kept while you hop between sub-genres (a dozen at most). */
private object GenreFeeds {
    private val map = object : LinkedHashMap<String, Endless>(16, .75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Endless>) = size > 12
    }
    fun of(g: GenreDef, pick: Int, type: String): Endless = synchronized(map) {
        map.getOrPut("${g.name}:$pick:$type") { val defs = Genres.defs(g, pick, type); Endless({ p -> Tmdb.explorePage(defs, p) }) }
    }
}

private val TYPES = listOf("movie" to "Movies", "tv" to "Series", "all" to "All")
private const val G1_X = 700f
// Will's rule (round 15): grids and rows always fit whole on screen. Three full rows of five between y 132 and 1008.
private const val G1_TOP = 132f
private const val G1_ROWS = 3
private const val G1_GY = 30f
private const val G1_H = (1080f - 72f - G1_TOP - (G1_ROWS - 1) * G1_GY) / G1_ROWS // ≈ 272
private const val G1_W = G1_H / 1.5f
private const val G1_SX = (1920f - 72f - 700f - G1_W) / 4
private const val G1_SY = G1_H + G1_GY

/**
 * Genre pages (round 14 mockups, chosen in Developer settings > Genre pages):
 * - genre-1: Genres, then sub-genres under Movies / Series / All, a 5-wide grid with an "Action / Kung fu" heading.
 * - genre-2: the same columns, with art and info over a smaller grid.
 * - genre-3: the columns fold away once you move into the results and it becomes the Library page; Left brings them back.
 * - genre-4: an art wall of genre tiles, each with its first sub-genres; OK opens that genre's columns.
 * Each sub-genre is one TMDB Discover query (genre + keyword); lists keep loading as you go.
 */
@Composable
fun GenreScreen(nav: Nav, entry: Entry, start: String?, startTab: String) {
    // genre-1 is the real genre page (Will, round 15); Developer settings can still switch to 2, 3 or 4
    val style = Settings.devGenres.value.let { if (it == "off") "1" else it }
    var gi by remember { mutableIntStateOf(Genres.all.indexOfFirst { it.name.equals(start, true) || (start == "Sci-Fi" && it.name == "Sci-Fi") }.coerceAtLeast(0)) }
    var pick by remember { mutableIntStateOf(0) }
    var type by remember { mutableIntStateOf(TYPES.indexOfFirst { it.first == startTab }.let { if (it < 0) 0 else it }) }
    var zone by remember { mutableStateOf(if (style == "4") "wall" else if (start != null) "subs" else "genres") }
    var fi by remember { mutableIntStateOf(0) }
    val art = remember { ArtState() }
    val g = Genres.all[gi]
    val picks = Genres.sorts.size + g.subs.size
    if (pick >= picks) pick = 0
    // Series has no Horror, Romance, Thriller, History or Music genre on TMDB: those fall back to Movies
    val tid = TYPES[type].first.let { if (it == "tv" && g.tv == null) "movie" else it }
    val feed = GenreFeeds.of(g, pick, tid)
    LaunchedEffect(feed) { fi = 0; if (feed.items.isEmpty()) feed.more() }
    val items = feed.items
    LaunchedEffect(feed, fi, items.size) { if (fi + 24 >= items.size) feed.near(fi, 24) }
    LaunchedEffect(feed, fi / 16, items.size) {
        items.drop(maxOf(0, fi - 16)).take(48).forEach { Images.warmQuick(img(it.backdrop)) }
        Tmdb.warmInfo(items.drop(fi / 16 * 16).take(16))
    }
    val item = items.getOrNull(fi)
    val libPage = style == "3" && zone == "grid"

    nav.handler(entry.uid) { k ->
        val cols = if (style == "2") 6 else 5
        when (zone) {
            "wall" -> when (k) {
                Key.Back -> nav.pop()
                Key.Left -> if (gi % 4 > 0) gi--
                Key.Right -> if (gi % 4 < 3 && gi + 1 < Genres.all.size) gi++
                Key.Up -> if (gi >= 4) gi -= 4
                Key.Down -> if (gi + 4 < Genres.all.size) gi += 4
                Key.Ok -> { pick = 0; zone = "subs" }
                else -> {}
            }
            "genres" -> when (k) {
                Key.Back -> nav.pop()
                Key.Up -> if (gi > 0) { gi--; pick = 0 }
                Key.Down -> if (gi < Genres.all.size - 1) { gi++; pick = 0 }
                Key.Right, Key.Ok -> zone = "subs"
                else -> {}
            }
            "types" -> when (k) {
                Key.Back -> zone = "subs"
                Key.Left -> if (type > 0) type-- else zone = if (style == "4") "subs" else "genres"
                Key.Right -> if (type < TYPES.size - 1) type++
                Key.Down, Key.Ok -> zone = "subs"
                else -> {}
            }
            "subs" -> when (k) {
                Key.Back -> zone = if (style == "4") "wall" else "genres"
                Key.Up -> if (pick > 0) pick-- else zone = "types"
                Key.Down -> if (pick < picks - 1) pick++
                Key.Left -> zone = if (style == "4") "wall" else "genres"
                Key.Right, Key.Ok -> if (items.isNotEmpty()) zone = "grid"
                else -> {}
            }
            else -> when (k) {
                Key.Back -> zone = "subs"
                Key.Ok -> item?.let { nav.open(it, if (libPage) art.snap(L_ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f) else null) }
                else -> if (style == "3") {
                    val n = libGridKey(k, fi, items.size, onEnd = { feed.more() })
                    if (n == null) zone = "subs" else fi = n
                } else {
                    val c = fi % cols
                    when (k) {
                        Key.Left -> if (c > 0) fi-- else zone = "subs"
                        Key.Right -> if (c < cols - 1 && fi + 1 < items.size) fi++
                        Key.Up -> if (fi >= cols) fi -= cols
                        Key.Down -> if (fi + cols < items.size) fi += cols else feed.more()
                        else -> {}
                    }
                }
            }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img((item ?: items.firstOrNull())?.backdrop), heavyShade = true)
        if (zone == "wall") { GenreWall(gi); return@Box }
        androidx.compose.animation.Crossfade(libPage, Modifier.fillMaxSize(), tween(220, easing = CssEase), label = "fold") { lib ->
            if (lib) Box(Modifier.fillMaxSize()) {
                Column(Modifier.offset(L_EDGE.px, (L_EDGE - 14).px).width((L_INFO_X - L_EDGE - 30f).px)) {
                    T(g.name, 64f, weight = 200, letterSpacingEm = -.01f)
                    T(Genres.pickName(g, pick), 30f, weight = 400, color = Ink80, modifier = Modifier.padding(top = 18.px))
                    T("${TYPES.first { it.first == tid }.second}  ·  ${items.size}${if (!feed.done) "+" else ""} titles", 22f, color = Ink45, modifier = Modifier.padding(top = 12.px))
                }
                item?.let { LibFocusInfo(it, logos = false, entryArt = art, hideLogo = nav.logoHeld(entry)) }
                LibGrid(items, fi, lit = true, more = !feed.done)
            } else Box(Modifier.fillMaxSize()) {
                Columns(style, g, gi, pick, type, zone)
                if (style == "2") ArtGrid(items, fi, zone == "grid", item) else BigGrid(g, pick, items, fi, zone == "grid", feed)
            }
        }
    }
}

/** The two columns: Genres (or, from the wall, just the genre's name), then Movies / Series / All over the sub-genres. */
@Composable
private fun Columns(style: String, g: GenreDef, gi: Int, pick: Int, type: Int, zone: String) {
    if (style != "4") {
        T("Genres", 40f, weight = 300, modifier = Modifier.offset(72.px, 60.px))
        val top = (gi - 17).coerceAtLeast(0)
        Column(Modifier.offset(72.px, 122.px)) {
            Genres.all.drop(top).take(19).forEachIndexed { n, gg ->
                val i = top + n
                ListWord(gg.name, on = i == gi, focused = zone == "genres" && i == gi, w = 240f)
            }
        }
    } else T(g.name, 40f, weight = 300, modifier = Modifier.offset(72.px, 60.px))
    Row(Modifier.offset(390.px, 64.px)) {
        TYPES.forEachIndexed { n, (id, label) ->
            if (n > 0) Spacer(Modifier.width(30.px))
            val on = n == type
            val c by animateColorAsState(if (on) Color.White else Ink45, tween(200, easing = CssEase), label = "gt")
            val sc by animateFloatAsState(if (zone == "types" && on) 1.1f else 1f, tween(200, easing = Ease), label = "gts")
            T(label, 24f, weight = if (on) 500 else 400, colorProducer = { c }, modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
        }
    }
    val names = Genres.sorts + g.subs.map { it.name }
    val top = (pick - 17).coerceAtLeast(0)
    Column(Modifier.offset(374.px, 122.px)) {
        names.drop(top).take(19).forEachIndexed { n, s ->
            val i = top + n
            ListWord(s, on = i == pick, focused = zone == "subs" && i == pick, w = 254f)
        }
    }
}

/** A word in a column: grey; white with a soft pill when chosen; the grey outline when focused. */
@Composable
private fun ListWord(text: String, on: Boolean, focused: Boolean, w: Float) {
    val c by animateColorAsState(if (on) Color.White else Ink45, tween(160, easing = CssEase), label = "lw")
    val pill by animateFloatAsState(if (on) 1f else 0f, tween(160, easing = CssEase), label = "lwp")
    val ring by animateFloatAsState(if (focused) 1f else 0f, tween(160, easing = CssEase), label = "lwr")
    Box(Modifier.size(w.px, 46.px).padding(vertical = 1.px).clip(RoundedCornerShape(6.px)).background(Color.White.copy(.08f * pill * (1f - ring)))
        .border(2.px, OutlineColor.copy(OutlineColor.alpha * ring), RoundedCornerShape(6.px)).padding(start = 16.px), contentAlignment = Alignment.CenterStart) {
        T(text, 26f, weight = 400, colorProducer = { c }, maxLines = 1)
    }
}

/** genre-1: "Action / Kung fu" over a 5-wide grid that scrolls down a row at a time. */
@Composable
private fun BigGrid(g: GenreDef, pick: Int, items: List<Item>, fi: Int, lit: Boolean, feed: Endless) {
    Row(Modifier.offset(G1_X.px, 58.px), verticalAlignment = Alignment.CenterVertically) {
        T(g.name, 40f, weight = 300, color = Ink45)
        T("  /  ", 40f, weight = 200, color = Ink45)
        T(Genres.pickName(g, pick), 40f, weight = 300)
    }
    if (items.isEmpty()) { T(if (feed.failed) "Couldn't load this list" else if (feed.done) "Nothing here" else "", 28f, color = Ink60, modifier = Modifier.offset(G1_X.px, 160.px)); return }
    // the three rows on screen move as a page of whole rows: the focused row is kept in view, never a cut-off one
    val row = fi / 5
    var first by remember { mutableIntStateOf(0) }
    if (row < first) first = row
    if (row > first + G1_ROWS - 1) first = row - (G1_ROWS - 1)
    val oy by animateFloatAsState(first * G1_SY, tween(RAIL_MS + 80, easing = RailEase), label = "g1")
    Box(Modifier.offset((G1_X - 16f).px, (G1_TOP - 16f).px).size((4 * G1_SX + G1_W + 32f).px, (G1_ROWS * G1_H + (G1_ROWS - 1) * G1_GY + 32f).px).graphicsLayer { clip = true }) {
        Box(Modifier.offset(16.px, 16.px).graphicsLayer { translationY = -oy.spx }) {
            for (r in (first - 1).coerceAtLeast(0)..(first + G1_ROWS)) for (c in 0 until 5) {
                val i = r * 5 + c
                val it = items.getOrNull(i) ?: break
                key(it.key) { Box(Modifier.offset((c * G1_SX).px, (r * G1_SY).px)) { Poster(it, G1_W, G1_H, lit = lit && i == fi, litScale = 1.05f) } }
            }
        }
    }
}

/** genre-2: art and info for the focused title over a smaller 6-wide grid. */
@Composable
private fun ArtGrid(items: List<Item>, fi: Int, lit: Boolean, item: Item?) {
    val aw = 460f; val ah = aw * 9f / 16f
    val ax = 1920f - 72f - aw
    if (item != null) {
        Box(Modifier.offset(ax.px, 60.px).size(aw.px, ah.px).clip(RoundedCornerShape(6.px)).background(Color(0xFF111111))) { Crossfade(img(item.backdrop)?.replace("/original/", "/w780/"), Modifier.fillMaxSize()) }
        var info by remember(item.key) { mutableStateOf(Tmdb.peekInfo(item)) }
        LaunchedEffect(item.key) { if (info == null) info = runCatching { Tmdb.info(item) }.getOrNull() }
        Column(Modifier.offset(G1_X.px, 60.px).width((ax - G1_X - 30f).px)) {
            T(item.title, 36f, weight = 400, maxLines = 2, lineHeight = 1.05f)
            Row(Modifier.padding(top = 12.px).height(32.px), verticalAlignment = Alignment.CenterVertically) {
                T((info?.parts ?: listOfNotNull(item.year.ifEmpty { null })).joinToString(" · "), 21f, weight = 400, color = Ink80)
                info?.ratings?.let { RatingChips(it, 16f, lead = 14f) }
            }
            T(item.overview, 20f, color = Ink60, lineHeight = 1.45f, maxLines = 3, ellipsis = true, modifier = Modifier.padding(top = 8.px))
        }
    }
    val w = (1920f - 72f - G1_X - 5 * 24f) / 6; val h = w * 1.5f
    // two whole rows fit under the art; the grid moves a whole row at a time
    val row = fi / 6
    var first by remember { mutableIntStateOf(0) }
    if (row < first) first = row
    if (row > first + 1) first = row - 1
    val oy by animateFloatAsState(first * (h + 28f), tween(RAIL_MS + 80, easing = RailEase), label = "g2")
    Box(Modifier.offset((G1_X - 16f).px, (330f - 16f).px).size((1920f - G1_X).px, (2 * h + 28f + 32f).px).graphicsLayer { clip = true }) {
        Box(Modifier.offset(16.px, 16.px).graphicsLayer { translationY = -oy.spx }) {
            for (r in (first - 1).coerceAtLeast(0)..(first + 2)) for (c in 0 until 6) {
                val i = r * 6 + c
                val it = items.getOrNull(i) ?: break
                key(it.key) { Box(Modifier.offset((c * (w + 24f)).px, (r * (h + 28f)).px)) { Poster(it, w, h, lit = lit && i == fi, litScale = 1.05f) } }
            }
        }
    }
}

/** genre-4: a wall of genre tiles, art from each genre's most popular title, its first sub-genres underneath. */
@Composable
private fun GenreWall(gi: Int) {
    T("Genres", 64f, weight = 200, modifier = Modifier.offset(72.px, 58.px))
    val tw = (1920f - 2 * 72f - 3 * 30f) / 4; val th = tw * 9f / 16f
    val sy = th + 92f
    // two whole rows of tiles at a time
    val row = gi / 4
    var first by remember { mutableIntStateOf(0) }
    if (row < first) first = row
    if (row > first + 1) first = row - 1
    val oy by animateFloatAsState(first * sy, tween(RAIL_MS + 80, easing = RailEase), label = "gw")
    Box(Modifier.offset(56.px, 170.px).size((1920f - 112f).px, (2 * sy + 16f).px).graphicsLayer { clip = true }) {
        Box(Modifier.offset(16.px, 16.px).graphicsLayer { translationY = -oy.spx }) {
            Genres.all.forEachIndexed { i, gg ->
                val r = i / 4; if (r < first - 1 || r > first + 3) return@forEachIndexed
                val feed = GenreFeeds.of(gg, 0, "movie")
                LaunchedEffect(feed) { if (feed.items.isEmpty()) feed.more() }
                val lit = i == gi
                val sc by animateFloatAsState(if (lit) 1.04f else 1f, tween(250, easing = Ease), label = "gwt")
                Column(Modifier.offset(((i % 4) * (tw + 30f)).px, (r * sy).px)) {
                    Box(Modifier.size(tw.px, th.px).graphicsLayer { scaleX = sc; scaleY = sc }.outline(lit, 4f, 6f).clip(RoundedCornerShape(6.px)).background(Color(0xFF111111))) {
                        QuickArt(img(feed.items.firstOrNull { it.backdrop != null }?.backdrop), Modifier.fillMaxSize())
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.4f to Color.Transparent, 1f to Color.Black.copy(.7f))))
                        T(gg.name, 34f, weight = 500, modifier = Modifier.align(Alignment.BottomStart).padding(start = 18.px, bottom = 14.px))
                    }
                    T(gg.subs.take(4).joinToString("  ·  ") { it.name }, 19f, color = if (lit) Ink80 else Ink45, maxLines = 1, modifier = Modifier.padding(top = 14.px).width(tw.px))
                }
            }
        }
    }
}
