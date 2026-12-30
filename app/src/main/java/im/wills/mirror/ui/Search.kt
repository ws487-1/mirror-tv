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
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import kotlin.math.abs
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.input.PlatformImeOptions
import im.wills.mirror.data.Endless
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Spacer
import im.wills.mirror.data.Settings

private val ROW1 = "abcdefghijklm".map { it.toString() }
private val ROW2 = "nopqrstuvwxyz".map { it.toString() }
private val DIG1 = "1234567890-'&".map { it.toString() }
private val DIG2 = ".,:!?()/+#@*%".map { it.toString() }
private val WORDS = listOf("space", "delete", "123", "clear")
private const val SEARCH_INFO_X = 760f
private val FILTERS = listOf("all" to "All", "movie" to "Movies", "tv" to "Series", "person" to "People")

/** Typing through the TV's own keyboard: while it is up, keys go to Android instead of the app's remote handling. */
object TextEntry {
    var active = false
    /** Back reached the app while typing (the keyboard is already gone): stop typing. */
    var stop: () -> Unit = {}
}

/**
 * Search (round 15, Will's pick: mockups search-1 and search-2), built exactly like Library. The query sits where
 * Library's title is, with Mirror's small keyboard under it; the focused result's logo/title, info and story sit beside
 * the art top right; results fill Library's 8 x 2 grid and keep loading more as you go right. Once you're in the
 * results the keys give way to All / Movies / Series / People and a count. Up from the keys reaches the query, where
 * OK opens the TV's own keyboard (voice included).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(nav: Nav, entry: Entry) {
    var q by remember { mutableStateOf("") }
    var qLive by remember { mutableStateOf("") }
    var zone by remember { mutableStateOf("keys") } // field | keys | filters | grid
    var kr by remember { mutableIntStateOf(0) }
    var kc by remember { mutableIntStateOf(0) }
    var digits by remember { mutableStateOf(false) }
    var filter by remember { mutableIntStateOf(0) }
    var fi by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    val rects = remember { HashMap<Int, Rect>() }
    val art = remember { ArtState() }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(q) {
        if (q.isBlank()) { qLive = ""; return@LaunchedEffect }
        delay(300)
        qLive = q.trim()
    }
    // trending before you type, then the search; both keep loading more pages as you go
    val feed = remember(qLive) {
        val query = qLive
        if (query.isEmpty()) Endless({ p -> Tmdb.trendingAllPage(p) }, Tmdb.peekTrendingAll() ?: emptyList(), if (Tmdb.peekTrendingAll() != null) 1 else 0)
        else Endless({ p -> Tmdb.searchPage(query, p) })
    }
    LaunchedEffect(feed) { fi = 0; if (feed.items.isEmpty()) feed.more() }
    val fid = FILTERS[filter].first
    val fits = remember(fid) { { it: Item -> fid == "all" || (if (fid == "person") it.isPerson else !it.isPerson && it.type == fid) } }
    val shown = feed.items.filter(fits)
    val page = fi / L_PER
    // more pages load while focus is within a page and a half of the end (also while a filter has thinned the list)
    LaunchedEffect(feed, fid, page, shown.size, feed.items.size) { if (page * L_PER + 24 >= shown.size) feed.more() }
    LaunchedEffect(feed, fid, page, shown.size) {
        shown.drop(maxOf(0, (page - 1) * L_PER)).take(3 * L_PER).forEach { if (!it.isPerson) { Images.warmQuick(img(it.backdrop)); if (Settings.logosSearch.value) Images.warmLogo(it) } }
        Tmdb.warmInfo(shown.drop(page * L_PER).take(L_PER).filter { !it.isPerson })
    }

    // The TV's own keyboard: open it, and hand the remote back once it closes.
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
        delay(1500)
        if (editing && !imeUp) { stopEditing(); zone = "keys" }
    }
    var seenIme by remember { mutableStateOf(false) }
    LaunchedEffect(imeUp) {
        if (imeUp) seenIme = true
        else if (seenIme && editing) { seenIme = false; stopEditing() }
    }
    TextEntry.stop = { stopEditing() }
    DisposableEffect(Unit) { onDispose { TextEntry.active = false; TextEntry.stop = {} } }

    val rows = listOf(if (digits) DIG1 else ROW1, if (digits) DIG2 else ROW2, WORDS)
    fun press(k: String) {
        when (k) {
            "space" -> q += " "
            "delete" -> q = q.dropLast(1)
            "123" -> digits = !digits
            "clear" -> q = ""
            else -> q += k
        }
    }
    fun toGrid() { if (shown.isNotEmpty()) { zone = "grid"; fi = fi.coerceIn(0, shown.size - 1) } else zone = "filters" }
    fun openResult(it: Item?) {
        if (it == null) return
        if (q.isNotBlank()) Library.addRecent(q)
        if (it.isPerson) nav.openPerson(it.id, null, null)
        else nav.open(it, art.snap(L_ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f))
    }

    entry.quick = { shown.getOrNull(fi)?.takeIf { zone == "grid" && !it.isPerson }?.let { it ->
        QuickTarget(it, libRect(fi), art.snap(L_ART, maxW = 230f, maxH = 84f, left = 26f, bottom = 22f, textSize = 30f))
    } }
    entry.putAway = { if (q.isEmpty()) { zone = "keys"; kr = 0; kc = 0; filter = 0; fi = 0 } else { q = ""; qLive = ""; zone = "keys"; kr = 0; kc = 0; filter = 0; fi = 0 } }
    val here by nav.focusOn(entry)
    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { if (zone == "grid" || zone == "filters") zone = "keys" else nav.pop(); return@handler true }
        when (zone) {
            "field" -> when (k) {
                Key.Down -> zone = "keys"
                Key.Ok -> { editing = true; TextEntry.active = true }
                Key.Left -> nav.side.show()
                else -> {}
            }
            "keys" -> {
                val c = minOf(kc, rows[kr].size - 1)
                when (k) {
                    Key.Up -> if (kr == 0) zone = "field" else kr--
                    Key.Down -> if (kr < rows.size - 1) kr++ else toGrid()
                    Key.Left -> if (c > 0) kc = c - 1 else nav.side.show()
                    Key.Right -> if (c < rows[kr].size - 1) kc = c + 1 else toGrid()
                    Key.Ok -> press(rows[kr][c])
                    else -> {}
                }
            }
            "filters" -> when (k) {
                Key.Left -> if (filter > 0) { filter--; fi = 0 } else nav.side.show()
                Key.Right -> { filter = (filter + 1).coerceAtMost(FILTERS.size - 1); fi = 0 }
                Key.Up -> zone = "keys"
                Key.Down, Key.Ok -> if (shown.isNotEmpty()) zone = "grid"
                else -> {}
            }
            else -> when (k) {
                Key.Ok -> openResult(shown.getOrNull(fi))
                else -> {
                    val n = libGridKey(k, fi, shown.size, onEnd = { feed.more() })
                    if (n != null) fi = n
                    else if (k == Key.Up) zone = "filters"
                    else if (nav.side.enabled) nav.side.show()
                    else zone = "keys"
                }
            }
        }
        true
    }

    // the result told about: the focused one, or the top result while you type
    val focused = shown.getOrNull(if (zone == "grid") fi else 0)
    LaunchedEffect(focused?.key, zone) { val it = focused?.takeIf { f -> !f.isPerson && zone == "grid" } ?: return@LaunchedEffect; delay(150); Images.prefetch(it) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(focused?.backdrop))
        // everything but the backdrop makes room for the side menu
        Box(Modifier.fillMaxSize().sidePage(nav)) {

        // the query where Library's title is, then the keys (or, in the results, the filters and the count)
        // search-1: the keys need 13 across, so the result's info starts further right than Library's (x 760)
        Column(Modifier.offset(L_EDGE.px, (L_EDGE - 14).px).width((SEARCH_INFO_X - L_EDGE - 30f).px)) {
            val fieldOn = here && zone == "field"
            Row(Modifier.height(90.px).item(if (q.isEmpty()) "Search" else "Search: $q") { fieldOn }, verticalAlignment = Alignment.CenterVertically) {
                if (q.isEmpty()) {
                    T(if (fieldOn) "Press OK to type or speak" else "Search", if (fieldOn) 40f else 64f, weight = 200, color = if (fieldOn) Ink80 else Ink45, maxLines = 1)
                    if (fieldOn || editing) Caret()
                } else {
                    T(q, 64f, weight = 200, maxLines = 1, color = Color.White, letterSpacingEm = -.01f)
                    if (here && zone == "keys" || fieldOn || editing) Caret()
                }
            }
            val results = zone == "grid" || zone == "filters"
            androidx.compose.animation.Crossfade(results, Modifier.padding(top = 18.px), tween(180, easing = CssEase), label = "kf") { res ->
                if (!res) Column(verticalArrangement = Arrangement.spacedBy(4.px)) {
                    rows.forEachIndexed { r, keys ->
                        Row(horizontalArrangement = Arrangement.spacedBy(if (r == 2) 22.px else 0.px)) {
                            keys.forEachIndexed { c, key ->
                                val on = here && zone == "keys" && r == kr && c == minOf(kc, keys.size - 1)
                                val label = if (key == "123" && digits) "abc" else key
                                KeyCap(label, on, if (r == 2) 0f else 46f)
                            }
                        }
                    }
                } else Column {
                    Row {
                        FILTERS.forEachIndexed { n, (_, label) ->
                            if (n > 0) Spacer(Modifier.width(36.px))
                            val on = n == filter
                            val foc = here && zone == "filters" && on
                            val c by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "sf")
                            val sc by animateFloatAsState(if (foc) 1.08f else 1f, tween(250, easing = Ease), label = "sfs")
                            T(label, 28f, weight = 400, colorProducer = { c }, modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) }.item(label, tab = on) { foc })
                        }
                    }
                    val n = shown.size
                    val pages = (n + L_PER - 1) / L_PER
                    val countText = when {
                        n == 0 && feed.loading -> "Searching…"
                        n == 0 -> "Nothing here"
                        else -> "$n${if (!feed.done) "+" else ""} results" + if (pages > 1 || !feed.done) "  ·  page ${page + 1} of $pages${if (!feed.done) "+" else ""}" else ""
                    }
                    T(countText, 22f, color = Ink45, modifier = Modifier.padding(top = 18.px))
                }
            }
        }
        // hidden field that receives the TV keyboard's text
        BasicTextField(
            value = q,
            onValueChange = { q = it.replace("\n", "") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { stopEditing(); toGrid() }),
            modifier = Modifier.size(1.dp).graphicsLayer { alpha = 0f }.focusRequester(focus),
        )

        if (focused != null) LibFocusInfo(focused, logos = Settings.logosSearch.value, entryArt = art, hideLogo = nav.logoHeld(entry), infoX = SEARCH_INFO_X)
        else {
            val msg = when {
                feed.failed -> "Search is unavailable right now"
                qLive.isNotEmpty() && feed.done && !feed.loading -> "No results for “$qLive”"
                else -> null
            }
            if (msg != null) T(msg, 34f, weight = 300, modifier = Modifier.offset(SEARCH_INFO_X.px, (L_EDGE + 40f).px))
        }

        // the results come in whole, once the first page's posters are there (Will, v43)
        val a = rememberArrival(feed to fid, ready = { Images.postersReady(feed.items.filter(fits).take(L_PER), L_W) && feed.items.isNotEmpty() }) {
            snapshotFlow { feed.items.any(fits) || feed.failed || feed.done }.first { it }
            Images.warmPostersNow(feed.items.filter(fits).take(L_PER), L_W, L_H)
        }
        Spinner(a.waiting, Modifier.offset((Canvas.W / 2 - SPINNER / 2).px, (L_TOP + L_H + L_GAP / 2 - SPINNER / 2).px))
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a.alpha.value; compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha }) {
            LibGrid(shown, fi, lit = here && zone == "grid", more = !feed.done, onRect = { i, r -> rects[i] = r })
        }
        }
    }
}

@Composable
fun Caret() {
    var on by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(550); on = !on } }
    Box(Modifier.padding(start = 6.px).size(2.px, 50.px).background(if (on) Color.White else Color.Transparent))
}

/** A key of Mirror's small keyboard: plain text, a soft pill with the grey outline when focused (w 0 = fit the word). */
@Composable
fun KeyCap(label: String, on: Boolean, w: Float) {
    val color by animateColorAsState(if (on) Color.White else Ink60, tween(160, easing = CssEase), label = "kc")
    val pill by animateFloatAsState(if (on) 1f else 0f, tween(160, easing = CssEase), label = "kp")
    val m = if (w > 0f) Modifier.size(w.px, 56.px) else Modifier.height(56.px).padding(horizontal = 8.px)
    Box(m.item(label) { on }.graphicsLayer { alpha = 1f }.clip(RoundedCornerShape(8.px)).background(Color.White.copy(.12f * pill))
        .border(2.px, OutlineColor.copy(OutlineColor.alpha * pill), RoundedCornerShape(8.px)), contentAlignment = Alignment.Center) {
        T(label, if (label.length > 1) 24f else 32f, weight = 300, colorProducer = { color })
    }
}
