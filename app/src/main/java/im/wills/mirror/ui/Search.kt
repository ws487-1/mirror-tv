package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlin.math.abs
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.input.PlatformImeOptions
import im.wills.mirror.data.Endless
import im.wills.mirror.data.Settings

// Mirror's own keys: only when the TV has no keyboard (or Settings > Search keyboard says so). QWERTY like the TV's.
private val LETTERS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").map { r -> r.map { it.toString() } }
private val SYMBOLS = listOf("1234567890", "-'&:!?.,+", "()/@#%*").map { r -> r.map { it.toString() } }
private val BOTTOM = listOf("123", "space", "delete", "search")
private val BOTTOM_W = listOf(96f, 336f, 96f, 128f)
private val BOTTOM_LABEL = mapOf("123" to "?123", "abc" to "abc", "space" to "space", "delete" to "⌫", "search" to "Search")

/** Typing through the TV's own keyboard: while it is up, keys go to Android instead of the app's remote handling. */
object TextEntry {
    var active = false
    /** Back reached the app while typing (the keyboard is already gone): stop typing. */
    var stop: () -> Unit = {}
    /** No keyboard opened on this box: Search uses Mirror's keys from then on (until Mirror restarts). */
    var noIme = false
}

// search-7: the query and the focused result on the left, the TV keyboard docked bottom left, results on the right.
private const val COLS = 5
private const val ROWS = 3
private const val PER = COLS * ROWS
private const val RES_W = 170f
private const val RES_H = 254f
private const val STEP_X = 192f
private const val STEP_Y = 300f
private const val GRID_X = 900f
private const val GRID_Y = 72f
private const val PAGE_STRIDE = COLS * STEP_X + 160f
private const val PANEL_X = 72f
private const val PANEL_Y = 640f
private const val PANEL_W = 780f
private const val PANEL_H = 316f

/**
 * Search (round 15, mockup search-7). OK on the query opens the TV's own keyboard (voice included), docked bottom
 * left; results fill the right as pages of 5 x 3 posters and keep loading more as you go right, until TMDB has no more.
 * Before typing it shows what's trending. Mirror's keys sit where the TV keyboard would, only when none opens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(nav: Nav, entry: Entry) {
    var q by remember { mutableStateOf("") }
    var qLive by remember { mutableStateOf("") } // the query results are for (settles 300 ms after typing)
    val mirrorKeys = Settings.mirrorKeys.value || TextEntry.noIme
    var zone by remember { mutableStateOf(if (mirrorKeys) "keys" else "field") } // field | keys | results
    var kr by remember { mutableIntStateOf(0) }
    var kc by remember { mutableIntStateOf(0) }
    var symbols by remember { mutableStateOf(false) }
    var rc by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    val rects = remember { HashMap<Int, Rect>() }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(q) {
        if (q.isBlank()) { qLive = ""; return@LaunchedEffect }
        delay(300)
        qLive = q.trim()
    }
    // the results: trending before you type, then the search; both keep loading more pages as you go
    val feed = remember(qLive) {
        val query = qLive
        if (query.isEmpty()) Endless({ p -> Tmdb.trendingAllPage(p) }, Tmdb.peekTrendingAll() ?: emptyList(), if (Tmdb.peekTrendingAll() != null) 1 else 0)
        else Endless({ p -> Tmdb.searchPage(query, p) })
    }
    LaunchedEffect(feed) { rc = 0; if (feed.items.isEmpty()) feed.more() }
    val shown = feed.items
    val page = rc / PER
    val pages = maxOf(1, (shown.size + PER - 1) / PER)
    // a page and a half before the end, the next TMDB page is fetched
    LaunchedEffect(feed, page, shown.size) { feed.near(page * PER + PER - 1, PER + PER / 2) }
    LaunchedEffect(feed, page, shown.size) {
        shown.drop(maxOf(0, (page - 1) * PER)).take(3 * PER).forEach { if (!it.isPerson) { Images.warmQuick(img(it.backdrop)); if (Settings.logosSearch.value) Images.warmLogo(it) } }
        Tmdb.warmInfo(shown.drop(page * PER).take(PER).filter { !it.isPerson })
    }

    // The system keyboard: open it, and hand the remote back once it closes.
    fun stopEditing() {
        if (!editing) return
        editing = false
        TextEntry.active = false
        keyboard?.hide()
        focusManager.clearFocus(force = true)
    }
    val imeUp = WindowInsets.isImeVisible
    LaunchedEffect(editing) {
        if (!editing) return@LaunchedEffect
        focus.requestFocus()
        keyboard?.show()
        // if no keyboard appears (no IME on this box), give the remote back and use Mirror's keys
        delay(1500)
        if (editing && !imeUp) { stopEditing(); TextEntry.noIme = true; zone = "keys" }
    }
    var seenIme by remember { mutableStateOf(false) }
    LaunchedEffect(imeUp) {
        if (imeUp) seenIme = true
        else if (seenIme && editing) { seenIme = false; stopEditing() }
    }
    TextEntry.stop = { stopEditing() }
    DisposableEffect(Unit) { onDispose { TextEntry.active = false; TextEntry.stop = {} } }
    // Search opens straight into typing with the TV keyboard
    LaunchedEffect(Unit) { if (!mirrorKeys && q.isEmpty()) { delay(250); editing = true; TextEntry.active = true } }

    val keyRows = (if (symbols) SYMBOLS else LETTERS) + listOf(BOTTOM)
    fun keyLen(r: Int) = keyRows[r].size
    fun toResults(row: Int = 0) { if (shown.isNotEmpty()) { zone = "results"; rc = minOf(shown.size - 1, page * PER + row * COLS) } }
    fun press(k: String) {
        when (k) {
            "space" -> q += " "
            "delete" -> q = q.dropLast(1)
            "123" -> symbols = !symbols
            "search" -> toResults()
            else -> q += k
        }
    }
    fun openResult(it: Item?) {
        if (it == null) return
        if (q.isNotBlank()) Library.addRecent(q)
        if (it.isPerson) nav.openPerson(it.id, null, null)
        else nav.open(it, rects[shown.indexOf(it)]?.let { r -> CardSnap(r) }, card = false)
    }

    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { nav.pop(); return@handler true }
        when (zone) {
            "field" -> when (k) {
                Key.Down -> if (mirrorKeys) zone = "keys" else toResults()
                Key.Right -> toResults()
                Key.Ok -> if (mirrorKeys) zone = "keys" else { editing = true; TextEntry.active = true }
                else -> {}
            }
            "keys" -> {
                val c = minOf(kc, keyLen(kr) - 1)
                when (k) {
                    Key.Up -> if (kr == 0) zone = "field" else kr--
                    Key.Down -> if (kr < keyRows.size - 1) kr++
                    Key.Left -> kc = maxOf(0, c - 1)
                    Key.Right -> if (c >= keyLen(kr) - 1) toResults(2) else kc = c + 1
                    Key.Ok -> press(keyRows[kr][c])
                    else -> {}
                }
            }
            else -> {
                val inPage = rc % PER
                val r = inPage / COLS
                val c = inPage % COLS
                when (k) {
                    Key.Left -> when {
                        c > 0 -> rc--
                        page > 0 -> rc = (rc - PER + COLS - 1).coerceAtMost(shown.size - 1)
                        else -> zone = if (mirrorKeys) "keys" else "field"
                    }
                    Key.Right -> when {
                        c < COLS - 1 && rc + 1 < shown.size -> rc++
                        page < pages - 1 -> rc = minOf(shown.size - 1, (page + 1) * PER + r * COLS)
                        else -> feed.more() // the next page is on its way; it appears when it lands
                    }
                    Key.Up -> if (r > 0) rc -= COLS else zone = "field"
                    Key.Down -> if (r < ROWS - 1 && rc + COLS < shown.size) rc += COLS
                    Key.Ok -> openResult(shown.getOrNull(rc))
                    else -> {}
                }
            }
        }
        true
    }

    // the result told about on the left: the focused one, or the top result while you type
    val focused = shown.getOrNull(if (zone == "results") rc else 0)
    LaunchedEffect(focused?.key, zone) { val it = focused?.takeIf { f -> !f.isPerson && zone == "results" } ?: return@LaunchedEffect; delay(150); Images.prefetch(it) }
    var lastBg by remember { mutableStateOf<String?>(null) }
    focused?.backdrop?.let { lastBg = it }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(focused?.backdrop ?: lastBg), heavyShade = true)

        // the query
        val fieldOn = zone == "field"
        val fieldScale by animateFloatAsState(if (fieldOn) 1.04f else 1f, tween(250, easing = Ease), label = "f")
        Row(
            Modifier.offset(72.px, 56.px).widthIn(max = 760.px).heightIn(min = 96.px)
                .graphicsLayer { scaleX = fieldScale; scaleY = fieldScale; transformOrigin = TransformOrigin(0f, .5f) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (q.isEmpty()) {
                if (fieldOn || editing) Caret()
                T(if (fieldOn && !mirrorKeys) "Press OK to type or speak" else "Search", 64f, weight = 300, color = if (fieldOn) Ink80 else Ink45, maxLines = 1, modifier = Modifier.padding(start = 10.px))
            } else {
                T(q, 72f, weight = 300, maxLines = 1, color = if (fieldOn || editing) Color.White else Ink)
                if (fieldOn || editing || zone == "keys") Caret()
            }
        }
        // hidden field that receives the TV keyboard's text; the keyboard is asked to sit on the left
        BasicTextField(
            value = q,
            onValueChange = { q = it.replace("\n", "") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, platformImeOptions = PlatformImeOptions("horizontalAlignment=left")),
            keyboardActions = KeyboardActions(onSearch = { stopEditing(); if (shown.isNotEmpty()) toResults() else zone = "field" }),
            modifier = Modifier.size(1.dp).graphicsLayer { alpha = 0f }.focusRequester(focus),
        )

        // the focused result: logo (Settings > Title logos > Search) or title, the info line, the story
        Column(Modifier.offset(72.px, 172.px).width(740.px)) {
            val label = when {
                feed.failed && shown.isEmpty() -> "Search is unavailable right now"
                shown.isEmpty() && feed.loading -> ""
                shown.isEmpty() && qLive.isNotEmpty() && feed.done -> "No results for “$qLive”"
                else -> null
            }
            if (label != null) T(label, 30f, color = Ink60)
            else focused?.let { ResultInfo(it, label = if (qLive.isEmpty()) "Trending this week" else null) }
        }

        // Mirror's keys, where the TV keyboard would be
        if (mirrorKeys) Box(
            Modifier.offset(PANEL_X.px, PANEL_Y.px).size(PANEL_W.px, PANEL_H.px).clip(RoundedCornerShape(14.px)).background(Color(0xE6202327)),
        ) {
            Column(Modifier.padding(start = 20.px, top = 22.px), verticalArrangement = Arrangement.spacedBy(10.px)) {
                keyRows.forEachIndexed { r, keys ->
                    val last = r == keyRows.size - 1
                    val indent = if (last) 0f else (10 - keys.size) * 37.5f
                    Row(Modifier.padding(start = indent.px), horizontalArrangement = Arrangement.spacedBy(9.px)) {
                        keys.forEachIndexed { c, key ->
                            val on = zone == "keys" && r == kr && c == minOf(kc, keyLen(kr) - 1)
                            val lbl = if (key == "123" && symbols) "abc" else BOTTOM_LABEL[key] ?: key
                            KeyCap(lbl, on, if (last) BOTTOM_W[c] else 66f, accent = key == "search")
                        }
                    }
                }
            }
        }

        // results: pages of 5 x 3 posters sliding left as you go right; more load before you reach the end
        val tx by animateFloatAsState(-page * PAGE_STRIDE, tween(RAIL_MS + 120, easing = RailEase), label = "pg")
        Box(Modifier.offset((GRID_X - 20f).px, (GRID_Y - 20f).px).size((COLS * STEP_X + 20f).px, (ROWS * STEP_Y + 20f).px).clipToBounds()) {
            Box(Modifier.offset(20.px, 20.px).graphicsLayer { translationX = tx.spx }) {
                for (pg in (page - 1)..(page + 1)) {
                    if (pg < 0) continue
                    for (j in 0 until PER) {
                        val i = pg * PER + j
                        val it = shown.getOrNull(i) ?: break
                        val x = pg * PAGE_STRIDE + (j % COLS) * STEP_X
                        val y = (j / COLS) * STEP_Y
                        key(it.key) { Box(Modifier.offset(x.px, y.px).trackRect { r -> rects[i] = r }) {
                            Poster(it, RES_W, RES_H, lit = zone == "results" && i == rc, near = abs(pg - page) <= 1, litScale = 1.05f, outlined = zone == "results" && i == rc)
                        } }
                    }
                }
            }
        }
        if (shown.isNotEmpty()) {
            val midY = GRID_Y + ((ROWS - 1) * STEP_Y + RES_H) / 2
            PageArrow(GRID_X - 34f, midY, left = true, on = page > 0 && zone == "results")
            // the chevron stays while TMDB has more to give
            PageArrow(1879f, midY, left = false, on = feed.hasMore((page + 1) * PER))
        }
    }
}

/** The left column's account of a result: logo or title, then year · type and rating chips, then the story. */
@Composable
private fun ResultInfo(it: Item, label: String?) {
    if (label != null) T(label, 22f, weight = 400, color = Ink60, modifier = Modifier.padding(bottom = 10.px))
    val logosOn = Settings.logosSearch.value && !it.isPerson
    var logo by remember(it.key) { mutableStateOf(Tmdb.cachedLogo(it)) }
    var known by remember(it.key) { mutableStateOf(Tmdb.logoKnown(it)) }
    val instant = remember(it.key) { Tmdb.logoKnown(it) }
    LaunchedEffect(it.key, logosOn) {
        if (!logosOn || known) return@LaunchedEffect
        logo = runCatching { Tmdb.logo(it.type, it.id) }.getOrNull(); known = true
    }
    Box(Modifier.heightIn(min = 52.px), contentAlignment = Alignment.BottomStart) {
        val lg = logo
        if (logosOn && lg != null) LateLogo(img(lg), show = true, instant = instant, maxW = 460f, maxH = 120f)
        else if (!logosOn || known) T(it.title, 44f, weight = 500, color = Color.White, maxLines = 2, lineHeight = 1.05f)
    }
    var info by remember(it.key) { mutableStateOf(if (it.isPerson) null else Tmdb.peekInfo(it)) }
    LaunchedEffect(it.key) { if (!it.isPerson && info == null) info = runCatching { Tmdb.info(it) }.getOrNull() }
    Row(Modifier.padding(top = 14.px).height(40.px), verticalAlignment = Alignment.CenterVertically) {
        val parts = if (it.isPerson) listOf("Person") else info?.parts ?: listOfNotNull(it.year.ifEmpty { null }, if (it.type == "tv") "Series" else "Film")
        T(parts.joinToString(" · "), 26f, weight = 400, color = Ink80)
        info?.ratings?.let { r -> RatingChips(r, 18f, lead = 18f) }
    }
    if (it.overview.isNotBlank()) T(it.overview, 23f, color = Ink60, maxLines = 4, lineHeight = 1.4f, modifier = Modifier.padding(top = 22.px))
}

@Composable
fun Caret() {
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(550); on = !on } }
    Box(Modifier.padding(start = 6.px).size(2.px, 50.px).background(if (on) Color.White else Color.Transparent))
}

/** A key of Mirror's own keyboard, styled like the TV's: a dark rounded key, white when focused. */
@Composable
fun KeyCap(label: String, on: Boolean, w: Float, accent: Boolean = false) {
    val bg by animateColorAsState(if (on) Color(0xFFF1F3F4) else if (accent) Color(0xFF8AB4F8) else Color(0xFF3A3D42), tween(140, easing = CssEase), label = "kb")
    val fg by animateColorAsState(if (on || accent) Color(0xFF15171A) else Color(0xFFE8EAED), tween(140, easing = CssEase), label = "kc")
    Box(Modifier.size(w.px, 54.px).clip(RoundedCornerShape(8.px)).background(bg), contentAlignment = Alignment.Center) {
        T(label, if (label.length > 1) 22f else 26f, weight = 400, colorProducer = { fg })
    }
}
