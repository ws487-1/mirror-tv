package im.wills.mirror.ui

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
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
fun TrailerLayer(item: Item?, active: Boolean, modifier: Modifier = Modifier, onPlaying: (Boolean) -> Unit = {}) {
    val ctx = LocalContext.current
    val report by rememberUpdatedState(onPlaying)
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    val alpha = remember { Animatable(0f) }
    val played = remember { HashSet<String>() }

    LaunchedEffect(item?.key, active) {
        // whatever was playing fades away first
        player?.let { old -> report(false); alpha.animateTo(0f, tween(350, easing = CssEase)); old.release(); if (player === old) player = null }
        alpha.snapTo(0f)
        val it = item ?: return@LaunchedEffect
        if (!active || it.key in played) return@LaunchedEffect
        delay(Settings.trailerDelay.value * 1000L)
        val src = Trailers.source(it.type, it.id, if (Settings.trailerQuality.value >= 2160) 2160 else 1080) ?: return@LaunchedEffect
        val http = DefaultHttpDataSource.Factory().setUserAgent(src.userAgent).setAllowCrossProtocolRedirects(true)
        val ms = when {
            src.hls -> HlsMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(src.video))
            src.audio != null -> MergingMediaSource(
                ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(src.video)),
                ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(src.audio)),
            )
            else -> ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(src.video))
        }
        // small buffers: a trailer runs beside the rest of the app on boxes with 1.5-2 GB of RAM
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(6_000, 15_000, 1_500, 3_000)
            .setTargetBufferBytes(32 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).build()
        val p = ExoPlayer.Builder(ctx).setLoadControl(load).build()
        p.volume = if (Settings.trailerMuted.value) 0f else 1f
        p.setMediaSource(ms)
        p.prepare()
        p.playWhenReady = true
        player = p
        run {
            // first frame: fade in over the artwork
            val started = suspendCancellableCoroutine { c ->
                val l = object : Player.Listener {
                    override fun onRenderedFirstFrame() { p.removeListener(this); if (c.isActive) c.resume(true) }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) { p.removeListener(this); if (c.isActive) c.resume(false) }
                }
                p.addListener(l)
                c.invokeOnCancellation { p.removeListener(l) }
            }
            if (!started) { p.release(); if (player === p) player = null; return@LaunchedEffect }
            played += it.key
            report(true)
            alpha.animateTo(1f, tween(700, easing = CssEase))
            // the end: fade back to the artwork
            suspendCancellableCoroutine { c ->
                val l = object : Player.Listener {
                    override fun onPlaybackStateChanged(s: Int) { if (s == Player.STATE_ENDED) { p.removeListener(this); if (c.isActive) c.resume(Unit) } }
                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) { p.removeListener(this); if (c.isActive) c.resume(Unit) }
                }
                p.addListener(l)
                c.invokeOnCancellation { p.removeListener(l) }
            }
            report(false)
            alpha.animateTo(0f, tween(800, easing = CssEase))
            p.release(); if (player === p) player = null
        }
        // if this run is cancelled part way (focus moved on), the player is left for the next run to fade out
    }
    DisposableEffect(Unit) { onDispose { player?.release(); player = null; report(false) } }

    val p = player ?: return
    // the 16:9 picture covers the area (cropped at the edges if the shape differs)
    BoxWithConstraints(modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value; clip = true }, contentAlignment = Alignment.Center) {
        val r = maxWidth / maxHeight
        val m = if (r > 16f / 9f) Modifier.requiredSize(maxWidth, maxWidth * 9f / 16f) else Modifier.requiredSize(maxHeight * 16f / 9f, maxHeight)
        androidx.compose.runtime.key(p) {
            AndroidView(factory = { c -> TextureView(c).also { p.setVideoTextureView(it) } }, modifier = m)
        }
    }
}
