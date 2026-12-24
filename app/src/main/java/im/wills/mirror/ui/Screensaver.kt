package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mirror's own screensaver (Settings > Screensaver): after a while with no key pressed, outside the player, the
 * screen shows full-screen artwork slowly drifting, one title after another, with its logo and (optionally) the
 * clock. Any key wakes it, and that key does nothing else. While it's turned on, the box's own screensaver doesn't
 * start over Mirror.
 */
object Screensaver {
    val active = mutableStateOf(false)
    @Volatile var lastKey = android.os.SystemClock.uptimeMillis()
    fun poke() { lastKey = android.os.SystemClock.uptimeMillis() }
    /**
     * Mirror is on screen. Idle time only counts while it is: it used to go on counting behind other apps, so the screensaver
     * started there, unseen, and was the first thing up when you came back (Will, v43). Every return starts the count again from
     * zero, also from something that only lay over Mirror (onResume), such as the assistant or a system panel.
     */
    @Volatile private var front = false
    fun shown() { poke(); active.value = false; front = true }
    fun hidden() { front = false; active.value = false }
    val idleMs get() = if (front) android.os.SystemClock.uptimeMillis() - lastKey else 0L
}

/** Drawn over everything; checks idleness itself. [playing]: the player is on screen. */
@Composable
fun ScreensaverLayer(playing: Boolean) {
    val after = Settings.saverAfter.value
    LaunchedEffect(after, playing) {
        Screensaver.active.value = false
        Screensaver.poke() // a film that ended by itself had no key for hours: count from now
        if (after <= 0 || playing) return@LaunchedEffect
        while (true) {
            delay(5000)
            if (Screensaver.idleMs > after * 60_000L) Screensaver.active.value = true
        }
    }
    // shown while active, then a soft fade away when any key wakes it (the waking key does nothing else)
    val fade = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(false) }
    val on = Screensaver.active.value
    LaunchedEffect(on) {
        if (on) { shown = true; fade.animateTo(1f, tween(1200, easing = CssEase)) }
        else if (shown) { fade.animateTo(0f, tween(600, easing = CssEase)); shown = false }
    }
    if (!shown) return
    var list by remember { mutableStateOf<List<Item>>(emptyList()) }
    LaunchedEffect(Unit) {
        val src = when (Settings.saverArt.value) {
            "library" -> Library.saved.toList().ifEmpty { runCatching { Tmdb.home() }.getOrDefault(emptyList()) }
            else -> runCatching { Tmdb.home() }.getOrDefault(emptyList())
        }
        list = src.filter { it.backdrop != null }.shuffled()
    }
    var i by remember { mutableIntStateOf(0) }
    LaunchedEffect(list.size) {
        if (list.isEmpty()) return@LaunchedEffect
        while (true) {
            Images.warmQuick(img(list[(i + 1) % list.size].backdrop))
            img(list[(i + 1) % list.size].backdrop)?.let { u -> runCatching { Images.backdrop(u) } }
            delay(Settings.saverEvery.value * 1000L)
            i = (i + 1) % list.size
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade.value }.background(Color.Black)) {
        val it = list.getOrNull(i)
        if (it != null) androidx.compose.runtime.key(it.key) { Slide(it) }
        if (Settings.saverClock.value) {
            // a soft dark corner and a drop shadow, so the time stays readable over bright artwork
            Box(Modifier.fillMaxSize().background(Brush.radialGradient(0f to Color.Black.copy(.55f), 1f to Color.Transparent,
                center = androidx.compose.ui.geometry.Offset(1920f.spx, 0f), radius = 900f.spx)))
            Box(Modifier.align(Alignment.TopEnd).padding(top = 72.px, end = 96.px)) {
                Clock(size = 96f, shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(.75f), androidx.compose.ui.geometry.Offset(0f, 2f.spx), 24f.spx))
            }
        }
    }
}

@Composable
private fun Slide(it: Item) {
    // slow drift and zoom over the whole slide, fading in over the last one
    val a = remember { Animatable(0f) }
    val drift = remember { Animatable(0f) }
    val dir = remember { if (Math.random() < .5) 1f else -1f }
    LaunchedEffect(Unit) {
        launch { a.animateTo(1f, tween(1600, easing = CssEase)) }
        drift.animateTo(1f, tween(Settings.saverEvery.value * 1000 + 2000, easing = LinearEasing))
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = a.value }) {
        AsyncImage(
            model = img(it.backdrop), contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val s = 1.06f + .06f * drift.value
                scaleX = s; scaleY = s
                translationX = dir * (drift.value - .5f) * 60.spx
            },
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to Color.Black.copy(.6f))))
        if (Settings.saverTitle.value) Column(Modifier.align(Alignment.BottomStart).padding(start = 96.px, bottom = 84.px)) {
            val logoUrl by produceLogo(it)
            val lb = rememberLogo(logoUrl)
            if (lb != null) { val (w, h) = logoSize(lb, 336f, 112f); LogoImage(lb, Modifier.size(w.px, h.px)) }
            else T(it.title, 42f, weight = 600)
        }
    }
}

@Composable
private fun produceLogo(it: Item) = androidx.compose.runtime.produceState<String?>(img(Tmdb.cachedLogo(it)), it.key) {
    value = runCatching { img(Tmdb.logo(it.type, it.id)) }.getOrNull()
}
