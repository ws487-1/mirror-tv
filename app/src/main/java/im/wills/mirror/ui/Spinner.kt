package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

/** How long something may take before the spinner shows: a load quicker than this never flashes one. */
private const val SPIN_AFTER = 180L
const val SPINNER = 64f

/**
 * Mirror's one loading spinner (Will, v43): a thin arc with a fading tail, turning evenly. It fades in only when a load takes
 * a moment, and fades out before what it stood for fades in. Turning only rotates a finished layer.
 */
@Composable
fun Spinner(on: Boolean, modifier: Modifier = Modifier, size: Float = SPINNER) {
    val fade = remember { Animatable(0f) }
    var there by remember { mutableStateOf(false) }
    LaunchedEffect(on) {
        if (on) { if (fade.value == 0f) delay(SPIN_AFTER); there = true; fade.animateTo(1f, tween(220, easing = CssEase)) }
        else if (there) { fade.animateTo(0f, tween(120, easing = CssEase)); there = false }
    }
    if (!there) return
    val turn = rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(950, easing = LinearEasing), RepeatMode.Restart), label = "spin")
    Box(modifier.size(size.px).graphicsLayer { alpha = fade.value }) {
        Box(Modifier.size(size.px).graphicsLayer { rotationZ = turn.value }.drawBehind {
            val w = 4.spx
            val o = Offset(w, w); val s = Size(this.size.width - 2 * w, this.size.height - 2 * w)
            drawArc(Color.White.copy(.10f), 0f, 360f, false, o, s, style = Stroke(w))
            // the tail: nothing at the far end, white at the round head
            drawArc(Brush.sweepGradient(0f to Color.Transparent, .72f to Color.White, 1f to Color.White), 6f, 254f, false, o, s, style = Stroke(w, cap = StrokeCap.Round))
        })
    }
}

/** Something that waits for its pictures: invisible (with a [Spinner] in its place while [waiting]) until all of it is there, then fading in. */
class Arrival(there: Boolean) {
    val alpha = Animatable(if (there) 1f else 0f)
    var waiting by mutableStateOf(!there)
        internal set
}

/** [ready]: it could show right now. [load] waits for it (8 seconds at most: then what there is shows). */
@Composable
fun rememberArrival(key: Any, ready: () -> Boolean, load: suspend () -> Unit): Arrival {
    val a = remember { Arrival(ready()) }
    LaunchedEffect(key) {
        if (!ready()) {
            a.waiting = true
            a.alpha.snapTo(0f)
            kotlinx.coroutines.withTimeoutOrNull(8000) { load() }
        }
        a.waiting = false
        a.alpha.animateTo(1f, tween(170, easing = CssEase))
    }
    return a
}
