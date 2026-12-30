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
import androidx.compose.runtime.IntState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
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

private val MENU = SECTIONS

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
    val sel = remember { mutableIntStateOf(0) }
    val c = remember { Cinema(CARD_RECT).apply { menu = true } }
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
    LaunchedEffect(items) { snapshotFlow { c.feat }.collect { c.list?.let { _ -> items?.let { HomeFeed.of(it).near(c.feat, 3 * HOME_PER) } } } }

    // Will (round 13): resting on a menu button gets that page ready, so it opens complete
    LaunchedEffect(Unit) {
        snapshotFlow { sel.intValue to c.menu }.collectLatest { (i, menu) ->
            if (!menu) return@collectLatest
            delay(150)
            nav.side.warm(MENU[i].screen)
        }
    }
    // Slowly cycle the featured artwork while the menu has focus, once the greeting is done.
    LaunchedEffect(items != null, greet, im.wills.mirror.data.Settings.shuffle.value) {
        val every = im.wills.mirror.data.Settings.shuffle.value // Settings > Home artwork changes every (0 = never)
        if (items == null || greet != GreetPhase.Done || every <= 0) return@LaunchedEffect
        snapshotFlow { sel.intValue to c.menu }.collectLatest { (_, menu) -> while (menu) { delay(every * 1000L); if (nav.top === entry) c.feat++ } }
    }

    entry.cardSnap = { c.heroSnap() }
    entry.quick = { c.quick() }
    /** The card under the menu: where Down from Settings lands (the page on screen, nearest the button). */
    fun underMenu(r: ExtRow): Int {
        val z = r.size(false)
        val page = (c.col(r) / z.per) * z.per
        val i = kotlin.math.round((MENU_X + 80f - EDGE - z.w / 2) / z.step).toInt().coerceIn(0, z.per - 1)
        return (page + i).coerceAtMost(maxOf(0, r.cards.size - 1))
    }
    fun enterRow0(at: Int?) {
        val r = c.rows.firstOrNull() ?: return
        c.rowId = r.id
        if (at != null) c.cols[r.id] = at
        c.menu = false
    }
    /** Back to the menu, at its last button; the slideshow carries on from the title you were on. */
    fun toMenu(r: ExtRow) { if (r.id == "trend") c.feat = c.col(r); sel.intValue = MENU.size - 1; c.menu = true }

    nav.handler(entry.uid) { k ->
        if (items == null || cut) { if (k == Key.Ok) Offline.retry(load); return@handler k != Key.Back }
        c.step(scope)
        if (c.menu) {
            val r0 = c.rows.firstOrNull()
            // the row under the art follows the slideshow when it's Trending
            val featCol = if (r0?.id == "trend") c.focusCol(r0) else null
            when (k) {
                Key.Up -> sel.intValue = (sel.intValue - 1).coerceAtLeast(0)
                // Will (round 11): Down from Settings lands on the card nearest the button, Left on the featured title
                Key.Down -> if (sel.intValue == MENU.size - 1) { if (r0 != null) { if (featCol != null) c.cols[r0.id] = featCol; enterRow0(underMenu(r0)) } } else sel.intValue++
                Key.Left -> enterRow0(featCol)
                Key.Ok -> MENU[sel.intValue].screen.let { if (it == Screen.Home) enterRow0(featCol) else nav.push(it) }
                Key.Back -> return@handler false // Back on Home leaves the app
                else -> {}
            }
        } else {
            val r = c.cur ?: return@handler true
            val row = c.row; val col = c.col(r)
            when (k) {
                Key.Up -> if (row == 0) toMenu(r) else c.rowId = c.rows[row - 1].id
                Key.Back -> if (row > 0) c.rowId = c.rows[0].id else toMenu(r)
                Key.Down -> c.rows.getOrNull(row + 1)?.let { c.rowId = it.id }
                Key.Left -> if (col > 0) c.cols[r.id] = col - 1
                Key.Right -> if (col < r.cards.size - 1) c.cols[r.id] = col + 1 else r.feed?.more()
                // Continue watching carries on with it: the last stream, or the sources (Settings > Playback)
                Key.Ok -> c.card?.let { if (r.id == "cw") nav.play(it.item) else nav.open(it.item, c.heroSnap()) }
                else -> {}
            }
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
        CinemaInfo(c, right = 1420f)
        CinemaArt(c, trailer = { Greeting.phase.value == GreetPhase.Done && nav.top === entry })
        CinemaCaption(c, held = { nav.logoHeld(entry) })
        OriginalMenu(c, sel)
        CinemaRows(c, here = { true })
        // the way down: more rows below
        NavChevron(ChevronDir.Down, Modifier.align(Alignment.BottomCenter).padding(bottom = 2.px).graphicsLayer {
            alpha = if (c.rows.size < 2) 0f else if (c.open) (if (c.row < c.rows.size - 1) .8f else 0f) else if (c.menu) .5f else 1f
        })
    }
}

/**
 * Clock, date and menu: one column beside the art, its last button level with the art's bottom edge. When the rows open
 * the clock halves and moves to the right-hand corner, and the menu takes the full height of the small art.
 */
@Composable
private fun OriginalMenu(c: Cinema, sel: IntState) {
    val timeW = remember { mutableIntStateOf(0) }
    Box(Modifier.offset(MENU_X.px, EDGE.px).size((1920f - EDGE - MENU_X).px, CARD_RECT.h.px).graphicsLayer {
        val t = c.t.value
        val sc = 1f - .5f * t
        scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, 0f)
        translationX = (this.size.width - .5f * timeW.intValue) * t
        translationY = -17.spx * t // its digits level with the art's top
    }) {
        Clock(size = 149f, dateAlpha = { (1f - 2f * c.t.value).coerceIn(0f, 1f) }, onTimeWidth = { timeW.intValue = it })
    }
    MENU.forEachIndexed { i, m ->
        val on by remember { derivedStateOf { i == sel.intValue && c.menu } }
        val color = animateColorAsState(if (on) Color.White else Ink60, tween(160, easing = CssEase), label = "c")
        val rest = CARD_RECT.y + CARD_RECT.h - (MENU.size - i - .5f) * MENU_ROW_H // the button's middle
        val open = MENU_FIRST_OPEN + i * MENU_ROW_H_OPEN
        Box(Modifier.offset(MENU_X.px, (rest - MENU_ROW_H / 2).px).height(MENU_ROW_H.px).graphicsLayer {
            val t = c.t.value
            translationY = ((open - rest) * t).spx
            val sc = 1f + (MENU_TEXT_OPEN / MENU_TEXT - 1f) * t
            scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f)
        }.item(m.label) { on }, contentAlignment = Alignment.CenterStart) {
            T(m.label, MENU_TEXT, weight = 300, colorProducer = { color.value })
        }
    }
}
