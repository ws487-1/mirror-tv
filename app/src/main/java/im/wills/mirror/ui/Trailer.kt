package im.wills.mirror.ui

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import im.wills.mirror.data.Item
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Trailers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * A title's trailer playing over its artwork (Home and Explore heroes, the Details background).
 * After the delay set in Settings the trailer is fetched; once its first frame is on screen it fades in over the
 * artwork, and when it ends it fades back out to the artwork. One play per title per visit. [onPlaying] reports
 * when it's showing, so the hero's logo can fade out. Not [active] (another screen on top, focus elsewhere): stopped.
 */
@OptIn(UnstableApi::class)
@Composable
fun TrailerLayer(item: Item?, active: Boolean, startAfter: Int, modifier: Modifier = Modifier, paused: Boolean = false, onPlaying: (Boolean) -> Unit = {}) {
    val ctx = LocalContext.current
    val report by rememberUpdatedState(onPlaying)
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var playingKey by remember { mutableStateOf<String?>(null) }
    // handed on to the Details page that's opening: its view stays up (holding the last frame) under the expanding
    // picture, but the player now belongs to the next screen
    var ghost by remember { mutableStateOf<ExoPlayer?>(null) }
    val alpha = remember { Animatable(0f) }
    val played = remember { HashSet<String>() }

    LaunchedEffect(item?.key, active, startAfter) {
        if (ghost != null) { ghost = null; alpha.snapTo(0f) }
        // Leaving with a trailer on screen: if it's going on into the Details page of the same title (Settings >
        // Trailers > On Details), hand the player over so it carries on instead of starting again. Otherwise fade away.
        player?.let { old ->
            report(false)
            val k = playingKey
            if (!active && k != null && TrailerFullHandoff.wanted == k) {
                // Details > Trailer: the full-screen trailer takes this player over and plays on without a break
                player = null; playingKey = null; ghost = old
                TrailerFullHandoff.offer(old); report(false)
                return@LaunchedEffect
            }
            if (!active && k != null && Settings.trailerDetails.value >= 0 && TrailerHandoff.wanted(k)) {
                player = null; playingKey = null
                ghost = old
                TrailerHandoff.offer(k, old)
                return@LaunchedEffect
            } else {
                alpha.animateTo(0f, tween(350, easing = CssEase)); old.release(); if (player === old) player = null
            }
        }
        alpha.snapTo(0f)
        val it = item ?: return@LaunchedEffect
        if (!active || startAfter < 0 || it.key in played) return@LaunchedEffect
        // carried on from the hero the title was opened from
        TrailerHandoff.take(it.key)?.let { p ->
            player = p; playingKey = it.key; played += it.key
            report(true)
            // already full screen in the expanding picture: show it at once, no fade
            alpha.snapTo(1f)
            if (p.playbackState != Player.STATE_ENDED) awaitEnd(p)
            report(false)
            alpha.animateTo(0f, tween(800, easing = CssEase))
            p.release(); if (player === p) { player = null; playingKey = null }
            return@LaunchedEffect
        }
        delay(startAfter * 1000L)
        val list = Trailers.candidates(it.type, it.id, if (Settings.trailerQuality.value >= 2160) 2160 else 1080)
        // try each way to play it in turn until one shows a picture; if one breaks part way, the next carries on from
        // the same moment (the last frame stays up while it starts)
        var ci = 0
        var resumeAt = 0L
        var shown = false
        while (ci < list.size) {
            val src = list[ci++]
            val p = buildTrailerPlayer(ctx, src)
            if (resumeAt > 0) p.seekTo(resumeAt)
            val old = player
            player = p; playingKey = it.key
            val started = withTimeoutOrNull(15_000) { firstFrame(p) } ?: run { Trailers.note("${src.label}: no picture after 15 s"); false }
            if (old != null && old !== p) old.release()
            if (!started) {
                p.release(); if (player === p) { player = null; playingKey = null }
                continue
            }
            if (!shown) {
                shown = true
                played += it.key
                report(true)
                alpha.animateTo(1f, tween(700, easing = CssEase))
            }
            val err = awaitEnd(p)
            if (err == null) break // played to the end
            Trailers.note("${src.label}: stopped at ${p.currentPosition / 1000}s: $err")
            resumeAt = p.currentPosition
            // keep this (frozen) player on screen while the next one starts
        }
        // the end (or nothing left to try): fade back to the artwork
        if (shown) report(false)
        alpha.animateTo(0f, tween(800, easing = CssEase))
        player?.let { p -> p.release(); if (player === p) { player = null; playingKey = null } }
        // if this run is cancelled part way (focus moved on), the player is left for the next run to fade out
    }
    // [paused] (Details' lower pages): the sound fades out over 0.1 s, then it holds its frame; back up, it plays on
    // and the sound fades back in
    val pz = player
    LaunchedEffect(pz, paused) {
        val p = pz ?: return@LaunchedEffect
        val full = trailerVolume()
        if (paused) {
            if (!p.playWhenReady) return@LaunchedEffect
            fadeVolume(p, p.volume, 0f); p.playWhenReady = false
        } else if (!p.playWhenReady) {
            p.volume = 0f; p.playWhenReady = true; fadeVolume(p, 0f, full)
        }
    }
    // a playing trailer holds the screensaver off; its countdown starts once the trailer stops
    LaunchedEffect(pz, paused) {
        if (pz == null || paused) return@LaunchedEffect
        while (true) { Screensaver.poke(); delay(2000) }
    }
    DisposableEffect(Unit) {
        onDispose {
            val k = playingKey; val p = player
            if (p != null && k != null && Settings.trailerDetails.value >= 0 && TrailerHandoff.wanted(k)) TrailerHandoff.offer(k, p) else p?.release()
            player = null; report(false)
        }
    }

    val p = player ?: ghost ?: return
    VideoSurface(p, modifier.graphicsLayer { this.alpha = alpha.value })
}

/** A player's picture: 16:9, covering the area (cropped at the edges if the shape differs). Takes the player's output. */
@Composable
fun VideoSurface(p: ExoPlayer, modifier: Modifier = Modifier) {
    // the picture keeps the video's own shape and covers the area, cropped at the edges, never stretched
    var aspect by remember(p) { mutableStateOf(p.videoSize.let { v -> if (v.width > 0 && v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else 16f / 9f }) }
    DisposableEffect(p) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) { if (v.width > 0 && v.height > 0) aspect = v.width * v.pixelWidthHeightRatio / v.height }
        }
        p.addListener(l)
        onDispose { p.removeListener(l) }
    }
    BoxWithConstraints(modifier.fillMaxSize().graphicsLayer { clip = true }, contentAlignment = Alignment.Center) {
        val r = maxWidth / maxHeight
        val m = if (r > aspect) Modifier.requiredSize(maxWidth, maxWidth / aspect) else Modifier.requiredSize(maxHeight * aspect, maxHeight)
        androidx.compose.runtime.key(p) {
            AndroidView(factory = { c -> TextureView(c).also { p.setVideoTextureView(it) } }, modifier = m)
        }
    }
}

/** Waits for the end; null when it played through, else what went wrong. */
private suspend fun awaitEnd(p: ExoPlayer): String? = suspendCancellableCoroutine { c ->
    val l = object : Player.Listener {
        override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED) { p.removeListener(this); if (c.isActive) c.resume(null) } }
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) { p.removeListener(this); if (c.isActive) c.resume(error.errorCodeName + " " + (error.cause?.message ?: "")) }
    }
    p.addListener(l)
    c.invokeOnCancellation { p.removeListener(l) }
}

/** True once the first frame is drawn; false (noted in the trailer log) on an error. */
private suspend fun firstFrame(p: ExoPlayer): Boolean = suspendCancellableCoroutine { c ->
    val l = object : Player.Listener {
        override fun onRenderedFirstFrame() { p.removeListener(this); if (c.isActive) c.resume(true) }
        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            p.removeListener(this); Trailers.note("start failed: ${error.errorCodeName} ${error.cause?.message ?: ""}"); if (c.isActive) c.resume(false)
        }
    }
    p.addListener(l)
    c.invokeOnCancellation { p.removeListener(l) }
}

/**
 * Settings > About > Trailer test: looks a known trailer up and plays each way found, without a picture and
 * muted, for up to 20 s each, noting how far each gets. The log shows on screen.
 */
suspend fun trailerTest(ctx: android.content.Context) {
    Trailers.log.clear()
    Trailers.note("Mirror ${im.wills.mirror.update.Updater.version} · ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}")
    for ((type, id, name) in listOf(Triple("movie", 693134, "Dune: Part Two"), Triple("movie", 12, "Finding Nemo (made for kids)"), Triple("tv", 1399, "Game of Thrones"))) {
        Trailers.note("— $name")
        val list = Trailers.candidates(type, id, if (Settings.trailerQuality.value >= 2160) 2160 else 1080)
        for (src in list.take(4)) {
            val p = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { buildTrailerPlayer(ctx, src).also { it.volume = 0f } }
            var err: String? = null
            val l = object : Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { err = error.errorCodeName + " " + (error.cause?.message ?: "") }
            }
            p.addListener(l)
            var t = 0
            while (t < 200 && err == null && p.currentPosition < 15_000 && p.playbackState != Player.STATE_ENDED) { delay(100); t++ }
            Trailers.note("${src.label}: " + (err?.let { "failed at ${p.currentPosition / 1000}s: $it" } ?: "played to ${p.currentPosition / 1000}s"))
            p.release()
        }
    }
    Trailers.note("Done.")
}

private suspend fun fadeVolume(p: ExoPlayer, from: Float, to: Float, ms: Int = 100) {
    val steps = 6
    for (i in 1..steps) { p.volume = from + (to - from) * i / steps; delay((ms / steps).toLong()) }
}

/** Trailer volume from Settings > Trailers > Sound. */
fun trailerVolume() = when (Settings.trailerSound.value) { "mute" -> 0f; "quiet" -> .5f; else -> 1f }

@OptIn(UnstableApi::class)
private fun buildTrailerPlayer(ctx: android.content.Context, src: Trailers.Source): ExoPlayer {
    val http = DefaultHttpDataSource.Factory().setUserAgent(src.userAgent).setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(10_000).setReadTimeoutMs(15_000)
    // YouTube's file servers cut a single long download off after a few seconds' worth: fetch in short ranges instead
    val chunked = androidx.media3.datasource.DataSource.Factory { ChunkedDataSource(http.createDataSource()) }
    // a refused file (403, 404, 410) stays refused: go to the next way to play at once instead of asking it again
    val errors = object : androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            if ((info.exception as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode in setOf(403, 404, 410)) androidx.media3.common.C.TIME_UNSET
            else super.getRetryDelayMsFor(info)
    }
    val files = ProgressiveMediaSource.Factory(chunked).setLoadErrorHandlingPolicy(errors)
    val ms = when {
        src.hls -> HlsMediaSource.Factory(http).setLoadErrorHandlingPolicy(errors).createMediaSource(MediaItem.fromUri(src.video))
        src.audio != null -> MergingMediaSource(
            files.createMediaSource(MediaItem.fromUri(src.video)),
            files.createMediaSource(MediaItem.fromUri(src.audio)),
        )
        else -> files.createMediaSource(MediaItem.fromUri(src.video))
    }
    // small buffers: a trailer runs beside the rest of the app on boxes with 1.5-2 GB of RAM
    val load = DefaultLoadControl.Builder().setBufferDurationsMs(8_000, 20_000, 1_500, 3_000)
        .setTargetBufferBytes(40 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(true).build()
    val p = ExoPlayer.Builder(ctx).setLoadControl(load).build()
    p.volume = trailerVolume()
    p.setMediaSource(ms)
    p.prepare()
    p.playWhenReady = true
    return p
}

/** Details > Trailer: the background trailer handed on to the full-screen trailer page. */
object TrailerFullHandoff {
    /** Key of the title whose trailer page is opening. */
    var wanted: String? = null
    var player by mutableStateOf<ExoPlayer?>(null)
    fun offer(p: ExoPlayer) { player = p }
    fun take(): ExoPlayer? = player.also { player = null; wanted = null }
}

/**
 * The trailer full screen, with sound. Carries on from the Details background when that was playing, otherwise
 * starts it (links usually fetched already, when the Trailer button got focus). OK pauses and plays, Left and Right
 * skip 10 s, Back returns to Details.
 */
@OptIn(UnstableApi::class)
@Composable
fun TrailerScreen(nav: Nav, entry: Entry, item: Item) {
    val ctx = LocalContext.current
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var failed by remember { mutableStateOf(false) }
    var pos by remember { mutableStateOf(0L) }
    var dur by remember { mutableStateOf(0L) }
    var paused by remember { mutableStateOf(false) }
    // 0: nothing pressed yet, so the bar hasn't been asked for (Will, v45)
    var lastKey by remember { mutableStateOf(0L) }
    val head = remember { Playhead() }
    LaunchedEffect(Unit) {
        // the background player arrives a moment after this page starts (when Details stops being on top)
        var p: ExoPlayer? = null
        repeat(20) { if (p == null) { p = TrailerFullHandoff.take() ?: run { delay(25); null } } }
        if (p == null) {
            TrailerFullHandoff.wanted = null
            val q = if (Settings.trailerQuality.value >= 2160) 2160 else 1080
            var list = Trailers.candidates(item.type, item.id, q)
            if (list.isEmpty()) { delay(600); list = Trailers.candidates(item.type, item.id, q, refresh = true) }
            for (src in list) {
                val np = buildTrailerPlayer(ctx, src)
                np.volume = 0f
                player = np
                if (withTimeoutOrNull(15_000) { firstFrame(np) } == true) { p = np; break }
                np.release(); player = null
            }
            if (p == null) { failed = true; return@LaunchedEffect }
        }
        val pl = p!!
        player = pl
        if (pl.playbackState == Player.STATE_ENDED) pl.seekTo(0)
        pl.playWhenReady = true
        fadeVolume(pl, pl.volume, 1f, 300)
    }
    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        while (true) { pos = p.currentPosition; dur = p.duration.coerceAtLeast(0); if (p.playbackState == Player.STATE_ENDED) { nav.pop(); break }; delay(250) }
    }
    DisposableEffect(Unit) { onDispose { player?.release(); player = null } }
    nav.handler(entry.uid) { k ->
        if (k != Key.Back) lastKey = android.os.SystemClock.uptimeMillis()
        val p = player
        when (k) {
            Key.Back -> nav.pop()
            Key.Ok, Key.LongOk -> if (p != null) { paused = !paused; p.playWhenReady = !paused }
            Key.Left -> p?.seekTo((p.currentPosition - 10_000).coerceAtLeast(0))
            Key.Right -> p?.seekTo(p.currentPosition + 10_000)
            else -> {}
        }
        true
    }
    // the bar shows for 3 s after a key, and while paused
    var barOn by remember { mutableStateOf(false) }
    LaunchedEffect(lastKey, paused) { if (lastKey == 0L) return@LaunchedEffect; barOn = true; if (!paused) { delay(3000); barOn = false } }
    val barA by androidx.compose.animation.core.animateFloatAsState(if (barOn) 1f else 0f, tween(300, easing = CssEase), label = "bar")
    if (barOn || barA > 0f) LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        head.follow({ p.currentPosition }, { p.duration.coerceAtLeast(0) }, { if (p.isPlaying) 1f else 0f })
    }
    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
        player?.let { VideoSurface(it) }
        if (failed) T("This trailer can't be played right now.", 30f, color = Ink60, modifier = Modifier.align(Alignment.Center))
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = barA }) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(260.px).background(
                androidx.compose.ui.graphics.Brush.verticalGradient(0f to androidx.compose.ui.graphics.Color.Transparent, 1f to androidx.compose.ui.graphics.Color.Black.copy(.7f))))
            androidx.compose.foundation.layout.Column(Modifier.align(Alignment.BottomStart).padding(start = 96.px, end = 96.px, bottom = 72.px)) {
                T(item.title + " · Trailer", 32f, weight = 400)
                androidx.compose.foundation.layout.Row(Modifier.padding(top = 18.px), verticalAlignment = Alignment.CenterVertically) {
                    T(fmtTime(pos), 22f, color = Ink80)
                    Box(Modifier.padding(horizontal = 20.px).weight(1f).height(5.px).graphicsLayer { }.drawBehind {
                        drawRect(androidx.compose.ui.graphics.Color.White.copy(.22f))
                        drawRect(androidx.compose.ui.graphics.Color.White, size = androidx.compose.ui.geometry.Size(size.width * head.at, size.height))
                    })
                    T(fmtTime(dur), 22f, color = Ink80)
                }
            }
        }
    }
}

private fun fmtTime(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

/**
 * Hero to Details: the playing trailer is parked here for a moment while the page opens, then taken up by the
 * Details background, so it carries on instead of restarting. Unclaimed after 2.5 s, it's released.
 */
object TrailerHandoff {
    private var key: String? = null
    private var player: ExoPlayer? = null
    private val h = android.os.Handler(android.os.Looper.getMainLooper())
    private val drop = Runnable { player?.release(); player = null; key = null; parked = null }

    /** The trailer waiting for its Details page (title key, player): the expanding picture shows it meanwhile. */
    var parked by mutableStateOf<Pair<String, ExoPlayer>?>(null)
        private set

    /** Opening the Details page of this title right now (set by Nav when a title opens). */
    var opening: String? = null
    fun wanted(k: String) = opening == k

    fun offer(k: String, p: ExoPlayer) {
        h.removeCallbacks(drop); if (player !== p) player?.release()
        key = k; player = p; parked = k to p
        h.postDelayed(drop, 2500)
    }

    fun take(k: String): ExoPlayer? {
        if (key != k) return null
        h.removeCallbacks(drop)
        val p = player; player = null; key = null; opening = null; parked = null
        return p
    }
}

/**
 * Reads a file in ranges of a few MB, one after another, rather than one open-ended request. YouTube's video
 * servers stop an open-ended download early, which is why trailers played for a few seconds and then stalled.
 */
@OptIn(UnstableApi::class)
private class ChunkedDataSource(private val up: androidx.media3.datasource.DataSource, private val chunk: Long = 3L * 1024 * 1024) : androidx.media3.datasource.DataSource {
    private var spec: androidx.media3.datasource.DataSpec? = null
    private var pos = 0L
    private var end = -1L // exclusive; -1 = unknown
    private var inChunk = 0L
    private var chunkLen = 0L
    private var opened = false

    override fun addTransferListener(l: androidx.media3.datasource.TransferListener) = up.addTransferListener(l)

    override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
        spec = dataSpec
        pos = dataSpec.position
        val clen = dataSpec.uri.getQueryParameter("clen")?.toLongOrNull()
        end = when {
            dataSpec.length != androidx.media3.common.C.LENGTH_UNSET.toLong() -> pos + dataSpec.length
            clen != null -> clen
            else -> -1L
        }
        openNext()
        return if (end >= 0) end - dataSpec.position else androidx.media3.common.C.LENGTH_UNSET.toLong()
    }

    private fun openNext(): Boolean {
        if (opened) { up.close(); opened = false }
        if (end in 0..pos) return false
        val s = spec!!
        chunkLen = if (end >= 0) minOf(chunk, end - pos) else chunk
        up.open(s.buildUpon().setPosition(pos).setLength(chunkLen).build())
        opened = true
        inChunk = 0
        return true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var n = up.read(buffer, offset, length)
        if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) {
            // a short chunk means the file ended (when its size isn't known)
            if (end < 0 && inChunk < chunkLen) return n
            if (!openNext()) return n
            n = up.read(buffer, offset, length)
            if (n == androidx.media3.common.C.RESULT_END_OF_INPUT) return n
        }
        pos += n; inChunk += n
        return n
    }

    override fun getUri() = up.uri
    override fun getResponseHeaders() = up.responseHeaders
    override fun close() { if (opened) { up.close(); opened = false } }
}
