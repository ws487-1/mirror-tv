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
    /** Everything Home shows first is in memory (titles, hero art, its logo, first posters): Home may build. */
    val prepared = mutableStateOf(false)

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
        // while the words show: Home's titles, hero art, its logo and first page of posters, all decoded into memory.
        // Home builds only once they are, still invisible, so when it fades in nothing loads or appears on its own.
        launch {
            withTimeoutOrNull(4000) {
                val list = runCatching { Tmdb.home() }.getOrNull() ?: return@withTimeoutOrNull
                val first = list.firstOrNull()
                first?.let { f -> runCatching { img(Tmdb.logo(f.type, f.id))?.let { u -> Images.logo(u) } } }
                Images.warmPostersNow(list.take(14), POSTER_W, POSTER_H)
            }
            Greeting.prepared.value = true
        }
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
        // The greeting's own layer stays opaque on top of everything until the end, so nothing of Home can show
        // early, whatever it is. Home is fully built and drawn underneath (its blurred backdrop is the same as this
        // one); then this layer fades away, and everything on Home fades in together over the backdrop.
        textOut.animateTo(1f, tween(380, easing = CssEase))
        delay(260) // a beat of backdrop alone
        withTimeoutOrNull(3000) { snapshotFlow { Greeting.prepared.value }.first { it } }
        Greeting.phase.value = GreetPhase.Reveal
        delay(250) // Home draws what it just built, under this layer
        layer.animateTo(0f, tween(600, easing = CssEase))
        Greeting.reveal.snapTo(1f)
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

