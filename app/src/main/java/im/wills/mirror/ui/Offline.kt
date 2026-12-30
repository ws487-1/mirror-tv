package im.wills.mirror.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import im.wills.mirror.data.Item
import im.wills.mirror.data.RemoteAddons
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Tmdb
import im.wills.mirror.update.Updater
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import java.io.IOException

/** No internet: what Mirror does about it, the same on every page. */
object Offline {
    /** Mirror opened without internet. Home shows the message, even when yesterday's lists are still on the box. */
    val atLaunch = mutableStateOf(false)
    /** Retry pressed: the page tries again now, and the five minutes start over. */
    internal val presses = mutableIntStateOf(0)
    fun retry(load: () -> Unit) { presses.intValue++; load() }

    /** Home's titles, but only with the internet there: lists kept on the box would open a Home where nothing works. */
    suspend fun home(): List<Item> = coroutineScope {
        val up = async { Tmdb.reachable() }
        val l = Tmdb.home()
        if (!up.await()) throw IOException("No internet")
        l
    }

    /** The connection is there after all: what failed without it starts over, with the greeting if Mirror was still opening. */
    fun back(nav: Nav, ctx: Context) {
        atLaunch.value = false
        nav.side.trim(false) // pages built without internet are empty
        RemoteAddons.refresh()
        Updater.check(ctx.applicationContext, manual = false)
        if (Greeting.phase.value == GreetPhase.Done && Settings.greeting.value && nav.top.screen == Screen.Home && !nav.side.open) Greeting.reset()
    }
}

private const val EVERY_S = 30
private const val WINDOW_MS = 5 * 60_000L

/**
 * The spinner; once a load has failed, the message instead. It tries again every 30 seconds for 5 minutes, and at once
 * when the box gets a connection. After that only Retry (OK) does, which starts the 5 minutes over (Will, v45).
 */
@Composable
fun Loading(error: Boolean, onRetry: () -> Unit) {
    val failed by rememberUpdatedState(error)
    val retry by rememberUpdatedState(onRetry)
    // stays up while it tries again, so nothing flickers when a try fails straight away
    var message by remember { mutableStateOf(false) }
    if (error && !message) message = true
    if (!message) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner(true) }; return }

    val ctx = LocalContext.current
    val cm = remember { ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager }
    var left by remember { mutableIntStateOf(EVERY_S) }
    var trying by remember { mutableStateOf(false) }
    var stopped by remember { mutableStateOf(false) }
    /** Counts the times the box got a connection. */
    val joined = remember { java.util.concurrent.atomic.AtomicInteger() }
    LaunchedEffect(Unit) {
        val now = { android.os.SystemClock.uptimeMillis() }
        var pressed = Offline.presses.intValue
        while (true) {
            stopped = false
            val end = now() + WINDOW_MS
            var again = false
            while (!again && now() < end) {
                val next = now() + EVERY_S * 1000L
                val seen = joined.get()
                while (now() < next && Offline.presses.intValue == pressed && joined.get() == seen) { left = ((next - now() + 999) / 1000).toInt(); delay(100) }
                again = Offline.presses.intValue != pressed
                trying = true
                if (!again) retry() // Retry has started the load itself
                delay(700) // long enough to read
                while (!failed) delay(100)
                trying = false
                pressed = Offline.presses.intValue
            }
            if (again) continue
            stopped = true
            while (Offline.presses.intValue == pressed) delay(100)
            stopped = false; trying = true
            delay(700)
            while (!failed) delay(100)
            trying = false
            pressed = Offline.presses.intValue
        }
    }
    DisposableEffect(Unit) {
        val cb = object : ConnectivityManager.NetworkCallback() {
            // a network counts once Android has checked that it reaches the internet
            private var good = runCatching { cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) }.getOrNull() == true
            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                val g = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (g && !good) joined.incrementAndGet()
                good = g
            }
            override fun onLost(network: Network) { good = false }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
        onDispose { runCatching { cm.unregisterNetworkCallback(cb) } }
    }
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, tween(350, easing = CssEase)) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = a.value }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            T("Can't connect to the internet", 48f, weight = 400)
            T("Check this box's Wi-Fi or network cable.", 26f, color = Ink80, modifier = Modifier.padding(top = 18.px))
            T(when {
                trying -> "Connecting"
                stopped -> "Mirror has stopped trying. Press Retry once you're connected."
                else -> "Trying again in $left second" + if (left == 1) "" else "s"
            }, 24f, color = Ink60, align = TextAlign.Center, modifier = Modifier.padding(top = 12.px))
            // the only thing to press here, so it always has focus
            Box(Modifier.padding(top = 44.px).height(72.px).item("Retry") { true }.clip(RoundedCornerShape(36.px)).background(Ink).padding(horizontal = 52.px), contentAlignment = Alignment.Center) {
                T("Retry", 26f, weight = 500, color = Color.Black)
            }
        }
    }
}
