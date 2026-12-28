package im.wills.mirror.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.scale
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

internal const val EDGE = 72f
/** Top of the Home posters. */
internal const val ROW_Y = 824f
// Round 7: the row pages, so a page must fill the width exactly: 11 posters with the 26.4 gap across 1776.
internal const val HOME_PER = 11
internal const val POSTER_W = (1920f - 2 * EDGE - (HOME_PER - 1) * 26.4f) / HOME_PER // ≈ 137.5
internal const val POSTER_H = POSTER_W * 1.5f

/** The art fills the width (round 23: the clock and menu that sat beside it are in the side menu now); its bottom sits one poster gap above the row. */
private val CARD_RECT = Rect(EDGE, EDGE, 1920f - 2 * EDGE, ROW_Y - 26.4f - EDGE)
/** Sides switched: the art to the right of the clock and buttons. */
private val SWITCHED_RECT = Rect(PAGE_X_BIG, EDGE, 1920f - EDGE - PAGE_X_BIG, CARD_RECT.h)

/** filter: blur(48px) brightness(.34) saturate(1.15) */
val blurBgFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply {
        setToSaturation(1.15f)
        timesAssign(ColorMatrix(floatArrayOf(.34f, 0f, 0f, 0f, 0f, 0f, .34f, 0f, 0f, 0f, 0f, 0f, .34f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    }
)

private val SHADE = Brush.verticalGradient(0f to Color.Black.copy(.25f), 1f to Color.Black.copy(.55f))

/** .bg-blur + .bg-shade: the blurred, darkened backdrop behind Home-like screens, drawn in one go. */
@Composable
fun BlurBackdrop(url: String?, heavyShade: Boolean = false, shade: Boolean = true) {
    val pic = rememberPicture(url, blurred = true)
    Box(Modifier.fillMaxSize().graphicsLayer { clip = true }.drawBehind {
        scale(1.15f) { with(pic) { paint(blurBgFilter) } }
        if (shade) if (heavyShade) drawRect(Color.Black.copy(.38f)) else drawRect(SHADE)
    })
}

/** .home::after: dark fade along the bottom edge. */
@Composable
fun BottomFade(modifier: Modifier) {
    Box(modifier.fillMaxWidth().height(170.px).background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(.92f))))
}

/** Home's endless row: the first page is Tmdb.home(); later pages come from Tmdb.homePage. */
object HomeFeed {
    private var feed: im.wills.mirror.data.Endless? = null
    private var base: List<Item>? = null
    fun of(first: List<Item>): im.wills.mirror.data.Endless {
        val f = feed
        if (f != null && base === first) return f
        base = first
        return im.wills.mirror.data.Endless({ p -> Tmdb.homePage(p) }, first, 1).also { feed = it }
    }
}

// ---------- Collapsing cinema (round 19 concept 02, built round 20) ----------

// Rows open: Will's pick from the round 21 mockups, "Library size" (sizes.py there has the sums).
/** The hero once the rows are open; the focused title's info sits beside it. */
internal val HERO_SMALL = Rect(EDGE, EDGE, 228f * 16f / 9f, 228f)
internal const val INFO_X = EDGE + 228f * 16f / 9f + 48f
internal const val INFO_LOGO_H = 68f
/** From a row's label to its cards. */
internal const val LABEL_H = 52f
/** Where a row's top (its label) sits: at rest the first row's cards line up with today's Home row. */
internal const val REST_Y = ROW_Y - LABEL_H
private const val SLOT_STEP = 366f

/** The cards of a row, and how many make a page (pages always fill the width exactly). */
internal class RowSize(val w: Float, val h: Float, val gap: Float, val per: Int) { val step get() = w + gap }
/** Landscape cards at rest: six to a page. */
internal val LAND_W = (1920f - 2 * EDGE - 5 * 26.4f) / 6
internal val LAND_H = LAND_W * 9f / 16f
internal val POSTERS_REST = RowSize(POSTER_W, POSTER_H, 26.4f, HOME_PER)
private val LAND_REST = RowSize(LAND_W, LAND_H, 26.4f, 6)
/** Open: Library's own posters, eight across, and landscape cards four across. */
private val POSTERS_OPEN = RowSize(L_W, L_H, L_GAP, L_COLS)
private val LAND_OPEN = ((1920f - 2 * EDGE - 3 * 26.4f) / 4).let { RowSize(it, it * 9f / 16f, 26.4f, 4) }

internal fun ExtRow.wide() = id == "cw" || id == "up"
internal fun ExtRow.size(open: Boolean) = if (wide()) (if (open) LAND_OPEN else LAND_REST) else if (open) POSTERS_OPEN else POSTERS_REST
/** Label height on screen of the focused row, and of the one above it (landscape rows are a little shorter, so they sit lower). */
internal fun ExtRow.slotB() = if (wide()) 696f else 688f
private fun ExtRow.slotA() = if (wide()) 335f else 322f
internal fun ExtRow.openY(d: Float) = when {
    d >= 0f -> slotB() + d * SLOT_STEP
    d >= -1f -> slotB() + (slotB() - slotA()) * d
    else -> slotA() + (d + 1f) * SLOT_STEP
}
/** Decodes page [p] of a row (posters, or stills and their logos) and waits for it, so rows are readied in order. */
internal suspend fun warmPage(r: ExtRow, p: Int, z: RowSize) {
    val cards = r.cards.drop(p * z.per).take(z.per)
    if (cards.isEmpty()) return
    if (r.wide()) { cards.forEach { Images.warmLogo(it.item) }; Images.warmStillsNow(cards.map { it.art }, z.w, z.h) }
    else Images.warmPostersNow(cards.map { it.item }, z.w, z.h)
}

/** Home's rows, and what loads them: Continue watching straight from the box, Trending, the personal rows once TMDB answers. */
@Composable
internal fun rememberHomeRows(c: Cinema, items: List<Item>?): List<ExtRow> {
    // Trending keeps filling as you go (round 15)
    val feed = items?.let { HomeFeed.of(it) }
    val trend = remember(feed) { feed?.let { f -> ExtRow("trend", "Trending this week", f.items.map { ExtCard(it, it.backdrop, it.year) }, feed = f) } }
    val stamp = im.wills.mirror.data.Library.progress.intValue
    val cw = remember(stamp) { HomeExtData.continueCards() }
    var ext by remember { mutableStateOf(HomeExtData.peek()) }
    LaunchedEffect(stamp) { ext = runCatching { HomeExtData.build() }.getOrNull() ?: ext }
    // Will (round 20): Continue watching first, then Recommended and the other rows. With nothing to resume,
    // Trending opens the list (it's what the artwork shows). The catalog rows after these are Will's pick (to come).
    return remember(cw, ext, trend, c) {
        val e = ext.orEmpty().associateBy { it.id }
        buildList {
            if (cw.isNotEmpty()) add(ExtRow("cw", "Continue watching", cw, personal = true))
            else trend?.let { add(it) }
            e["up"]?.let { add(it) }
            e["rec"]?.let { add(it) }
            e["because"]?.let { add(it) }
            if (cw.isNotEmpty()) trend?.let { add(it) }
            e["lib"]?.let { add(it) }
        }.also { c.rows = it; c.list = feed?.items }
    }
}

/**
 * Home. At rest: the big artwork across the page and the first row under it (Continue watching when there's something
 * to resume, otherwise Trending). Focus is always on a poster; Left from a row's first one, or Back, opens the side
 * menu. Down from the first row collapses the cinema: the art shrinks to the top left, the title's logo, line and
 * synopsis appear beside it, and the rows come up two at a time at Library size (the one above, and the focused one). Up from the second row opens it out again.
 * Everything that moves is in Cinema.kt; nothing here is composed again as focus moves.
 */
@Composable
fun HomeScreen(nav: Nav, entry: Entry) {
    var items by remember { mutableStateOf(Tmdb.peekHome()) }
    var error by remember { mutableStateOf(false) }
    /** A key has been pressed on Home: trailers wait for it, so none starts by itself when Mirror opens. */
    var touched by remember { mutableStateOf(false) }
    // Sides switched (Settings > Developer): the side menu, enlarged, stands to the left of the art while Home is at rest
    val switched = nav.side.switched
    val c = remember(switched) { if (switched) Cinema(SWITCHED_RECT).apply { edge = { nav.side.pageEdge() } } else Cinema(CARD_RECT) }
    val scope = rememberCoroutineScope()
    val greet = Greeting.phase.value

    /** Opened without internet: the message, whatever is still on the box. */
    val cut = Offline.atLaunch.value
    var failed by remember { mutableStateOf(false) }
    val app = androidx.compose.ui.platform.LocalContext.current
    val load: () -> Unit = {
        error = false
        scope.launch {
            try {
                val l = Offline.home()
                if (failed || Offline.atLaunch.value) { failed = false; Offline.back(nav, app) }
                items = l
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = true; failed = true }
        }
    }
    LaunchedEffect(cut) { if (items == null && !failed || cut && !error) load() }
    val rows = rememberHomeRows(c, items)
    val here = nav.focusOn(entry) // the menu has focus otherwise

    entry.cardSnap = { c.heroSnap() }
    entry.quick = { c.quick() }
    nav.side.homeRows = { c.open }
    if (switched) entry.putAway = { c.rest() }
    nav.handler(entry.uid) { k ->
        touched = true
        if (k == Key.Back) { nav.side.show(back = true); return@handler true }
        if (items == null || cut) { if (k == Key.Ok) Offline.retry(load) else if (k == Key.Left) nav.side.show(); return@handler true }
        val r = c.cur ?: return@handler true
        val row = c.row; val col = c.col(r)
        c.step(scope)
        when (k) {
            Key.Up -> if (row > 0) c.rowId = c.rows[row - 1].id
            Key.Down -> c.rows.getOrNull(row + 1)?.let { c.rowId = it.id }
            Key.Left -> if (col > 0) c.cols[r.id] = col - 1 else nav.side.show()
            Key.Right -> if (col < r.cards.size - 1) c.cols[r.id] = col + 1 else r.feed?.more()
            // Continue watching carries on with it: the last stream, or the sources (Settings > Playback)
            Key.Ok -> c.card?.let { if (r.id == "cw") nav.play(it.item) else nav.open(it.item, c.heroSnap()) }
            else -> {}
        }
        true
    }

    // under the greeting, Home builds only once its first screen is in memory, so it can't appear piece by piece
    if (greet == GreetPhase.Hold && (!Greeting.prepared.value || cut)) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        return
    }
    if (items == null || rows.isEmpty() || cut) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { if (greet == GreetPhase.Done) Loading(error, load) }
        return
    }

    CinemaMotion(c)
    Box(Modifier.fillMaxSize()) {
        CinemaBackdrop(c)
        Box(Modifier.fillMaxSize().then(if (switched) Modifier.sideHome(nav) { c.t.value } else Modifier.sidePage(nav))) {
            CinemaInfo(c)
            // Trailers only play at rest
            CinemaArt(c, trailer = { here.value && touched && Greeting.phase.value == GreetPhase.Done && nav.top === entry })
            CinemaCaption(c, held = { nav.logoHeld(entry) })
            CinemaRows(c, here = { here.value }, edgeLeft = { nav.side.enabled && !nav.side.big })
            // the way down: more rows below
            NavChevron(ChevronDir.Down, Modifier.align(Alignment.BottomCenter).padding(bottom = 2.px).graphicsLayer {
                alpha = if (c.row >= c.rows.size - 1) 0f else if (c.open) .8f else 1f
            })
        }
    }
}
