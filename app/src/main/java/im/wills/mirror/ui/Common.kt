package im.wills.mirror.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import im.wills.mirror.data.Item
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---------- shades ----------

/** linear-gradient(90deg, rgba(0,0,0,.55), transparent 45%), linear-gradient(0deg, rgba(0,0,0,.5), transparent 40%) */
fun Modifier.artShade(alpha: () -> Float = { 1f }) = drawBehind {
    val a = alpha()
    if (a <= 0f) return@drawBehind
    drawRect(Brush.horizontalGradient(0f to Color.Black.copy(.55f * a), .45f to Color.Transparent))
    drawRect(Brush.verticalGradient(.6f to Color.Transparent, 1f to Color.Black.copy(.5f * a)))
}

/** The Details gradient (.dt-shade). */
fun Modifier.detailsShade(alpha: () -> Float = { 1f }) = drawBehind {
    val a = alpha()
    if (a <= 0f) return@drawBehind
    drawRect(
        Brush.horizontalGradient(
            0f to Color.Black.copy(.94f * a), .34f to Color.Black.copy(.78f * a), .72f to Color.Black.copy(.12f * a), 1f to Color.Transparent,
        )
    )
    drawRect(Brush.verticalGradient(.68f to Color.Transparent, 1f to Color.Black.copy(.8f * a)))
}

// ---------- clock ----------

private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val dateFmt = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

@Composable
fun Clock(modifier: Modifier = Modifier, size: Float = 124f) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) { delay(10_000); now = LocalDateTime.now() }
    }
    Column(modifier) {
        // DM Sans at line height 1: the digits' tops sit ~0.062em below the box top; pull them up so they line up
        T(now.format(timeFmt), size, weight = 300, lineHeight = 1f, letterSpacingEm = -.02f, modifier = Modifier.offset(y = (-.062f * size).px))
        T(now.format(dateFmt), 24f, color = Ink60, modifier = Modifier.padding(top = 14.px))
    }
}

// ---------- loading / offline ----------

/** "Loading", or quiet offline handling: retries every 8s and when the connection returns. */
@Composable
fun Loading(error: Boolean, onRetry: () -> Unit) {
    val retry by rememberUpdatedState(onRetry)
    val ctx = LocalContext.current
    if (error) {
        LaunchedEffect(Unit) { while (true) { delay(8000); retry() } }
        DisposableEffect(Unit) {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { android.os.Handler(android.os.Looper.getMainLooper()).post { retry() } }
            }
            runCatching { cm.registerDefaultNetworkCallback(cb) }
            onDispose { runCatching { cm.unregisterNetworkCallback(cb) } }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (error) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(22.px)) {
                T("Can't load this right now.", 32f)
                Box(
                    Modifier.size(height = 72.px, width = androidx.compose.ui.unit.Dp.Unspecified)
                        .clip(RoundedCornerShape(36.px))
                        .drawBehind {
                            drawRoundRect(Ink45, cornerRadius = androidx.compose.ui.geometry.CornerRadius(36.spx), style = androidx.compose.ui.graphics.drawscope.Stroke(2.spx))
                        }
                        .padding(horizontal = 44.px),
                    contentAlignment = Alignment.Center,
                ) { T("Try again", 26f, weight = 400) }
            }
        } else {
            val tr = rememberInfiniteTransition(label = "pulse")
            val a by tr.animateFloat(1f, .35f, infiniteRepeatable(tween(800, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse), label = "a")
            T("Loading", 32f, color = Ink60, modifier = Modifier.graphicsLayer { alpha = a })
        }
    }
}

// ---------- logos ----------

/**
 * Title logo: appears ~40ms after "show" turns true (the backdrop is on screen), then fades in over 120ms.
 * instant = shown straight away (it was already cached when the screen appeared).
 */
@Composable
fun LateLogo(url: String?, show: Boolean, instant: Boolean, maxW: Float, maxH: Float, modifier: Modifier = Modifier, shadowAlpha: Float = .6f, onShown: (Images.Bmp?) -> Unit = {}) {
    val bmp = rememberLogo(url)
    val shown by rememberUpdatedState(onShown)
    var on by remember(url) { mutableStateOf(instant && show && url != null) }
    val alpha = remember(url) { Animatable(if (on && bmp != null) 1f else 0f) }
    LaunchedEffect(show, url) {
        if (!(instant && on)) on = false
        if (!show || url == null) return@LaunchedEffect
        if (!on) { delay(40); on = true }
    }
    LaunchedEffect(on, bmp) {
        if (on && bmp != null) {
            if (alpha.value < 1f) alpha.animateTo(1f, tween(120, easing = CssEase))
            shown(bmp)
        } else {
            alpha.snapTo(0f)
            shown(null)
        }
    }
    if (on && bmp != null) {
        val (w, h) = logoSize(bmp, maxW, maxH)
        LogoImage(bmp, modifier.size(w.px, h.px), shadow = shadowAlpha) { alpha.value }
    }
}

/** A logo bitmap filling its box, with the CSS drop-shadow(0 4px 24px rgba(0,0,0,shadow)). */
@Composable
fun LogoImage(bmp: Images.Bmp, modifier: Modifier, shadow: Float = .6f, alpha: () -> Float = { 1f }) {
    Box(modifier.graphicsLayer { this.alpha = alpha() }) {
        if (shadow > 0f) {
            // CSS blur radius 24px = standard deviation 12; Android's blur radius r maps to sigma 0.57735r + 0.5.
            val r = ((12f - .5f) / .57735f).spx
            Image(
                bitmap = bmp.image,
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                colorFilter = ColorFilter.tint(Color.Black.copy(shadow), BlendMode.SrcIn),
                modifier = Modifier.layout { m, c ->
                    val pad = 48.spx.toInt()
                    val p = m.measure(Constraints.fixed(c.maxWidth + 2 * pad, c.maxHeight + 2 * pad))
                    layout(c.maxWidth, c.maxHeight) { p.place(-pad, -pad + 4.spx.toInt()) }
                }.graphicsLayer { renderEffect = BlurEffect(r, r, TileMode.Decal) }.padding(48.px),
            )
        }
        Image(bitmap = bmp.image, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.matchParentSize())
    }
}

val logoShadow = Shadow(Color.Black.copy(.6f), Offset(0f, 4.spx), 24.spx)

// ---------- artwork card ----------

/** Card logo placement (.art-logo): left 28, bottom 24, max 300x104. */
const val ART_LOGO_LEFT = 28f
const val ART_LOGO_BOTTOM = 24f
const val ART_LOGO_W = 300f
const val ART_LOGO_H = 104f

/** Live state of an artwork card, read by the fly. */
class ArtState {
    var logo: Images.Bmp? = null
    var text: String? = null

    /** The card as the fly sees it right now. */
    fun snap(r: Rect, maxW: Float = ART_LOGO_W, maxH: Float = ART_LOGO_H, left: Float = ART_LOGO_LEFT, bottom: Float = ART_LOGO_BOTTOM, textSize: Float = 44f): CardSnap {
        val lg = logo
        if (lg != null) {
            val (w, h) = logoSize(lg, maxW, maxH)
            return CardSnap(r, lg, Rect(left / r.w, (r.h - bottom - h) / r.h, w / r.w, h / r.h))
        }
        return CardSnap(r, text = text, textLeft = left, textBottom = bottom, textSize = textSize)
    }
}

/**
 * The big artwork card (Home). Backdrop crossfade, light shade, logo bottom left (or the title text fallback).
 * hideLogo: the fly is carrying the logo.
 */
@Composable
fun ArtCard(
    item: Item, rect: Rect, state: ArtState, hideLogo: Boolean,
    radius: Float = 4f, logoMaxW: Float = ART_LOGO_W, logoMaxH: Float = ART_LOGO_H, logoLeft: Float = ART_LOGO_LEFT,
    logoBottom: Float = ART_LOGO_BOTTOM, textSize: Float = 44f, textMaxW: Float = 520f,
) {
    val url = img(item.backdrop)
    var ready by remember { mutableStateOf<String?>(null) }
    val cachedAtMount = remember { Tmdb.logoKnown(item) }
    var logo by remember(item.key) { mutableStateOf(Tmdb.cachedLogo(item)) }
    var logoDone by remember(item.key) { mutableStateOf(Tmdb.logoKnown(item)) }
    LaunchedEffect(item.key) {
        if (logoDone) return@LaunchedEffect
        logo = runCatching { Tmdb.logo(item.type, item.id) }.getOrNull()
        logoDone = true
    }
    Box(
        Modifier.offset(rect.x.px, rect.y.px).size(rect.w.px, rect.h.px).clip(RoundedCornerShape(radius.px)).background(Color(0xFF0D0D0D))
    ) {
        Crossfade(url, Modifier.fillMaxSize(), onReady = { ready = it })
        Box(Modifier.fillMaxSize().artShade())
        if (url == null && item.poster != null) {
            Crossfade(img(item.poster), Modifier.align(Alignment.TopEnd).size((rect.h * 2 / 3).px, rect.h.px).graphicsLayer { alpha = .85f })
        }
        val lg = logo
        Box(Modifier.align(Alignment.BottomStart).padding(start = logoLeft.px, bottom = logoBottom.px).graphicsLayer { alpha = if (hideLogo) 0f else 1f }) {
            if (lg != null) {
                state.text = null
                LateLogo(img(lg), show = cachedAtMount || ready == url, instant = cachedAtMount, maxW = logoMaxW, maxH = logoMaxH, onShown = { state.logo = it })
            } else if (logoDone) {
                state.logo = null
                state.text = item.title
                TitleFallback(item.title, size = textSize, maxW = textMaxW)
            } else {
                state.logo = null; state.text = null
            }
        }
    }
}

@Composable
fun TitleFallback(title: String, modifier: Modifier = Modifier, size: Float = 44f, maxW: Float = 520f) {
    T(title, size, weight = 700, color = Color.White, lineHeight = 1.05f, maxLines = 2, shadow = logoShadow, modifier = modifier.widthIn(max = maxW.px))
}
