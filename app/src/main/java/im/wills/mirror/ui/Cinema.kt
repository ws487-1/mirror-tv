package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import im.wills.mirror.data.Item
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

// The moving parts of Home, shared by today's one (Home.kt) and the original (HomeOriginal.kt): the art that shrinks into
// the corner, the title's logo or info with it, and the rows that travel.
//
// Why it's built like this (Will, v43: the animations must be smooth). A TV box has 16 ms to draw a frame, and building or
// measuring anything takes longer than that. So nothing is built when a key is pressed: every row, both sizes of the first
// one, the next page of posters and the neighbouring titles' logos and texts are already there, invisible. They're put
// there a little at a time while the remote rests. A key press then only starts springs, and each frame only moves layers.

/** Where focus is on Home, and how far everything has got on its way there. Read it in drawing and in small derived states only. */
internal class Cinema(val hero: Rect) {
    /** Where the big art's left edge is right now: Sides switched moves it with the buttons beside it. Its right edge stays. */
    var edge: () -> Float = { hero.x }
    fun heroNow(): Rect { val x = edge(); return if (x == hero.x) hero else Rect(x, hero.y, hero.x + hero.w - x, hero.h) }
    /** Back to rest at once, unseen: the next change of row jumps instead of gliding, until a key moves focus again. */
    var jump = false; private set
    fun rest() { if (open) { jump = true; rowId = null } }

    var rows by mutableStateOf<List<ExtRow>>(emptyList())
    var rowId by mutableStateOf<String?>(null)
    val cols = mutableStateMapOf<String, Int>()
    /** Trending: what the art shows with nothing focused. */
    var list by mutableStateOf<List<Item>?>(null)
    /** Original Home: its menu has focus, and the art is a slideshow of Trending at [feat]. */
    var menu by mutableStateOf(false)
    var feat by mutableIntStateOf(0)
    /** Steps coming faster than you can read: logos and texts wait for the end of it. */
    var run by mutableStateOf(false); private set
    var trailerOn by mutableStateOf(false)

    /** 0 = at rest, 1 = the rows are open. */
    val t = Animatable(0f, 1f / 4000)
    /** The focused row, on its way. */
    val fr = Animatable(1f, 1f / 4000)

    val row get() = rows.indexOfFirst { it.id == rowId }.coerceAtLeast(0)
    val cur get() = rows.getOrNull(row)
    fun col(r: ExtRow) = (cols[r.id] ?: 0).coerceIn(0, maxOf(0, r.cards.size - 1))
    /** The card a row shows as its focused one. */
    fun focusCol(r: ExtRow) = if (menu && r.id == "trend" && rows.firstOrNull()?.id == "trend") feat % maxOf(1, list?.size ?: 1) else col(r)
    val card get() = if (menu) null else cur?.let { it.cards.getOrNull(col(it)) }
    val shown: Item? get() = card?.item ?: list?.let { l -> if (l.isEmpty()) null else l[feat % l.size] }
    val open get() = !menu && row > 0
    /** The focused row's cards: only the first row is ever focused at rest. */
    val size get() = cur?.size(open = row > 0) ?: POSTERS_REST

    /** Where row [i] is right now, and how visible: rows leaving upwards fade as they pass the art; the next row down never peeks in at the bottom. */
    fun rowY(i: Int): Float { val r = rows.getOrNull(i) ?: return 2000f; val restY = REST_Y + i * 330f; return restY + (r.openY(i - fr.value) - restY) * t.value }
    fun rowAlpha(i: Int): Float { val y = rowY(i); return minOf(((y - 170f) / 150f).coerceIn(0f, 1f), ((1050f - y) / 300f).coerceIn(0f, 1f)) }

    private var last = 0L
    private var steps = 0
    /** A key moved focus. */
    fun step(scope: kotlinx.coroutines.CoroutineScope) {
        jump = false
        val now = Images.clock()
        if (now - last < 200) run = true
        last = now
        val n = ++steps
        if (run) scope.launch { delay(170); if (steps == n) run = false }
    }
    /** Waits until nothing moves and the remote rests: the moment to build something. */
    suspend fun calm() { while (true) { val w = last + 220 - Images.clock(); if (w > 0) delay(w) else if (t.isRunning || fr.isRunning) withFrameNanos { } else return } }

    fun heroSnap(): CardSnap {
        if (open) return CardSnap(HERO_SMALL)
        val it = shown ?: return CardSnap(hero)
        val a = ArtState()
        if (Settings.logosHome.value && !trailerOn) {
            a.logo = Images.peekLogo(img(Tmdb.cachedLogo(it)))
            if (a.logo == null && Tmdb.logoKnown(it) && Tmdb.cachedLogo(it) == null) a.text = it.title
        }
        return a.snap(hero, bottom = if (resume(card) != null) ART_LOGO_BOTTOM + 78f else ART_LOGO_BOTTOM)
    }
    /** At rest, a card you're part-way through shows where you are, on the art. */
    fun resume(c: ExtCard?) = c?.takeIf { cur?.personal == true && it.line != null || it.progress > 0f }

    /** The pop-up's poster (hold OK). */
    fun quick(): QuickTarget? {
        val r = cur ?: return null; val c = card ?: return null; val z = size
        val box = Rect(EDGE + (col(r) % z.per) * z.step, (if (open) r.slotB() else REST_Y) + LABEL_H, z.w, z.h)
        return QuickTarget(c.item, box.scaled(if (r.wide()) 1.05f else 1.04f), heroSnap(), resume = r.id == "cw")
    }
}

/** Home's movement: a spring without a bounce. Unlike a timed curve it answers in the first frame, and a second press mid-way carries the speed on. */
private fun <T> glide(threshold: T? = null) = spring<T>(dampingRatio = 1f, stiffness = 230f, visibilityThreshold = threshold)

/** Runs the springs, and keeps what's around focus in memory. */
@Composable
internal fun CinemaMotion(c: Cinema) {
    LaunchedEffect(c) { snapshotFlow { c.open }.collectLatest { if (c.jump) c.t.snapTo(if (it) 1f else 0f) else c.t.animateTo(if (it) 1f else 0f, glide()) } }
    LaunchedEffect(c) { snapshotFlow { c.row.coerceAtLeast(1) }.collectLatest { if (c.jump) c.fr.snapTo(it.toFloat()) else c.fr.animateTo(it.toFloat(), glide()) } }

    val rows = c.rows
    LaunchedEffect(c.list) { c.list?.toList()?.forEach { Images.warmQuick(img(it.backdrop)) } }
    // Will (v39): every row's posters are decoded before you reach them, at the size the row draws them. First the page
    // each row opens on, top row first; then, as you move, the page after the one you're on, here and in the next rows.
    LaunchedEffect(rows) {
        rows.forEach { r -> r.cards.take(2 * r.size(true).per).forEach { Images.warmQuick(img(it.item.backdrop)) } }
        rows.firstOrNull()?.let { warmPage(it, 0, it.size(false)) }
        for (r in rows) warmPage(r, 0, r.size(true))
    }
    LaunchedEffect(rows) {
        snapshotFlow { Triple(c.row, c.cur?.let { c.focusCol(it) } ?: 0, c.cur?.cards?.size) to c.menu }.collectLatest { (at, menu) ->
            val (row, col) = at
            val r = c.cur ?: return@collectLatest
            val z = c.size
            r.feed?.near(col, 2 * z.per)
            c.calm()
            c.shown?.let { Images.warm(it) }
            if (menu) { val l = c.list ?: return@collectLatest; for (d in 1..2) l.getOrNull((c.feat + d) % maxOf(1, l.size))?.let { Images.warm(it) } }
            else for (d in intArrayOf(1, -1, 2, -2, 3)) r.cards.getOrNull(col + d)?.let { Images.warm(it.item) }
            warmPage(r, col / z.per + 1, z)
            // the first row changes size as the rows open
            if (row == 0) { val o = r.size(true); warmPage(r, col / o.per, o) }
            for (n in rows.drop(row + 1).take(2)) { val o = n.size(true); warmPage(n, c.col(n) / o.per, o); warmPage(n, c.col(n) / o.per + 1, o) }
            Tmdb.warmInfo(r.cards.drop((col / z.per) * z.per).take(z.per).map { it.item })
            // focus has settled on a title: its Details page gets ready
            c.shown?.let { Images.prefetch(it) }
        }
    }
}

/** The blurred picture behind Home. */
@Composable
internal fun CinemaBackdrop(c: Cinema) {
    val url by remember { derivedStateOf { img(c.shown?.backdrop) } }
    BlurBackdrop(url)
}

/** A rounded window on the middle of the picture, [h] px tall. */
private class Window(private val h: Float, private val r: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val y = (size.height - h) / 2
        return Outline.Rounded(RoundRect(0f, y, size.width, y + h, CornerRadius(r)))
    }
}

private val SHADE_SIDE = Brush.horizontalGradient(0f to Color.Black.copy(.55f), .45f to Color.Transparent)

/**
 * The art, from the big card to the small one: always laid out as the whole 16:9 picture at the big card's width, then only
 * scaled, moved and cropped by its layer, so the move costs the same as moving any picture.
 */
@Composable
internal fun CinemaArt(c: Cinema, trailer: () -> Boolean) {
    val hero = c.hero
    val fullH = hero.w * 9f / 16f
    val url by remember { derivedStateOf { img(c.shown?.backdrop) } }
    val pic = rememberPicture(url, full = true, calm = { c.calm() })
    Box(Modifier.offset(hero.x.px, (hero.y + (hero.h - fullH) / 2).px).size(hero.w.px, fullH.px).graphicsLayer {
        val t = c.t.value
        val r = c.heroNow().lerp(HERO_SMALL, t)
        val s = r.w / hero.w
        scaleX = s; scaleY = s
        translationX = (r.x + r.w / 2 - hero.x - hero.w / 2).spx
        translationY = (r.y + r.h / 2 - hero.y - hero.h / 2).spx
        shape = Window((r.h / s).spx, (4f / s).spx); clip = true
    }.background(Color(0xFF0D0D0D)).drawBehind { with(pic) { paint() }; drawRect(SHADE_SIDE) }) {
        // the shade along the bottom: of the big card, and of the small one
        val a = 1f - (fullH - hero.h) / 2 / fullH; val h = hero.h / fullH
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - c.t.value }.background(remember { Brush.verticalGradient(a - .4f * h to Color.Transparent, a to Color.Black.copy(.5f)) }))
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = c.t.value }.background(remember { Brush.verticalGradient(.6f to Color.Transparent, 1f to Color.Black.copy(.5f)) }))
        if (Settings.trailerHome.value >= 0) Box(Modifier.align(Alignment.Center).size(hero.w.px, hero.h.px)) {
            val on by remember { derivedStateOf { trailer() && !c.menu && !c.open && c.t.value < .01f } }
            val item by remember { derivedStateOf { c.shown } }
            TrailerLayer(item, on, Settings.trailerHome.value, onPlaying = { c.trailerOn = it })
        }
    }
}

/**
 * What goes with the title in focus. The ones you could go to next are built ahead, one per frame and only at rest, so
 * moving on is a cross-fade of two finished layers.
 */
@Composable
private fun <T : Any> Deck(c: Cinema, now: () -> T?, next: () -> List<T>, id: (T) -> Any, content: @Composable (T) -> Unit) {
    val at by remember { derivedStateOf { if (c.run) null else now() } }
    var deck by remember { mutableStateOf<List<T>>(emptyList()) }
    LaunchedEffect(Unit) {
        snapshotFlow { at to next() }.collectLatest { (a, near) ->
            c.calm(); delay(80)
            val want = (listOfNotNull(a) + near).distinctBy(id)
            val ids = want.map(id)
            for (w in want) if (deck.none { id(it) == id(w) }) { deck = deck + w; withFrameNanos { }; withFrameNanos { } }
            // same titles, perhaps newer data (progress, a longer list)
            deck = want.filter { id(it) in ids }
        }
    }
    val a = at
    val all = if (a == null || deck.any { id(it) == id(a) }) deck else deck + a
    for (x in all) key(id(x)) {
        val on = a != null && id(a) == id(x)
        val fade = remember { Animatable(0f) }
        LaunchedEffect(on) { fade.animateTo(if (on) 1f else 0f, tween(if (on) 190 else 110, easing = CssEase)) }
        Box(Modifier.graphicsLayer { alpha = fade.value; compositingStrategy = CompositingStrategy.ModulateAlpha }) { content(x) }
    }
}

private data class Cap(val item: Item, val resume: ExtCard?)

/** On the big art: the title's logo, and where you are in it when you're part-way. */
@Composable
internal fun CinemaCaption(c: Cinema, held: () -> Boolean) {
    fun cap(card: ExtCard) = Cap(card.item, c.resume(card))
    val trailer = remember { Animatable(1f) }
    LaunchedEffect(c.trailerOn) { trailer.animateTo(if (c.trailerOn) 0f else 1f, tween(500, easing = CssEase)) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (held()) 0f else (1f - c.t.value * 3f).coerceIn(0f, 1f) * trailer.value; translationX = (c.edge() - c.hero.x).spx; compositingStrategy = CompositingStrategy.ModulateAlpha }) {
        Deck(c, now = { if (c.open) null else c.card?.let(::cap) ?: c.shown?.let { Cap(it, null) } }, next = {
            val r = c.rows.firstOrNull()
            // with the rows open: the title you'd come back to
            if (r == null) emptyList() else if (c.menu) c.list?.let { l -> listOfNotNull(l.getOrNull((c.feat + 1) % maxOf(1, l.size))?.let { Cap(it, null) }, r.cards.getOrNull(c.focusCol(r))?.let(::cap)) }.orEmpty()
            else intArrayOf(0, 1, -1, 2).toList().mapNotNull { d -> r.cards.getOrNull(c.col(r) + d)?.let(::cap) }
        }, id = { it.item.key + (it.resume != null) }) { k ->
            val it = k.item
            var path by remember { mutableStateOf(Tmdb.cachedLogo(it)) }
            var known by remember { mutableStateOf(Tmdb.logoKnown(it)) }
            LaunchedEffect(Unit) { if (!known) { path = runCatching { Tmdb.logo(it.type, it.id) }.getOrNull(); known = true } }
            Box(Modifier.offset(c.hero.x.px, c.hero.y.px).size(c.hero.w.px, c.hero.h.px)) {
                if (Settings.logosHome.value) Box(Modifier.align(Alignment.BottomStart).padding(start = ART_LOGO_LEFT.px, bottom = (if (k.resume != null) ART_LOGO_BOTTOM + 78f else ART_LOGO_BOTTOM).px)) {
                    val p = path
                    if (p != null) LateLogo(img(p), show = true, instant = true, maxW = ART_LOGO_W, maxH = ART_LOGO_H)
                    else if (known) TitleFallback(it.title)
                }
                k.resume?.let { rc -> Column(Modifier.offset(ART_LOGO_LEFT.px, (c.hero.h - ART_LOGO_BOTTOM - 64f).px)) {
                    T(rc.line ?: "", 26f, weight = 400, color = Color.White, shadow = logoShadow)
                    Row(Modifier.padding(top = 14.px), verticalAlignment = Alignment.CenterVertically) {
                        Progress(rc.progress, 360f)
                        rc.left?.let { l -> T(l, 22f, weight = 400, color = Ink80, modifier = Modifier.padding(start = 16.px)) }
                    }
                } }
            }
        }
    }
}

@Composable
private fun Progress(f: Float, w: Float) = Box(Modifier.size(w.px, 5.px).background(Color.White.copy(.25f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(f.coerceIn(0f, 1f)).background(Color.White)) }

/** Beside the small art (drawn under it, so the shrinking art uncovers it): logo, line, progress and synopsis of the focused title. [right]: where it ends. */
@Composable
internal fun CinemaInfo(c: Cinema, right: Float = 1600f) {
    Box(Modifier.offset(INFO_X.px, EDGE.px).width((right - INFO_X).px).graphicsLayer {
        val t = c.t.value; alpha = ((t - .75f) / .25f).coerceIn(0f, 1f); translationY = (1f - t) * 60.spx; compositingStrategy = CompositingStrategy.ModulateAlpha
    }) {
        Deck(c, now = { if (c.open) c.card else null }, next = {
            val at = c.row; val r = c.cur
            // the title above, below and either side
            listOfNotNull(at + 1, (at - 1).takeIf { it > 0 }).mapNotNull { i -> c.rows.getOrNull(i)?.let { n -> n.cards.getOrNull(c.col(n)) } } +
                (if (c.open && r != null) listOf(1, -1).mapNotNull { r.cards.getOrNull(c.col(r) + it) } else emptyList())
        }, id = { it.item.key + it.line }) { HeroInfoOf(it) }
    }
}

@Composable
private fun HeroInfoOf(c: ExtCard) {
    val it = c.item
    var info by remember(it.key) { mutableStateOf(Tmdb.peekInfo(it)) }
    LaunchedEffect(it.key) { if (info == null) info = runCatching { Tmdb.info(it) }.getOrNull() }
    val logo by produceState(Tmdb.cachedLogo(it), it.key) { value = runCatching { Tmdb.logo(it.type, it.id) }.getOrNull() }
    Column {
        Box(Modifier.height(INFO_LOGO_H.px), contentAlignment = Alignment.CenterStart) {
            val logoUrl = img(logo)
            if (logoUrl != null && Settings.logosHome.value) LateLogo(logoUrl, show = true, instant = true, maxW = 480f, maxH = INFO_LOGO_H)
            else T(it.title, 48f, weight = 500, lineHeight = 1.05f, maxLines = 1, ellipsis = true)
        }
        androidx.compose.animation.Crossfade(info, Modifier.padding(top = 14.px), tween(INFO_MS, easing = CssEase), label = "line") { inf ->
            Row(Modifier.height(34.px), verticalAlignment = Alignment.CenterVertically) {
                val line = if (c.line != null) listOfNotNull(c.line, c.left).joinToString(" · ") else inf?.parts?.joinToString(" · ") ?: it.year
                T(line, 24f, weight = 400, color = Ink80, maxLines = 1, ellipsis = true)
                if (c.line == null) inf?.ratings?.let { r -> RatingChips(r, 18f, lead = 18f) }
            }
        }
        if (c.progress > 0f) Box(Modifier.padding(top = 8.px)) { Progress(c.progress, 300f) }
        // titles kept from your history can lack a synopsis: take it from their Details (cached, or fetched once)
        var story by remember(it.key) { mutableStateOf(it.overview.ifBlank { Tmdb.peekDetails(it.type, it.id)?.item?.overview.orEmpty() }) }
        LaunchedEffect(it.key) { if (story.isBlank()) story = runCatching { Tmdb.details(it.type, it.id).item.overview }.getOrDefault("") }
        if (story.isNotBlank()) T(story, 23f, color = Ink80, lineHeight = 1.45f, maxLines = if (c.progress > 0f) 2 else 3, ellipsis = true, modifier = Modifier.padding(top = 10.px))
    }
}

/** Every row, all the time: at rest only the first shows, under the art; open, the one above and the focused one. */
@Composable
internal fun CinemaRows(c: Cinema, here: () -> Boolean, edgeLeft: () -> Boolean = { false }) {
    val rows = c.rows
    // rows further down join one by one while nothing moves (sooner if focus gets there first)
    var built by remember { mutableIntStateOf(1) }
    var grown by remember { mutableStateOf(false) } // the first row's other size
    LaunchedEffect(rows.size) {
        c.calm(); withFrameNanos { }; grown = true
        while (built < rows.size) { c.calm(); withFrameNanos { }; withFrameNanos { }; built++ }
    }
    val need by remember { derivedStateOf { if (c.open) c.row + 1 else 1 } }
    for (i in 0 until minOf(rows.size, maxOf(built, need))) {
        val r = rows[i]
        key(r.id) {
            val at by rememberUpdatedState(i)
            val lit = remember { { here() && !c.menu && c.row == at } }
            if (i > 0) HomeStrip(c, r, r.size(true), i, lit, edgeLeft = edgeLeft, layer = { translationY = c.rowY(at).spx; alpha = c.rowAlpha(at) })
            else {
                // The first row is larger once the rows are open: the two sizes trade places as it travels, each
                // scaled to match the other, so the cards seem to grow. A quick trade: both showing for long reads as a ghost.
                val rest = r.size(false); val open = r.size(true)
                val k = open.w / rest.w
                HomeStrip(c, r, rest, i, lit, label = false, edgeLeft = edgeLeft, layer = {
                    val t = c.t.value; translationY = c.rowY(0).spx; alpha = c.rowAlpha(0) * (1f - (t - .1f) / .25f).coerceIn(0f, 1f); growFrom(1f + (k - 1f) * t) })
                if (grown || need > 1) HomeStrip(c, r, open, i, lit, labelAlpha = { ((c.t.value - .5f) * 2f).coerceIn(0f, 1f) }, edgeLeft = edgeLeft, layer = {
                    val t = c.t.value; translationY = c.rowY(0).spx; alpha = c.rowAlpha(0) * ((t - .08f) / .22f).coerceIn(0f, 1f); growFrom((1f + (k - 1f) * t) / k) })
            }
        }
    }
}

/** Scales a row about its first card's top left corner. */
private fun GraphicsLayerScope.growFrom(k: Float) {
    scaleX = k; scaleY = k
    transformOrigin = TransformOrigin(EDGE.spx / size.width, if (size.height > 0f) LABEL_H.spx / size.height else 0f)
}

/**
 * One row: its name, then cards paged sideways like every row (posters, or landscape cards for Continue watching). The page
 * either side is built once a slide has settled, two cards a frame, so turning the page only moves a layer.
 */
@Composable
private fun HomeStrip(c: Cinema, r0: ExtRow, z: RowSize, i: Int, lit: () -> Boolean, layer: GraphicsLayerScope.() -> Unit, label: Boolean = true, labelAlpha: () -> Float = { 1f }, edgeLeft: () -> Boolean) {
    val r by rememberUpdatedState(r0)
    val wide = r0.wide()
    val w = z.w; val h = z.h; val per = z.per
    val focus = remember(z) { derivedStateOf { c.focusCol(r) } }
    val page = remember(z) { derivedStateOf { focus.value / per } }
    val tx = remember(z) { Animatable(-page.value * per * z.step, .3f) }
    LaunchedEffect(z) { snapshotFlow { page.value }.collectLatest { p -> tx.animateTo(-p * per * z.step, glide(.3f)) } }
    // the cards that exist right now: at least the page on show
    var win by remember(z) { mutableStateOf((page.value * per).let { it until it + per }) }
    val must by remember(z) { derivedStateOf { val a = page.value * per; val b = a + per - 1; if (a >= win.first && b <= win.last) win else if (abs(a - win.first) <= 3 * per) minOf(a, win.first)..maxOf(b, win.last) else a..b } }
    val index by rememberUpdatedState(i)
    LaunchedEffect(z) {
        snapshotFlow { Triple(page.value, abs(index - c.row) <= 1, r.cards.size) }.collectLatest { (p, near, n) ->
            win = must
            delay(300); c.calm()
            val a = if (near) maxOf(0, (p - 1) * per) else p * per
            val b = minOf(n - 1, (if (near) p + 2 else p + 1) * per - 1)
            while (win.last < b || win.first > a) { c.calm(); withFrameNanos { }; win = maxOf(a, win.first - (if (win.last >= b) 2 else 0)).coerceAtMost(win.first)..minOf(b, win.last + 2).coerceAtLeast(win.last) }
            if (win.first < a || win.last > maxOf(b, p * per + per - 1)) win = a..maxOf(b, p * per + per - 1)
        }
    }
    // its full height, label to caption: a fading layer cuts off anything outside its box
    Box(Modifier.graphicsLayer { layer(); compositingStrategy = CompositingStrategy.ModulateAlpha }.fillMaxWidth().height((LABEL_H + h + 60f).px)) {
        if (label) T(r0.title, 26f, weight = 400, colorProducer = { if (lit()) Color.White else Ink80 }, modifier = Modifier.offset(EDGE.px, 0.px).graphicsLayer { alpha = labelAlpha() })
        // 24 px of room around the cards for the grown, outlined one
        Box(Modifier.offset((EDGE - 24f).px, (LABEL_H - 24f).px).size((1920f - 2 * EDGE + 48f).px, (h + (if (wide) 50f else 0f) + 48f).px).graphicsLayer { clip = true }) {
            Box(Modifier.offset(24.px, 24.px).stands().graphicsLayer { translationX = tx.value.spx }) {
                val cards = r0.cards
                for (n in must) if (n in cards.indices) key(n) {
                    Box(Modifier.offset(x = (n * z.step).px)) {
                        val on by remember(z) { derivedStateOf { focus.value == n && lit() } }
                        if (wide) WideCard(cards[n], w, h, on) else Poster(cards[n].item, w, h, lit = on, litScale = 1.04f)
                    }
                }
            }
        }
        val left by remember(z) { derivedStateOf { lit() && (page.value > 0 || edgeLeft()) && !sideIcons() } }
        val right by remember(z) { derivedStateOf { (page.value + 1) * per < r.cards.size || r.feed?.done == false } }
        PageArrow(EDGE / 2, LABEL_H + h / 2, left = true, on = left)
        PageArrow(1920f - EDGE / 2, LABEL_H + h / 2, left = false, on = right)
    }
}
