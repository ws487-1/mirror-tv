package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Artwork that changes with focus, as something to draw rather than something to compose: changing the picture never
 * builds or measures anything. The small version from memory cross-fades in at once; the [full] one over it when it's
 * decoded and nothing is moving. A picture that isn't there yet leaves the last one up: it never flashes to black.
 * [blurred]: the background's blurred copy.
 */
internal class Picture(private val scope: CoroutineScope, private val full: Boolean, private val blurred: Boolean, private val calm: suspend () -> Unit) {
    private class Layer(val bmp: ImageBitmap, a: Float) { val alpha = Animatable(a) }
    private val layers = mutableStateListOf<Layer>()
    private var url: String? = null
    private var started = false
    private var job: Job? = null
    private var last = 0L

    private fun peek(u: String) = if (blurred) Images.peekBlur(u) else Images.peekQuick(u)

    fun show(u: String?) {
        if (started && u == url) return
        val first = !started
        started = true; url = u
        job?.cancel()
        if (u == null) { layers.forEach { l -> scope.launch { l.alpha.animateTo(0f, tween(200)) ; layers.remove(l) } }; return }
        val now = Images.clock(); val rapid = now - last < 250; last = now
        val big = if (full) Images.peekBackdrop(u) else null
        // the first one is simply there, with the page
        if (first && (big ?: peek(u)) != null) { layers += Layer((big ?: peek(u))!!, 1f); if (big != null || !full) return }
        job = scope.launch {
            if (!first || layers.isEmpty()) put(big ?: peek(u) ?: runCatching { Images.quick(u); peek(u) }.getOrNull(), if (rapid) 100 else 200)
            if (full && big == null) {
                delay(if (rapid) 260 else 60); calm()
                put(runCatching { Images.backdrop(u) }.getOrNull(), 260)
            }
        }
    }

    private fun put(b: ImageBitmap?, ms: Int) {
        if (b == null) return
        while (layers.size > 3) layers.removeAt(0)
        val l = Layer(b, 0f)
        layers += l
        // its own job: a fade that has started always finishes, whatever comes after it
        scope.launch {
            l.alpha.animateTo(1f, tween(ms, easing = CssEase))
            val i = layers.indexOf(l)
            if (i > 0) layers.removeRange(0, i)
        }
    }

    /** Fills the space like CSS "cover". */
    fun DrawScope.paint(filter: ColorFilter? = null) {
        for (l in layers) {
            val a = l.alpha.value
            if (a <= 0f) continue
            val b = l.bmp
            val s = maxOf(size.width / b.width, size.height / b.height)
            val w = (size.width / s).roundToInt().coerceIn(1, b.width); val h = (size.height / s).roundToInt().coerceIn(1, b.height)
            drawImage(b, IntOffset((b.width - w) / 2, (b.height - h) / 2), IntSize(w, h), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), alpha = a, colorFilter = filter)
        }
    }
}

/** The [Picture] of [url], here for as long as the page is. */
@Composable
internal fun rememberPicture(url: String?, full: Boolean = false, blurred: Boolean = false, calm: suspend () -> Unit = {}): Picture {
    val scope = rememberCoroutineScope()
    val p = remember { Picture(scope, full, blurred, calm).also { it.show(url) } }
    LaunchedEffect(url) { p.show(url) }
    return p
}
