package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.img

/**
 * A horizontal rail. Items sit [step] apart; the rail slides by whole steps with a quick ease (no bounce).
 * The soft edge fades only show while the rail is moving (round 2).
 * pad: the rail box extends this far around the items so grown items aren't clipped.
 */
@Composable
fun Rail(
    count: Int,
    step: Float,
    shift: Int,
    width: Float,
    height: Float,
    modifier: Modifier = Modifier,
    pad: Float = 12f,
    fadeRight: Float = .94f,
    fadeLeft: Float = .06f,
    window: IntRange = 0 until count,
    item: @Composable (Int) -> Unit,
) {
    val tx = remember { Animatable(-shift * step) }
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(shift) {
        // From rest: the quick ease in and out. Already moving (a held key): carry on without easing in again,
        // so a run of steps is one continuous glide instead of a stutter of restarts.
        val running = moving
        moving = true
        tx.animateTo(-shift * step, if (running) tween(180, easing = RailGlide) else tween(RAIL_MS, easing = RailEase))
        moving = false
    }
    val edge by animateFloatAsState(if (moving) 1f else 0f, tween(if (moving) 120 else 220, easing = CssEase), label = "edge")
    Box(
        modifier.size((width + 2 * pad).px, (height + 2 * pad).px)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; clip = true }
            .drawWithContent {
                drawContent()
                if (edge > 0f) {
                    val e = edge
                    val l = if (tx.value < -0.5f) 1f - e else 1f
                    drawRect(
                        Brush.horizontalGradient(0f to Color.Black.copy(l), fadeLeft to Color.Black, fadeRight to Color.Black, 1f to Color.Black.copy(1f - e)),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
    ) {
        Box(Modifier.offset(pad.px, pad.px).graphicsLayer { translationX = tx.value.spx }) {
            for (i in window) {
                if (i < 0 || i >= count) continue
                // keyed by index, so sliding the window reuses each poster instead of recomposing every slot
                key(i) { Box(Modifier.offset(x = (i * step).px)) { item(i) } }
            }
        }
    }
}

// Poster images only load near the focus. Once seen they stay loaded, but only the most recent KEEP are remembered.
private const val KEEP = 60
private val seenPosters = LinkedHashSet<String>()
private fun keepPoster(url: String) {
    seenPosters.remove(url); seenPosters.add(url)
    while (seenPosters.size > KEEP) seenPosters.remove(seenPosters.first())
}

/** White outline (Settings, off by default): 3px, offset from the element. */
fun Modifier.outline(on: Boolean, offset: Float, radius: Float, round: Boolean = false) = if (!on) this else drawBehind {
    val o = (offset + 1.5f).spx
    val sw = 3.spx
    if (round) drawCircle(Color.White.copy(.92f), radius = size.minDimension / 2 + o, style = Stroke(sw))
    else drawRoundRect(
        Color.White.copy(.92f), topLeft = androidx.compose.ui.geometry.Offset(-o, -o), size = Size(size.width + 2 * o, size.height + 2 * o),
        cornerRadius = CornerRadius(radius.spx + o), style = Stroke(sw),
    )
}

/**
 * A poster. No dimming anywhere (round 2): the lit one just grows a little, and shows the outline when the setting
 * is on and [outlined] (focus is really on the row).
 */
@Composable
fun Poster(it: Item, w: Float, h: Float, lit: Boolean, near: Boolean = true, litScale: Float = 1.08f, outlined: Boolean = lit, topCrop: Boolean = false, path: String? = it.poster) {
    val url = img(path)
    if (near && url != null) keepPoster(url)
    val load = url != null && (near || seenPosters.contains(url))
    var bad by remember(url) { mutableStateOf(false) }
    val scale by animateFloatAsState(if (lit) litScale else 1f, tween(300, easing = Ease), label = "ps")
    Box(
        Modifier.zIndex(if (lit) 2f else 0f).size(w.px, h.px)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .outline(Library.outline.value && outlined && lit, 4f, 4f)
            .clip(RoundedCornerShape(4.px))
            .background(Color(0xFF111111))
    ) {
        if (load && !bad) {
            AsyncImage(
                model = Images.posterRequest(url!!, w.spx.toInt(), h.spx.toInt()),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = if (topCrop) Alignment.TopCenter else Alignment.Center,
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
