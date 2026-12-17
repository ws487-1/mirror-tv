package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.Sound
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime

enum class GreetPhase { Hold, Reveal, Done }

/**
 * Greeting on every launch: "Good evening, Will." over the blurred backdrop of the first Home title.
 * Text fades in over 1s; after 1.9s it fades out, the backdrop holds for a beat, then Home's elements fade in.
 * Any key skips it.
 */
object Greeting {
    val phase = mutableStateOf(GreetPhase.Hold)
    /** The text is fading out (skip pressed or time up). */
    val out = mutableStateOf(false)
    var showing = false
    /** Home's elements (hero art, clock, menu, posters) all fade in together on this, after the greeting. */
    val reveal = androidx.compose.animation.core.Animatable(0f)

    fun skip() { if (showing) out.value = true }

    fun text(name: String, h: Int = LocalTime.now().hour) =
        (if (h < 5) "Good evening" else if (h < 12) "Good morning" else if (h < 18) "Good afternoon" else "Good evening") + ", " + name.ifEmpty { "Will" } + "."
}

@Composable
fun GreetingOverlay() {
    if (Greeting.phase.value == GreetPhase.Done) return
    var bg by remember { mutableStateOf<String?>(null) }
    var ready by remember { mutableStateOf(false) }
    val text = remember { Animatable(0f) }
    val textOut = remember { Animatable(0f) }
    val layer = remember { Animatable(1f) }
    val out = Greeting.out.value

    LaunchedEffect(Unit) {
        val first = runCatching { withTimeoutOrNull(6000) { Tmdb.home() } }.getOrNull()?.firstOrNull()
        bg = img(first?.backdrop)
        bg?.let { u -> withTimeoutOrNull(1500) { runCatching { Images.backdrop(u) } } }
        ready = true
        // while the words show: Home's hero art, logo and first page of posters, so everything is in memory when it fades in
        Tmdb.peekHome()?.let { list -> list.firstOrNull()?.let { Images.warm(it) }; Images.warmPosters(list.take(14), POSTER_W, POSTER_H) }
    }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        Greeting.showing = true
        launch { delay(150); Sound.play() }
        launch { text.animateTo(1f, tween(1000, easing = Ease)) }
        delay(1900)
        Greeting.out.value = true
    }
    LaunchedEffect(out) {
        if (!out) return@LaunchedEffect
        Greeting.showing = false
        // 1. the words fade; 2. the greeting layer hands over to Home's identical blurred backdrop;
        // 3. a beat of backdrop alone; 4. Home's elements (already loaded underneath) fade in.
        textOut.animateTo(1f, tween(380, easing = CssEase))
        layer.animateTo(0f, tween(200, easing = CssEase))
        delay(260)
        // Home must have its titles before anything fades in (it nearly always has by now)
        withTimeoutOrNull(3000) { snapshotFlow { Tmdb.peekHome() != null }.first { it } }
        Greeting.phase.value = GreetPhase.Reveal
        Greeting.reveal.animateTo(1f, tween(560, easing = Ease))
        Greeting.phase.value = GreetPhase.Done
    }

    Box(Modifier.fillMaxSize().graphicsLayer { alpha = layer.value }.background(Color.Black)) {
        if (ready) {
            // the same backdrop and shade as Home, so handing over is invisible
            BlurBackdrop(bg)
            val p = text.value
            val o = textOut.value
            T(
                Greeting.text(Library.name.value), 76f, color = Color.White,
                letterSpacingEm = .04f + (-.01f - .04f) * p,
                modifier = Modifier.align(Alignment.Center).graphicsLayer {
                    alpha = p * (1f - o)
                    translationY = (1f - p) * 10.spx - o * 8.spx
                },
            )
        }
    }
}

