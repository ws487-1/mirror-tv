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

private val KEYS = listOf(
    listOf("a", "b", "c", "d", "e", "f"),
    listOf("g", "h", "i", "j", "k", "l"),
    listOf("m", "n", "o", "p", "q", "r"),
    listOf("s", "t", "u", "v", "w", "x"),
    listOf("y", "z", "1", "2", "3", "4"),
    listOf("5", "6", "7", "8", "9", "0"),
    listOf("space", "delete", "clear"),
)
private val KEY_LABEL = mapOf("space" to "Space", "delete" to "Delete", "clear" to "Clear")
private const val CELL_W = (1072f - 5 * 24f) / 6

/** Typing through the TV's own keyboard: while it is up, keys go to Android instead of the app's remote handling. */
object TextEntry {
    var active = false
    /** Back reached the app while typing (the keyboard is already gone): stop typing. */
    var stop: () -> Unit = {}
}

private const val PER_PAGE = 8
private const val GRID_COLS = 4
private const val RES_W = 222f
private const val RES_H = 333f
private const val RES_GAP_X = 40f
private const val RES_GAP_Y = 40f
private const val PAGE_W = GRID_COLS * RES_W + (GRID_COLS - 1) * RES_GAP_X

/**
 * Search: on-screen keyboard on the left, results on the right as pages of 4 x 2 posters (Right past the last column
 * turns the page). Up from the keyboard focuses the search box; OK there opens the TV's own keyboard (and voice).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(nav: Nav, entry: Entry) {
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Item>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var trending by remember { mutableStateOf<List<Item>>(emptyList()) }
    var zone by remember { mutableStateOf("keys") } // field | keys | results | recent
    var kr by remember { mutableIntStateOf(0) }
    var kc by remember { mutableIntStateOf(0) }
    var rc by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    val rects = remember { HashMap<Int, Rect>() }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(Unit) { trending = runCatching { Tmdb.trendingAll() }.getOrDefault(emptyList()) }
    LaunchedEffect(q) {
        failed = false
        if (q.isBlank()) { results = null; return@LaunchedEffect }
        delay(300)
        try { results = Tmdb.search(q.trim()); rc = 0 } catch (e: Exception) { failed = true; results = emptyList() }
    }

    val empty = q.isBlank()
    val list = if (empty) trending else results ?: emptyList()
    val shown = list.filter { !it.isPerson } + list.filter { it.isPerson }
    val pages = maxOf(1, (shown.size + PER_PAGE - 1) / PER_PAGE)
    val page = rc / PER_PAGE
    val recent = Library.recent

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
        // if no keyboard appears (no IME on this box), give the remote back
        delay(1500)
        if (editing && !imeUp) stopEditing()
    }
    var seenIme by remember { mutableStateOf(false) }
    LaunchedEffect(imeUp) {
        if (imeUp) seenIme = true
        else if (seenIme && editing) { seenIme = false; stopEditing() }
    }
    TextEntry.stop = { stopEditing() }
    DisposableEffect(Unit) { onDispose { TextEntry.active = false; TextEntry.stop = {} } }

    fun keyLen(r: Int) = KEYS[r].size
    fun press(k: String) {
        when (k) {
            "space" -> q += " "
            "delete" -> q = q.dropLast(1)
            "clear" -> q = ""
            else -> q += k
        }
    }
    fun openResult(it: Item?) {
        if (it == null) return
        Library.addRecent(q)
        if (it.isPerson) nav.openPerson(it.id, null, null)
        else nav.open(it, rects[shown.indexOf(it)]?.let { r -> CardSnap(r) }, card = false)
    }

    nav.handler(entry.uid) { k ->
        if (k == Key.Back) {
            when {
                zone == "keys" && q.isNotEmpty() -> q = q.dropLast(1)
                zone != "keys" -> zone = "keys"
                else -> nav.pop()
            }
            return@handler true
        }
        when (zone) {
            "field" -> when (k) {
                Key.Down -> zone = "keys"
                Key.Right -> if (shown.isNotEmpty()) { zone = "results"; rc = page * PER_PAGE }
                Key.Ok -> { editing = true; TextEntry.active = true }
                else -> {}
            }
            "keys" -> {
                val c = minOf(kc, keyLen(kr) - 1)
                when (k) {
                    Key.Up -> if (kr == 0) zone = "field" else kr--
                    Key.Down -> if (kr == KEYS.size - 1) { if (shown.isNotEmpty()) { zone = "results"; rc = page * PER_PAGE } } else kr++
                    Key.Left -> kc = maxOf(0, c - 1)
                    Key.Right -> if (c >= keyLen(kr) - 1) { if (shown.isNotEmpty()) { zone = "results"; rc = minOf(shown.size - 1, page * PER_PAGE + if (kr >= 4) GRID_COLS else 0) } } else kc = c + 1
                    Key.Ok -> press(KEYS[kr][c])
                    else -> {}
                }
            }
            "recent" -> when (k) {
                Key.Up -> if (shown.isNotEmpty()) zone = "results"
                Key.Left -> if (rc == 0) zone = "keys" else rc--
                Key.Right -> rc = (rc + 1).coerceAtMost(recent.size - 1)
                Key.Ok -> { q = recent[rc]; zone = "results"; rc = 0 }
                else -> {}
            }
            else -> {
                val inPage = rc % PER_PAGE
                val r = inPage / GRID_COLS
                val c = inPage % GRID_COLS
                when (k) {
                    Key.Left -> when {
                        c > 0 -> rc--
                        page > 0 -> rc = (rc - PER_PAGE + GRID_COLS - 1).coerceAtMost(shown.size - 1) // last column of the previous page
                        else -> zone = "keys"
                    }
                    Key.Right -> when {
                        c < GRID_COLS - 1 && rc + 1 < shown.size -> rc++
                        page < pages - 1 -> rc = minOf(shown.size - 1, (page + 1) * PER_PAGE + r * GRID_COLS) // same row on the next page
                        else -> {}
                    }
                    Key.Up -> if (r > 0) rc -= GRID_COLS else zone = "field"
                    Key.Down -> if (r == 0 && rc + GRID_COLS < shown.size) rc += GRID_COLS
                        else if (empty && recent.isNotEmpty()) { zone = "recent"; rc = 0 }
                    Key.Ok -> openResult(shown.getOrNull(rc))
                    else -> {}
                }
            }
        }
        true
    }

    // The background only follows the results while you move through them; typing never changes it.
    var baseBg by remember { mutableStateOf<String?>(null) }
    if (baseBg == null) baseBg = trending.firstOrNull { it.backdrop != null }?.backdrop
    val focused = if (zone == "results") shown.getOrNull(rc) else null
    val bg = focused?.backdrop ?: baseBg
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(bg))
        // keyboard
        Column(Modifier.offset(96.px, 110.px).width(560.px)) {
            T("Search", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            val fieldOn = zone == "field"
            val fieldScale by animateFloatAsState(if (fieldOn) 1.04f else 1f, tween(250, easing = Ease), label = "f")
            Row(
                Modifier.padding(top = 18.px, bottom = 40.px).heightIn(min = 64.px)
                    .graphicsLayer { scaleX = fieldScale; scaleY = fieldScale; transformOrigin = TransformOrigin(0f, .5f) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (q.isEmpty()) {
                    Caret()
                    T(if (fieldOn) "Press OK to type or speak" else "Movies, series, people", 38f, color = if (fieldOn) Ink80 else Ink45, maxLines = 1, modifier = Modifier.padding(start = 10.px))
                } else {
                    T(q, 52f, weight = 400, maxLines = 1, color = if (fieldOn) Color.White else Ink)
                    Caret()
                }
            }
            // hidden field that receives the system keyboard's text
            BasicTextField(
                value = q,
                onValueChange = { q = it.replace("\n", "") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { stopEditing(); if (shown.isNotEmpty()) { zone = "results"; rc = 0 } else zone = "keys" }),
                modifier = Modifier.size(1.dp).graphicsLayer { alpha = 0f }.focusRequester(focus),
            )
            Column(verticalArrangement = Arrangement.spacedBy(10.px)) {
                KEYS.forEachIndexed { r, keys ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.px)) {
                        keys.forEachIndexed { c, key ->
                            val on = zone == "keys" && r == kr && c == minOf(kc, keyLen(kr) - 1)
                            KeyCap(KEY_LABEL[key] ?: key, on, if (r == KEYS.size - 1) 162f else 76f, key.length > 1)
                        }
                    }
                }
            }
        }
        // results: pages of 4 x 2 posters, nothing but the posters
        Column(Modifier.offset(740.px, 110.px).width(1084.px)) {
            val label = when {
                empty -> "Trending this week"
                results == null -> ""
                failed -> "Search is unavailable right now"
                shown.isNotEmpty() -> "Results"
                else -> "No results for “$q”"
            }
            T(label, 24f, color = Ink60, modifier = Modifier.height(30.px))
            val tx by animateFloatAsState(-page * (PAGE_W + 200f), tween(RAIL_MS + 120, easing = RailEase), label = "pg")
            Box(Modifier.padding(top = 26.px).size((PAGE_W + 40).px, (2 * RES_H + RES_GAP_Y + 40).px).clipToBounds()) {
                Box(Modifier.offset(20.px, 20.px).graphicsLayer { translationX = tx.spx }) {
                    for (pg in (page - 1)..(page + 1)) {
                        if (pg < 0 || pg >= pages) continue
                        for (j in 0 until PER_PAGE) {
                            val i = pg * PER_PAGE + j
                            val it = shown.getOrNull(i) ?: break
                            val x = pg * (PAGE_W + 200f) + (j % GRID_COLS) * (RES_W + RES_GAP_X)
                            val y = (j / GRID_COLS) * (RES_H + RES_GAP_Y)
                            Box(Modifier.offset(x.px, y.px).trackRect { r -> rects[i] = r }) {
                                Poster(it, RES_W, RES_H, lit = zone == "results" && i == rc, near = abs(pg - page) <= 1, litScale = 1.05f)
                            }
                        }
                    }
                }
            }
            if (empty && recent.isNotEmpty()) {
                Column(Modifier.padding(top = 20.px)) {
                    T("Recent searches", 24f, color = Ink60, modifier = Modifier.padding(bottom = 18.px))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.px)) {
                        recent.forEachIndexed { i, r ->
                            val on = zone == "recent" && i == rc
                            val scale by animateFloatAsState(if (on) 1.08f else 1f, tween(250, easing = Ease), label = "r")
                            T(r, 24f, color = if (on) Color.White else Ink60, modifier = Modifier.padding(top = 8.px, bottom = 8.px, end = 20.px)
                                .graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) })
                        }
                    }
                }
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

@Composable
fun KeyCap(label: String, on: Boolean, w: Float, word: Boolean) {
    val scale by animateFloatAsState(if (on) 1.18f else 1f, tween(250, easing = Ease), label = "k")
    val color by animateColorAsState(if (on) Color.White else Ink60, tween(180, easing = CssEase), label = "kc")
    Box(Modifier.size(w.px, 70.px).graphicsLayer { scaleX = scale; scaleY = scale }, contentAlignment = Alignment.Center) {
        T(label, if (word) 24f else 30f, weight = if (on) 500 else 300, colorProducer = { color })
    }
}
