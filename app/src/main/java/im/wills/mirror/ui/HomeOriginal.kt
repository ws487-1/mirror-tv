package im.wills.mirror.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.key
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.produceState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.Item
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

// Mirror's original Home (v39), kept whole behind Settings > Developer > Original Home (Will, round 23): the big art with
// the clock and menu to its right. With it on, that menu is the only one: the side menu (SideMenu.kt) stays away.

private const val CARD_RECT_RIGHT = 1368f + EDGE

private class MenuEntry(val id: String, val label: String)

private val MENU = listOf(
    MenuEntry("home", "Home"),
    MenuEntry("explore", "Explore"),
    MenuEntry("search", "Search"),
    MenuEntry("saved", "Library"),
    MenuEntry("settings", "Settings"),
)

/** 72px from the left and top; its bottom sits one poster gap above the row. */
private val CARD_RECT = Rect(EDGE, EDGE, 1368f, ROW_Y - 26.4f - EDGE)

/** Menu: large, all the same size; its last button ends level with the bottom of the hero (Will, round 20). */
private const val MENU_ROW_H = 100f
private const val MENU_TEXT = 58f
private const val MENU_X = CARD_RECT_RIGHT + 26.4f
/** The menu once the rows are open: as tall as the small art (first capital level with its top, last button with its bottom). */
private const val MENU_ROW_H_OPEN = 48.4f
private const val MENU_TEXT_OPEN = 38f
private const val MENU_FIRST_OPEN = EDGE + 13.3f

/**
 * The original Home. At rest: the big artwork, the clock and menu beside it, and the first row under it (Continue watching when
 * there's something to resume, otherwise Trending). Down from the first row collapses the cinema: the art shrinks to
 * the top left, the title's logo, line and synopsis appear beside it, the clock and menu shrink into the corner, and
 * the rows come up two at a time at Library size (the one above, and the focused one). Up from the second row opens it out again.
 */
@Composable
fun OriginalHome(nav: Nav, entry: Entry) {
    var items by remember { mutableStateOf(Tmdb.peekHome()) }
    var error by remember { mutableStateOf(false) }
    var sel by remember { mutableIntStateOf(0) }
    var inRail by remember { mutableStateOf(false) }
    var feat by remember { mutableIntStateOf(0) }
    var rowId by remember { mutableStateOf<String?>(null) }
    val cols = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
    val art = remember { ArtState() }
    val scope = rememberCoroutineScope()
    val greet = Greeting.phase.value

    val load: () -> Unit = {
        error = false
        scope.launch {
            try { items = Tmdb.home() } catch (e: Exception) { error = true }
        }
    }
    LaunchedEffect(Unit) { if (items == null) load() }

    // Trending keeps filling as you go (round 15); it also feeds the artwork slideshow while the menu has focus
    val feed = items?.let { HomeFeed.of(it) }
    val list: List<Item>? = feed?.items
    val n = list?.size?.coerceAtLeast(1) ?: 1
    val trend = remember(feed) { feed?.let { f -> ExtRow("trend", "Trending this week", f.items.map { ExtCard(it, it.backdrop, it.year) }, feed = f) } }

    // the personal rows: Continue watching straight from the box, the rest once TMDB answers
    val stamp = im.wills.mirror.data.Library.progress.intValue
    val cw = remember(stamp) { HomeExtData.continueCards() }
    var ext by remember { mutableStateOf(HomeExtData.peek()) }
    LaunchedEffect(stamp) { ext = runCatching { HomeExtData.build() }.getOrNull() ?: ext }
    // Will (round 20): Continue watching first, then Recommended and the other rows. With nothing to resume,
    // Trending opens the list (it's what the artwork shows). The catalog rows after these are Will's pick (to come).
    val rows: List<ExtRow> = remember(cw, ext, trend) {
        val e = ext.orEmpty().associateBy { it.id }
        buildList {
            if (cw.isNotEmpty()) add(ExtRow("cw", "Continue watching", cw, personal = true))
            else trend?.let { add(it) }
            e["up"]?.let { add(it) }
            e["rec"]?.let { add(it) }
            e["because"]?.let { add(it) }
            if (cw.isNotEmpty()) trend?.let { add(it) }
            e["lib"]?.let { add(it) }
        }
    }
    val row = rows.indexOfFirst { it.id == rowId }.let { if (it < 0) 0 else it }
    val cur = rows.getOrNull(row)
    fun colOf(r: ExtRow) = (cols[r.id] ?: 0).coerceIn(0, maxOf(0, r.cards.size - 1))
    val col = cur?.let { colOf(it) } ?: 0
    val card = if (inRail) cur?.cards?.getOrNull(col) else null
    val featured = list?.getOrNull(feat % n)
    val shown: Item? = card?.item ?: featured

    // the rows open (t 0 to 1) once focus goes below the first row
    val collapsed = inRail && row > 0
    // read only while laying out and drawing: the move costs no composition per frame
    val tNow = animateFloatAsState(if (collapsed) 1f else 0f, tween(520, easing = RailEase), label = "collapse")
    val frNow = animateFloatAsState(row.coerceAtLeast(1).toFloat(), tween(420, easing = RailEase), label = "rows")
    // the focused row's cards: only the first row is ever focused at rest
    val size = cur?.size(open = row > 0) ?: POSTERS_REST
    val atRest by remember { derivedStateOf { tNow.value < .01f } }
    val logoGone by remember { derivedStateOf { tNow.value > .35f } }
    val restRow by remember { derivedStateOf { tNow.value < .6f } }
    val openRow by remember { derivedStateOf { tNow.value > .15f } }

    // keep what's next warm: art and logos of the titles near focus, info lines for the page in view
    LaunchedEffect(list) { list?.forEach { Images.warmQuick(img(it.backdrop)) } }
    LaunchedEffect(rows) { rows.forEach { r -> r.cards.take(2 * r.size(true).per).forEach { Images.warmQuick(img(it.item.backdrop)) } } }
    // Will (v39): every row's posters are decoded before you reach them, at the size the row draws them. First the page
    // each row opens on, top row first; then, as you move, the page after the one you're on, here and in the next rows.
    LaunchedEffect(rows) {
        rows.firstOrNull()?.let { warmPage(it, 0, it.size(false)) }
        for (r in rows) warmPage(r, 0, r.size(true))
    }
    LaunchedEffect(rows, row, col / size.per, inRail, cur?.cards?.size) {
        if (!inRail) return@LaunchedEffect
        cur?.let { warmPage(it, col / size.per + 1, size) }
        // the first row changes size as the rows open
        if (row == 0) cur?.let { val z = it.size(true); warmPage(it, col / z.per, z) }
        for (r in rows.drop(row + 1).take(2)) { val z = r.size(true); warmPage(r, colOf(r) / z.per, z); warmPage(r, colOf(r) / z.per + 1, z) }
    }
    LaunchedEffect(feed, feat, list?.size) { feed?.near(feat, 3 * HOME_PER) }
    LaunchedEffect(cur, col, cur?.cards?.size) { cur?.feed?.near(col, 2 * size.per) }
    LaunchedEffect(row, col, inRail) {
        val r = cur ?: return@LaunchedEffect
        if (!inRail) return@LaunchedEffect
        delay(150)
        Tmdb.warmInfo(r.cards.drop((col / size.per) * size.per).take(size.per).map { it.item })
        for (d in intArrayOf(1, -1, 2, -2, 3)) r.cards.getOrNull(col + d)?.let { Images.warm(it.item) }
    }
    LaunchedEffect(list, feat, inRail) {
        if (list == null || inRail) return@LaunchedEffect
        delay(220)
        for (d in intArrayOf(0, 1, 2)) list.getOrNull((feat + d) % list.size)?.let { Images.warm(it) }
    }
    // Will (round 13): resting on a menu button gets that page ready, so it opens complete
    LaunchedEffect(sel, inRail) {
        if (inRail) return@LaunchedEffect
        delay(150)
        when (MENU.getOrNull(sel)?.id) {
            "explore" -> explorePreload(scope)
            "search" -> scope.launch { runCatching { Tmdb.trendingAll() }.getOrNull()?.let { Images.warmPosters(it.take(12), 196f, 294f) } }
            "saved" -> scope.launch {
                val first = im.wills.mirror.data.Library.saved.take(16)
                first.forEach { Images.warmQuick(img(it.backdrop)); Images.warmLogo(it) }
                Images.warmPosters(first, 196f, 294f)
                Tmdb.warmInfo(first)
            }
        }
    }
    // Focus settled on a title for 150 ms: preload its Details page (cancelled if focus moves on).
    LaunchedEffect(shown?.key, inRail) {
        val it = shown ?: return@LaunchedEffect
        delay(150)
        Images.prefetch(it)
    }
    // Slowly cycle the featured artwork while the menu has focus, once the greeting is done.
    LaunchedEffect(inRail, sel, list != null, greet, im.wills.mirror.data.Settings.shuffle.value) {
        if (inRail || list == null || greet != GreetPhase.Done) return@LaunchedEffect
        val every = im.wills.mirror.data.Settings.shuffle.value // Settings > Home artwork changes every (0 = never)
        if (every <= 0) return@LaunchedEffect
        while (true) { delay(every * 1000L); feat++ }
    }

    // the art Details grows out of and shrinks back into: the big one, or the small one while the rows are open
    // (there its logo sits beside it, so only the picture travels)
    fun heroSnap() = if (collapsed) CardSnap(HERO_SMALL) else art.snap(CARD_RECT)
    entry.cardSnap = { heroSnap() }
    fun openCard(r: ExtRow, c: ExtCard) {
        // Continue watching carries on with it: the last stream, or the sources (Settings > Playback)
        if (r.id == "cw") nav.play(c.item) else nav.open(c.item, heroSnap())
    }
    entry.quick = {
        val r = cur
        if (card == null || r == null) null else {
            val y = (if (collapsed) r.slotB() else REST_Y) + LABEL_H
            val box = Rect(EDGE + (col % size.per) * size.step, y, size.w, size.h)
            QuickTarget(card.item, box.scaled(if (r.wide()) 1.05f else 1.04f), heroSnap(), resume = r.id == "cw")
        }
    }
    /** The card under the menu: where Down from Settings lands (the page on screen, nearest the button). */
    fun underMenu(r: ExtRow): Int {
        val z = r.size(false)
        val page = (colOf(r) / z.per) * z.per
        val i = kotlin.math.round((MENU_X + 80f - EDGE - z.w / 2) / z.step).toInt().coerceIn(0, z.per - 1)
        return (page + i).coerceAtMost(maxOf(0, r.cards.size - 1))
    }
    fun enterRow0(at: Int?) {
        val r = rows.firstOrNull() ?: return
        rowId = r.id
        if (at != null) cols[r.id] = at
        inRail = true
    }

    nav.handler(entry.uid) { k ->
        if (items == null) { if (k == Key.Ok) load(); return@handler k != Key.Back }
        if (!inRail) {
            val r0 = rows.firstOrNull()
            // the row under the art follows the slideshow when it's Trending
            val featCol = if (r0?.id == "trend") feat % n else null
            when (k) {
                Key.Up -> sel = (sel - 1).coerceIn(0, MENU.size - 1)
                // Will (round 11): Down from Settings lands on the card nearest the button, Left on the featured title
                Key.Down -> if (sel == MENU.size - 1) { if (r0 != null) { if (featCol != null) cols[r0.id] = featCol; enterRow0(underMenu(r0)) } } else sel++
                Key.Left -> enterRow0(featCol)
                Key.Right -> {}
                Key.Ok -> when (MENU[sel].id) {
                    "home" -> enterRow0(featCol)
                    "explore" -> nav.push(Screen.Browse("explore"))
                    "search" -> nav.push(Screen.Search)
                    "saved" -> nav.push(Screen.Browse("saved"))
                    "settings" -> nav.push(Screen.Settings)
                }
                Key.Back -> return@handler false // Back on Home leaves the app
                else -> {}
            }
        } else {
            val r = cur ?: return@handler true
            when (k) {
                Key.Up -> if (row == 0) {
                    // back to the menu at its last button; the slideshow carries on from the title you were on
                    if (r.id == "trend") feat = col
                    sel = MENU.size - 1; inRail = false
                } else rowId = rows[row - 1].id
                Key.Back -> if (row > 0) rowId = rows[0].id else { if (r.id == "trend") feat = col; sel = MENU.size - 1; inRail = false }
                Key.Down -> rows.getOrNull(row + 1)?.let { rowId = it.id }
                Key.Left -> if (col > 0) cols[r.id] = col - 1
                Key.Right -> if (col < r.cards.size - 1) cols[r.id] = col + 1 else r.feed?.more()
                Key.Ok -> card?.let { openCard(r, it) }
                else -> {}
            }
        }
        true
    }

    // under the greeting, Home builds only once its first screen is in memory, so it can't appear piece by piece
    if (greet == GreetPhase.Hold && !Greeting.prepared.value) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    if (list == null || shown == null) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { if (greet == GreetPhase.Done) Loading(error, load) }
        return
    }

    Box(Modifier.fillMaxSize()) {
        BlurBackdrop(img(shown.backdrop))

        // the art: full size at rest, Library-sized top left once the rows open. Trailers only play at rest.
        var trailerOn by remember { mutableStateOf(false) }
        val trailerActive = inRail && !collapsed && atRest && greet == GreetPhase.Done && nav.top === entry
        val resumeAtRest = card?.takeIf { cur?.personal == true && it.line != null || it.progress > 0f }
        ArtCard(shown, CARD_RECT, art, moving = { CARD_RECT.lerp(HERO_SMALL, tNow.value) }, fadeMs = 260, hideLogo = nav.logoHeld(entry) || logoGone, fadeLogo = trailerOn, logos = im.wills.mirror.data.Settings.logosHome.value,
            logoBottom = if (resumeAtRest != null) ART_LOGO_BOTTOM + 78f else ART_LOGO_BOTTOM,
            video = { TrailerLayer(shown, trailerActive, im.wills.mirror.data.Settings.trailerHome.value, onPlaying = { trailerOn = it }) })
        // at rest, a card you're part-way through shows where you are, on the art
        resumeAtRest?.let { rc -> Column(Modifier.offset((CARD_RECT.x + ART_LOGO_LEFT).px, (CARD_RECT.y + CARD_RECT.h - ART_LOGO_BOTTOM - 64f).px).graphicsLayer { alpha = (1f - tNow.value * 3f).coerceIn(0f, 1f) }) {
            T(rc.line ?: "", 26f, weight = 400, color = Color.White, shadow = logoShadow)
            Row(Modifier.padding(top = 14.px), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(360.px, 5.px).background(Color.White.copy(.25f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(rc.progress.coerceIn(0f, 1f)).background(Color.White)) }
                rc.left?.let { l -> T(l, 22f, weight = 400, color = Ink80, modifier = Modifier.padding(start = 16.px)) }
            }
        } }
        // beside the small art: logo, line, progress and synopsis of the focused title
        if (!atRest) HeroInfo(card ?: ExtCard(shown, shown.backdrop, shown.year), Modifier.graphicsLayer { val t = tNow.value; alpha = ((t - .82f) / .18f).coerceIn(0f, 1f); translationY = (1f - t) * 60.spx }, right = 1420f)

        // Clock, date and menu: one column beside the art, its last button level with the art's bottom edge. When the
        // rows open the clock halves and moves to the right-hand corner, and the menu takes the full height of the small art.
        var timeW by remember { mutableIntStateOf(0) }
        Box(Modifier.offset(MENU_X.px, EDGE.px).size((1920f - EDGE - MENU_X).px, CARD_RECT.h.px).graphicsLayer {
            val t = tNow.value
            val sc = 1f - .5f * t
            scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, 0f)
            translationX = (this.size.width - .5f * timeW) * t
            translationY = -17.spx * t // its digits level with the art's top
        }) {
            Clock(size = 149f, dateAlpha = { (1f - 2f * tNow.value).coerceIn(0f, 1f) }, onTimeWidth = { timeW = it })
        }
        MENU.forEachIndexed { i, m ->
            val on = i == sel && !inRail
            val color by animateColorAsState(if (on) Color.White else Ink60, tween(200, easing = CssEase), label = "c")
            val rest = CARD_RECT.y + CARD_RECT.h - (MENU.size - i - .5f) * MENU_ROW_H // the button's middle
            val open = MENU_FIRST_OPEN + i * MENU_ROW_H_OPEN
            Box(Modifier.offset(MENU_X.px, (rest - MENU_ROW_H / 2).px).height(MENU_ROW_H.px).graphicsLayer {
                val t = tNow.value
                translationY = ((open - rest) * t).spx
                val sc = 1f + (MENU_TEXT_OPEN / MENU_TEXT - 1f) * t
                scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f)
            }, contentAlignment = Alignment.CenterStart) {
                T(m.label, MENU_TEXT, weight = 300, colorProducer = { color })
            }
        }

        // the rows: at rest only the first, under the art; open, the one above and the focused one
        /** Where row [i] is right now, and how visible. */
        fun rowY(i: Int): Float { val restY = REST_Y + i * 330f; return restY + (rows[i].openY(i - frNow.value) - restY) * tNow.value }
        // rows leaving upwards fade as they pass the art; the next row down never peeks in at the bottom
        fun rowAlpha(i: Int): Float { val y = rowY(i); return minOf(((y - 170f) / 150f).coerceIn(0f, 1f), ((1050f - y) / 300f).coerceIn(0f, 1f)) }
        val onScreen by remember(rows) { derivedStateOf { rows.indices.filter { i -> i <= frNow.value + 2 && i >= frNow.value - 3 && rowAlpha(i) > 0f } } }
        for (i in onScreen) {
            val r = rows.getOrNull(i) ?: continue
            val focusCol = if (!inRail && r.id == "trend" && i == 0) feat % n else colOf(r)
            key(r.id) {
                if (i > 0) HomeRow(r, r.size(true), focusCol, lit = inRail && i == row, modifier = Modifier.graphicsLayer { translationY = rowY(i).spx; alpha = rowAlpha(i) })
                else {
                    // The first row is larger once the rows are open: the two sizes trade places as it travels, each
                    // scaled to match the other, so the cards seem to grow (cheap: only layers move, nothing is laid out again).
                    val rest = r.size(false); val open = r.size(true)
                    val k = open.w / rest.w
                    if (restRow) HomeRow(r, rest, focusCol, lit = inRail && row == 0, label = false, modifier = Modifier.graphicsLayer {
                        val t = tNow.value; translationY = rowY(0).spx; alpha = rowAlpha(0) * (1f - t / .6f).coerceIn(0f, 1f); growFrom(1f + (k - 1f) * t) })
                    if (openRow) HomeRow(r, open, focusCol, lit = inRail && row == 0, labelAlpha = { ((tNow.value - .5f) * 2f).coerceIn(0f, 1f) }, modifier = Modifier.graphicsLayer {
                        val t = tNow.value; translationY = rowY(0).spx; alpha = rowAlpha(0) * ((t - .15f) / .45f).coerceIn(0f, 1f); growFrom((1f + (k - 1f) * t) / k) })
                }
            }
        }
        // the way down: more rows below
        if (rows.size > 1) NavChevron(ChevronDir.Down, Modifier.align(Alignment.BottomCenter).padding(bottom = 2.px).graphicsLayer {
            alpha = if (collapsed) (if (row < rows.size - 1) .8f else 0f) else if (inRail) 1f else .5f
        })
    }
}

