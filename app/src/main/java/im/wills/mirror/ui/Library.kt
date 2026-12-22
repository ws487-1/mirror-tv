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

// Layout: two rows of eight large posters along the bottom with the same 72 px margin left, right and bottom and one
// even gap between posters; "Library" and the All / Movies / Series tabs top left; the focused title's artwork top
// right, ending one poster gap above the posters, with its details to the left of it.
/** All / Movies / Series (Library's tabs; Explore uses the same ids). */
val EXPLORE_TABS = listOf("all" to "All", "movie" to "Movies", "tv" to "Series")

internal const val L_EDGE = 72f
internal const val L_COLS = 8
internal const val L_PER = 16
internal const val L_W = 196f
internal val L_GAP = (1920f - 2 * L_EDGE - L_COLS * L_W) / (L_COLS - 1) // ≈ 29.7
internal const val L_H = 294f
internal val L_TOP = 1080f - L_EDGE - 2 * L_H - L_GAP // ≈ 390
internal val L_PAGE_W = L_COLS * (L_W + L_GAP) + 120f
internal val L_ART = Rect(1920f - L_EDGE - 512f, L_EDGE, 512f, 288f)
internal val L_INFO_X = 760f - L_W - L_GAP // one poster column further left than v6, for more synopsis

internal const val L_LOGO_H = 92f

private object LibraryState { val tab = mutableIntStateOf(0); val fi = mutableIntStateOf(0) }

/** Library: saved titles, newest first, as pages of 8 x 2 posters. Right past the last column turns the page. */
@Composable
fun LibraryScreen(nav: Nav, entry: Entry) {
    var tab by LibraryState.tab
    var fiState by LibraryState.fi
    var zone by remember { mutableStateOf("grid") } // tabs | grid
    val tabId = EXPLORE_TABS[tab].first
    val items = Library.saved.filter { tabId == "all" || it.type == tabId }
    if (items.isEmpty() && zone == "grid" && Library.saved.isNotEmpty()) zone = "tabs"
    val fi = fiState.coerceIn(0, maxOf(0, items.size - 1))
    val page = fi / L_PER
    val item = items.getOrNull(fi)
    val art = remember { ArtState() }
    fun snap() = art.snap(L_ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f)

    var info by remember { mutableStateOf<List<String>>(emptyList()) }
    var rating by remember { mutableStateOf<im.wills.mirror.data.Ratings?>(null) }
    // the info line comes from the shared cache, filled for the whole page ahead of time (no pop-in while moving)
    fun libInfo(it: im.wills.mirror.data.Item, inf: Tmdb.Info?) = inf?.parts?.let { p -> if (it.type == "tv" && p.size < 3) p.take(1) + "Series" + p.drop(1) else p }
        ?: listOfNotNull(it.year.ifEmpty { null }, if (it.type == "tv") "Series" else "Movie")
    LaunchedEffect(item?.key) {
        val it = item ?: return@LaunchedEffect
        val cached = Tmdb.peekInfo(it)
        info = libInfo(it, cached); rating = cached?.ratings
        // neighbours' logos and quick artwork, so flicking through stays instant
        for (k in intArrayOf(1, -1, 2, -2, L_COLS, -L_COLS, 3)) items.getOrNull(fi + k)?.let { n ->
            Images.warmQuick(img(n.backdrop)); Images.warmLogo(n)
        }
        if (cached == null) { val inf = runCatching { Tmdb.info(it) }.getOrNull(); info = libInfo(it, inf); rating = inf?.ratings }
        delay(150)
        Images.prefetch(it)
    }
    LaunchedEffect(tabId, page, items.size) {
        items.drop(maxOf(0, (page - 1) * L_PER)).take(3 * L_PER).forEach { Images.warmQuick(img(it.backdrop)) }
        Tmdb.warmInfo(items.drop(page * L_PER).take(L_PER))
        Tmdb.warmInfo(items.drop(maxOf(0, (page - 1) * L_PER)).take(3 * L_PER))
    }

    // the first page's logos and quick artwork as soon as Library opens
    LaunchedEffect(tabId) { items.take(L_PER).forEach { Images.warmQuick(img(it.backdrop)); Images.warmLogo(it) } }

    entry.cardSnap = { snap() }
    entry.quick = { item?.takeIf { zone == "grid" }?.let { QuickTarget(it, libRect(fi), snap()) } }

    val here = !nav.side.open
    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { if (zone != "grid" && items.isNotEmpty()) zone = "grid" else nav.pop(); return@handler true }
        if (zone == "tabs") when (k) {
            Key.Left -> if (tab > 0) { tab--; fiState = 0 } else nav.side.show()
            Key.Right -> { tab = (tab + 1).coerceAtMost(EXPLORE_TABS.size - 1); fiState = 0 }
            Key.Down, Key.Ok -> if (items.isNotEmpty()) zone = "grid"
            else -> {}
        } else {
            val inPage = fi % L_PER
            val r = inPage / L_COLS
            val c = inPage % L_COLS
            when (k) {
                Key.Left -> if (c > 0) fiState = fi - 1 else if (page > 0) fiState = (fi - L_PER + L_COLS - 1).coerceAtMost(items.size - 1) else nav.side.show()
                Key.Right -> if (c < L_COLS - 1 && fi + 1 < items.size) fiState = fi + 1
                    else if ((page + 1) * L_PER < items.size) fiState = minOf(items.size - 1, (page + 1) * L_PER + r * L_COLS)
                Key.Up -> if (r > 0) fiState = fi - L_COLS else zone = "tabs"
                Key.Down -> if (r == 0 && fi + L_COLS < items.size) fiState = fi + L_COLS
                Key.Ok -> item?.let { nav.open(it, snap()) }
                else -> {}
            }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(item?.backdrop))
        // everything but the backdrop makes room for the side menu
        Box(Modifier.fillMaxSize().sidePage(nav)) {

        // title and tabs
        Column(Modifier.offset(L_EDGE.px, (L_EDGE - 14).px)) {
            T("Library", 64f, weight = 200, letterSpacingEm = -.01f)
            Row(Modifier.padding(top = 26.px)) {
                EXPLORE_TABS.forEachIndexed { n, (_, label) ->
                    if (n > 0) Spacer(Modifier.width(40.px))
                    val on = n == tab
                    val foc = here && zone == "tabs" && on
                    val c by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "lt")
                    val sc by animateFloatAsState(if (foc) 1.08f else 1f, tween(250, easing = Ease), label = "lts")
                    Column(Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) }) {
                        T(label, 28f, weight = 400, colorProducer = { c })
                        val bar by animateFloatAsState(if (on) 1f else 0f, tween(300, easing = Ease), label = "ltb")
                        Box(Modifier.padding(top = 9.px).size(26.px, 3.px).graphicsLayer { alpha = bar; scaleX = bar; transformOrigin = TransformOrigin(0f, .5f) }.clip(RoundedCornerShape(2.px)).background(Color.White))
                    }
                }
            }
            val count = items.size
            val pages = (count + L_PER - 1) / L_PER
            T((if (count == 1) "1 title" else "$count titles") + if (pages > 1) "  ·  page ${page + 1} of $pages" else "", 22f, color = Ink45, modifier = Modifier.padding(top = 18.px))
        }

        if (items.isEmpty()) {
            Column(Modifier.offset(L_EDGE.px, (L_TOP + 80).px)) {
                T(if (Library.saved.isEmpty()) "Your Library is empty" else "Nothing saved here yet", 34f, weight = 300)
                T("Use Save on a movie or series page and it will show up here.", 24f, color = Ink45, modifier = Modifier.padding(top = 12.px))
            }
            return@Box
        }

        // the focused title: its logo (or name) level with the top of the artwork, details under it
        if (item != null) {
            ArtCard(item, L_ART, art, hideLogo = nav.logoHeld(entry), radius = 6f, showLogo = false, res = "w780")
            var logoPath by remember(item.key) { mutableStateOf(Tmdb.cachedLogo(item)) }
            var logoDone by remember(item.key) { mutableStateOf(Tmdb.logoKnown(item)) }
            LaunchedEffect(item.key) {
                if (!logoDone) { logoPath = runCatching { Tmdb.logo(item.type, item.id) }.getOrNull(); logoDone = true }
            }
            val colW = L_ART.x - L_GAP - L_INFO_X
            Column(Modifier.offset(L_INFO_X.px, L_EDGE.px).width(colW.px)) {
                Box(Modifier.height(L_LOGO_H.px).width(colW.px)) {
                    val lp = logoPath
                    if (lp != null) LateLogo(img(lp), show = true, instant = true, maxW = 520f, maxH = L_LOGO_H, shadowAlpha = 0f)
                    else if (logoDone) T(item.title, 40f, weight = 400, color = Color.White, lineHeight = 1f, maxLines = 2, ellipsis = true,
                        modifier = Modifier.offset(y = (-.062f * 40f).px))
                }
                Row(Modifier.padding(top = 14.px).height(34.px), verticalAlignment = Alignment.CenterVertically) {
                    T(info.joinToString(" · "), 22f, weight = 400, color = Ink80)
                    rating?.let { RatingChips(it, 17f, lead = 16f) }
                }
                T(item.overview, 22f, color = Ink80, lineHeight = 1.5f, maxLines = 4, ellipsis = true, modifier = Modifier.padding(top = 10.px))
            }
        }

        // posters
        val pageX by animateFloatAsState(-page * L_PAGE_W, tween(RAIL_MS + 120, easing = RailEase), label = "lp")
        Box(Modifier.offset(0.px, (L_TOP - 24).px).size(1920.px, (2 * L_H + L_GAP + 48).px).graphicsLayer { clip = true }) {
            Box(Modifier.offset(L_EDGE.px, 24.px).graphicsLayer { translationX = pageX.spx }) {
                for (pg in (page - 1)..(page + 1)) {
                    if (pg < 0) continue
                    for (j in 0 until L_PER) {
                        val n = pg * L_PER + j
                        val it = items.getOrNull(n) ?: break
                        val x = pg * L_PAGE_W + (j % L_COLS) * (L_W + L_GAP)
                        val y = (j / L_COLS) * (L_H + L_GAP)
                        key(it.key) { Box(Modifier.offset(x.px, y.px)) { Poster(it, L_W, L_H, lit = here && n == fi && zone == "grid", near = abs(pg - page) <= 1, litScale = 1.05f) } }
                    }
                }
            }
        }
        val midY = L_TOP + L_H + L_GAP / 2
        PageArrow(L_EDGE / 2, midY, left = true, on = page > 0)
        PageArrow(1920f - L_EDGE / 2, midY, left = false, on = (page + 1) * L_PER < items.size)
        }
    }
}
