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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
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

private const val EDGE = 72f
/** Top of the Home posters. */
private const val ROW_Y = 824f
// Round 7: the row pages, so a page must fill the width exactly: 11 posters with the 26.4 gap across 1776.
private const val HOME_PER = 11
internal const val POSTER_W = (1920f - 2 * EDGE - (HOME_PER - 1) * 26.4f) / HOME_PER // ≈ 137.5
internal const val POSTER_H = POSTER_W * 1.5f
private const val POSTER_STEP = POSTER_W + 26.4f

/** The poster slot under the menu's buttons (nearest the middle of "Settings"): where Down from it lands. */
private val MENU_POSTER = (((CARD_RECT_RIGHT + 26.4f + 80f) - EDGE - POSTER_W / 2) / POSTER_STEP).let { kotlin.math.round(it).toInt() }.coerceIn(0, HOME_PER - 1)
private const val CARD_RECT_RIGHT = 1368f + EDGE

private class MenuEntry(val id: String, val label: String)

private val MENU = listOf(
    MenuEntry("home", "Home"),
    MenuEntry("explore", "Explore"),
    MenuEntry("search", "Search"),
    MenuEntry("saved", "Library"),
    MenuEntry("settings", "Settings"),
)

/** Round 5: 72px from the left and top; its bottom sits one poster gap above the row. */
val CARD_RECT = Rect(EDGE, EDGE, 1368f, ROW_Y - 26.4f - EDGE)

/** filter: blur(48px) brightness(.34) saturate(1.15) */
val blurBgFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply {
        setToSaturation(1.15f)
        timesAssign(ColorMatrix(floatArrayOf(.34f, 0f, 0f, 0f, 0f, 0f, .34f, 0f, 0f, 0f, 0f, 0f, .34f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    }
)

/** .bg-blur + .bg-shade: the blurred, darkened backdrop behind Home-like screens. */
@Composable
fun BlurBackdrop(url: String?, heavyShade: Boolean = false, shade: Boolean = true) {
    val blur = ((48f - .5f) / .57735f).spx
    Box(Modifier.fillMaxSize().graphicsLayer { renderEffect = BlurEffect(blur, blur, TileMode.Decal); scaleX = 1.15f; scaleY = 1.15f }) {
        // blurred this much, the small quick image looks the same as the full one, and it changes instantly
        QuickArt(url, Modifier.fillMaxSize(), colorFilter = blurBgFilter)
    }
    if (shade) Box(
        Modifier.fillMaxSize().background(
            if (heavyShade) Brush.verticalGradient(0f to Color.Black.copy(.38f), 1f to Color.Black.copy(.38f))
            else Brush.verticalGradient(0f to Color.Black.copy(.25f), 1f to Color.Black.copy(.55f))
        )
    )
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

/** Home: clock and menu on the right, the featured artwork card on the left, the trending row underneath. */
@Composable
fun HomeScreen(nav: Nav, entry: Entry) {
    var items by remember { mutableStateOf(Tmdb.peekHome()) }
    var error by remember { mutableStateOf(false) }
    var sel by remember { mutableIntStateOf(0) }
    var inRail by remember { mutableStateOf(false) }
    var col by remember { mutableIntStateOf(0) }
    var feat by remember { mutableIntStateOf(0) }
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

    // Will (round 15): the row keeps filling with more trending titles as you go, until TMDB runs out (then it wraps)
    val feed = items?.let { HomeFeed.of(it) }
    val list: List<Item>? = feed?.items
    val n = list?.size?.coerceAtLeast(1) ?: 1
    // Round 2: the featured artwork cycles through every title in the row.
    // col and feat count along an endless row: the title is list[pos % n] (round 5: the row wraps around)
    val pos = if (inRail) col else feat
    // Will (round 13): the artwork follows the focus exactly, however fast you scroll. The small quick image of every
    // title in the row is kept decoded, so each step swaps it in the same frame; the full image only decodes once focus rests.
    val heroPos = pos
    val cur = heroPos % n
    LaunchedEffect(feed, pos, list?.size) { feed?.near(pos, 3 * HOME_PER) }
    // Developer settings > Home: resume first (round 14 home-8): up to two Continue watching cards open the row
    val resumeMode = im.wills.mirror.data.Settings.devHome.value == "resume"
    var resume by remember { mutableStateOf(HomeExtData.peek()?.firstOrNull { it.id == "cw" }?.cards?.take(2) ?: emptyList()) }
    LaunchedEffect(resumeMode, im.wills.mirror.data.Library.progress.intValue) {
        if (resumeMode) resume = runCatching { HomeExtData.build() }.getOrNull()?.firstOrNull { it.id == "cw" }?.cards?.take(2) ?: emptyList()
    }
    val rN = if (resumeMode) resume.size else 0
    var rIdx by remember { mutableIntStateOf(-1) } // focused resume card, -1 = on the posters
    if (rIdx >= rN) rIdx = -1
    val resumeCard = if (inRail && rIdx >= 0) resume.getOrNull(rIdx) else null
    val shown: Item? = resumeCard?.item ?: list?.getOrNull(cur)

    // Keep the neighbours of the focused item warm (backdrops + logos).
    LaunchedEffect(list) { list?.forEach { Images.warmQuick(img(it.backdrop)) } }
    LaunchedEffect(list, cur) {
        if (list == null) return@LaunchedEffect
        delay(220) // only once focus rests: full decodes while scrolling would slow the quick swaps
        for (d in intArrayOf(0, 1, -1, 2, -2, 3)) list.getOrNull(((cur + d) % list.size + list.size) % list.size)?.let { Images.warm(it) }
    }

    // The menu rests on Explore: get its first screen ready
    // the extension's rows get ready while you're on Home's posters
    LaunchedEffect(inRail) { if (inRail && im.wills.mirror.data.Settings.devHomeExt.value != "off") { delay(400); runCatching { HomeExtData.build() } } }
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

    entry.cardSnap = { art.snap(CARD_RECT) }

    nav.handler(entry.uid) { k ->
        val l = items
        if (l == null) { if (k == Key.Ok) load(); return@handler k != Key.Back }
        if (!inRail) {
            when (k) {
                Key.Up -> sel = (sel - 1).coerceIn(0, MENU.size - 1)
                // Will (round 11): Down from Settings lands on the poster nearest the button (on the page on screen),
                // Left lands on the featured title (the one behind the artwork), Right does nothing.
                Key.Down -> if (sel == MENU.size - 1) { col = (feat / HOME_PER) * HOME_PER + MENU_POSTER; inRail = true } else sel++
                Key.Left -> { col = feat; inRail = true }
                Key.Right -> {}
                Key.Ok -> when (MENU[sel].id) {
                    "home" -> { col = feat; inRail = true; if (rN > 0) rIdx = 0 }
                    "explore" -> nav.push(Screen.Browse("explore"))
                    "search" -> nav.push(Screen.Search)
                    "saved" -> nav.push(Screen.Browse("saved"))
                    "settings" -> nav.push(Screen.Settings)
                }
                Key.Back -> return@handler false // Back on Home leaves the app
                else -> {}
            }
        } else {
            when (k) {
                // the featured title becomes the one you were on, so the row stays where it is
                // Up returns to the menu at its last button (Settings)
                Key.Up, Key.Back -> { feat = col; sel = MENU.size - 1; inRail = false; rIdx = -1 }
                // Left stops at the first poster: only Up goes back to the menu (round 8)
                Key.Left -> if (rIdx > 0) rIdx-- else if (rIdx == 0) {} else if (col > 0) col-- else if (rN > 0) rIdx = rN - 1
                Key.Right -> if (rIdx >= 0) { if (rIdx < rN - 1) rIdx++ else { rIdx = -1; col = 0 } } else col++
                Key.Ok -> if (resumeCard != null) nav.open(resumeCard.item, art.snap(CARD_RECT)) else nav.open(l[col % l.size], art.snap(CARD_RECT))
                // Down: Home's extension (Continue watching, recommendations...), unless switched off in Developer settings
                Key.Down -> if (im.wills.mirror.data.Settings.devHomeExt.value != "off") nav.push(Screen.HomeExt)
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

    // Home's elements stay hidden under the greeting and fade in once its text has gone.
    // one shared fade for everything (the greeting drives it); with no greeting, all is simply there
    // (the greeting's layer covers Home until it fades away, so Home itself needs no fade of its own)
    val content = Modifier

    Box(Modifier.fillMaxSize()) {
        BlurBackdrop(img(shown.backdrop))

        // Settings > Trailers on Home: only while focus rests on a poster (never during the artwork slideshow)
        var trailerOn by remember { mutableStateOf(false) }
        val trailerActive = inRail && greet == GreetPhase.Done && nav.top === entry
        Box(content) {
            ArtCard(shown, CARD_RECT, art, fadeMs = 260, hideLogo = nav.logoHeld(entry), fadeLogo = trailerOn, logos = im.wills.mirror.data.Settings.logosHome.value,
                logoBottom = if (resumeCard != null) ART_LOGO_BOTTOM + 78f else ART_LOGO_BOTTOM,
                video = { TrailerLayer(shown, trailerActive, im.wills.mirror.data.Settings.trailerHome.value, onPlaying = { trailerOn = it }) })
            resumeCard?.let { rc -> Column(Modifier.offset((CARD_RECT.x + ART_LOGO_LEFT).px, (CARD_RECT.y + CARD_RECT.h - ART_LOGO_BOTTOM - 64f).px)) {
                T(rc.line ?: rc.label, 26f, weight = 400, color = Color.White, shadow = logoShadow)
                Row(Modifier.padding(top = 14.px), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(360.px, 5.px).background(Color.White.copy(.25f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(rc.progress.coerceIn(0f, 1f)).background(Color.White)) }
                    rc.left?.let { l -> T(l, 22f, weight = 400, color = Ink80, modifier = Modifier.padding(start = 16.px)) }
                }
            } }
        }

        // Clock, date and menu: one column beside the art, one poster gap from it. Its left edge is fixed, so a wider
        // digit in the time never shifts it.
        Box(Modifier.fillMaxSize()) {
            Column(content.offset((CARD_RECT.x + CARD_RECT.w + 26.4f).px, EDGE.px)) {
                Clock(size = 149f)
                Column(Modifier.padding(top = 56.px), verticalArrangement = Arrangement.spacedBy(8.px)) {
                    MENU.forEachIndexed { i, m ->
                        val on = i == sel && !inRail
                        val curM = i == sel && inRail
                        val color by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "c")
                        val scale by animateFloatAsState(if (on) 1.07f else 1f, tween(300, easing = Ease), label = "s")
                        Box(Modifier.height(80.px), contentAlignment = Alignment.CenterStart) {
                            T(
                                m.label, 43f, weight = if (on) 400 else 300, colorProducer = { color },
                                modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) },
                            )
                        }
                    }
                }
            }
        }

        // The row: endless (it wraps around to the start). It follows the featured title too, so leaving it never jerks it back.
        if (rN > 0) ResumeRow(resume, rIdx, list, pos, inRail) else Box(content.offset(EDGE.px, ROW_Y.px)) {
            Rail(
                count = pos + 2 * HOME_PER + 1, step = POSTER_STEP, focus = pos, per = HOME_PER, width = 1920f - 2 * EDGE, height = POSTER_H,
                modifier = Modifier.offset((-12).px, (-12).px),
            ) { ci ->
                val it = list[ci % list.size]
                Poster(it, POSTER_W, POSTER_H, lit = ci == pos, near = abs(ci - pos) <= 2 * HOME_PER, litScale = 1.04f, outlined = inRail)
            }
        }
        // the row is endless, so Right always has more; Left has more once past the first page
        PageArrow(EDGE / 2, ROW_Y + POSTER_H / 2, left = true, on = inRail && (if (rN > 0) rIdx < 0 && resumePage(rN, pos) > 0 else pos >= HOME_PER))
        PageArrow(1920f - EDGE / 2, ROW_Y + POSTER_H / 2, left = false, on = true)
        // the way down into Home's extension
        if (im.wills.mirror.data.Settings.devHomeExt.value != "off")
            NavChevron(ChevronDir.Down, Modifier.align(Alignment.BottomCenter).padding(bottom = 2.px).graphicsLayer { alpha = if (inRail) 1f else .5f })

    }
}


// ---------- Resume first (round 14 home-8, Developer settings) ----------
private val RES_W = POSTER_H * 16f / 9f
private const val RES_GAP = 26.4f
private fun resumeBlock(n: Int) = n * (RES_W + RES_GAP) + 18f
/** Posters that fit on the first page beside the resume cards. */
private fun firstFit(n: Int) = maxOf(0, ((1920f - 2 * EDGE - resumeBlock(n) + RES_GAP) / POSTER_STEP).toInt())
fun resumePage(n: Int, pos: Int): Int { val f = firstFit(n); return if (pos < f) 0 else 1 + (pos - f) / HOME_PER }
private fun resumePageX(n: Int, page: Int): Float = if (page == 0) 0f else resumeBlock(n) + (firstFit(n) + (page - 1) * HOME_PER) * POSTER_STEP

/** The row with your resume cards first, a thin divider, then the picks; it pages like every row (no half posters). */
@Composable
private fun ResumeRow(resume: List<ExtCard>, rIdx: Int, list: List<Item>, pos: Int, inRail: Boolean) {
    val n = resume.size
    val page = if (rIdx >= 0) 0 else resumePage(n, pos)
    val tx by animateFloatAsState(-resumePageX(n, page), tween(RAIL_MS + 140, easing = RailEase), label = "rr")
    val b = resumeBlock(n)
    Box(Modifier.offset((EDGE - 12f).px, (ROW_Y - 12f).px).size((1920f - 2 * EDGE + 24f).px, (POSTER_H + 24f).px).graphicsLayer { clip = true }) {
        Box(Modifier.offset(12.px, 12.px).graphicsLayer { translationX = tx.spx }) {
            if (page <= 1) resume.forEachIndexed { i, c ->
                val lit = inRail && i == rIdx
                val sc by animateFloatAsState(if (lit) 1.04f else 1f, tween(300, easing = Ease), label = "rc")
                Box(Modifier.offset((i * (RES_W + RES_GAP)).px, 0.px).size(RES_W.px, POSTER_H.px).graphicsLayer { scaleX = sc; scaleY = sc }
                    .outline(lit, 4f, 6f).clip(RoundedCornerShape(6.px)).background(Color(0xFF111111))) {
                    coil3.compose.AsyncImage(model = (c.art ?: c.item.backdrop)?.let { a -> if (a.startsWith("http")) a else "https://image.tmdb.org/t/p/w780$a" }, contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Color.Black.copy(.7f))))
                    T(c.item.title, 30f, weight = 500, maxLines = 1, modifier = Modifier.align(Alignment.BottomStart).padding(start = 18.px, bottom = 20.px))
                    if (c.progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(c.progress.coerceIn(0f, 1f)).height(5.px).background(Color.White))
                }
            }
            if (page <= 1) Box(Modifier.offset((b - 18f + 4f).px, (POSTER_H * .1f).px).size(2.px, (POSTER_H * .8f).px).background(Color.White.copy(.25f)))
            val from = maxOf(0, pos - 2 * HOME_PER); val to = pos + 2 * HOME_PER
            for (ci in from..to) {
                val it = list.getOrNull(ci % maxOf(1, list.size)) ?: continue
                key(ci) { Box(Modifier.offset((b + ci * POSTER_STEP).px, 0.px)) { Poster(it, POSTER_W, POSTER_H, lit = inRail && rIdx < 0 && ci == pos, litScale = 1.04f, outlined = inRail) } }
            }
        }
    }
}
