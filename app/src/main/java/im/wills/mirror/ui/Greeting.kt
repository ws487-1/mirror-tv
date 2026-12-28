package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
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
 * Text fades in over 1s, with a thin line under it that fills as Mirror loads ([LoadLine]). While the words then stand still,
 * Home and the menu's other pages are built behind them (building one takes a long frame or two, which would show in anything
 * the app draws itself); once they're there and the line is full (1.9s at least) both fade out, the backdrop holds for a beat, then Home's elements fade in.
 * Without internet the words fade out and Home shows the message instead ([Offline]).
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
    val line = remember { LoadLine() }

    // Everything Home needs, in order. Each step moves the line on (its share is roughly the time it takes on a box).
    LaunchedEffect(Unit) {
        line.towards(.25f) // the titles
        val list = try { withTimeoutOrNull(12_000) { Offline.home() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        if (list == null) { Offline.atLaunch.value = true; return@LaunchedEffect } // the words leave, and Home shows the message
        val first = list.firstOrNull()
        line.towards(.35f) // the artwork
        bg = img(first?.backdrop)
        bg?.let { u -> withTimeoutOrNull(1500) { runCatching { Images.backdrop(u) } } }
        ready = true
        // while the words show: Home's titles, hero art, its logo and first page of posters, all decoded into memory.
        // Home builds only once they are, still invisible, so when it fades in nothing loads or appears on its own.
        line.towards(.55f) // the logo and posters
        withTimeoutOrNull(4000) {
            first?.let { f -> runCatching { img(Tmdb.logo(f.type, f.id))?.let { u -> Images.logo(u) } } }
            // the first row is Continue watching when there's something to resume, otherwise Trending
            val cw = HomeExtData.continueCards().take(6)
            cw.forEach { Images.warmLogo(it.item) }
            if (cw.isNotEmpty()) Images.warmStillsNow(cw.map { it.art }, LAND_W, LAND_H)
            Images.warmPostersNow(list.take(14), POSTER_W, POSTER_H)
        }
        Greeting.prepared.value = true
    }
    // the words and the line don't wait long for the artwork: it fades in behind them
    LaunchedEffect(Unit) { delay(700); ready = true }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        Greeting.showing = true
        line.show()
        val t0 = android.os.SystemClock.uptimeMillis()
        launch { delay(150); Sound.play() }
        launch { text.animateTo(1f, tween(1000, easing = Ease)) }
        delay(500)
        if (!Offline.atLaunch.value) nav.side.preload()
        delay(550) // the words have arrived: nothing drawn by the app itself moves from here (the line has its own thread)
        // no limit but the ones each step has: the line shows it's getting there, and any key skips it
        snapshotFlow { Greeting.prepared.value || Offline.atLaunch.value }.first { it }
        if (!Offline.atLaunch.value) {
            withTimeoutOrNull(5000) {
                line.towards(.65f)
                repeat(3) { withFrameNanos { } } // Home builds
                nav.side.buildAll { x -> line.towards(.65f + .3f * x) }
                line.towards(1f)
                steadyFrames(1200)
            }
            line.finish()
            withTimeoutOrNull(1000) { while (!line.full) delay(16) }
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
        line.hide()
        textOut.animateTo(1f, tween(380, easing = CssEase))
        log("words gone; waiting for Home to be ready")
        withTimeoutOrNull(3000) { snapshotFlow { Greeting.prepared.value || Offline.atLaunch.value }.first { it } }
        Greeting.phase.value = GreetPhase.Reveal
        log("Home ready; letting it build and draw under the backdrop")
        // A beat of backdrop alone, and Home's first heavy frames happen here, hidden: wait until frames come
        // evenly (six in a row under 34 ms apart), or 1.5 s at most.
        steadyFrames(1500)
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
            val words = Greeting.text(Library.name.value)
            val style = textStyle(76f, letterSpacingEm = -.01f)
            val size = androidx.compose.ui.text.rememberTextMeasurer().measure(words, style).size
            val p = text.value
            val o = textOut.value
            T(
                words, 76f, color = Color.White,
                letterSpacingEm = .04f + (-.01f - .04f) * p,
                modifier = Modifier.align(Alignment.Center).graphicsLayer {
                    alpha = p * (1f - o)
                    translationY = (1f - p) * 10.spx - o * 8.spx
                },
            )
            // the words' own width once they've settled, less the empty edges of the first and last letters
            val edge = LINE_EDGE * 76f * Canvas.pxPerUnit
            val w = (size.width - 2 * edge) / Canvas.pxPerUnit
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { c -> line.view(c) },
                modifier = Modifier.align(Alignment.Center).offset(y = (size.height / Canvas.pxPerUnit / 2 + LINE_GAP).px).size(w.px, LoadLine.H.px),
            )
        }
    }
}

/** From the words' box to the middle of the line's. */
private const val LINE_GAP = 14f
private const val LINE_EDGE = .037f

/** Waits until frames come evenly (six in a row under 34 ms apart), or [max] ms. */
private suspend fun steadyFrames(max: Long) = withTimeoutOrNull(max) {
    var last = withFrameNanos { it }
    var calm = 0
    while (calm < 6) { val n = withFrameNanos { it }; calm = if (n - last < 34_000_000L) calm + 1 else 0; last = n }
}
