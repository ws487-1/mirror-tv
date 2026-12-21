package im.wills.mirror.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import im.wills.mirror.data.Details
import im.wills.mirror.data.Episode
import im.wills.mirror.data.Library
import im.wills.mirror.data.Item
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import im.wills.mirror.data.Settings
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

// Geometry of the E3 concept (1920x1080 canvas px).
private const val SX = 760f
private const val SW = 300f
private const val SH = 168.75f
private const val LW = 640f
private const val LH = 360f
private const val GAP = 18f
private const val GAP_F = 22f
/** Top of the list when the first episode is focused. */
private const val LIST_TOP = 160f
/** Once the list scrolls, the focused still's top rests here, just under the logo and season count on the left. */
private const val ANCHOR = 300f
/** Where the chosen episode's still lands (under the logo) before Sources fades in. Sources draws it at the same place. */
val EP_LAND = Rect(96f, 300f, 560f, 315f)
private const val TEXT_GAP = 40f
// Row focus spring: slightly bouncy. List glide: critically damped.
private const val K = 190f
private const val C = 19.6f
private const val LK = 170f
private const val LC = 26.1f

/** Spring state for every row (0 = small, 1 = focused) and the list offset. Painted by bumping [frame]. */
private class EpAnim {
    var f = FloatArray(0)
    var v = FloatArray(0)
    var top = FloatArray(0)
    var h = FloatArray(0)
    var listY = 0f
    var listV = 0f
    var season = -1
    var n = -1
    var frame by mutableIntStateOf(0)

    fun reset(n: Int, cur: Int) {
        f = FloatArray(n) { if (it == cur) 1f else 0f }
        v = FloatArray(n)
        top = FloatArray(n)
        h = FloatArray(n)
        listY = target(cur)
        listV = 0f
        frame++
    }

    /** Lays the rows out from their focus amounts and returns where the list should rest. */
    fun target(cur: Int): Float {
        var y = 0f
        for (i in f.indices) {
            h[i] = SH + (LH - SH) * f[i]
            top[i] = y
            y += h[i] + GAP + (GAP_F - GAP) * f[i]
        }
        if (f.isEmpty()) return LIST_TOP
        val c = cur.coerceIn(0, f.size - 1)
        return if (LIST_TOP + top[c] <= ANCHOR) LIST_TOP else ANCHOR - top[c]
    }

    /** One step; returns true while anything still moves. */
    fun step(dt: Float, cur: Int): Boolean {
        var busy = false
        val hs = dt / 2
        for (i in f.indices) {
            val t = if (i == cur) 1f else 0f
            var p = f[i]; var vv = v[i]
            repeat(2) { vv += (-K * (p - t) - C * vv) * hs; p += vv * hs }
            if (abs(p - t) < .0015f && abs(vv) < .02f) { p = t; vv = 0f } else busy = true
            f[i] = p; v[i] = vv
        }
        val tg = target(cur)
        var p = listY; var vv = listV
        repeat(2) { vv += (-LK * (p - tg) - LC * vv) * hs; p += vv * hs }
        if (abs(p - tg) < .15f && abs(vv) < 2f) { p = tg; vv = 0f } else busy = true
        listY = p; listV = vv
        frame++
        return busy
    }
}

private val dimBg = ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(.42f, .42f, .42f, 1f) })

private fun clamp01(x: Float) = x.coerceIn(0f, 1f)

/**
 * Episodes (concept E3): a vertical list where the focused episode is a large still with its title block beside it.
 * Up/Down = episode, Left/Right = season (lands on the same episode number, or the closest), OK = the still slides
 * under the logo and Sources fades in. Back = Details.
 */
@Composable
fun EpisodesScreen(nav: Nav, entry: Entry, seed: Item) {
    var d by remember { mutableStateOf<Details?>(null) }
    val eps = remember { mutableStateMapOf<Int, List<Episode>>() }
    var si by remember { mutableIntStateOf(0) }
    var swapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var ei by remember { mutableIntStateOf(0) }
    /** After a season switch: the episode number to land on once that season's list is in. */
    var wantN by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val swapA = remember { Animatable(1f) }
    val swapX = remember { Animatable(0f) }
    val go = remember { Animatable(0f) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { d = runCatching { Tmdb.details(seed.type, seed.id) }.getOrNull() }
    val dd = d
    val season = dd?.seasons?.getOrNull(si)
    val sn = season?.number
    // this season and the next two either side, with the stills you'd land on, so flicking through seasons rarely
    // waits: the nearest season's stills are decoded, the ones two away only fetched to the disk (keeps RAM low).
    // This season first, at once; then (if focus rests here) the next two either side, with the stills you'd land on.
    // Requests already started keep going when you move on (they're shared), so holding Left/Right never stalls.
    LaunchedEffect(sn) {
        if (dd == null || sn == null) return@LaunchedEffect
        if (eps[sn] == null) runCatching { Tmdb.season(seed.id, sn) }.getOrNull()?.let { eps[sn] = it }
        delay(150)
        val near = intArrayOf(si + 1, si - 1, si + 2, si - 2)
        for (k in near) {
            val s2 = dd.seasons.getOrNull(k)?.number ?: continue
            if (eps[s2] == null) runCatching { Tmdb.season(seed.id, s2) }.getOrNull()?.let { eps[s2] = it }
        }
        val at = (sn.let { eps[it] }?.getOrNull(ei)?.n) ?: 1
        val lw = LW.spx.toInt(); val lh = LH.spx.toInt() // the list requests every still at this one size
        for (k in near) {
            val list = dd.seasons.getOrNull(k)?.number?.let { eps[it] } ?: continue
            val c = list.indices.minByOrNull { abs(list[it].n - at) } ?: continue
            val decode = abs(k - si) == 1
            for (j in (c - 1)..(c + 3)) {
                val u = img(list.getOrNull(j)?.still) ?: continue
                Images.prefetchStill(u, lw, lh, decode)
            }
        }
    }
    val episodes = sn?.let { eps[it] } ?: emptyList()
    val want = wantN
    val cur = if (want != null && episodes.isNotEmpty()) episodes.indices.minBy { abs(episodes[it].n - want) * 2 + (if (episodes[it].n > want) 1 else 0) }
        else ei.coerceIn(0, maxOf(0, episodes.size - 1))
    LaunchedEffect(cur, want, episodes.size) { if (want != null && episodes.isNotEmpty()) { ei = cur; wantN = null } }
    val ep = episodes.getOrNull(cur)
    // the small stills around focus, decoded ahead so the background keeps up however fast the list moves
    LaunchedEffect(episodes, cur / 8) { for (k in -10..12) episodes.getOrNull(cur + k)?.still?.let { Images.warmQuick(img(it)) } }
    val x = dd?.item ?: seed

    // Back from Sources (or the player): the still slides back into the list.
    val isTop = nav.top === entry || (nav.top.leaving && nav.stack.getOrNull(nav.stack.size - 2) === entry)
    LaunchedEffect(isTop) { if (isTop && go.value > 0f && !leaving) go.animateTo(0f, tween(520, easing = FlyEase)) }

    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { nav.pop(); return@handler true }
        if (dd == null || leaving || go.isRunning) return@handler true
        when (k) {
            Key.Up -> if (cur > 0) ei = cur - 1
            Key.Down -> if (cur < episodes.size - 1) ei = cur + 1
            Key.Left, Key.Right -> {
                val dir = if (k == Key.Left) -1 else 1
                val n = (si + dir).coerceIn(0, maxOf(0, dd.seasons.size - 1))
                if (n != si) {
                    // the season changes at once on every press (holding the key flicks straight through); only a short
                    // slide-in plays, restarted by the next press instead of queued behind it
                    wantN = ep?.n ?: wantN ?: 1
                    si = n
                    swapJob?.cancel()
                    swapJob = scope.launch {
                        swapX.snapTo(dir * 40f); swapA.snapTo(.35f)
                        launch { swapA.animateTo(1f, tween(200, easing = CssEase)) }
                        swapX.animateTo(0f, tween(240, easing = RailGlide))
                    }
                }
            }
            Key.Ok, Key.LongOk -> ep?.let {
                val args0 = SourcesArgs(
                    backdrop = img(it.still) ?: img(x.backdrop), title = x.title, sub = "S${it.season} E${it.n} · ${it.name}",
                    runtime = it.runtime.takeIf { r -> r > 0 } ?: dd.runtime.takeIf { r -> r > 0 } ?: 45,
                    logo = img(dd.logo), still = img(it.still ?: x.backdrop), type = "tv", imdb = dd.imdbId, season = it.season, episode = it.n, item = x,
                )
                val args = if (k == Key.LongOk) args0.manual() else args0
                scope.launch {
                    go.animateTo(1f, tween(560, easing = FlyEase))
                    nav.push(Screen.Sources(args))
                }
            }
        }
        true
    }

    val a = remember { EpAnim() }
    if (sn != null && (a.season != sn || a.n != episodes.size)) {
        a.season = sn; a.n = episodes.size
        a.reset(episodes.size, cur)
    }
    LaunchedEffect(cur, sn, episodes.size) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            val dt = if (last == 0L) .016f else ((now - last) / 1e9f).coerceAtMost(.032f)
            last = now
            if (!a.step(dt, cur)) break
        }
    }
    val rest: () -> Float = { 1f - go.value } // everything but the chosen still and the logo fades as it leaves

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // background: the focused episode's still, heavily blurred and darkened
        val bg = img(ep?.still ?: x.backdrop ?: x.poster)
        val blur = ((30f - .5f) / .57735f).spx
        Box(Modifier.fillMaxSize().graphicsLayer { renderEffect = BlurEffect(blur, blur, TileMode.Decal); scaleX = 1.1f; scaleY = 1.1f }) {
            // The focused episode's small still swaps in the very frame focus moves (outright while scrolling fast),
            // so the background never trails the list (Will, round 13). Heavily blurred, the small file looks the same.
            // (Android 7-11 blur the small image in software, so it's used for the series art too)
            if (ep?.still != null || !SoftBlur.live) QuickArt(bg, Modifier.fillMaxSize(), colorFilter = dimBg, softBlur = 30f)
            else Crossfade(bg, Modifier.fillMaxSize(), colorFilter = dimBg)
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.38f)))

        // side: logo (or title) and season count
        Box(Modifier.offset(96.px, 0.px).size(560.px, 1080.px).zIndex(7f)) {
            EpLogo(dd, x.title)
            if (dd != null) T(dd.seasonCount.toString() + if (dd.seasonCount == 1) " season" else " seasons", 24f, weight = 400, color = Color.White.copy(.55f),
                modifier = Modifier.offset(0.px, 252.px).graphicsLayer { alpha = rest() })
            // Settings > Episode details: the focused episode's air date, rating and synopsis, level with its still
            if (Settings.epDetails.value && ep != null) {
                var ratings by remember(sn) { mutableStateOf<Map<Int, String>>(emptyMap()) }
                LaunchedEffect(sn, dd?.imdbId) { if (sn != null && Settings.imdb.value) ratings = Tmdb.imdbSeason(dd?.imdbId, sn) }
                androidx.compose.animation.Crossfade(ep, Modifier.offset(0.px, (ANCHOR + 4f).px).width(540.px).graphicsLayer { alpha = rest() },
                    tween<Float>(180, easing = CssEase), label = "epd") { e ->
                    Column {
                        Row(Modifier.height(36.px), verticalAlignment = Alignment.CenterVertically) {
                            val date = airText(e.airDate)
                            T(listOfNotNull("S${e.season} E${e.n}", date).joinToString(" · "), 22f, weight = 400, color = Ink80)
                            RatingChips(im.wills.mirror.data.Ratings(imdb = ratings[e.n], tmdb = e.vote.takeIf { v -> v > 0 }?.let { v -> String.format(java.util.Locale.US, "%.1f", v) }), 16f, lead = 16f)
                        }
                        if (e.overview.isNotBlank()) T(e.overview, 22f, color = Ink80, lineHeight = 1.5f, maxLines = 12, ellipsis = true, modifier = Modifier.padding(top = 14.px))
                    }
                }
            }
        }

        // the list
        Box(Modifier.fillMaxSize().zIndex(2f)) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = swapA.value; translationX = swapX.value.spx }) {
                // Only the rows near focus exist: a season can have well over a thousand episodes (Doraemon), and
                // composing every row froze the app until Android closed it.
                Library.progress.intValue
                val pk = dd?.imdbId ?: x.title
                for (i in (cur - 5)..(cur + 7)) {
                    if (i == cur || i < 0 || i >= episodes.size) continue
                    val e = episodes[i]
                    key(i) { EpRow(i, e, img(e.still ?: x.backdrop), a, go = null, rest = rest, prog = Library.progressOf(Library.progressKey(pk, e.season, e.n))) }
                }
            }
            // the focused row is drawn last so it can travel over everything
            ep?.let { e -> Box(Modifier.fillMaxSize().zIndex(8f).graphicsLayer { alpha = swapA.value; translationX = swapX.value.spx * (1f - go.value) }) {
                EpRow(cur, e, img(e.still ?: x.backdrop), a, go = { go.value }, rest = rest, prog = Library.progressOf(Library.progressKey(dd?.imdbId ?: x.title, e.season, e.n)))
            } }
        }
        if (dd != null && episodes.isEmpty()) T("Loading episodes", 24f, weight = 400, color = Ink45, modifier = Modifier.offset((SX + 20).px, (ANCHOR + 20).px).zIndex(2f))

        // top and bottom fades (the top one hides rows that scroll up behind the season names)
        Box(Modifier.fillMaxWidth().height(290.px).zIndex(5f).graphicsLayer { alpha = rest() }
            .background(Brush.verticalGradient(0f to Color.Black.copy(.9f), .5f to Color.Black.copy(.7f), 1f to Color.Transparent)))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(120.px).zIndex(5f).graphicsLayer { alpha = rest() }
            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(.85f))))

        // season switcher: one row that slides, so the selected season always sits at the same spot (above the
        // list) with earlier seasons passing off to the left and fading; every season is reachable however many
        if (dd != null && dd.seasons.isNotEmpty()) {
            val widths = remember(dd) { HashMap<Int, Float>() }
            var meas by remember(dd) { mutableIntStateOf(0) }
            var off = 0f
            meas.let { for (n in 0 until si) off += (widths[n] ?: 130f) + 40f }
            val sx by animateFloatAsState(-off, tween(200, easing = RailGlide), label = "ssx")
            val clipL = 420f // the row is clipped here (right of the logo) with a soft fade into it
            Box(
                Modifier.offset(clipL.px, 80.px).size((1920f - clipL).px, 56.px).zIndex(6f)
                    .graphicsLayer { alpha = rest(); compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen; clip = true }
                    .drawWithContent {
                        drawContent()
                        drawRect(Brush.horizontalGradient(0f to Color.Transparent, ((SX - clipL - 40f) / (1920f - clipL)) to Color.Black, 1f to Color.Black),
                            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    }
            ) {
                Row(Modifier.offset((SX - clipL).px, 10.px).wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { translationX = sx.spx }) {
                    dd.seasons.forEachIndexed { i, s ->
                        val sel = i == si
                        val col by animateColorAsState(if (sel) Color.White else Color.White.copy(.45f), tween(300, easing = CssEase), label = "sc")
                        if (i > 0) Spacer(Modifier.width(40.px))
                        T(if (s.name.startsWith("season", ignoreCase = true)) s.name else "Season ${s.number}", 26f, weight = if (sel) 700 else 500, colorProducer = { col }, maxLines = 1,
                            modifier = Modifier.onSizeChanged { val w = it.width / Canvas.pxPerUnit; if (widths[i] != w) { widths[i] = w; meas++ } })
                    }
                }
            }
        }
    }
}

private val airFmt = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", java.util.Locale.UK)
private fun airText(d: String): String? = runCatching { java.time.LocalDate.parse(d).format(airFmt) }.getOrNull()

/** The show's logo (bottom at y 230, like Sources), or its title when it has none. */
@Composable
fun EpLogo(dd: Details?, title: String) {
    val logo = rememberLogo(img(dd?.logo))
    if (logo != null) {
        val (w, h) = logoSize(logo, 300f, 100f)
        LogoImage(logo, Modifier.offset(0.px, (230 - h).px).size(w.px, h.px))
    } else if (dd != null && dd.logo == null) {
        T(title, 60f, weight = 500, letterSpacingEm = -.01f, maxLines = 2, modifier = Modifier.offset(0.px, 150.px).widthIn(max = 520.px))
    }
}

@Composable
private fun EpRow(i: Int, e: Episode, still: String?, a: EpAnim, go: (() -> Float)?, rest: () -> Float, prog: Library.Progress? = null) {
    fun f() = a.f.getOrElse(i) { 0f }
    fun w() = SW + (LW - SW) * f()
    fun h() = a.h.getOrElse(i) { SH }
    fun y() = a.listY + a.top.getOrElse(i) { 0f }

    // still
    Box(
        Modifier
            .layout { m, _ ->
                a.frame
                val t = go?.invoke() ?: 0f
                val r = Rect(SX, y(), w(), h()).lerp(EP_LAND, t)
                val p = m.measure(Constraints.fixed(r.w.spx.roundToInt().coerceAtLeast(1), r.h.spx.roundToInt().coerceAtLeast(1)))
                layout(p.width, p.height) { p.place(r.x.spx.roundToInt(), r.y.spx.roundToInt()) }
            }
            .drawBehind {
                a.frame
                val fc = clamp01(f())
                if (fc > .01f) {
                    // soft drop shadow under the growing still
                    drawRoundRect(
                        Color.Black.copy(.45f * fc * .5f), topLeft = androidx.compose.ui.geometry.Offset(0f, 10.spx * fc),
                        size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.spx),
                    )
                }
            }
            .graphicsLayer { if (go == null) alpha = rest() }
            .clip(RoundedCornerShape(6.px))
            .background(Color(0xFF111111))
    ) {
        if (still != null) AsyncImage(
            model = Images.posterRequest(still, LW.spx.toInt(), LH.spx.toInt()),
            contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
        )
        // brightness .9 when small, up to normal when focused
        Box(Modifier.fillMaxSize().graphicsLayer { a.frame; alpha = (1f - clamp01(f())) * .1f }.background(Color.Black))
        // watch progress: a white line flush along the bottom edge; finished episodes get a Watched mark instead
        if (prog != null && prog.done) WatchedMark(Modifier.align(Alignment.TopEnd).padding(10.px))
        else if (prog != null && prog.dur > 0) WatchLine(prog.pos.toFloat() / prog.dur, Modifier.align(Alignment.BottomStart))
    }

    // small label: number and title, fades out early as the row grows
    Row(
        Modifier
            .layout { m, _ ->
                a.frame
                val p = m.measure(Constraints())
                val tx = SX + w() + TEXT_GAP
                layout(p.width, p.height) { p.place(tx.spx.roundToInt(), ((y() + h() / 2).spx - p.height / 2f).roundToInt()) }
            }
            .graphicsLayer { a.frame; alpha = (1f - clamp01(clamp01(f()) / .45f)) * rest() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(e.n.toString(), 26f, weight = 400, color = Color.White.copy(.45f), modifier = Modifier.width(50.px))
        if (prog?.done == true) T("Watched  ", 22f, weight = 400, color = Color.White.copy(.45f))
        T(e.name, 30f, weight = 500, color = Color.White.copy(.6f), maxLines = 1, ellipsis = true, modifier = Modifier.widthIn(max = 700.px))
    }

    // title block: fades and slides in as the row grows
    Column(
        Modifier
            .layout { m, _ ->
                a.frame
                val p = m.measure(Constraints(maxWidth = 460.spx.roundToInt()))
                val lo = clamp01((clamp01(f()) - .35f) / .65f)
                val tx = SX + w() + TEXT_GAP - 22 * (1 - lo)
                layout(p.width, p.height) { p.place(tx.spx.roundToInt(), (y() + 70 * h() / LH).spx.roundToInt()) }
            }
            .graphicsLayer { a.frame; val lo = clamp01((clamp01(f()) - .35f) / .65f); alpha = lo * lo * (3 - 2 * lo) * rest() }
            .width(460.px),
    ) {
        T("Episode ${e.n}" + (if (prog?.done == true) "  ·  Watched" else ""), 22f, weight = 400, color = Color.White.copy(.6f), modifier = Modifier.padding(bottom = 6.px))
        T(e.name, 38f, weight = 600, color = Color.White, lineHeight = 1.15f, maxLines = 3, ellipsis = true)
        if (e.runtime > 0) T("${e.runtime}m", 22f, weight = 400, color = Color.White.copy(.55f), modifier = Modifier.padding(top = 12.px))
    }
}
