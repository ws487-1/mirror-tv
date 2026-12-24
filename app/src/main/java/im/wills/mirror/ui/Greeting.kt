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
import im.wills.mirror.BuildConfig
import im.wills.mirror.Sound
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalTime

enum class GreetPhase { Hold, Reveal, Done }

/**
 * Greeting on every launch: "Good evening, Will." ("Good evening." when no name is set) over the blurred backdrop of the first Home title.
 * Text fades in over 1s. While it then stands still, Home and the menu's other pages are built behind it (building one takes
 * a long frame or two, which would show in anything moving); after 1.9s or once they're there it fades out, the backdrop holds for a beat, then Home's elements fade in.
 * Any key skips it.
 */
object Greeting {
    val phase = mutableStateOf(GreetPhase.Hold)
    /** The text is fading out (skip pressed or time up). */
    val out = mutableStateOf(false)
    var showing = false
    /** Home's elements (hero art, clock, menu, posters) all fade in together on this, after the greeting. */
    var reveal = androidx.compose.animation.core.Animatable(0f)
        private set

    /** A fresh launch (also when Android kept Mirror's process alive after you left it): greet again from the start. */
    fun reset() {
        phase.value = GreetPhase.Hold; out.value = false; prepared.value = false; showing = false
        reveal = androidx.compose.animation.core.Animatable(0f)
    }
    /** Everything Home shows first is in memory (titles, hero art, its logo, first posters): Home may build. */
    val prepared = mutableStateOf(false)

    fun skip() { if (showing) out.value = true }

    fun text(name: String, h: Int = LocalTime.now().hour) =
        (if (h < 5) "Good evening" else if (h < 12) "Good morning" else if (h < 18) "Good afternoon" else "Good evening") + name.ifEmpty { BuildConfig.DEFAULT_NAME }.let { if (it.isEmpty()) "." else ", $it." }
}

@Composable
fun GreetingOverlay(nav: Nav) {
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
                // the first row is Continue watching when there's something to resume, otherwise Trending
                val cw = HomeExtData.continueCards().take(6)
                cw.forEach { Images.warmLogo(it.item) }
                if (cw.isNotEmpty()) Images.warmStillsNow(cw.map { it.art }, LAND_W, LAND_H)
                Images.warmPostersNow(list.take(14), POSTER_W, POSTER_H)
            }
            Greeting.prepared.value = true
        }
    }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        Greeting.showing = true
        val t0 = android.os.SystemClock.uptimeMillis()
        launch { delay(150); Sound.play() }
        launch { text.animateTo(1f, tween(1000, easing = Ease)) }
        delay(500)
        nav.side.preload()
        delay(550) // the words have arrived: nothing on screen moves from here
        withTimeoutOrNull(2600) {
            snapshotFlow { Greeting.prepared.value }.first { it }
            repeat(3) { withFrameNanos { } } // Home builds
            nav.side.buildAll()
        }
        (1900 - (android.os.SystemClock.uptimeMillis() - t0)).let { if (it > 0) delay(it) }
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
        val t0 = android.os.SystemClock.uptimeMillis()
        fun log(m: String) = android.util.Log.d("MirrorGreeting", "${android.os.SystemClock.uptimeMillis() - t0} ms: $m")
        log("words fading")
        textOut.animateTo(1f, tween(380, easing = CssEase))
        log("words gone; waiting for Home to be ready")
        withTimeoutOrNull(3000) { snapshotFlow { Greeting.prepared.value }.first { it } }
        Greeting.phase.value = GreetPhase.Reveal
        log("Home ready; letting it build and draw under the backdrop")
        // A beat of backdrop alone, and Home's first heavy frames happen here, hidden: wait until frames come
        // evenly (six in a row under 34 ms apart), or 1.5 s at most.
        withTimeoutOrNull(1500) {
            var last = withFrameNanos { it }
            var calm = 0
            while (calm < 6) { val n = withFrameNanos { it }; calm = if (n - last < 34_000_000L) calm + 1 else 0; last = n }
        }
        delay(150)
        log("frames steady; fading in")
        // The fade steps once per drawn frame rather than by the clock, so a slow frame can never make it jump
        // straight to the end: it always shows all of its 36 steps (0.6 s at 60 fps).
        val steps = 36
        for (i in 1..steps) {
            withFrameNanos { }
            val x = i / steps.toFloat()
            layer.snapTo(1f - CssEase.transform(x))
        }
        Greeting.reveal.snapTo(1f)
        log("done")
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

