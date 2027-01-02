package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import im.wills.mirror.data.Details
import im.wills.mirror.data.Episode
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay

fun runtimeText(min: Int): String = when {
    min <= 0 -> ""
    min >= 60 -> ("${min / 60}h " + (if (min % 60 != 0) "${min % 60}m" else "")).trim()
    else -> "${min}m"
}

private const val ML_STEP = 176f // 10 posters of 144 with 32 between fill the 1728 between the 96 margins exactly
private const val ML_PER = 10
private const val CAST_PER = 6
/** Overview: margin from the screen edges, and the fixed box the logo sits in (top left). */
private const val EDGE_D = 72f
private const val LOGO_SLOT_W = 560f
private const val LOGO_SLOT_H = 170f
/** More like this: the focused title's art, a whole 16:9 picture on the right, its details to the left of it (round 23, as on Library). */
val STAGE_RECT = Rect(864f, 470f, 960f, 540f)
private const val STAGE_INFO_X = 96f

// Content entry and exit (round 2): elements rise in from slightly below, one after another, and on Back sink out
// in reverse order before the backdrop shrinks.
private const val RISE_MS = 420f
private const val RISE_STEP = 40f
private const val RISE_Y = 24f
private const val SINK_MS = 180f
private const val SINK_STEP = 20f

private fun rows0(dd: Details?) = buildList { add("actions"); if (dd != null) add("cast"); if (dd != null && dd.similar.isNotEmpty()) add("more") }

private val NOT_OUT = setOf("Rumored", "Planned", "In Production", "Post Production")

/** Not out yet: TMDB's date is missing or after today, or its status says it's still being made. */
fun notOut(d: Details): Boolean = Tmdb.unreleased(d.item) || d.status in NOT_OUT

/** "Coming 18 Dec 2027", or "Coming soon" without a date. */
fun comingText(d: Details): String {
    val date = runCatching { java.time.LocalDate.parse(d.item.release) }.getOrNull()
    return if (date != null && date.isAfter(java.time.LocalDate.now()))
        "Coming " + date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.UK))
    else "Coming soon"
}

fun metaLine(d: Details?, x: Item): List<String> {
    if (d == null) return listOf(x.year).filter { it.isNotEmpty() }
    if (notOut(d)) return listOf(comingText(d), if (x.type == "tv") "" else runtimeText(d.runtime), d.cert).filter { it.isNotEmpty() }
    return if (x.type == "tv") listOf(
        d.item.year + (if (d.lastYear.isNotEmpty() && d.lastYear != d.item.year) " to " + d.lastYear else ""),
        d.seasonCount.toString() + if (d.seasonCount == 1) " season" else " seasons",
        d.cert,
    ).filter { it.isNotEmpty() } else listOf(d.item.year, runtimeText(d.runtime), d.cert).filter { it.isNotEmpty() }
}

/**
 * The Details page: full backdrop and three pages stacked vertically (Overview, Cast & details, More like this).
 * Opens with the card expanding into this backdrop (the fly, see Nav).
 */
@Composable
fun DetailsScreen(nav: Nav, entry: Entry, seed: Item) {
    val type = seed.type
    val tv = type == "tv"
    var d by remember { mutableStateOf(Tmdb.peekDetails(type, seed.id)) }
    var error by remember { mutableStateOf(false) }
    /** A load has failed: the message shows until one works. */
    var failed by remember { mutableStateOf(false) }
    var row by remember { mutableIntStateOf(0) }
    var btn by remember { mutableIntStateOf(0) }
    var castCol by remember { mutableIntStateOf(0) }
    var moreCol by remember { mutableIntStateOf(0) }
    var ratings by remember { mutableStateOf<im.wills.mirror.data.Ratings?>(null) }
    var firstEp by remember { mutableStateOf<Episode?>(null) }
    var noTrailer by remember { mutableStateOf(false) }
    var bgTrailer by remember { mutableStateOf(false) }
    var immersive by remember { mutableStateOf(false) }
    var idleKey by remember { mutableIntStateOf(0) }
    val stageArt = remember { ArtState() }
    val scope = rememberCoroutineScope()
    val phase = entry.phase

    val load: () -> Unit = {
        error = false
        scope.launch {
            try {
                val x = Tmdb.details(type, seed.id)
                // decode the logo before showing, so the overview never shifts when it appears
                img(x.logo)?.let { u -> runCatching { Images.logo(u) } }
                // not fetched ahead: let the expanding picture finish before the page builds, so it never stutters
                if (nav.fly?.uid == entry.uid) withTimeoutOrNull(1500) { snapshotFlow { nav.fly?.uid != entry.uid }.first { it } }
                // Will (round 16): the Trailer button only exists when there's a trailer, decided before the page shows
                // and never changed afterwards. The YouTube key comes with the title's details (one request), so this
                // costs no wait; a trailer whose streams were already found unplayable counts as none.
                noTrailer = !im.wills.mirror.data.Trailers.playable(type, seed.id)
                d = x
                // explicit-title check on More like this after the page is up (it sits below the fold)
                val fine = Tmdb.refineSimilar(x)
                if (fine !== x && d === x) {
                    val focused = x.similar.getOrNull(moreCol)?.key
                    d = fine
                    moreCol = fine.similar.indexOfFirst { it.key == focused }.takeIf { it >= 0 } ?: moreCol.coerceAtMost(maxOf(0, fine.similar.size - 1))
                }
            } catch (e: Exception) { if (d == null) { error = true; failed = true } }
        }
    }
    LaunchedEffect(Unit) { if (d == null) load() }
    // a cast photo focused for a moment: fetch that person's page ahead, so opening it is smooth the first time too
    LaunchedEffect(row, castCol, d) {
        val dd0 = d ?: return@LaunchedEffect
        if (rows0(dd0).getOrNull(row) != "cast") return@LaunchedEffect
        val c = (dd0.leads + dd0.cast).getOrNull(castCol) ?: return@LaunchedEffect
        delay(250)
        Images.prefetchPerson(c.id, img(c.photo))
    }
    val cur0 = rows0(d).getOrElse(row) { "actions" }
    // the trailer's stream links are fetched as soon as the Trailer button gets focus, and forgotten when Details closes
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { im.wills.mirror.data.Trailers.forget(seed.type, seed.id) } }
    LaunchedEffect(btn == 1 && !noTrailer && cur0 == "actions", d != null) {
        if (btn == 1 && !noTrailer && cur0 == "actions" && d != null) {
            // "No trailer" only when TMDB really lists none; a lookup that merely failed (network, YouTube) is tried again
            im.wills.mirror.data.Trailers.candidates(seed.type, seed.id, if (im.wills.mirror.data.Settings.trailerQuality.value >= 2160) 2160 else 1080)
        }
    }
    LaunchedEffect(d?.imdbId, d != null) { val dd0 = d; if (dd0 != null) ratings = Tmdb.ratings(dd0.imdbId, dd0.item.rating, dd0.item.type) }
    LaunchedEffect(d?.seasons?.firstOrNull()?.number) {
        val s = d?.seasons?.firstOrNull() ?: return@LaunchedEffect
        if (tv) firstEp = runCatching { Tmdb.season(seed.id, s.number).firstOrNull() }.getOrNull()
    }

    val dd = d
    val x = dd?.item ?: seed
    val saved = Library.saved.any { it.type == type && it.id == seed.id }
    // Watch progress: "Resume" (movies part watched), or "Resume  S2 E5" (series: the last episode played)
    Library.progress.intValue
    val showKey = dd?.imdbId ?: x.title
    val lastEp = if (tv && dd != null) Library.lastEpisode(showKey) else null
    // a finished episode: Play moves on to the next one (same season, else the next season's first)
    var upNext by remember { mutableStateOf<Episode?>(null) }
    LaunchedEffect(lastEp?.season, lastEp?.episode, lastEp?.done, dd?.seasons?.size) {
        val l = lastEp?.takeIf { it.done } ?: run { upNext = null; return@LaunchedEffect }
        val here = runCatching { Tmdb.season(seed.id, l.season) }.getOrNull()
        upNext = here?.firstOrNull { it.n == l.episode + 1 }
            ?: dd?.seasons?.firstOrNull { it.number > l.season }?.let { ns -> runCatching { Tmdb.season(seed.id, ns.number).firstOrNull() }.getOrNull() }
    }
    val resumeLabel: String? = when {
        dd == null -> null
        tv -> lastEp?.takeIf { !it.done }?.let { "S${it.season} E${it.episode}" }
        Library.resumeAt(showKey) > 0 -> ""
        else -> null
    }
    // Play, Trailer (only when there is one), Episodes (series), Save
    val btnIds = buildList { add("play"); if (!noTrailer) add("trailer"); if (tv) add("episodes"); add("save") }
    val nBtns = btnIds.size
    val rows = rows0(dd)
    val cur = rows.getOrElse(row) { "actions" }
    val page = when (cur) { "cast" -> 1; "more" -> 2; else -> 0 }

    // Will (round 15): More like this keeps going past the hand-picked 16 with TMDB's further recommendations
    val moreFeed = remember(dd?.item?.key, dd?.similar) { dd?.let { d -> im.wills.mirror.data.Endless({ p -> Tmdb.moreLikePage(d.item.type, d.item.id, p) }, d.similar, 1) } }
    val similar: List<Item> = moreFeed?.items ?: emptyList()
    LaunchedEffect(moreFeed, moreCol, cur) { if (cur == "more") moreFeed?.near(moreCol, 2 * ML_PER) }
    // More like this: every title's small art decoded up front, so the stage art keeps up with any speed
    LaunchedEffect(moreFeed, similar.size) { similar.forEach { Images.warmQuick(img(it.backdrop)) } }
    LaunchedEffect(cur, moreCol, dd) {
        if (cur == "more" && dd != null) {
            delay(150)
            for (k in intArrayOf(0, 1, -1, 2, 3)) similar.getOrNull(moreCol + k)?.let { Images.warm(it) }
            similar.getOrNull(moreCol)?.let { Images.prefetch(it) }
        }
    }

    entry.cardSnap = { if (cur == "more") stageArt.snap(STAGE_RECT) else null }

    entry.quick = { if (cur != "more") null else similar.getOrNull(moreCol)?.let { it ->
        QuickTarget(it, Rect(96f + (moreCol % ML_PER) * ML_STEP, 180f, 144f, 216f).scaled(1.08f), stageArt.snap(STAGE_RECT))
    } }

    fun sourcesForLast(l: Library.LastEp): SourcesArgs =
        SourcesArgs(
            img(l.still) ?: img(x.backdrop), x.title, l.name, l.runtime.takeIf { it > 0 } ?: 45,
            logo = img(dd?.logo), still = img(l.still), type = type, imdb = dd?.imdbId, season = l.season, episode = l.episode, item = x,
        )

    fun sourcesFor(e: Episode?): SourcesArgs =
        SourcesArgs(
            img(x.backdrop), x.title, if (e != null) "S${e.season} E${e.n} · ${e.name}" else "", (e?.runtime ?: 0).takeIf { it > 0 } ?: dd?.runtime?.takeIf { it > 0 } ?: 45,
            logo = img(dd?.logo), type = type, imdb = dd?.imdbId, season = e?.season ?: 0, episode = e?.n ?: 0, item = x,
        )

    val here by nav.focusOn(entry)
    nav.handler(entry.uid) { k ->
        idleKey++
        if (immersive && bgTrailer) { immersive = false; return@handler true }
        if (dd == null) {
            if (k == Key.Back) nav.pop()
            if (k == Key.Left) nav.side.show()
            if ((k == Key.Ok || k == Key.LongOk) && failed) Offline.retry(load)
            return@handler true
        }
        if (k == Key.Back) { nav.pop(); return@handler true }
        if (cur == "actions") {
            when (k) {
                // Down from the buttons never opens Episodes; it goes to the next section.
                Key.Down -> if (btn < nBtns - 1) btn++ else if (row < rows.size - 1) { row++; if (rows[row] == "cast") castCol = 0 }
                Key.Up -> if (btn > 0) btn--
                Key.Ok, Key.LongOk -> when {
                    btnIds[btn] == "trailer" -> { TrailerFullHandoff.wanted = dd.item.key; nav.push(Screen.TrailerFull(dd.item)) }
                    btnIds[btn] == "episodes" -> nav.push(Screen.Episodes(dd.item))
                    btnIds[btn] == "save" -> Library.toggleSaved(dd.item)
                    else -> {
                        // holding OK on Play always opens the source list (for "Play the first source")
                        val a = lastEp?.takeIf { !it.done }?.let { sourcesForLast(it) } ?: sourcesFor(if (tv) (upNext ?: firstEp) else null)
                        nav.push(Screen.Sources(if (k == Key.LongOk) a.manual() else a))
                    }
                }
                Key.Left -> nav.side.show()
                else -> {}
            }
            return@handler true
        }
        when (k) {
            Key.Up -> row = (row - 1).coerceAtLeast(0)
            Key.Down -> { val n = (row + 1).coerceAtMost(rows.size - 1); if (n != row && rows[n] == "cast") castCol = 0; row = n }
            Key.Left -> if (cur == "cast") { if (castCol > 0) castCol-- else nav.side.show() } else if (moreCol > 0) moreCol-- else nav.side.show()
            Key.Right -> if (cur == "cast") castCol = (castCol + 1).coerceAtMost(maxOf(0, dd.leads.size + dd.cast.size - 1)) else moreCol = (moreCol + 1).coerceAtMost(similar.size - 1)
            // a held OK counts as OK here (only Play treats a hold differently)
            Key.Ok, Key.LongOk -> if (cur == "cast") {
                (dd.leads + dd.cast).getOrNull(castCol)?.let { c -> nav.openPerson(c.id, img(c.photo), "${dd.item.id}:${c.id}") }
            } else similar.getOrNull(moreCol)?.let { nav.open(it, stageArt.snap(STAGE_RECT)) }
            else -> {}
        }
        true
    }

    // ---------- phases ----------
    val f = nav.fly
    // While closing, Details keeps its own backdrop until the moving image takes over.
    val handedOver = phase == Phase.Closing && f != null && f.uid == entry.uid && f.shown
    val black = remember { Animatable(if (phase == Phase.Opening) 0f else 1f) }
    val shade = remember { Animatable(if (phase == Phase.Open) 1f else 0f) }
    val clock = remember { Animatable(0f) }
    LaunchedEffect(phase) {
        when (phase) {
            Phase.Opening -> black.animateTo(1f, tween(460, easing = CssEase))
            Phase.Open -> {
                black.snapTo(1f); shade.snapTo(1f)
                clock.snapTo(0f); clock.animateTo(1000f, tween(1000, easing = LinearEasing))
            }
            Phase.Closing -> { clock.snapTo(0f); clock.animateTo(1000f, tween(1000, easing = LinearEasing)) }
        }
    }
    LaunchedEffect(handedOver) {
        if (!handedOver) return@LaunchedEffect
        launch { black.animateTo(0f, tween(160, easing = CssEase)) }
        launch { shade.animateTo(0f, tween(300, easing = CssEase)) }
    }
    fun progress(n: Int, total: Int): Float {
        val c = clock.value
        return when (phase) {
            Phase.Opening -> 0f
            Phase.Open -> Ease.transform(((c - (n - 1) * RISE_STEP) / RISE_MS).coerceIn(0f, 1f))
            Phase.Closing -> 1f - CssEase.transform(((c - (total - n) * SINK_STEP) / SINK_MS).coerceIn(0f, 1f))
        }
    }
    fun Modifier.stagger(n: Int, total: Int): Modifier = graphicsLayer {
        val p = progress(n, total)
        alpha = p
        translationY = (1f - p) * (if (phase == Phase.Closing) 14f else RISE_Y).spx
    }

    // Deeper pages: the backdrop blurs and darkens.
    val deep by animateFloatAsState(if (page > 0) 1f else 0f, tween(600, easing = CssEase), label = "deep")
    val pageY by animateFloatAsState(-page * 1080f, tween(600, easing = Ease), label = "page")

    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(black.value)) }) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = if (phase == Phase.Opening || handedOver) 0f else 1f
                val r = deep * ((24f - .5f) / .57735f).spx
                renderEffect = if (r > .5f) BlurEffect(r, r, TileMode.Clamp) else null
                val s = 1f + .06f * deep
                scaleX = s; scaleY = s
            }
        ) {
            if (x.backdrop == null && x.poster == null) Box(Modifier.fillMaxSize().background(PlaceholderBrush))
            Crossfade(img(x.backdrop ?: x.poster), Modifier.fillMaxSize(), instant = true, onReady = { entry.bgReady = true })
            // Android 7-11: no live blur, so a software-blurred copy fades in over the art on the deeper pages
            if (!SoftBlur.live && deep > 0f) Box(Modifier.fillMaxSize().graphicsLayer { alpha = deep }) {
                QuickArt(img(x.backdrop ?: x.poster), Modifier.fillMaxSize(), softBlur = 24f)
            }
            // Settings > Trailers on Details: behind the overview, back to the artwork when it ends
            TrailerLayer(x, phase == Phase.Open && nav.top === entry, im.wills.mirror.data.Settings.trailerDetails.value, paused = cur != "actions" || !here,
                onPlaying = { bgTrailer = it })
        }
        // couldn't be loaded: say so over the art, and keep trying
        if (dd == null && failed) Box(Modifier.fillMaxSize().background(Color.Black.copy(.72f))) { Loading(error, load) }
        // Will (round 12): 10 s with no key while the background trailer plays, everything else fades away and the
        // trailer plays in full view; any key brings the page back (that key does nothing else)
        LaunchedEffect(bgTrailer, idleKey, cur, here) {
            immersive = false
            if (bgTrailer && cur == "actions" && here) { delay(10_000); immersive = true }
        }
        val pageA by animateFloatAsState(if (immersive && bgTrailer) 0f else 1f, tween(if (immersive) 1200 else 400, easing = CssEase), label = "imm")
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = pageA }) {
        Box(Modifier.fillMaxSize().detailsShade { shade.value })
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(.74f * deep * shade.value)) })

        Box(Modifier.fillMaxSize().stands().graphicsLayer { translationY = pageY.spx }) {
            // ---------- page 0: overview ----------
            // Fixed places (round 6): the logo sits in a fixed box 72px from the left and top; the details always start
            // at the same height under that box; the buttons sit 72px from the left and bottom. Nothing moves with the
            // logo's or the synopsis's size.
            // finished movies, and series marked as watched, say so (never hidden)
            val watched = dd != null && Library.isWatched(showKey, tv, dd.lastAired)
            val meta = metaLine(dd, x).let { if (watched) listOf("✓ Watched") + it else it }
            val rating = ratings
            val genres = x.genres.joinToString(" / ")
            val head: @Composable (Modifier) -> Unit = { m ->
                Box(m.size(LOGO_SLOT_W.px, LOGO_SLOT_H.px)) {
                    if (dd != null) {
                        // Settings > Title logos > Details off: the title as text instead
                        val logoUrl = if (im.wills.mirror.data.Settings.logosDetails.value) img(dd.logo) else null
                        val lb = rememberLogo(logoUrl)
                        if (logoUrl != null && lb != null) {
                            LateLogo(logoUrl, show = phase != Phase.Opening, instant = false, maxW = 440f, maxH = LOGO_SLOT_H, modifier = Modifier.says(x.title), shadowAlpha = .5f)
                        } else if (logoUrl == null) {
                            T(x.title, if (tv) 64f else 72f, weight = 700, lineHeight = 1.05f, maxLines = 2, modifier = Modifier.align(Alignment.BottomStart).widthIn(max = 820.px))
                        }
                    }
                }
            }
            val info = ArrayList<@Composable (Modifier) -> Unit>()
            info += { m ->
                Row(m.padding(bottom = 14.px), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.px)) {
                    T(meta.joinToString(" · "), 26f, color = Ink80)
                    if (rating != null) RatingChips(rating)
                    if (saved) Row(verticalAlignment = Alignment.CenterVertically) {
                        T("·", 20f, color = Ink45)
                        Spacer(Modifier.width(12.px))
                        T("In Library", 20f, color = Ink60, letterSpacingEm = .02f)
                    }
                }
            }
            info += { m ->
                if (genres.isNotEmpty()) T(genres, 22f, weight = 500, letterSpacingEm = .01f, modifier = m.padding(bottom = 22.px))
                else Spacer(m.height(22.px))
            }
            if (dd != null && dd.tagline.isNotEmpty() && !tv) info += { m ->
                T(dd.tagline, 30f, weight = 400, lineHeight = 1.3f, maxLines = 2, modifier = m.padding(bottom = 14.px).widthIn(max = 900.px))
            }
            info += { m ->
                // room for most synopses in full; very long ones end with an ellipsis
                T(x.overview, if (tv) 24f else 25f, color = Ink80, lineHeight = 1.5f, maxLines = if (tv) 7 else 6, ellipsis = true,
                    modifier = m.widthIn(max = 900.px))
            }
            val buttons: @Composable (Modifier) -> Unit = { m ->
                Column(m, verticalArrangement = Arrangement.spacedBy(6.px)) {
                    val labels = buildList {
                        add(if (resumeLabel != null) "Resume" else if (dd != null && notOut(dd)) "Not out yet" else "Play")
                        if (!noTrailer) add("Trailer")
                        if (tv) add("Episodes")
                        add(if (saved) "In Library" else "Save")
                    }
                    val nextLabel = upNext?.let { "S${it.season} E${it.n}" }
                    labels.forEachIndexed { i, label -> TextButton(label, on = here && cur == "actions" && i == btn, tv = tv, extra = if (i == 0) (resumeLabel?.ifEmpty { null } ?: nextLabel) else null) }
                }
            }
            val total = info.size + 3 // logo, info parts, buttons, pointers
            Box(Modifier.size(1920.px, 1080.px).sidePage(nav)) {
                head(Modifier.offset(EDGE_D.px, EDGE_D.px).stagger(1, total))
                Column(Modifier.offset(EDGE_D.px, (EDGE_D + LOGO_SLOT_H + 34f).px)) {
                    info.forEachIndexed { i, p -> p(Modifier.stagger(i + 2, total)) }
                }
                buttons(Modifier.align(Alignment.BottomStart).padding(start = EDGE_D.px, bottom = EDGE_D.px).stagger(info.size + 2, total))
            }

            // the two lower pages (cast, More like this) are built only once the opening has settled, or as soon as you
            // head down, so nothing heavy is composed while the picture expands
            var lower by remember { mutableStateOf(false) }
            LaunchedEffect(phase, dd != null) { if (phase == Phase.Open && dd != null) { delay(700); lower = true } }
            if (row > 0) lower = true
            if (dd != null && lower) {
                val pageMod = Modifier.stagger(1, 1)
                // ---------- page 1: cast & details ----------
                Box(Modifier.offset(y = 1080.px).size(1920.px, 1080.px).sidePage(nav).then(pageMod)) {
                    val poster = img(dd.item.poster)
                    if (poster != null) {
                        AsyncImage(
                            model = Images.posterRequest(poster, 380.spx.toInt(), 570.spx.toInt()), contentDescription = null,
                            contentScale = ContentScale.Crop, modifier = Modifier.offset(96.px, ((1080 - 570) / 2).px).size(380.px, 570.px).clip(RoundedCornerShape(4.px)),
                        )
                    }
                    Column(Modifier.offset(620.px, 110.px).width(1204.px)) {
                        T("Cast & details", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
                        T(x.title, 56f, weight = 400, lineHeight = 1.1f, modifier = Modifier.padding(vertical = 14.px))
                        T(meta.joinToString(" · ") + (if (genres.isNotEmpty()) " · $genres" else ""), 24f, color = Ink60)
                        // Will (round 17, mockup crew-B): the director(s) (a series' creators) lead the row, then a thin line, then the cast
                        val people = dd.leads + dd.cast
                        val nl = dd.leads.size
                        T(if (nl > 0 && dd.cast.isNotEmpty()) "Cast & crew" else if (nl > 0) "Crew" else "Cast", 24f, weight = 400, modifier = Modifier.padding(top = 54.px, bottom = 12.px))
                        if (people.isEmpty()) Box(Modifier.height(330.px).padding(top = 8.px)) {
                            T("Cast information isn't available for this title.", 24f, weight = 300, color = Ink45)
                        } else Box {
                            Rail(
                            count = people.size, step = 200f, focus = castCol, per = CAST_PER, width = 1180f, height = 282f, pad = 24f,
                            // room around the photos for the grown, outlined focus (it was clipped at the top)
                            modifier = Modifier.offset((-24).px, (-12).px),
                        ) { i ->
                            val c = people[i]
                            Box {
                                CastCell(nav, "${dd.item.id}:${c.id}", img(c.photo), c.name, c.role, focus = here && cur == "cast" && i == castCol)
                                if (i == nl && nl > 0) Box(Modifier.offset((-20).px, 27.px).size(1.5f.px, 110.px).background(Color.White.copy(.18f)))
                            }
                        }
                            PageArrow(-42f, 94f, left = true, on = castCol >= CAST_PER)
                            PageArrow(1180f + 14f, 94f, left = false, on = (castCol / CAST_PER + 1) * CAST_PER < people.size)
                        }
                        T("Details", 24f, weight = 400, modifier = Modifier.padding(top = 2.px, bottom = 24.px))
                        val facts = listOf(
                            // directors (creators) are in the row above now; Details keeps the director only when there's no photo row
                            *(if (dd.leads.isEmpty()) arrayOf((if (tv) "Created by" else "Directed by") to dd.directors.joinToString(", ")) else emptyArray()),
                            "Written by" to dd.writers.joinToString(", "),
                            "Genres" to genres,
                            (if (tv) "Episodes run" else "Runtime") to runtimeText(dd.runtime),
                            "Language" to dd.language,
                            "Status" to dd.status,
                        )
                        if (facts.all { it.second.isBlank() }) T("More details aren't available for this title yet.", 24f, weight = 300, color = Ink45)
                        else Column(verticalArrangement = Arrangement.spacedBy(34.px)) {
                            facts.chunked(3).forEach { r ->
                                Row(horizontalArrangement = Arrangement.spacedBy(48.px)) {
                                    r.forEach { (k, v) ->
                                        Column(Modifier.width(((1204f - 96f) / 3).px)) {
                                            T(k, 18f, color = Ink45, modifier = Modifier.padding(bottom = 6.px))
                                            if (v.isBlank()) T("Not available", 24f, weight = 300, color = Ink45, lineHeight = 1.25f)
                                            else T(v, 24f, lineHeight = 1.25f)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ---------- page 2: more like this ----------
                Box(Modifier.offset(y = 2160.px).size(1920.px, 1080.px).sidePage(nav).then(pageMod)) {
                    similar.getOrNull(moreCol)?.let { s ->
                        ArtCard(s, STAGE_RECT, stageArt, nav.logoHeld(entry), radius = 6f, showLogo = false,
                            video = { TrailerLayer(s, here && cur == "more" && phase == Phase.Open && nav.top === entry, im.wills.mirror.data.Settings.trailerMore.value) })
                        FocusInfo(s, im.wills.mirror.data.Settings.logosDetails.value, STAGE_INFO_X, STAGE_RECT.y, STAGE_RECT.x - 56f - STAGE_INFO_X, logoW = 560f, logoH = 130f, text = 24f, lines = 8, logoAt = Alignment.TopStart)
                    }
                    Column(Modifier.offset(96.px, 56.px)) {
                        T("More like this", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
                        T(x.title, 44f, weight = 400, lineHeight = 1.1f, modifier = Modifier.padding(top = 8.px))
                    }
                    Rail(
                        count = similar.size, step = ML_STEP, focus = moreCol, per = ML_PER, width = 1728f, height = 250f,
                        modifier = Modifier.offset(84.px, 160.px),
                    ) { i ->
                        Box(Modifier.padding(top = 8.px)) {
                            Poster(similar[i], 144f, 216f, lit = here && cur == "more" && i == moreCol)
                        }
                    }
                    PageArrow(48f, 288f, left = true, on = moreCol >= ML_PER)
                    PageArrow(1872f, 288f, left = false, on = moreFeed?.hasMore((moreCol / ML_PER + 1) * ML_PER) == true)
                }
            }
        }

        // Pointers: a flat chevron at the bottom centre when there is a page below, at the top centre when there is one above.
        val reveal: () -> Float = {
            val c = clock.value
            when (phase) {
                Phase.Opening -> 0f
                Phase.Open -> Ease.transform(((c - 200f) / RISE_MS).coerceIn(0f, 1f))
                Phase.Closing -> 1f - CssEase.transform((c / SINK_MS).coerceIn(0f, 1f))
            }
        }
        val upA by animateFloatAsState(if (page > 0) 1f else 0f, tween(400, easing = CssEase), label = "up")
        val downA by animateFloatAsState(if (page < rows.size - 1 && dd != null) 1f else 0f, tween(400, easing = CssEase), label = "down")
        Chevron(up = true, modifier = Modifier.align(Alignment.TopCenter).padding(top = 11.px).graphicsLayer { alpha = upA * reveal() })
        Chevron(up = false, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 11.px).graphicsLayer { alpha = downA * reveal() })
        }
    }
}

/** A flat, wide "V" (or upside-down V): the hint that the page continues that way. */
@Composable
fun Chevron(up: Boolean, modifier: Modifier = Modifier) = NavChevron(if (up) ChevronDir.Up else ChevronDir.Down, modifier)

/** The rating chip (.chip), now IMDb. */
@Composable
fun Chip(text: String) {
    Box(Modifier.border(1.5f.px, Ink45, RoundedCornerShape(4.px)).padding(horizontal = 12.px, vertical = 4.px)) {
        T(text, 18f, weight = 500, color = Ink80, letterSpacingEm = .02f)
    }
}

/** A round cast photo with name and role. Focus: slightly larger, soft glow, name turns white. No dimming. */
@Composable
private fun CastCell(nav: Nav, key: String, url: String?, name: String, role: String, focus: Boolean) {
    val scale by animateFloatAsState(if (focus) 1.07f else 1f, tween(320, easing = Ease), label = "f")
    val nameColor by animateColorAsState(if (focus) Color.White else Ink60, tween(250, easing = CssEase), label = "n")
    val hidden = nav.morph?.face == key
    nav.faceUrls[key] = url
    // The glow and outline fade in (never pop): when focus arrives, and when the photo is handed back by the morph.
    val ring by animateFloatAsState(if (focus && !hidden) 1f else 0f, tween(if (hidden) 0 else 320, easing = CssEase), label = "ring")
    // Focus resting on a face: fetch the portrait-size image the morph and the person page use, so opening is instant.
    if (url != null && focus) LaunchedEffect(url) {
        kotlinx.coroutines.delay(150)
        Images.prefetchStill(url, 440.spx.toInt(), 620.spx.toInt(), decode = true)
    }
    Column(Modifier.width(160.px).item(if (role.isEmpty()) name else "$name, $role") { focus }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(140.px)
                .trackRect { nav.faceRects[key] = it }
                .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (hidden) 0f else 1f }
                .drawBehind {
                    if (ring > 0f) drawCircle(
                        Brush.radialGradient(0f to Color.White.copy(.16f * ring), .72f to Color.White.copy(.06f * ring), 1f to Color.Transparent,
                            center = center, radius = size.minDimension * .66f),
                        radius = size.minDimension * .66f,
                    )
                }
                .outline(Library.outline.value && ring > 0f, 5f, 70f, round = true, alpha = ring)
                .clip(CircleShape)
                .background(Color(0xFF111111))
        ) {
            if (url != null) AsyncImage(
                model = Images.posterRequest(url, 140.spx.toInt(), 140.spx.toInt()), contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            ) else PersonFigure()
        }
        Spacer(Modifier.height(18.px))
        // names and roles wrap to two lines at most, centred under the photo
        Box(Modifier.width(160.px).heightIn(min = 56.px), contentAlignment = Alignment.TopCenter) {
            T(name, 21f, weight = 400, lineHeight = 1.25f, maxLines = 2, colorProducer = { nameColor }, align = TextAlign.Center, modifier = Modifier.width(160.px))
        }
        Box(Modifier.padding(top = 4.px).width(160.px).heightIn(min = 48.px), contentAlignment = Alignment.TopCenter) {
            T(role, 18f, color = Ink45, lineHeight = 1.25f, maxLines = 2, align = TextAlign.Center, modifier = Modifier.width(160.px))
        }
    }
}

/** Details text button: no fill, no box; the focused one turns white and grows slightly. */
@Composable
private fun TextButton(label: String, on: Boolean, tv: Boolean, extra: String? = null) {
    val color by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "c")
    val scale by animateFloatAsState(if (on) 1.07f else 1f, tween(300, easing = Ease), label = "s")
    Box(Modifier.height((if (tv) 64 else 68).px), contentAlignment = Alignment.CenterStart) {
        Row(Modifier.graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) }, verticalAlignment = Alignment.Bottom) {
            T(label, if (tv) 44f else 46f, weight = if (on) 400 else 300, colorProducer = { color }, modifier = Modifier.item(label) { on })
            // "Resume" on a series: the episode, smaller and grey
            if (extra != null) T(extra, 26f, weight = 400, color = Ink45, modifier = Modifier.padding(start = 14.px, bottom = 7.px))
        }
    }
}
