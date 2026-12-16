package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.launch

fun runtimeText(min: Int): String = when {
    min <= 0 -> ""
    min >= 60 -> ("${min / 60}h " + (if (min % 60 != 0) "${min % 60}m" else "")).trim()
    else -> "${min}m"
}

private val PAGES = listOf("Overview", "Cast & details", "More like this")

/**
 * Details, Overview page. Opens with the card expanding into this backdrop (the fly, see Nav). Content stays hidden
 * during the expand, then rises in staggered; on Back it sinks out in reverse while the image shrinks back.
 */
@Composable
fun DetailsScreen(nav: Nav, entry: Entry, seed: Item) {
    val type = seed.type
    var d by remember { mutableStateOf(Tmdb.peekDetails(type, seed.id)) }
    var error by remember { mutableStateOf(false) }
    var btn by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val tv = type == "tv"
    val phase = entry.phase

    val load: () -> Unit = {
        error = false
        scope.launch {
            try {
                val x = Tmdb.details(type, seed.id)
                // decode the logo before showing, so the overview never shifts when it appears
                img(x.logo)?.let { u -> runCatching { Images.logo(u) } }
                d = x
            } catch (e: Exception) { error = true }
        }
    }
    LaunchedEffect(Unit) { if (d == null) load() }

    val saved = Library.saved.any { it.type == type && it.id == seed.id }
    val nBtns = (if (tv) 2 else 1) + 1

    nav.handler(entry.uid) { k ->
        val dd = d
        if (dd == null) {
            if (k == Key.Back) nav.pop()
            if (k == Key.Ok && error) load()
            return@handler true
        }
        when (k) {
            Key.Back -> nav.pop()
            Key.Up -> if (btn > 0) btn--
            Key.Down -> if (btn < nBtns - 1) btn++ // deeper pages arrive in milestone 2
            Key.Ok -> {
                if (btn == nBtns - 1) Library.toggleSaved(dd.item)
                // Play (sources) and Episodes arrive in milestone 2
            }
            else -> {}
        }
        true
    }

    // Screen background: fades from transparent to black under the expanding image, and back on close.
    val black = remember { Animatable(if (phase == Phase.Opening) 0f else 1f) }
    val shade = remember { Animatable(if (phase == Phase.Open) 1f else 0f) }
    val clock = remember { Animatable(0f) } // ms since the content started rising (open) or sinking (closing)
    LaunchedEffect(phase) {
        when (phase) {
            Phase.Opening -> black.animateTo(1f, tween(460, easing = CssEase))
            Phase.Open -> {
                black.snapTo(1f); shade.snapTo(1f)
                clock.snapTo(0f); clock.animateTo(400f, tween(400, easing = LinearEasing))
            }
            Phase.Closing -> {
                clock.snapTo(0f)
                launch { black.animateTo(0f, tween(160, easing = CssEase)) }
                launch { shade.animateTo(0f, tween(300, easing = CssEase)) }
                clock.animateTo(400f, tween(400, easing = LinearEasing))
            }
        }
    }
    // Per element: rise in (open) or sink out (closing). n = 1-based child index, as CSS nth-child.
    fun Modifier.stagger(openDelay: Int, closeDelay: Int): Modifier = graphicsLayer {
        val p = when (phase) {
            Phase.Opening -> 0f
            Phase.Open -> Ease.transform(((clock.value - openDelay) / 180f).coerceIn(0f, 1f))
            Phase.Closing -> 1f - CssEase.transform(((clock.value - closeDelay) / 200f).coerceIn(0f, 1f))
        }
        alpha = p
        translationY = (1f - p) * 14.spx
    }
    fun Modifier.child(n: Int) = stagger((n - 1) * 25, (6 - n).coerceAtLeast(0) * 25)

    val x = d?.item ?: seed
    val dd = d
    val meta: List<String> = if (dd != null) {
        if (tv) listOf(
            dd.item.year + (if (dd.lastYear.isNotEmpty() && dd.lastYear != dd.item.year) " to " + dd.lastYear else ""),
            dd.seasonCount.toString() + if (dd.seasonCount == 1) " season" else " seasons",
            dd.cert,
        ).filter { it.isNotEmpty() } else listOf(dd.item.year, runtimeText(dd.runtime), dd.cert).filter { it.isNotEmpty() }
    } else listOf(x.year).filter { it.isNotEmpty() }
    val genres = x.genres.joinToString(" / ")

    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(black.value)) }) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (phase == Phase.Open) 1f else 0f }) {
            Crossfade(img(x.backdrop ?: x.poster), Modifier.fillMaxSize(), instant = true, onReady = { entry.bgReady = true })
        }
        Box(Modifier.fillMaxSize().detailsShade { shade.value })

        Column(Modifier.padding(start = 96.px, top = 40.px)) {
            var n = 0
            if (dd != null) {
                n++
                val logoUrl = img(dd.logo)
                val lb = rememberLogo(logoUrl)
                if (logoUrl != null && lb != null) {
                    val (w, h) = logoSize(lb, 440f, if (tv) 150f else 170f)
                    Box(Modifier.child(n).padding(top = (if (tv) 72 else 96).px, bottom = (if (tv) 24 else 36).px).size(w.px, h.px)) {
                        LateLogo(logoUrl, show = phase == Phase.Open, instant = false, maxW = 440f, maxH = if (tv) 150f else 170f, shadowAlpha = .5f)
                    }
                } else if (logoUrl == null) {
                    T(
                        x.title, if (tv) 64f else 76f, weight = 700, lineHeight = 1.05f,
                        modifier = Modifier.child(n).padding(top = (if (tv) 80 else 110).px, bottom = (if (tv) 24 else 36).px).widthIn(max = 820.px),
                    )
                }
            }
            n++
            Row(Modifier.child(n).padding(bottom = 14.px), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.px)) {
                T(meta.joinToString(" · "), 26f, color = Ink80)
                if (saved) Row(verticalAlignment = Alignment.CenterVertically) {
                    T("·", 20f, color = Ink45)
                    Spacer(Modifier.width(12.px))
                    T("In Library", 20f, color = Ink60, letterSpacingEm = .02f)
                }
            }
            n++
            if (genres.isNotEmpty()) T(genres, 22f, weight = 500, letterSpacingEm = .01f, modifier = Modifier.child(n).padding(bottom = (if (tv) 18 else 26).px))
            else Spacer(Modifier.height((if (tv) 18 else 26).px))
            if (dd != null && dd.tagline.isNotEmpty() && !tv) {
                n++
                T(dd.tagline, 32f, weight = 400, lineHeight = 1.3f, modifier = Modifier.child(n).padding(bottom = 14.px).widthIn(max = 860.px))
            }
            n++
            T(
                x.overview, if (tv) 24f else 26f, color = Ink80, lineHeight = 1.5f, maxLines = 4,
                modifier = Modifier.child(n).padding(bottom = (if (tv) 30 else 40).px).widthIn(max = 860.px),
            )
            n++
            Column(Modifier.child(n), verticalArrangement = Arrangement.spacedBy(6.px)) {
                val labels = buildList {
                    add("Play") // "Resume Sx Ey" once watch progress is tracked
                    if (tv) add("Episodes")
                    add(if (saved) "In Library" else "Save")
                }
                labels.forEachIndexed { i, label -> TextButton(label, on = i == btn, tv = tv) }
            }
        }

        // Page bar
        Row(
            Modifier.align(Alignment.BottomStart).padding(start = 96.px, bottom = 54.px).stagger(110, 0),
            horizontalArrangement = Arrangement.spacedBy(22.px),
        ) {
            PAGES.forEachIndexed { i, p ->
                if (i > 0) T("·", 20f, color = Ink45)
                T(p, 20f, color = if (i == 0) Ink else Ink45)
            }
        }
    }
}

/** Details text button: no fill, no box; the focused one turns white and grows slightly. */
@Composable
private fun TextButton(label: String, on: Boolean, tv: Boolean) {
    val color by animateColorAsState(if (on) Color.White else Ink45, tween(250, easing = CssEase), label = "c")
    val scale by animateFloatAsState(if (on) 1.07f else 1f, tween(300, easing = Ease), label = "s")
    Box(Modifier.height((if (tv) 64 else 68).px), contentAlignment = Alignment.CenterStart) {
        T(
            label, if (tv) 44f else 46f, weight = if (on) 400 else 300, colorProducer = { color },
            modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) },
        )
    }
}
