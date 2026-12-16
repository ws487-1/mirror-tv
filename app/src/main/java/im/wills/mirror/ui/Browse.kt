package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.RowDef
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val B_POSTER_STEP = 132f + 26.4f
private const val ROW_H = 286f

private class RowData(val items: List<Item>, val page: Int, val totalPages: Int, val failed: Boolean = false)

/**
 * Explore (all Movies catalog rows, then all Series rows) and Library (saved titles as one row).
 * Blurred backdrop and artwork card of the focused item, clock and info on the right, poster rows underneath.
 */
@Composable
fun BrowseScreen(nav: Nav, entry: Entry, section: String) {
    val saved = section == "saved"
    val defs = remember {
        if (saved) listOf(RowDef("saved", "Your list", "", "", group = "Library"))
        else Tmdb.catalogRows("movie").map { it.copy(id = "m-" + it.id, group = "Movies") } + Tmdb.catalogRows("tv").map { it.copy(id = "t-" + it.id, group = "Series") }
    }
    val data = remember { mutableStateMapOf<Int, RowData>() }
    val pending = remember { HashSet<String>() }
    var row by remember { mutableIntStateOf(0) }
    val cols = remember { mutableStateMapOf<Int, Int>() }
    val art = remember { ArtState() }
    val scope = rememberCoroutineScope()

    fun loadRow(i: Int, page: Int = 1) {
        if (saved || i < 0 || i >= defs.size) return
        val k = "$i:$page"
        if (!pending.add(k)) return
        scope.launch {
            try {
                val p = Tmdb.rowPage(defs[i], page)
                val prev = data[i]?.items ?: emptyList()
                val seen = prev.map { it.key }.toHashSet()
                val items = if (page == 1) p.items else prev + p.items.filter { it.key !in seen }
                data[i] = RowData(items, p.page, p.totalPages)
            } catch (e: Exception) {
                pending.remove(k)
                if (page == 1 && data[i] == null) data[i] = RowData(emptyList(), 1, 1, failed = true)
            }
        }
    }

    // Rows that failed are retried quietly every 8s.
    val anyFailed = data.values.any { it.failed }
    LaunchedEffect(anyFailed) {
        while (anyFailed) {
            delay(8000)
            data.filter { it.value.failed }.keys.forEach { i -> data.remove(i); loadRow(i) }
        }
    }
    // Lazy: the current row and the next two.
    LaunchedEffect(row, data.size) { for (i in row..row + 2) if (data[i] == null) loadRow(i) }

    fun itemsOf(i: Int): List<Item>? = if (saved) Library.saved.toList() else data[i]?.items
    val items = itemsOf(row) ?: emptyList()
    val col = (cols[row] ?: 0).coerceIn(0, maxOf(0, items.size - 1))
    val item = items.getOrNull(col)

    LaunchedEffect(items, col) { for (d in intArrayOf(0, 1, -1, 2, -2, 3)) items.getOrNull(col + d)?.let { Images.warm(it) } }
    // Page to the right when close to the end.
    LaunchedEffect(row, col, data[row]) {
        val d = data[row] ?: return@LaunchedEffect
        if (!saved && d.page < d.totalPages && col >= d.items.size - 6) loadRow(row, d.page + 1)
    }

    fun stepRow(dir: Int) {
        var n = row + dir
        while (n in defs.indices && itemsOf(n)?.isEmpty() == true) n += dir
        if (n in defs.indices) row = n
    }

    entry.cardSnap = { art.snap(CARD_RECT) }

    nav.handler(entry.uid) { k ->
        when (k) {
            Key.Back -> nav.pop()
            Key.Up -> stepRow(-1)
            Key.Down -> stepRow(1)
            Key.Left, Key.Right -> cols[row] = (col + if (k == Key.Left) -1 else 1).coerceIn(0, maxOf(0, items.size - 1))
            Key.Ok -> item?.let { nav.open(it, art.snap(CARD_RECT)) }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!saved && data[0] == null) { Loading(false) {}; return@Box }
        if (!saved && data[0]?.failed == true && data.size == 1) { Loading(true) { data.remove(0); pending.clear(); loadRow(0) }; return@Box }
        if (item == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                T(if (saved) "Your Library is empty" else "Nothing here", 32f)
                if (saved) T("Use Save on a movie or series page.", 22f, color = Ink45, modifier = Modifier.padding(top = 10.px))
            }
            return@Box
        }

        BlurBackdrop(img(item.backdrop))
        ArtCard(item, CARD_RECT, art, hideLogo = nav.logoHeld(entry))

        Box(Modifier.offset(1424.px, 72.px).size(420.px, 680.px)) {
            Clock()
            key(item.key) { InfoColumn(item, Modifier.align(Alignment.BottomStart)) }
        }

        // Rows: they slide up as you move down; rows above fade away.
        val ty by animateFloatAsState(-row * ROW_H, tween(550, easing = Ease), label = "rows")
        Box(Modifier.offset(96.px, 788.px).graphicsLayer { translationY = ty.spx }) {
            for (ri in defs.indices) {
                if (abs(ri - row) > 3) continue
                val d = defs[ri]
                val list = itemsOf(ri) ?: emptyList()
                val on = ri == row
                val alpha by animateFloatAsState(if (on) 1f else if (ri < row) 0f else .4f, tween(400, easing = CssEase), label = "ra")
                val c = if (on) col else (cols[ri] ?: 0)
                Box(Modifier.offset(y = (ri * ROW_H).px).height(ROW_H.px).graphicsLayer { this.alpha = alpha }) {
                    T(d.group + " / " + d.title, 24f, weight = if (on) 400 else 300, color = if (on) Ink else Ink60, modifier = Modifier.height(36.px))
                    Rail(
                        count = list.size, step = B_POSTER_STEP, shift = maxOf(0, c - 4), width = 1728f, height = 198f, pad = 20f,
                        modifier = Modifier.offset((-20).px, (36 + 22 - 20).px), window = (c - 16)..(c + 16),
                    ) { ci ->
                        // same size as Home's posters; the rail's margin leaves room for the outline
                        Poster(list[ci], 132f, 198f, lit = on && ci == col, near = abs(ci - c) <= 14 && abs(ri - row) <= 1, litScale = 1.04f)
                    }
                }
            }
        }
        BottomFade(Modifier.align(Alignment.BottomStart))
    }
}

/** Title, year · Movie/Series, genres, overview; rises in for each item. */
@Composable
private fun InfoColumn(it: Item, modifier: Modifier) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(500, easing = Ease)) }
    Column(modifier.width(420.px).graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 10.spx }) {
        T(it.title, 36f, weight = 700, lineHeight = 1.15f, maxLines = 2, modifier = Modifier.padding(bottom = 14.px))
        T(listOf(it.year, if (it.type == "tv") "Series" else "Movie").filter { s -> s.isNotEmpty() }.joinToString(" · "), 22f, color = Ink60, modifier = Modifier.padding(bottom = 12.px))
        if (it.genres.isNotEmpty()) T(it.genres.joinToString(" / "), 20f, weight = 500, modifier = Modifier.padding(bottom = 12.px))
        T(it.overview, 22f, color = Ink80, lineHeight = 1.45f, maxLines = 4)
    }
}
