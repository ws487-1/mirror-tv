package im.wills.mirror.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import im.wills.mirror.data.Person
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import kotlin.math.abs

/**
 * Person: blurred backdrop of their best known title, large portrait, info, and one mixed row of movies and series
 * sorted by popularity (talk, news, reality and "Self" appearances removed).
 */
@Composable
fun PersonScreen(nav: Nav, entry: Entry, id: Int, face: String?) {
    // fetched ahead when the cast photo was focused: the page is complete from its first frame
    var p by remember { mutableStateOf(Tmdb.peekPerson(id)) }
    // fetched late: the page fades in rather than popping
    val pageA = remember { androidx.compose.animation.core.Animatable(if (p != null) 1f else 0f) }
    LaunchedEffect(p != null) { if (p != null) pageA.animateTo(1f, androidx.compose.animation.core.tween(300, easing = CssEase)) }
    var error by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var col by remember { mutableIntStateOf(0) }
    val rects = remember { HashMap<Int, Rect>() }
    val scope = rememberCoroutineScope()
    val load: () -> Unit = { error = false; scope.launch {
        try {
            val first = p ?: Tmdb.person(id)
            p = first
            // explicit-title check after the page is up; focus stays on the same title
            val fine = Tmdb.refinePerson(first)
            if (fine.credits.size != first.credits.size || fine.knownFor.size != first.knownFor.size) {
                val focused = first.credits.getOrNull(col)?.key
                p = fine
                col = fine.credits.indexOfFirst { it.key == focused }.takeIf { it >= 0 } ?: col.coerceAtMost(maxOf(0, fine.credits.size - 1))
            }
        } catch (e: Exception) { if (p == null) { error = true; failed = true } }
    } }
    LaunchedEffect(Unit) { load() }

    val items = p?.credits ?: emptyList()
    val c = col.coerceIn(0, maxOf(0, items.size - 1))
    // a poster focused for a moment: fetch its Details page ahead, so opening it is smooth
    LaunchedEffect(items.getOrNull(c)?.key) { val it = items.getOrNull(c) ?: return@LaunchedEffect; delay(150); Images.prefetch(it) }

    fun snapOf(it: im.wills.mirror.data.Item) = rects[c]?.let { r -> CardSnap(r.scaled(1.06f), poster = img(it.poster), posterW = 172f, posterH = 258f, posterTop = true) }
    entry.quick = { items.getOrNull(c)?.let { it -> rects[c]?.let { r -> QuickTarget(it, r.scaled(1.06f), snapOf(it), card = false) } } }
    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { nav.pop(); return@handler true }
        if (p == null) { if (k == Key.Ok && failed) Offline.retry(load); return@handler true }
        when (k) {
            Key.Left -> if (c > 0) col = c - 1 else nav.side.show()
            Key.Right -> col = minOf(items.size - 1, c + 1)
            Key.Ok -> items.getOrNull(c)?.let { nav.open(it, snapOf(it), card = false) }
            else -> {}
        }
        true
    }

    // the portrait is hidden while the cast photo travels to it
    val morphing = nav.morph?.let { it.face != null && it.face == face } == true
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val person = p
        if (person == null) {
            Box(Modifier.offset(96.px, 84.px).size(440.px, 620.px).clip(RoundedCornerShape(4.px)).background(Color(0xFF111111)).graphicsLayer { alpha = if (morphing) 0f else 1f })
            if (failed) Loading(error, load) else Spinner(true, Modifier.offset((96f + 220f - SPINNER / 2 + 660f).px, (Canvas.H / 2 - SPINNER / 2).px))
            return@Box
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = pageA.value }) { BlurBackdrop(img(person.backdrop)) }
        val here by nav.focusOn(entry)
        Box(Modifier.fillMaxSize().sidePage(nav)) {
        Row(Modifier.offset(96.px, 84.px)) {
            Box(Modifier.size(440.px, 620.px).graphicsLayer { alpha = if (morphing) 0f else 1f }.clip(RoundedCornerShape(4.px)).background(Color(0xFF111111))) {
                // the photo the cast list showed, so the morph lands on the very same picture
                val u = face?.let { nav.faceUrls[it] } ?: img(person.profile)
                if (u != null) AsyncImage(model = Images.posterRequest(u, 440.spx.toInt(), 620.spx.toInt()), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else PersonFigure()
            }
            Column(Modifier.padding(start = 64.px, top = 6.px).widthIn(max = 1220.px).graphicsLayer { alpha = pageA.value }) {
                val years = listOf(person.born.take(4), person.died.take(4)).filter { it.isNotEmpty() }.joinToString(" to ")
                T(listOf(person.department, years, person.place).filter { it.isNotEmpty() }.joinToString(" · "), 24f, weight = 400, color = Ink60, letterSpacingEm = .02f)
                T(person.name, 88f, weight = 700, lineHeight = 1.05f, modifier = Modifier.padding(top = 10.px, bottom = 24.px))
                T(person.bio.ifEmpty { "No biography available." }, 26f, color = Ink80, lineHeight = 1.45f, maxLines = 7, modifier = Modifier.widthIn(max = 1180.px))
                if (person.knownFor.isNotEmpty()) T("Known for " + person.knownFor.take(3).joinToString(", ") { it.title }, 26f, color = Ink60, modifier = Modifier.padding(top = 22.px))
            }
        }
        if (items.isNotEmpty()) {
            Rail(
                count = items.size, step = P_STEP, focus = c, per = 9, width = 1728f, height = 258f, pad = 22f,
                modifier = Modifier.offset((96 - 22).px, (760 - 22).px).graphicsLayer { alpha = pageA.value },
            ) { i ->
                Box(Modifier.trackRect { rects[i] = it }) { Poster(items[i], 172f, 258f, lit = here && i == c, near = abs(i - c) <= 12, topCrop = true, litScale = 1.06f) }
            }
            PageArrow(48f, 760f + 129f, left = true, on = c >= 9)
            PageArrow(1872f, 760f + 129f, left = false, on = (c / 9 + 1) * 9 < items.size)
        }
        }
    }
}

/** Nine posters of 172 fill the 1728 between the margins exactly. */
private const val P_STEP = 172f + (1728f - 9 * 172f) / 8
