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
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay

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

/** Search: on-screen keyboard on the left, results grid on the right (up to 12). */
@Composable
fun SearchScreen(nav: Nav, entry: Entry) {
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Item>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var trending by remember { mutableStateOf<List<Item>>(emptyList()) }
    var zone by remember { mutableStateOf("keys") } // keys | results | recent
    var kr by remember { mutableIntStateOf(0) }
    var kc by remember { mutableIntStateOf(0) }
    var rc by remember { mutableIntStateOf(0) }
    val rects = remember { HashMap<Int, Rect>() }

    LaunchedEffect(Unit) { trending = runCatching { Tmdb.trendingAll() }.getOrDefault(emptyList()) }
    LaunchedEffect(q) {
        failed = false
        if (q.isBlank()) { results = null; return@LaunchedEffect }
        delay(300)
        try { results = Tmdb.search(q.trim()); rc = 0 } catch (e: Exception) { failed = true; results = emptyList() }
    }

    val empty = q.isBlank()
    val list = if (empty) trending else results ?: emptyList()
    val shown = (list.filter { !it.isPerson } + list.filter { it.isPerson }).take(12)
    val recent = Library.recent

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
            "keys" -> {
                val c = minOf(kc, keyLen(kr) - 1)
                when (k) {
                    Key.Up -> kr = (kr - 1).coerceAtLeast(0)
                    Key.Down -> if (kr == KEYS.size - 1) { if (shown.isNotEmpty()) zone = "results" } else kr++
                    Key.Left -> kc = maxOf(0, c - 1)
                    Key.Right -> if (c >= keyLen(kr) - 1) { if (shown.isNotEmpty()) zone = "results" } else kc = c + 1
                    Key.Ok -> press(KEYS[kr][c])
                    else -> {}
                }
            }
            "recent" -> when (k) {
                Key.Up -> zone = "results"
                Key.Left -> if (rc == 0) zone = "keys" else rc--
                Key.Right -> rc = (rc + 1).coerceAtMost(recent.size - 1)
                Key.Ok -> { q = recent[rc]; zone = "results" }
                else -> {}
            }
            else -> when (k) {
                Key.Left -> if (rc == 0) zone = "keys" else rc--
                Key.Right -> rc = (rc + 1).coerceAtMost(shown.size - 1)
                Key.Down -> if (empty && recent.isNotEmpty()) { zone = "recent"; rc = 0 }
                Key.Ok -> openResult(shown.getOrNull(rc))
                else -> {}
            }
        }
        true
    }

    val bg = shown.firstOrNull { it.backdrop != null }?.backdrop
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(bg))
        // keyboard
        Column(Modifier.offset(96.px, 110.px).width(560.px)) {
            T("Search", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            Row(Modifier.padding(top = 18.px, bottom = 40.px).heightIn(min = 64.px), verticalAlignment = Alignment.CenterVertically) {
                if (q.isEmpty()) T("Movies, series, people", 38f, color = Ink45, maxLines = 1) else T(q, 52f, weight = 400, maxLines = 1)
                Caret()
            }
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
        // results
        Column(Modifier.offset(740.px, 110.px).width(1084.px)) {
            val label = when {
                empty -> "Trending this week"
                results == null -> ""
                failed -> "Search is unavailable right now"
                shown.isNotEmpty() -> "Results"
                else -> "No results for “$q”"
            }
            T(label, 24f, color = Ink60, modifier = Modifier.height(30.px))
            Column(Modifier.padding(start = 12.px, top = 38.px), verticalArrangement = Arrangement.spacedBy(36.px)) {
                shown.chunked(6).forEachIndexed { r, rowItems ->
                    Row(horizontalArrangement = Arrangement.spacedBy(24.px)) {
                        rowItems.forEachIndexed { c, it ->
                            val i = r * 6 + c
                            val on = zone == "results" && i == rc
                            Column(Modifier.width(CELL_W.px)) {
                                Box(Modifier.trackRect { rects[i] = it }) { Poster(it, 150f, 225f, lit = on) }
                                val nameColor by animateColorAsState(if (on) Color.White else Ink60, tween(200, easing = CssEase), label = "n")
                                T(it.title, 20f, colorProducer = { nameColor }, maxLines = 1, ellipsis = true, modifier = Modifier.padding(top = 14.px).width(150.px))
                                T(if (it.isPerson) "Person" else listOf(it.year, if (it.type == "tv") "Series" else "Movie").filter { s -> s.isNotEmpty() }.joinToString(" · "),
                                    17f, color = Ink45, modifier = Modifier.padding(top = 2.px))
                            }
                        }
                    }
                }
            }
            if (empty && recent.isNotEmpty()) {
                Column(Modifier.padding(top = 40.px)) {
                    T("Recent searches", 24f, color = Ink60, modifier = Modifier.padding(bottom = 26.px))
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
