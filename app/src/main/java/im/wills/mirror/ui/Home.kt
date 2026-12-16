package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.Item
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val POSTER_W = 132f
private const val POSTER_STEP = POSTER_W + 26.4f // round 2: gaps 10% wider (24 -> 26.4)

private class MenuEntry(val id: String, val label: String)

private val MENU = listOf(
    MenuEntry("home", "Home"),
    MenuEntry("explore", "Explore"),
    MenuEntry("search", "Search"),
    MenuEntry("saved", "Library"),
    MenuEntry("settings", "Settings"),
)

val CARD_RECT = Rect(96f, 72f, 1296f, 680f)

/** filter: blur(48px) brightness(.34) saturate(1.15) */
val blurBgFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply {
        setToSaturation(1.15f)
        timesAssign(ColorMatrix(floatArrayOf(.34f, 0f, 0f, 0f, 0f, 0f, .34f, 0f, 0f, 0f, 0f, 0f, .34f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    }
)

/** .bg-blur + .bg-shade: the blurred, darkened backdrop behind Home-like screens. */
@Composable
fun BlurBackdrop(url: String?, heavyShade: Boolean = false, shade: Boolean = true) {
    val blur = ((48f - .5f) / .57735f).spx
    Box(Modifier.fillMaxSize().graphicsLayer { renderEffect = BlurEffect(blur, blur, TileMode.Decal); scaleX = 1.15f; scaleY = 1.15f }) {
        Crossfade(url, Modifier.fillMaxSize(), colorFilter = blurBgFilter)
    }
    if (shade) Box(
        Modifier.fillMaxSize().background(
            if (heavyShade) Brush.verticalGradient(0f to Color.Black.copy(.38f), 1f to Color.Black.copy(.38f))
            else Brush.verticalGradient(0f to Color.Black.copy(.25f), 1f to Color.Black.copy(.55f))
        )
    )
}

/** .home::after: dark fade along the bottom edge. */
@Composable
fun BottomFade(modifier: Modifier) {
    Box(modifier.fillMaxWidth().height(170.px).background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(.92f))))
}

/** Home: clock and menu on the right, the featured artwork card on the left, the trending row underneath. */
@Composable
fun HomeScreen(nav: Nav, entry: Entry) {
    var items by remember { mutableStateOf(Tmdb.peekHome()) }
    var error by remember { mutableStateOf(false) }
    var sel by remember { mutableIntStateOf(0) }
    var inRail by remember { mutableStateOf(false) }
    var col by remember { mutableIntStateOf(0) }
    var feat by remember { mutableIntStateOf(0) }
    val art = remember { ArtState() }
    val scope = rememberCoroutineScope()
    val greet = Greeting.phase.value

    val load: () -> Unit = {
        error = false
        scope.launch {
            try { items = Tmdb.home() } catch (e: Exception) { error = true }
        }
    }
    LaunchedEffect(Unit) { if (items == null) load() }

    val list = items
    val n = list?.size?.coerceAtLeast(1) ?: 1
    // Round 2: the featured artwork cycles through every title in the row.
    val cur = if (inRail) col else feat % n
    val shown: Item? = list?.getOrNull(cur)

    // Keep the neighbours of the focused item warm (backdrops + logos).
    LaunchedEffect(list, cur) {
        if (list == null) return@LaunchedEffect
        for (d in intArrayOf(0, 1, -1, 2, -2, 3)) list.getOrNull(cur + d)?.let { Images.warm(it) }
    }

    // Slowly cycle the featured artwork while the menu has focus, once the greeting is done.
    LaunchedEffect(inRail, sel, list != null, greet) {
        if (inRail || list == null || greet != GreetPhase.Done) return@LaunchedEffect
        while (true) { delay(14_000); feat = (feat + 1) % n }
    }

    entry.cardSnap = { art.snap(CARD_RECT) }

    nav.handler(entry.uid) { k ->
        val l = items
        if (l == null) { if (k == Key.Ok) load(); return@handler k != Key.Back }
        if (!inRail) {
            when (k) {
                Key.Up -> sel = (sel - 1).coerceIn(0, MENU.size - 1)
                // Down from the last button enters the row at its first poster.
                Key.Down -> if (sel == MENU.size - 1) { col = 0; inRail = true } else sel++
                // Left or Right from a menu button moves focus to the poster whose backdrop is featured.
                Key.Left, Key.Right -> { col = (feat % n).coerceIn(0, l.size - 1); inRail = true }
                Key.Ok -> when (MENU[sel].id) {
                    "home" -> { col = (feat % n).coerceIn(0, l.size - 1); inRail = true }
                    "explore" -> nav.push(Screen.Browse("explore"))
                    "search" -> nav.push(Screen.Search)
                    "saved" -> nav.push(Screen.Browse("saved"))
                    "settings" -> nav.push(Screen.Settings)
                }
                Key.Back -> return@handler false // Back on Home leaves the app
            }
        } else {
            when (k) {
                // the featured title becomes the one you were on, so the row stays where it is
                Key.Up, Key.Back -> { feat = col; inRail = false }
                Key.Left -> if (col == 0) { feat = 0; inRail = false } else col--
                Key.Right -> col = (col + 1).coerceIn(0, l.size - 1)
                Key.Ok -> nav.open(l[col], art.snap(CARD_RECT))
                Key.Down -> {}
            }
        }
        true
    }

    if (list == null || shown == null) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { if (greet == GreetPhase.Done) Loading(error, load) }
        return
    }

    // Home's elements stay hidden under the greeting and fade in once its text has gone.
    val reveal by animateFloatAsState(if (greet == GreetPhase.Hold) 0f else 1f, tween(if (greet == GreetPhase.Hold) 0 else 380, easing = CssEase), label = "reveal")
    val content = Modifier.graphicsLayer { alpha = reveal }

    Box(Modifier.fillMaxSize()) {
        BlurBackdrop(img(shown.backdrop))

        Box(content) { ArtCard(shown, CARD_RECT, art, hideLogo = nav.logoHeld(entry)) }

        // Clock and menu.
        Box(content.offset(1424.px, 72.px).size(420.px, 680.px)) {
            Clock()
            Column(Modifier.offset(y = 232.px), verticalArrangement = Arrangement.spacedBy(8.px)) {
                MENU.forEachIndexed { i, m ->
                    val on = i == sel && !inRail
                    val curM = i == sel && inRail
                    val color by animateColorAsState(if (on) Color.White else if (curM) Ink80 else Ink45, tween(250, easing = CssEase), label = "c")
                    val scale by animateFloatAsState(if (on) 1.07f else 1f, tween(300, easing = Ease), label = "s")
                    Box(Modifier.height(76.px), contentAlignment = Alignment.CenterStart) {
                        T(
                            m.label, 38f, weight = if (on) 400 else 300, colorProducer = { color },
                            modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) },
                        )
                    }
                }
            }
        }

        // The trending row. It follows the featured title too, so leaving the row never jerks it back.
        Box(content.offset(96.px, 772.px)) {
            T("Trending this week · Movies & series", 24f, weight = 400, color = Ink, modifier = Modifier.height(36.px))
            Rail(
                count = list.size, step = POSTER_STEP, shift = maxOf(0, cur - 4), width = 1728f, height = 198f,
                modifier = Modifier.offset((-12).px, (36 + 22 - 12).px),
                window = (cur - 16)..(cur + 16),
            ) { ci ->
                val it = list[ci]
                Poster(it, POSTER_W, 198f, lit = it === shown, near = abs(ci - cur) <= 14, litScale = 1.04f, outlined = inRail)
            }
        }

        BottomFade(content.align(Alignment.BottomStart))
    }
}
