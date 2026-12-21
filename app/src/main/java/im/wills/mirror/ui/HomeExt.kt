package im.wills.mirror.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

/**
 * Home's extension (round 11 mockups, built round 13): Down from Home's posters. The hero art sits top right with
 * the focused title's logo, line, progress and synopsis beside it; under it two rows at a time, paged sideways like
 * every row in Mirror: Continue watching, Up next and new episodes, Recommended for you, Because you watched…,
 * Recently added to your Library, Top picks this week. Down moves the rows up one at a time; Up from the first goes
 * back to Home. Developer settings pick the variant: A all landscape, B landscape then posters, C films as posters
 * and shows as stills in Continue watching.
 */

/** One card: the title, its landscape art (an episode still for shows in progress), label, progress 0..1, badge. */
class ExtCard(
    val item: Item, val art: String?, val label: String, val progress: Float = 0f, val badge: String? = null,
    val line: String? = null, val left: String? = null, val watched: Boolean = false,
)
class ExtRow(val id: String, val title: String, private val cards0: List<ExtCard>, val personal: Boolean = false,
             /** Will (round 15): lists from TMDB keep filling as you go right, until TMDB runs out. */
             val feed: im.wills.mirror.data.Endless? = null) {
    private var memo: List<ExtCard> = cards0
    val cards: List<ExtCard> get() {
        val l = feed?.items ?: return cards0
        if (l.size != memo.size) memo = memo + l.drop(memo.size).map { ExtCard(it, it.backdrop, it.year) }
        return memo
    }
}

object HomeExtData {
    @Volatile private var cache: Pair<Int, List<ExtRow>>? = null
    fun peek(): List<ExtRow>? = cache?.takeIf { it.first == Library.progress.intValue }?.second

    private fun leftText(sec: Int): String { val m = (sec + 59) / 60; return if (m >= 60) "${m / 60}h ${"%02d".format(m % 60)}m left" else "${m}m left" }

    /** Continue watching, from what's on the box (no network): films part-way, and shows with an episode part-way. */
    fun continueCards(): List<ExtCard> {
        val cw = ArrayList<ExtCard>()
        for (h in Library.history()) {
            if (h.hidden) continue
            if (h.item.type != "tv") {
                val p = Library.progressOf(Library.progressKey(h.show, 0, 0)) ?: continue
                if (p.done || p.pos <= 0 || p.dur <= 0) continue
                cw += ExtCard(h.item, h.item.backdrop, leftText(p.dur - p.pos), p.pos.toFloat() / p.dur, line = null, left = leftText(p.dur - p.pos))
            } else {
                val le = Library.lastEpisode(h.show) ?: continue
                if (le.done) continue
                val p = Library.progressOf(Library.progressKey(h.show, le.season, le.episode))
                val f = if (p != null && p.dur > 0) p.pos.toFloat() / p.dur else 0f
                val lt = if (p != null && p.dur > 0) leftText(p.dur - p.pos) else null
                cw += ExtCard(h.item, le.still ?: h.item.backdrop, listOfNotNull("S${le.season} E${le.episode}", lt).joinToString(" · "), f,
                    line = le.name.ifEmpty { "S${le.season} E${le.episode}" }, left = lt)
            }
        }
        return cw
    }

    suspend fun build(): List<ExtRow> = coroutineScope {
        peek()?.let { return@coroutineScope it }
        val stamp = Library.progress.intValue
        val hist = Library.history()
        val today = java.time.LocalDate.now()
        val cw = continueCards()
        val upNextJobs = ArrayList<kotlinx.coroutines.Deferred<ExtCard?>>()
        for (h in hist) {
            if (h.item.type != "tv") continue
            val le = Library.lastEpisode(h.show) ?: continue
            if (le.done) upNextJobs += async {
                    // the episode after the last one finished: the next in its season, or the first of the next season
                    runCatching {
                        val d = Tmdb.details("tv", h.item.id)
                        val ep = Tmdb.season(h.item.id, le.season).firstOrNull { it.n == le.episode + 1 }
                            ?: d.seasons.firstOrNull { it.number > le.season }?.let { Tmdb.season(h.item.id, it.number).firstOrNull() }
                            ?: return@runCatching null
                        val aired = ep.airDate.isNotEmpty() && ep.airDate <= today.toString()
                        if (!aired) return@runCatching null
                        val fresh = runCatching { java.time.LocalDate.parse(ep.airDate) >= today.minusDays(7) }.getOrDefault(false)
                        ExtCard(h.item, ep.still ?: h.item.backdrop, if (fresh) "S${ep.season} E${ep.n} · new" else "Up next · S${ep.season} E${ep.n}",
                            badge = if (fresh) "NEW" else null, line = "S${ep.season} E${ep.n} · ${ep.name}")
                    }.getOrNull()
                }
        }
        val seen = hist.map { it.item.key }.toSet()
        val recFrom = (hist.drop(1).take(3).map { it.item } + Library.saved.take(2)).distinctBy { it.key }
        val becauseOf = hist.firstOrNull()?.item
        val recJobs = recFrom.map { async { runCatching { Tmdb.details(it.type, it.id).similar }.getOrDefault(emptyList()) } }
        val becauseJob = becauseOf?.let { b -> async { runCatching { Tmdb.details(b.type, b.id).similar }.getOrDefault(emptyList()) } }
        val topJob = async { runCatching { Tmdb.trendingAll() }.getOrDefault(emptyList()) }
        val upNext = upNextJobs.awaitAll().filterNotNull()
        val recs = recJobs.awaitAll().let { ls -> (0 until (ls.maxOfOrNull { it.size } ?: 0)).flatMap { i -> ls.mapNotNull { it.getOrNull(i) } } }
            .distinctBy { it.key }.filter { it.key !in seen }.take(33)
        val because = becauseJob?.await()?.filter { it.key !in seen }?.take(33) ?: emptyList()
        val top = topJob.await()
        fun plain(l: List<Item>) = l.map { ExtCard(it, it.backdrop, it.year) }
        val rows = buildList {
            add(ExtRow("cw", "Continue watching", cw, personal = true))
            if (upNext.isNotEmpty()) add(ExtRow("up", "Up next and new episodes", upNext, personal = true))
            if (recs.isNotEmpty()) add(ExtRow("rec", "Recommended for you", plain(recs)))
            if (because.isNotEmpty() && becauseOf != null) add(ExtRow("because", "Because you watched ${becauseOf.title}", plain(because),
                feed = im.wills.mirror.data.Endless({ p -> Tmdb.moreLikePage(becauseOf.type, becauseOf.id, p).let { rp -> rp.copy(items = rp.items.filter { it.key !in seen }) } }, because, 1)))
            if (Library.saved.isNotEmpty()) add(ExtRow("lib", "Recently added to your Library", plain(Library.saved.take(33))))
            if (top.isNotEmpty()) add(ExtRow("top", "Top picks this week", plain(top), feed = im.wills.mirror.data.Endless({ p -> Tmdb.trendingAllPage(p) }, top, 1)))
        }
        cache = stamp to rows
        rows
    }
}

private const val E = 72f
private const val HERO_W = 640f
private const val HERO_H = 360f
private const val ROWS_Y = 470f
private val LW = (1776f - 5 * 26.4f) / 6
private val LH = LW * 9f / 16f
private const val PER_L = 6
private val PW = (1776f - 10 * 26.4f) / 11
private val PH = PW * 1.5f
private const val PER_P = 11

@Composable
fun HomeExtScreen(nav: Nav, entry: Entry) {
    val variant = Settings.devHomeExt.value.let { if (it == "off") "B" else it }
    var rows by remember { mutableStateOf(HomeExtData.peek()) }
    LaunchedEffect(Library.progress.intValue) { rows = HomeExtData.build() }
    val all = rows ?: emptyList()
    if (variant == "D") { HomeExtLibrary(nav, entry, all); return }
    var row by remember { mutableIntStateOf(0) }
    val cols = remember { mutableStateMapOf<String, Int>() }
    var menuOpen by remember { mutableStateOf(false) }
    var mi by remember { mutableIntStateOf(0) }
    if (all.isNotEmpty() && row >= all.size) row = all.size - 1
    fun landscape(r: ExtRow) = variant == "A" || r.id == "cw" || r.id == "up"
    // C: in Continue watching, films are posters and shows their episode stills
    fun mixed(r: ExtRow) = variant == "C" && r.id == "cw"
    fun per(r: ExtRow) = if (mixed(r)) 6 else if (landscape(r)) PER_L else PER_P

    val cur = all.getOrNull(row)
    val col = cur?.let { (cols[it.id] ?: 0).coerceIn(0, maxOf(0, it.cards.size - 1)) } ?: 0
    val card = cur?.cards?.getOrNull(col)
    // the hero follows focus exactly (Will, round 13); the full image waits for focus to rest by itself.
    // On an empty row (nothing watched yet) it shows the first title of the rows below instead of a blank half screen.
    val shown = card ?: all.drop(row).firstNotNullOfOrNull { it.cards.firstOrNull() } ?: all.firstNotNullOfOrNull { it.cards.firstOrNull() }
    LaunchedEffect(all) { all.forEach { r -> r.cards.forEach { Images.warmQuick(img(it.item.backdrop)) } } }
    LaunchedEffect(cur, col, cur?.cards?.size) { cur?.feed?.near(col, 2 * per(cur)) }
    LaunchedEffect(row, col) {
        // the info line and artwork of the neighbours, ahead of time
        cur?.cards?.let { cs -> Tmdb.warmInfo(cs.drop((col / per(cur)) * per(cur)).take(per(cur) * 2).map { it.item }) }
        for (k in intArrayOf(1, -1, 2)) cur?.cards?.getOrNull(col + k)?.let { Images.warmQuick(img(it.item.backdrop)); Images.warmLogo(it.item) }
    }

    val menuItems = listOf("Resume", "Mark as watched", "Remove from Continue watching", "Go to Details")
    nav.handler(entry.uid) { k ->
        if (menuOpen) {
            when (k) {
                Key.Up -> mi = (mi - 1).coerceAtLeast(0)
                Key.Down -> mi = (mi + 1).coerceAtMost(menuItems.size - 1)
                Key.Back, Key.Left -> menuOpen = false
                Key.Ok -> {
                    menuOpen = false
                    val c = card ?: return@handler true
                    when (mi) {
                        0 -> nav.play(c.item)
                        1 -> markWatched(c)
                        2 -> Library.hideFromContinue(c.item.key)
                        3 -> nav.open(c.item, null)
                    }
                }
                else -> {}
            }
            return@handler true
        }
        val r = cur
        when (k) {
            Key.Back -> nav.pop()
            Key.Up -> if (row == 0) nav.pop() else row--
            Key.Down -> if (row < all.size - 1) row++
            Key.Left -> if (r != null && col > 0) cols[r.id] = col - 1
            Key.Right -> if (r != null && col < r.cards.size - 1) cols[r.id] = col + 1 else r?.feed?.more()
            Key.Ok -> card?.let { nav.open(it.item, null) }
            Key.LongOk -> if (r?.personal == true && card != null) { menuOpen = true; mi = 0 } else card?.let { nav.open(it.item, null) }
            else -> {}
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(shown?.item?.backdrop))
        // where Up leads
        Column(Modifier.align(Alignment.TopCenter).padding(top = 12.px), horizontalAlignment = Alignment.CenterHorizontally) {
            NavChevron(ChevronDir.Up)
            T((if (row == 0) "Home" else all.getOrNull(row - 1)?.title ?: "").uppercase(), 17f, color = Ink45, letterSpacingEm = .08f)
        }
        shown?.let { Header(it) }

        // the rows: two at a time, the focused one on top (the last two stay together at the end)
        val topRow = row.coerceAtMost(maxOf(0, all.size - 2))
        val heights = all.map { r -> if (r.cards.isEmpty()) 230f else if (landscape(r) || mixed(r)) 50f + (if (mixed(r)) 300f else LH) + 74f else 48f + PH + 48f }
        val offset = heights.take(topRow).sum()
        val oy by animateFloatAsState(offset, tween(420, easing = RailEase), label = "rows")
        // Will's rule (round 15): only whole rows on screen, never a cut-off one peeking at the bottom
        val clipH by animateFloatAsState(heights.drop(topRow).take(2).sum() + 20f, tween(420, easing = RailEase), label = "clipH")
        Box(Modifier.offset(0.px, (ROWS_Y - 20f).px).size(1920.px, minOf(clipH, 1080f - ROWS_Y + 20f).px).graphicsLayer { clip = true }) {
            // every row keeps its full height, however far below the screen it sits (a plain Column squeezed the rows
            // past the screen's bottom into strips: Will's v31 photos)
            Column(Modifier.offset(0.px, 20.px).wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer { translationY = -oy.spx }) {
                all.forEachIndexed { ri, r ->
                    val vis = ri >= topRow - 1 && ri <= topRow + 2
                    Box(Modifier.requiredHeight(heights[ri].px).fillMaxWidth().graphicsLayer { clip = false }) {
                        if (vis) RowView(r, ri == row, (cols[r.id] ?: 0), landscape(r), mixed(r), per(r))
                    }
                }
            }
        }
        if (row < all.size - 2 || (all.size > 2 && topRow + 2 < all.size)) NavChevron(ChevronDir.Down, Modifier.align(Alignment.BottomCenter).padding(bottom = 6.px))
        if (menuOpen && card != null) CardMenu(menuItems, mi)
    }
}

private fun sized(path: String?, size: String): String? = if (path.isNullOrEmpty()) null else if (path.startsWith("http")) path else "https://image.tmdb.org/t/p/$size$path"

internal fun markWatched(c: ExtCard) {
    val h = Library.history().firstOrNull { it.item.key == c.item.key } ?: return
    if (c.item.type == "tv") {
        val le = Library.lastEpisode(h.show) ?: return
        Library.saveLastEpisode(h.show, Library.LastEp(le.season, le.episode, le.name, le.still, le.runtime, done = true))
        Library.progressOf(Library.progressKey(h.show, le.season, le.episode))?.let { p ->
            Library.saveProgress(Library.progressKey(h.show, le.season, le.episode), Library.Progress(0, p.dur, p.played, System.currentTimeMillis(), true))
        }
    } else {
        val k = Library.progressKey(h.show, 0, 0)
        val p = Library.progressOf(k)
        Library.saveProgress(k, Library.Progress(0, p?.dur ?: 0, p?.played ?: 0, System.currentTimeMillis(), true))
    }
}

@Composable
private fun Header(c: ExtCard) {
    val it = c.item
    val ax = 1920f - E - HERO_W
    Box(Modifier.offset(ax.px, E.px).size(HERO_W.px, HERO_H.px).clip(RoundedCornerShape(6.px)).background(Color(0xFF111111))) {
        Crossfade(img(it.backdrop), Modifier.fillMaxSize())
    }
    val tw = ax - 26f - E
    var info by remember(it.key) { mutableStateOf(Tmdb.peekInfo(it)) }
    LaunchedEffect(it.key) { if (info == null) info = runCatching { Tmdb.info(it) }.getOrNull() }
    val logo by produceState(Tmdb.cachedLogo(it), it.key) { value = runCatching { Tmdb.logo(it.type, it.id) }.getOrNull() }
    Column(Modifier.offset(E.px, E.px).size(tw.px, HERO_H.px), verticalArrangement = androidx.compose.foundation.layout.Arrangement.Bottom) {
        val logoUrl = img(logo)
        if (logoUrl != null) LateLogo(logoUrl, show = true, instant = true, maxW = 460f, maxH = 140f)
        else T(it.title, 56f, weight = 500, lineHeight = 1.08f, maxLines = 2)
        Row(Modifier.padding(top = 20.px).height(36.px), verticalAlignment = Alignment.CenterVertically) {
            T(c.line ?: info?.parts?.joinToString(" · ") ?: it.year, 24f, weight = 400, color = Ink80, maxLines = 1)
            info?.ratings?.let { r -> RatingChips(r, 18f, lead = 18f) }
        }
        if (c.progress > 0f) Row(Modifier.padding(top = 14.px), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(360.px, 5.px).background(Color.White.copy(.22f))) { Box(Modifier.fillMaxHeight().fillMaxWidth(c.progress.coerceIn(0f, 1f)).background(Color.White)) }
            c.left?.let { l -> T(l, 20f, weight = 400, color = Ink80, modifier = Modifier.padding(start = 16.px)) }
        }
        if (it.overview.isNotBlank()) T(it.overview, 21f, color = Ink60, lineHeight = 1.5f, maxLines = 3, ellipsis = true, modifier = Modifier.padding(top = 14.px).widthIn(max = (tw - 40f).px))
    }
}

@Composable
private fun RowView(r: ExtRow, focused: Boolean, col0: Int, landscape: Boolean, mixed: Boolean, per: Int) {
    val col = col0.coerceIn(0, maxOf(0, r.cards.size - 1))
    Column {
        T(r.title, 26f, weight = 400, color = if (focused) Color.White else Ink80, modifier = Modifier.padding(start = E.px))
        if (r.cards.isEmpty()) {
            // first run: nothing watched yet
            Box(Modifier.padding(start = E.px, top = 18.px).size(1776.px, 150.px).border(1.5f.px, Color.White.copy(.22f), RoundedCornerShape(8.px)).padding(horizontal = 40.px),
                contentAlignment = Alignment.CenterStart) {
                Column {
                    T("Nothing here yet", 26f, weight = 400)
                    T("Anything you start watching shows up here, ready to resume. New episodes of your shows appear under it.", 21f, color = Ink60, modifier = Modifier.padding(top = 8.px))
                }
            }
            return@Column
        }
        if (mixed) { MixedRow(r, focused, col); return@Column }
        val w = if (landscape) LW else PW
        val h = if (landscape) LH else PH
        Box(Modifier.padding(top = if (landscape) 24.px else 22.px)) {
            Rail(count = r.cards.size, step = w + 26.4f, focus = col, per = per, width = 1776f, height = h + (if (landscape) 50f else 0f),
                modifier = Modifier.offset((E - 12f).px, (-12f).px)) { i ->
                val c = r.cards[i]
                if (landscape) WideCard(c, w, h, focused && i == col) else Box {
                    Poster(c.item, w, h, lit = focused && i == col, near = kotlin.math.abs(i - col) <= 2 * per, litScale = 1.05f)
                }
            }
            PageArrow(1920f - 36f, 12f + h / 2, left = false, on = (col / per + 1) * per < r.cards.size || r.feed?.done == false)
            PageArrow(36f, 12f + h / 2, left = true, on = col >= per)
        }
    }
}

/** C: films as posters, shows as their episode stills, all the same height, packed into pages that fill the row. */
@Composable
private fun MixedRow(r: ExtRow, focused: Boolean, col: Int) {
    val h = 300f
    val widths = r.cards.map { if (it.item.type == "tv") h * 16f / 9f else h / 1.5f }
    // pages: as many cards as fit in 1776 px, spread to fill it
    val pages = ArrayList<IntRange>()
    var s = 0
    while (s < widths.size) {
        var e = s; var sum = 0f
        while (e < widths.size && sum + widths[e] + (if (e > s) 26.4f else 0f) <= 1776f) { sum += widths[e] + (if (e > s) 26.4f else 0f); e++ }
        if (e == s) e = s + 1
        pages += s until e; s = e
    }
    val pi = pages.indexOfFirst { col in it }.coerceAtLeast(0)
    val page = pages.getOrNull(pi) ?: return
    val total = page.sumOf { widths[it].toDouble() }.toFloat()
    val gap = if (page.count() > 1 && page.last < widths.size - 1) (1776f - total) / (page.count() - 1) else 26.4f
    Box(Modifier.padding(top = 24.px).height((h + 60f).px).fillMaxWidth()) {
        var x = E
        for (i in page) {
            val c = r.cards[i]
            Box(Modifier.offset(x.px, 0.px)) { WideCard(c, widths[i], h, focused && i == col, poster = c.item.type != "tv") }
            x += widths[i] + gap
        }
        PageArrow(1920f - 36f, h / 2, left = false, on = pi < pages.size - 1)
        PageArrow(36f, h / 2, left = true, on = pi > 0)
    }
}

/** A landscape card (or a poster in C): art, logo, a NEW badge, the progress line flush on the bottom edge, label under. */
@Composable
internal fun WideCard(c: ExtCard, w: Float, h: Float, lit: Boolean, poster: Boolean = false) {
    val scale by animateFloatAsState(if (lit) 1.05f else 1f, tween(300, easing = Ease), label = "wc")
    val logo by produceState(Tmdb.cachedLogo(c.item), c.item.key) { if (!poster) value = runCatching { Tmdb.logo(c.item.type, c.item.id) }.getOrNull() }
    Column(Modifier.zIndex(if (lit) 2f else 0f)) {
        Box(Modifier.size(w.px, h.px).graphicsLayer { scaleX = scale; scaleY = scale }.outline(lit, 4f, 6f).clip(RoundedCornerShape(6.px)).background(Color(0xFF111111))) {
            val url = if (poster) img(c.item.poster) else sized(c.art, "w780")
            if (url == null) { if (poster) TitleCard(c.item.title, c.item.year, w) else Box(Modifier.fillMaxSize().background(PlaceholderBrush)) }
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            if (!poster) {
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Color.Black.copy(.65f))))
                sized(logo, "w300")?.let { u -> LateLogo(u, show = true, instant = false, maxW = w * .5f, maxH = h * .28f, modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.px, bottom = 16.px), shadowAlpha = .8f) }
                    ?: if (url == null) T(c.item.title, 26f, weight = 500, maxLines = 2, modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.px, bottom = 16.px, end = 14.px)) else Unit
            }
            c.badge?.let { b ->
                Box(Modifier.align(Alignment.TopEnd).padding(10.px).clip(RoundedCornerShape(4.px)).background(Color.Black.copy(.65f)).padding(horizontal = 10.px, vertical = 4.px)) {
                    T(b, 15f, weight = 600, letterSpacingEm = .04f)
                }
            }
            if (c.progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(c.progress.coerceIn(0f, 1f)).height(5.px).background(Color.White))
        }
        T(c.label, 20f, weight = 400, color = if (lit) Color.White else Ink60, maxLines = 1, modifier = Modifier.padding(top = if (lit) 18.px else 12.px).widthIn(max = (w + 40f).px))
    }
}

@Composable
internal fun CardMenu(items: List<String>, mi: Int) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.5f)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(560.px).clip(RoundedCornerShape(10.px)).background(Color(0xF718181A)).padding(vertical = 14.px)) {
            items.forEachIndexed { i, t ->
                val on = i == mi
                Box(Modifier.fillMaxWidth().background(Color.White.copy(if (on) .12f else 0f)).padding(horizontal = 28.px, vertical = 16.px)) {
                    T(t, 26f, weight = if (on) 500 else 400, color = if (on) Color.White else Ink80)
                }
            }
        }
    }
}


// ---------- D (round 14 mockups home-4 / home-5): the extension built like Library ----------
private val CW_COLS = 4
private val CW_PER = 8
private val CW_W = (1920f - 2 * L_EDGE - (CW_COLS - 1) * L_GAP) / CW_COLS
private val CW_H = CW_W * 9f / 16f

/**
 * "For you" laid out exactly like Library: the sections (Continue watching, Up next, Recommended, Because you
 * watched…, Recently added, Top picks) are a list on the left where Library has its tabs; the focused title's info and
 * art sit top right; the grid underneath is Library's posters, or 4 x 2 landscape stills for Continue watching and Up next.
 */
@Composable
private fun HomeExtLibrary(nav: Nav, entry: Entry, all: List<ExtRow>) {
    var sec by remember { mutableIntStateOf(0) }
    var zone by remember { mutableStateOf("sections") }
    val fis = remember { mutableStateMapOf<String, Int>() }
    val art = remember { ArtState() }
    if (all.isNotEmpty() && sec >= all.size) sec = all.size - 1
    val r = all.getOrNull(sec)
    val wide = r != null && (r.id == "cw" || r.id == "up")
    val per = if (wide) CW_PER else L_PER
    val cards = r?.cards ?: emptyList()
    val fi = (r?.let { fis[it.id] } ?: 0).coerceIn(0, maxOf(0, cards.size - 1))
    val page = fi / per
    val card = cards.getOrNull(fi) ?: all.drop(sec).firstNotNullOfOrNull { it.cards.firstOrNull() }
    LaunchedEffect(r, fi, cards.size) { if (r?.feed != null && fi >= cards.size - per - per / 2) r.feed.more() }
    LaunchedEffect(r, page) { cards.drop(maxOf(0, (page - 1) * per)).take(3 * per).forEach { Images.warmQuick(img(it.item.backdrop)) }; Tmdb.warmInfo(cards.drop(page * per).take(per).map { it.item }) }

    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { if (zone == "grid") zone = "sections" else nav.pop(); return@handler true }
        if (zone == "sections") when (k) {
            Key.Up -> if (sec == 0) nav.pop() else sec--
            Key.Down -> if (sec < all.size - 1) sec++
            Key.Right, Key.Ok -> if (cards.isNotEmpty()) zone = "grid"
            else -> {}
        } else {
            if (k == Key.Ok || k == Key.LongOk) { cards.getOrNull(fi)?.let { nav.open(it.item, null) }; return@handler true }
            val cols = if (wide) CW_COLS else L_COLS
            val inPage = fi % per; val row = inPage / cols; val c = inPage % cols
            val n: Int? = when (k) {
                Key.Left -> if (c > 0) fi - 1 else if (page > 0) (fi - per + cols - 1).coerceAtMost(cards.size - 1) else null
                Key.Right -> if (c < cols - 1 && fi + 1 < cards.size) fi + 1 else if ((page + 1) * per < cards.size) minOf(cards.size - 1, (page + 1) * per + row * cols) else { r?.feed?.more(); fi }
                Key.Up -> if (row > 0) fi - cols else null
                Key.Down -> if (row == 0 && fi + cols < cards.size) fi + cols else fi
                else -> fi
            }
            if (n == null) zone = "sections" else r?.let { fis[it.id] = n }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(card?.item?.backdrop))
        Column(Modifier.align(Alignment.TopCenter).padding(top = 12.px), horizontalAlignment = Alignment.CenterHorizontally) {
            NavChevron(ChevronDir.Up)
            T("HOME", 17f, color = Ink45, letterSpacingEm = .08f)
        }
        Column(Modifier.offset(L_EDGE.px, (L_EDGE - 14).px).width((L_INFO_X - L_EDGE - 30f).px)) {
            T("For you", 64f, weight = 200, letterSpacingEm = -.01f)
            Column(Modifier.padding(top = 16.px), verticalArrangement = Arrangement.spacedBy(6.px)) {
                all.forEachIndexed { i, row ->
                    val on = i == sec
                    val foc = on && zone == "sections"
                    val c by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "fs")
                    val sc by animateFloatAsState(if (foc) 1.06f else 1f, tween(250, easing = Ease), label = "fss")
                    T(row.title, 25f, weight = if (on) 500 else 400, colorProducer = { c }, maxLines = 1, ellipsis = true,
                        modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) })
                }
            }
        }
        card?.let { LibFocusInfo(it.item, logos = false, entryArt = art) }
        // round 16: changing section slides the old grid out and the new one in (up or down with the list), no hard cut
        androidx.compose.animation.AnimatedContent(sec, Modifier.fillMaxSize(), transitionSpec = {
            val d = if (targetState > initialState) 1 else -1
            val shift = (36f * Canvas.pxPerUnit).toInt()
            (androidx.compose.animation.fadeIn(tween(240, delayMillis = 70, easing = CssEase)) +
                androidx.compose.animation.slideInVertically(tween(340, easing = RailEase)) { d * shift }) togetherWith
                (androidx.compose.animation.fadeOut(tween(150, easing = CssEase)) +
                    androidx.compose.animation.slideOutVertically(tween(340, easing = RailEase)) { -d * shift })
        }, label = "sec") { s ->
            Box(Modifier.fillMaxSize()) {
            val r = all.getOrNull(s)
            val wide = r != null && (r.id == "cw" || r.id == "up")
            val cards = r?.cards ?: emptyList()
            val fi = (r?.let { fis[it.id] } ?: 0).coerceIn(0, maxOf(0, cards.size - 1))
            val page = fi / (if (wide) CW_PER else L_PER)
            val zone = if (s == sec) zone else "sections"
            if (r != null && cards.isEmpty()) {
                Column(Modifier.offset(L_EDGE.px, (L_TOP + 60).px)) {
                    T("Nothing here yet", 34f, weight = 300)
                    T("Anything you start watching shows up here, ready to resume. New episodes of your shows appear under it.", 24f, color = Ink45, modifier = Modifier.padding(top = 12.px))
                }
            } else if (wide) {
                val pageX by animateFloatAsState(-page * (CW_COLS * (CW_W + L_GAP) + 120f), tween(RAIL_MS + 120, easing = RailEase), label = "cwp")
                Box(Modifier.offset(0.px, (L_TOP - 24).px).size(1920.px, (2 * (CW_H + 60f) + 48).px).graphicsLayer { clip = true }) {
                    Box(Modifier.offset(L_EDGE.px, 24.px).graphicsLayer { translationX = pageX.spx }) {
                        for (pg in (page - 1)..(page + 1)) {
                            if (pg < 0) continue
                            for (j in 0 until CW_PER) {
                                val n = pg * CW_PER + j
                                val c = cards.getOrNull(n) ?: break
                                val x = pg * (CW_COLS * (CW_W + L_GAP) + 120f) + (j % CW_COLS) * (CW_W + L_GAP)
                                val y = (j / CW_COLS) * (CW_H + 64f)
                                androidx.compose.runtime.key(c.item.key, n) { Box(Modifier.offset(x.px, y.px)) { WideCard(c, CW_W, CW_H, zone == "grid" && n == fi) } }
                            }
                        }
                    }
                }
                val midY = L_TOP + CW_H + 30f
                PageArrow(L_EDGE / 2, midY, left = true, on = page > 0)
                PageArrow(1920f - L_EDGE / 2, midY, left = false, on = (page + 1) * CW_PER < cards.size)
            } else LibGrid(cards.map { it.item }, fi, lit = zone == "grid", more = r?.feed?.done == false)
            }
        }
    }
}
