package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val POSTER_STEP = 156f
private const val FEATURED = 6 // the card cycles through this many items while the menu has focus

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
private val homeBgFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply {
        setToSaturation(1.15f)
        timesAssign(ColorMatrix(floatArrayOf(.34f, 0f, 0f, 0f, 0f, 0f, .34f, 0f, 0f, 0f, 0f, 0f, .34f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
    }
)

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
    val ctx = LocalContext.current

    val load: () -> Unit = {
        error = false
        scope.launch {
            try { items = Tmdb.home() } catch (e: Exception) { error = true }
        }
    }
    LaunchedEffect(Unit) { if (items == null) load() }

    val list = items
    val featN = if (list != null) minOf(FEATURED, list.size) else 1
    val shown: Item? = list?.let { if (inRail) it.getOrNull(col) else it.getOrNull(feat % featN) }

    // Keep the neighbours of the focused item warm (backdrops + logos).
    LaunchedEffect(list, if (inRail) col else feat) {
        if (list == null) return@LaunchedEffect
        val c = if (inRail) col else feat % featN
        for (d in intArrayOf(0, 1, -1, 2, -2, 3)) list.getOrNull(c + d)?.let { Images.warm(it) }
    }

    // Slowly cycle the featured artwork while the menu has focus.
    LaunchedEffect(inRail, sel, list != null) {
        if (inRail || list == null) return@LaunchedEffect
        while (true) { delay(14_000); feat++ }
    }

    nav.cardSnap = {
        val lg = art.logo
        val txt = art.text
        if (lg != null) {
            val (w, h) = logoSize(lg, ART_LOGO_W, ART_LOGO_H)
            val r = CARD_RECT
            CardSnap(r, lg, Rect(ART_LOGO_LEFT / r.w, (r.h - ART_LOGO_BOTTOM - h) / r.h, w / r.w, h / r.h))
        } else CardSnap(CARD_RECT, text = txt)
    }

    nav.handler(entry.uid) { k ->
        val l = items
        if (l == null) { if (k == Key.Ok) load(); return@handler k != Key.Back }
        val n = minOf(FEATURED, l.size)
        if (!inRail) {
            when (k) {
                Key.Up -> sel = (sel - 1).coerceIn(0, MENU.size - 1)
                Key.Down -> sel = (sel + 1).coerceIn(0, MENU.size - 1)
                // Left or Right from a menu button moves focus to the poster whose backdrop is featured.
                Key.Left, Key.Right -> { col = (feat % n).coerceIn(0, l.size - 1); inRail = true }
                Key.Ok -> when (MENU[sel].id) {
                    "home" -> { col = (feat % n).coerceIn(0, l.size - 1); inRail = true }
                    "settings" -> nav.push(Screen.Settings)
                    else -> {} // Explore, Search and Library arrive in milestone 2
                }
                Key.Back -> return@handler false // Back on Home leaves the app
            }
        } else {
            when (k) {
                Key.Up, Key.Back -> { feat = col % n; inRail = false }
                Key.Left -> if (col == 0) { feat = 0; inRail = false } else col--
                Key.Right -> col = (col + 1).coerceIn(0, l.size - 1)
                Key.Ok -> nav.open(l[col], nav.cardSnap?.invoke())
                Key.Down -> {}
            }
        }
        true
    }

    if (list == null || shown == null) {
        Box(Modifier.fillMaxSize().background(Color.Black)) { Loading(error, load) }
        return
    }

    Box(Modifier.fillMaxSize()) {
        // Blurred, darkened backdrop of the featured title.
        val blur = ((48f - .5f) / .57735f).spx
        Box(Modifier.fillMaxSize().graphicsLayer { renderEffect = BlurEffect(blur, blur, TileMode.Decal); scaleX = 1.15f; scaleY = 1.15f }) {
            Crossfade(img(shown.backdrop), Modifier.fillMaxSize(), colorFilter = homeBgFilter)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(.25f), 1f to Color.Black.copy(.55f))))

        ArtCard(shown, CARD_RECT, art, hideLogo = nav.cardLogoHeld)

        // Clock and menu.
        Box(Modifier.offset(1424.px, 72.px).size(420.px, 680.px)) {
            Clock()
            Column(Modifier.offset(y = 232.px), verticalArrangement = Arrangement.spacedBy(8.px)) {
                MENU.forEachIndexed { i, m ->
                    val on = i == sel && !inRail
                    val cur = i == sel && inRail
                    val color by animateColorAsState(if (on) Color.White else if (cur) Ink80 else Ink45, tween(250, easing = CssEase), label = "c")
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

        // The trending row.
        Column(Modifier.offset(96.px, 772.px).width(1728.px).height(292.px)) {
            Row(Modifier.fillMaxWidth().height(36.px).padding(end = 8.px)) {
                T("Trending this week · Movies & series", 24f, weight = 400, color = Ink)
            }
            val shift = if (inRail) maxOf(0, col - 4) else 0
            val tx by animateFloatAsState(-shift * POSTER_STEP, tween(420, easing = SpringEase), label = "tx")
            val scrolled = shift > 0
            Box(
                Modifier.padding(top = 22.px).offset(x = (-12).px, y = (-12).px).width(1752.px).height(222.px)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; clip = true }
                    .drawWithContent {
                        drawContent()
                        val stops = if (scrolled) arrayOf(0f to Color.Transparent, .06f to Color.Black, .94f to Color.Black, 1f to Color.Transparent)
                        else arrayOf(0f to Color.Black, .94f to Color.Black, 1f to Color.Transparent)
                        drawRect(Brush.horizontalGradient(*stops), blendMode = BlendMode.DstIn)
                    }
            ) {
                Box(Modifier.offset(12.px, 12.px).graphicsLayer { translationX = tx.spx }) {
                    list.forEachIndexed { ci, it ->
                        val lit = it === shown
                        Box(Modifier.offset(x = (ci * POSTER_STEP).px).zIndex(if (lit) 2f else 0f)) {
                            Poster(it, 132f, 198f, lit = lit, near = kotlin.math.abs(ci - (if (inRail) col else 0)) <= 14, litScale = 1.04f, dim = .9f)
                        }
                    }
                }
            }
        }

        // .home::after: dark fade along the bottom edge.
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(170.px).background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(.92f))))
    }
}

// Poster images only load near the focus. Once seen they stay loaded, but only the most recent KEEP are remembered.
private const val KEEP = 90
private val seen = LinkedHashSet<String>()
private fun keepPoster(url: String) {
    seen.remove(url); seen.add(url)
    while (seen.size > KEEP) seen.remove(seen.first())
}

/** A poster. Dimmed unless lit; the lit one grows a little and brightens. No outline unless the setting is on. */
@Composable
fun Poster(it: Item, w: Float, h: Float, lit: Boolean, near: Boolean, litScale: Float = 1.08f, dim: Float = .5f) {
    val url = img(it.poster)
    if (near && url != null) keepPoster(url)
    val load = url != null && (near || seen.contains(url))
    var bad by remember(url) { mutableStateOf(false) }
    val scale by animateFloatAsState(if (lit) litScale else 1f, tween(420, easing = SpringEase), label = "ps")
    val bright by animateFloatAsState(if (lit) 1.06f else dim, tween(300, easing = CssEase), label = "pb")
    val outline = Library.outline.value && lit
    val ctx = LocalContext.current
    Box(
        Modifier.size(w.px, h.px)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .then(if (outline) Modifier.drawBehind {
                val o = 4.spx + 1.5f.spx
                drawRoundRect(Color.White.copy(.92f), topLeft = androidx.compose.ui.geometry.Offset(-o, -o),
                    size = androidx.compose.ui.geometry.Size(size.width + 2 * o, size.height + 2 * o),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.spx + o),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(3.spx))
            } else Modifier)
            .clip(RoundedCornerShape(4.px))
            .background(Color(0xFF111111).let { c -> Color(c.red * bright, c.green * bright, c.blue * bright) })
    ) {
        if (load && !bad) {
            AsyncImage(
                model = Images.posterRequest(url!!, w.spx.toInt(), h.spx.toInt()),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(bright, 0f, 0f, 0f, 0f, 0f, bright, 0f, 0f, 0f, 0f, 0f, bright, 0f, 0f, 0f, 0f, 0f, 1f, 0f))),
                onError = { bad = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (url == null || bad) {
            Box(Modifier.fillMaxSize().padding(10.px), contentAlignment = Alignment.BottomStart) {
                T(it.title, 15f, weight = 400, color = Ink60, lineHeight = 1.25f)
            }
        }
    }
}
