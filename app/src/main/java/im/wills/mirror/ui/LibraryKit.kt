package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlin.math.abs
import im.wills.mirror.data.Item

/**
 * Library's page, in parts, for every page built like it (Search, the Home extension's "For you", genre pages):
 * the focused title's logo or name, info line, rating chips and story beside the art top right, and the 8 x 2 poster
 * grid that pages sideways.
 */
@Composable
fun LibFocusInfo(item: Item, logos: Boolean, entryArt: ArtState, hideLogo: Boolean = false, infoX: Float = L_INFO_X) {
    ArtCard(item, L_ART, entryArt, hideLogo = hideLogo, radius = 6f, showLogo = false, res = "w780")
    FocusInfo(item, logos, infoX, L_EDGE, L_ART.x - L_GAP - infoX)
}

/**
 * The focused title beside its art: logo or name, info line and rating chips, story. Every page uses this one, so it loads
 * in the same way everywhere: a quick fade from one title to the next (none while you scroll fast), and anything that
 * arrives late (runtime, ratings, logo) fades in where it belongs.
 * [text]: the story's size, [lines] its most lines.
 */
@Composable
fun FocusInfo(item: Item, logos: Boolean, x: Float, y: Float, w: Float, logoW: Float = 520f, logoH: Float = L_LOGO_H, text: Float = 22f, lines: Int = 4, logoAt: Alignment = Alignment.BottomStart, titleSize: Float = text * 20 / 11) {
    androidx.compose.animation.Crossfade(item, Modifier.offset(x.px, y.px).width(w.px), tween(infoFade(item.key), easing = CssEase), label = "info") {
        FocusInfoOf(it, logos, w, logoW, logoH, text, lines, logoAt, titleSize)
    }
}
internal const val INFO_MS = 140

/** How long a title's info takes to fade in over the last one's: nothing while focus moves fast (steps under 250 ms apart). */
@Composable
internal fun infoFade(key: String): Int {
    val pace = remember { object { var key = ""; var last = 0L; var ms = INFO_MS } }
    if (pace.key != key) {
        val now = Images.clock()
        pace.ms = if (now - pace.last < 250) 0 else INFO_MS
        pace.key = key; pace.last = now
    }
    return pace.ms
}

@Composable
private fun FocusInfoOf(item: Item, logos: Boolean, w: Float, logoW: Float, logoH: Float, text: Float, lines: Int, logoAt: Alignment, titleSize: Float) {
    var info by remember(item.key) { mutableStateOf(Tmdb.peekInfo(item)) }
    LaunchedEffect(item.key) {
        if (!item.isPerson && info == null) info = runCatching { Tmdb.info(item) }.getOrNull()
    }
    val known = remember(item.key) { !logos || item.isPerson || Tmdb.logoKnown(item) }
    var logoPath by remember(item.key) { mutableStateOf(Tmdb.cachedLogo(item)) }
    var logoDone by remember(item.key) { mutableStateOf(Tmdb.logoKnown(item) || item.isPerson) }
    LaunchedEffect(item.key, logos) {
        if (logos && !logoDone) { logoPath = runCatching { Tmdb.logo(item.type, item.id) }.getOrNull(); logoDone = true }
    }
    Column(Modifier.width(w.px)) {
        Box(Modifier.height(logoH.px).width(w.px), contentAlignment = logoAt) {
            val lp = logoPath
            if (logos && lp != null) LateLogo(img(lp), show = true, instant = true, maxW = logoW, maxH = logoH, shadowAlpha = 0f)
            else if (!logos || logoDone) FadeLate(late = !known) { T(item.title, titleSize, weight = 400, color = Color.White, lineHeight = 1.05f, maxLines = 2, ellipsis = true) }
        }
        androidx.compose.animation.Crossfade(info, Modifier.padding(top = 14.px), tween(INFO_MS, easing = CssEase), label = "line") { inf ->
            Row(Modifier.height(34.px), verticalAlignment = Alignment.CenterVertically) {
                val parts = if (item.isPerson) listOf("Person")
                    else inf?.parts?.let { p -> if (item.type == "tv" && p.size < 3) p.take(1) + "Series" + p.drop(1) else p }
                    ?: listOfNotNull(item.year.ifEmpty { null }, if (item.type == "tv") "Series" else "Film")
                T(parts.joinToString(" · "), text, weight = 400, color = Ink80, maxLines = 1)
                inf?.ratings?.let { RatingChips(it, 17f, lead = 16f) }
            }
        }
        if (item.overview.isNotBlank()) T(item.overview, text, color = Ink80, lineHeight = 1.5f, maxLines = lines, ellipsis = true, modifier = Modifier.padding(top = 10.px))
    }
}

/** Fades in what arrives [late]; what's there from the start comes with the page around it. */
@Composable
private fun FadeLate(late: Boolean, content: @Composable () -> Unit) {
    val a = remember { androidx.compose.animation.core.Animatable(if (late) 0f else 1f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(120, easing = CssEase)) }
    Box(Modifier.graphicsLayer { alpha = a.value }) { content() }
}

/** The 8 x 2 grid, paged sideways; [more]: TMDB has more to load past what's here (the right chevron stays). */
@Composable
fun LibGrid(items: List<Item>, fi: Int, lit: Boolean, more: Boolean = false, onRect: ((Int, Rect) -> Unit)? = null) {
    val page = fi / L_PER
    val pageX by animateFloatAsState(-page * L_PAGE_W, tween(RAIL_MS + 120, easing = RailEase), label = "lp")
    Box(Modifier.offset(0.px, (L_TOP - 24).px).size(1920.px, (2 * L_H + L_GAP + 48).px).graphicsLayer { clip = true }) {
        Box(Modifier.offset(L_EDGE.px, 24.px).stands().graphicsLayer { translationX = pageX.spx }) {
            for (pg in (page - 1)..(page + 1)) {
                if (pg < 0) continue
                for (j in 0 until L_PER) {
                    val n = pg * L_PER + j
                    val it = items.getOrNull(n) ?: break
                    val x = pg * L_PAGE_W + (j % L_COLS) * (L_W + L_GAP)
                    val y = (j / L_COLS) * (L_H + L_GAP)
                    key(it.key) {
                        Box(Modifier.offset(x.px, y.px).let { m -> if (onRect != null) m.trackRect { r -> onRect(n, r) } else m }) {
                            Poster(it, L_W, L_H, lit = lit && n == fi, near = abs(pg - page) <= 1, litScale = 1.05f)
                        }
                    }
                }
            }
        }
    }
    val midY = L_TOP + L_H + L_GAP / 2
    PageArrow(L_EDGE / 2, midY, left = true, on = page > 0 && !sideIcons())
    PageArrow(1920f - L_EDGE / 2, midY, left = false, on = (page + 1) * L_PER < items.size || more)
}

/** Where poster [fi] of the grid is on screen while it has focus. */
internal fun libRect(fi: Int): Rect = (fi % L_PER).let { j -> Rect(L_EDGE + (j % L_COLS) * (L_W + L_GAP), L_TOP + (j / L_COLS) * (L_H + L_GAP), L_W, L_H).scaled(1.05f) }

/** Library's grid keys: returns the new focus index, or null when the key leaves the grid (Up from the top row, Left from the first column of page 1). */
fun libGridKey(k: Key, fi: Int, size: Int, onEnd: () -> Unit = {}): Int? {
    val page = fi / L_PER
    val inPage = fi % L_PER
    val r = inPage / L_COLS
    val c = inPage % L_COLS
    return when (k) {
        Key.Left -> if (c > 0) fi - 1 else if (page > 0) (fi - L_PER + L_COLS - 1).coerceAtMost(size - 1) else null
        Key.Right -> if (c < L_COLS - 1 && fi + 1 < size) fi + 1
            else if ((page + 1) * L_PER < size) minOf(size - 1, (page + 1) * L_PER + r * L_COLS) else { onEnd(); fi }
        Key.Up -> if (r > 0) fi - L_COLS else null
        Key.Down -> if (r == 0 && fi + L_COLS < size) fi + L_COLS else fi
        else -> fi
    }
}
