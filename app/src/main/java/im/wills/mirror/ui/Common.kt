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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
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

private val timeFmt24 = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
private val timeFmt12 = DateTimeFormatter.ofPattern("h:mm", Locale.UK)
private val ampmFmt = DateTimeFormatter.ofPattern("a", Locale.UK)

/** The time as Settings > Clock says: "21:40", or "9:40 pm". */
fun clockText(t: java.time.temporal.TemporalAccessor): String =
    if (im.wills.mirror.data.Settings.clock24.value) timeFmt24.format(t) else timeFmt12.format(t) + " " + ampmFmt.format(t).lowercase()
private val dateFmt = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

@Composable
fun Clock(modifier: Modifier = Modifier, size: Float = 124f, shadow: androidx.compose.ui.graphics.Shadow? = null, dateAlpha: () -> Float = { 1f }) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) { delay(10_000); now = LocalDateTime.now() }
    }
    Column(modifier) {
        // DM Sans at line height 1: the digits' tops sit ~0.062em below the box top; pull them up so they line up
        if (im.wills.mirror.data.Settings.clock24.value)
            T(now.format(timeFmt24), size, weight = 300, lineHeight = 1f, letterSpacingEm = -.02f, shadow = shadow, modifier = Modifier.offset(y = (-.062f * size).px))
        else androidx.compose.foundation.layout.Row(Modifier.offset(y = (-.062f * size).px), verticalAlignment = Alignment.Bottom) {
            // 12-hour: "9:40" with a small "pm" on its baseline
            T(now.format(timeFmt12), size, weight = 300, lineHeight = 1f, letterSpacingEm = -.02f, shadow = shadow)
            T(now.format(ampmFmt).lowercase(), size * .28f, weight = 400, color = Ink60, shadow = shadow, modifier = Modifier.padding(start = (size * .08f).px, bottom = (size * .1f).px))
        }
        T(now.format(dateFmt), 24f, color = if (shadow != null) Ink80 else Ink60, shadow = shadow, modifier = Modifier.offset(y = (-.062f * size).px).padding(top = 2.px).graphicsLayer { alpha = dateAlpha() })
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
        if (shadow > 0f && !SoftBlur.live) {
            // Android 7-11: the same shadow, blurred in software once per logo (sigma 12 canvas px, 48 px of room)
            Box(Modifier.layout { m, c ->
                val pad = 48.spx.toInt()
                val p = m.measure(Constraints.fixed(c.maxWidth + 2 * pad, c.maxHeight + 2 * pad))
                layout(c.maxWidth, c.maxHeight) { p.place(-pad, -pad + 4.spx.toInt()) }
            }) {
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val drawnW = (constraints.maxWidth - 2 * 48.spx).coerceAtLeast(1f)
                    val perPx = bmp.image.width / drawnW // logo pixels per screen pixel
                    val padB = (48.spx * perPx).toInt()
                    val soft = remember(bmp, padB) { SoftBlur.blurred("logo" + System.identityHashCode(bmp), bmp.image, 12.spx * perPx, padB, shadow = true) }
                    Image(soft, null, Modifier.fillMaxSize().graphicsLayer { this.alpha = shadow }, contentScale = ContentScale.FillBounds)
                }
            }
        } else if (shadow > 0f) {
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
    logoBottom: Float = ART_LOGO_BOTTOM, textSize: Float = 44f, textMaxW: Float = 520f, showLogo: Boolean = true,
    /** TMDB size of the backdrop file: "original" for big cards; smaller cards (Library) use a smaller file. */
    res: String = "original",
    /** Drawn over the artwork, under the logo: the trailer. */
    video: (@Composable () -> Unit)? = null,
    /** Settings > Title logos for the place this card is in. */
    logos: Boolean = true,
    /** The trailer is showing: the logo fades out (and back in when it ends). */
    fadeLogo: Boolean = false,
    /** See [Crossfade]: Home's hero waits for focus to rest before decoding the full image. */
    fullDelay: Long = -1,
    fadeMs: Int = 420,
) {
    val logoFade by androidx.compose.animation.core.animateFloatAsState(if (fadeLogo) 0f else 1f, androidx.compose.animation.core.tween(500, easing = CssEase), label = "lf")
    val url = img(item.backdrop)?.replace("/original/", "/$res/")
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
        // no backdrop on TMDB: the title card's charcoal (the title itself is drawn below, where the logo goes)
        if (url == null) Box(Modifier.fillMaxSize().background(PlaceholderBrush))
        Crossfade(url, Modifier.fillMaxSize(), onReady = { ready = it }, fullDelay = fullDelay, fadeMs = fadeMs)
        Box(Modifier.fillMaxSize().artShade())
        video?.invoke()
        if (url == null && item.poster != null) {
            Crossfade(img(item.poster), Modifier.align(Alignment.TopEnd).size((rect.h * 2 / 3).px, rect.h.px).graphicsLayer { alpha = .85f })
        }
        val lg = logo
        if (!showLogo || !logos) { state.logo = null; state.text = null }
        else Box(Modifier.align(Alignment.BottomStart).padding(start = logoLeft.px, bottom = logoBottom.px).graphicsLayer { alpha = if (hideLogo) 0f else logoFade }) {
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

// ---------- IMDb rating chip ----------

/** The IMDb wordmark letters (simple-icons, CC0), box removed; viewBox 0 0 24 24, letters span x 2.89-21.11, y 8.26-15.62. */
private const val IMDB_LETTERS = "M4.7954 8.2603v7.3636H2.8899V8.2603h1.9055zm6.5367 0v7.3636H9.6707v-4.9704l-.6711 4.9704H7.813l-.6986-4.8618-.0066 4.8618h-1.668V8.2603h2.468c.0748.4476.1492.9694.2307 1.5734l.2712 1.8713.4407-3.4447h2.4817zm2.9772 1.3289c.0742.0404.122.108.1417.2034.0279.0953.0345.3118.0345.6442v2.8548c0 .4881-.0345.7867-.0955.8954-.0609.1152-.2304.1695-.5018.1695V9.5211c.204 0 .3457.0205.4211.0681zm-.0211 6.0347c.4543 0 .8006-.0265 1.0245-.0742.2304-.0477.4204-.1357.5694-.2648.1556-.1218.2642-.298.3251-.5219.0611-.2238.1021-.6648.1021-1.3224v-2.5832c0-.6986-.0271-1.1668-.0742-1.4039-.041-.237-.1431-.4543-.3126-.6437-.1695-.1973-.4198-.3324-.7456-.421-.3191-.0808-.8542-.1285-1.7694-.1285h-1.4244v7.3636h2.3051zm5.14-1.7827c0 .3523-.0199.5762-.0544.6708-.033.0947-.1894.1424-.3046.1424-.1086 0-.19-.0477-.2238-.1351-.041-.0887-.0609-.2986-.0609-.6238v-1.9469c0-.3324.0199-.5423.0543-.6237.0338-.0808.1086-.122.2171-.122.1153 0 .2709.0412.3114.1425.041.0947.0609.2986.0609.6032v1.8926zm-2.4747-5.5809v7.3636h1.7157l.1152-.4675c.1556.1894.3251.3324.5152.4271.1828.0881.4608.1357.678.1357.3047 0 .5629-.0748.7802-.237.2165-.1562.3589-.3462.4198-.5628.0543-.2173.0887-.543.0887-.9841v-2.0675c0-.4409-.0139-.7324-.0344-.8681-.0199-.1357-.0742-.2781-.1695-.4204-.1021-.1425-.2437-.251-.4272-.3325-.1834-.0742-.3999-.1152-.6576-.1152-.2172 0-.4952.0477-.6846.1285-.1835.0887-.353.2238-.5086.4007V8.2603h-1.8309z"
private val imdbPath by lazy { androidx.compose.ui.graphics.vector.PathParser().parsePathString(IMDB_LETTERS).toPath().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd } }

// Brand colours (each brand's own page, via simple-icons' data): IMDb F5C518; TMDB 0D253F / 90CEA1 -> 01B4E4;
// Rotten Tomatoes FA320A (fresh) and its green splat 0AC855 (rotten); Metacritic score colours 66CC33 / FFCC33 / FF0000;
// Letterboxd FF8000 / 00E054 / 40BCF4.
private val ImdbYellow = Color(0xFFF5C518)
private val TmdbGreen = Color(0xFF90CEA1)
private val TmdbBlue = Color(0xFF01B4E4)
private val RtRed = Color(0xFFF93208)
private val RtLeaf = Color(0xFF02902E)
private val RtSplat = Color(0xFF0FC755)
private val LbOrange = Color(0xFFFF8000)
private val LbGreen = Color(0xFF00E054)
private val LbBlue = Color(0xFF40BCF4)

/** Metacritic's "m" mark (simple-icons, CC0), viewBox 0 0 24 24. */
private const val MC_MARK = "M11.99 0A12 12 0 1 0 24 12v-.014A12 12 0 0 0 11.99 0Zm-.055 2.564a9.399 9.399 0 0 1 9.407 9.389v.01a9.399 9.399 0 1 1-9.408-9.399Zm-1.61 17.198 2.046-2.046-3.94-3.94c-.165-.166-.345-.373-.442-.608-.221-.47-.318-1.203.221-1.742.664-.664 1.548-.387 2.406.47l3.788 3.788 2.046-2.046-3.954-3.954a2.48 2.48 0 0 1-.456-.622c-.263-.539-.25-1.216.235-1.7.677-.678 1.562-.429 2.544.553l3.677 3.677 2.046-2.046-3.982-3.982c-2.018-2.018-3.912-1.949-5.212-.65-.498.499-.802 1.024-.954 1.618a4.026 4.026 0 0 0-.055 1.686l-.027.028c-.996-.414-2.13-.166-3 .705-1.162 1.161-1.12 2.392-.982 3.11l-.042.043-1.009-.816-1.77 1.77a64.1 64.1 0 0 1 2.213 2.1z"
private val mcPath by lazy { androidx.compose.ui.graphics.vector.PathParser().parsePathString(MC_MARK).toPath() }

/** The chip around every rating: a thin rounded box, the source's mark, then the score in the app's text colour. */
@Composable
private fun RatingChip(value: String, size: Float, mark: @Composable () -> Unit) {
    Row(
        Modifier.border(1.5f.px, Ink45, RoundedCornerShape(4.px)).padding(horizontal = 10.px, vertical = 4.px),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        mark()
        T(value, size, weight = 500, color = Ink80, letterSpacingEm = .02f, modifier = Modifier.padding(start = (size * .45f).px))
    }
}

/** IMDb: black wordmark on its yellow badge. */
@Composable
fun ImdbChip(rating: String, size: Float = 18f) = RatingChip(rating, size) {
    val h = size * .56f // letter height
    val w = h * (21.11f - 2.89f) / (15.62f - 8.26f)
    val padX = h * .38f; val padY = h * .34f
    Box(Modifier.size((w + 2 * padX).px, (h + 2 * padY).px).background(ImdbYellow, RoundedCornerShape((h * .3f).px)).drawBehind {
        val k = (this.size.height - 2 * padY.spx) / (15.62f - 8.26f)
        withTransform({ translate(padX.spx - 2.89f * k, padY.spx - 8.26f * k); scale(k, k, Offset.Zero) }) { drawPath(imdbPath, Color.Black) }
    })
}

/** TMDB: the short logo's look, "TMDB" and a long pill, in its green-to-blue gradient. */
@Composable
fun TmdbChip(rating: String, size: Float = 18f) = RatingChip(rating, size) {
    val fs = size * .78f
    val brush = Brush.horizontalGradient(listOf(TmdbGreen, TmdbBlue))
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.text.BasicText("TMDB", style = textStyle(fs, 800, letterSpacingEm = .02f).copy(brush = brush))
        Box(Modifier.padding(start = (fs * .25f).px).size((fs * 1.1f).px, (fs * .5f).px).background(brush, RoundedCornerShape(50)))
    }
}

// Rotten Tomatoes' own Tomatometer icons, fresh tomato (viewBox 138.75 x 141.25) and rotten splat (145 x 140),
// as Rotten Tomatoes draws them (vector copies from Wikimedia Commons, the set Jellyfin ships).
private const val RT_FRESH_RED = "m20.154 40.829c-28.149 27.622-13.657 61.011-5.734 71.931 35.254 41.954 92.792 25.339 111.89-5.9071 4.7608-8.2027 22.554-53.467-23.976-78.009z m39.613 39.265 4.7778-8.8607 28.406-5.0384 11.119 9.2082z"
private const val RT_FRESH_LEAF = "m39.436 8.5696 8.9682-5.2826 6.7569 15.479c3.7925-6.3226 13.79-16.316 24.939-4.6684-4.7281 1.2636-7.5161 3.8553-7.7397 8.4768 15.145-4.1697 31.343 3.2127 33.539 9.0911-10.951-4.314-27.695 10.377-41.771 2.334 0.009 15.045-12.617 16.636-19.902 17.076 2.077-4.996 5.591-9.994 1.474-14.987-7.618 8.171-13.874 10.668-33.17 4.668 4.876-1.679 14.843-11.39 24.448-11.425-6.775-2.467-12.29-2.087-17.814-1.475 2.917-3.961 12.149-15.197 28.625-8.476z"
private const val RT_SPLAT = "M47.4 35.342c-13.607-7.935-12.32-25.203 2.097-31.88 26.124-6.531 29.117 13.78 22.652 30.412-6.542 24.11 18.095 23.662 19.925 10.067 3.605-18.412 19.394-26.695 31.67-16.359 12.598 12.135 7.074 36.581-17.827 34.187-16.03-1.545-19.552 19.585.839 21.183 32.228 1.915 42.49 22.167 31.04 35.865-15.993 15.15-37.691-4.439-45.512-19.505-6.8-9.307-17.321.11-13.423 6.502 12.983 19.465 2.923 31.229-10.906 30.62-13.37-.85-20.96-9.06-13.214-29.15 3.897-12.481-8.595-15.386-16.57-5.45-11.707 19.61-28.865 13.68-33.976 4.19-3.243-7.621-2.921-25.846 24.119-23.696 16.688 4.137 11.776-12.561-.63-13.633-9.245-.443-30.501-7.304-22.86-24.54 7.34-11.056 24.958-11.768 33.348 6.293 3.037 4.232 8.361 11.042 18.037 5.033 3.51-5.197 1.21-13.9-8.809-20.135z"
private fun svgPath(d: String) = androidx.compose.ui.graphics.vector.PathParser().parsePathString(d).toPath()
private val rtFreshRed by lazy { svgPath(RT_FRESH_RED) }
private val rtFreshLeaf by lazy { svgPath(RT_FRESH_LEAF) }
private val rtSplat by lazy { svgPath(RT_SPLAT) }

/** Rotten Tomatoes: 60% or more is Fresh (the tomato), under 60% Rotten (the splat), Rotten Tomatoes' own rule. */
@Composable
fun RtChip(score: String, size: Float = 18f) = RatingChip(score, size) {
    val fresh = (score.trimEnd('%').toIntOrNull() ?: 0) >= 60
    val d = size * 1.0f
    Box(Modifier.size(d.px).drawBehind {
        val vw = if (fresh) 138.75f else 145f
        val vh = if (fresh) 141.25f else 140f
        val k = minOf(this.size.width / vw, this.size.height / vh)
        withTransform({ translate((this.size.width - vw * k) / 2, (this.size.height - vh * k) / 2); scale(k, k, Offset.Zero) }) {
            if (fresh) { drawPath(rtFreshRed, RtRed); drawPath(rtFreshLeaf, RtLeaf) } else drawPath(rtSplat, RtSplat)
        }
    })
}

/** Metacritic: its "m" mark, then the Metascore on the score colour (61+ green, 40-60 yellow, under 40 red). */
@Composable
fun McChip(score: String, size: Float = 18f) {
    val n = score.toIntOrNull() ?: 0
    val col = when { n >= 61 -> Color(0xFF66CC33); n >= 40 -> Color(0xFFFFCC33); else -> Color(0xFFFF0000) }
    Row(
        Modifier.border(1.5f.px, Ink45, RoundedCornerShape(4.px)).padding(start = 10.px, end = 4.px, top = 4.px, bottom = 4.px),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val d = size * .95f
        Box(Modifier.size(d.px).drawBehind {
            val k = this.size.width / 24f
            withTransform({ scale(k, k, Offset.Zero) }) { drawPath(mcPath, Ink80) }
        })
        Box(Modifier.padding(start = (size * .45f).px).background(col, RoundedCornerShape(3.px)).padding(horizontal = 7.px)) {
            T(score, size, weight = 700, color = if (n in 40..60) Color.Black else Color.White)
        }
    }
}

/** Letterboxd's three dots (no score source yet: needs MDBList). */
@Composable
fun LetterboxdMark(size: Float = 18f) {
    val d = size * .62f
    Row(horizontalArrangement = Arrangement.spacedBy((-d * .12f).px)) {
        listOf(LbOrange, LbGreen, LbBlue).forEach { Box(Modifier.size(d.px).background(it.copy(alpha = .92f), androidx.compose.foundation.shape.CircleShape)) }
    }
}

/**
 * Every rating chip that Settings > Ratings turns on, in a row (IMDb by default; none when all are off).
 * [lead]: space before the first chip, only when one shows.
 */
@Composable
fun RatingChips(r: im.wills.mirror.data.Ratings, size: Float = 18f, lead: Float = 0f) {
    val S = im.wills.mirror.data.Settings
    val chips = buildList<@Composable () -> Unit> {
        if (S.imdb.value) r.imdb?.let { add { ImdbChip(it, size) } }
        if (S.ratingRt.value) r.rt?.let { add { RtChip(it, size) } }
        if (S.ratingMc.value) r.mc?.let { add { McChip(it, size) } }
        if (S.ratingTmdb.value) r.tmdb?.let { add { TmdbChip(it, size) } }
    }
    if (chips.isEmpty()) return
    if (lead > 0) Spacer(Modifier.width(lead.px))
    Row(horizontalArrangement = Arrangement.spacedBy((size * .6f).px), verticalAlignment = Alignment.CenterVertically) { chips.forEach { it() } }
}


// ---------- page arrows ----------

/**
 * A small chevron in the screen margin beside a paged row or grid: shows that Left or Right has more to show.
 * [cx], [cy]: its centre in canvas px. Fades in and out with [on].
 */
@Composable
fun PageArrow(cx: Float, cy: Float, left: Boolean, on: Boolean) {
    val a by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0f, androidx.compose.animation.core.tween(250, easing = CssEase), label = "pa")
    if (a <= 0f) return
    NavChevron(if (left) ChevronDir.Left else ChevronDir.Right, Modifier.offset((cx - CHEVRON_BOX / 2).px, (cy - CHEVRON_BOX / 2).px).graphicsLayer { alpha = a })
}

enum class ChevronDir { Left, Right, Up, Down }

/** The one navigation chevron used everywhere (Will, round 11): arms 20.4 px, 120° inside angle, 2.5 px round stroke. */
const val CHEVRON_ARM = 20.4f
const val CHEVRON_BOX = 36f

@Composable
fun NavChevron(dir: ChevronDir, modifier: Modifier = Modifier) {
    Box(modifier.size(CHEVRON_BOX.px).drawBehind {
        val k = size.width / CHEVRON_BOX
        val along = CHEVRON_ARM * .5f * k // cos 60°: depth of the V
        val across = CHEVRON_ARM * .8660254f * k // sin 60°: half its span
        val c = Offset(size.width / 2, size.height / 2)
        // tip and the two ends, centred in the box
        val (tip, e1, e2) = when (dir) {
            ChevronDir.Right -> Triple(Offset(c.x + along / 2, c.y), Offset(c.x - along / 2, c.y - across), Offset(c.x - along / 2, c.y + across))
            ChevronDir.Left -> Triple(Offset(c.x - along / 2, c.y), Offset(c.x + along / 2, c.y - across), Offset(c.x + along / 2, c.y + across))
            ChevronDir.Down -> Triple(Offset(c.x, c.y + along / 2), Offset(c.x - across, c.y - along / 2), Offset(c.x + across, c.y - along / 2))
            ChevronDir.Up -> Triple(Offset(c.x, c.y - along / 2), Offset(c.x - across, c.y + along / 2), Offset(c.x + across, c.y + along / 2))
        }
        val p = androidx.compose.ui.graphics.Path().apply { moveTo(e1.x, e1.y); lineTo(tip.x, tip.y); lineTo(e2.x, e2.y) }
        drawPath(p, Ink60, style = androidx.compose.ui.graphics.drawscope.Stroke(2.5f.spx, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    })
}


/** Watch progress on artwork: a white line flush along the bottom edge, over a faint track. */
@Composable
fun WatchLine(frac: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(5.px).background(Color.White.copy(.22f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(frac.coerceIn(0f, 1f)).background(Color.White))
    }
}

/** Finished: a small "Watched" tag with a tick. */
@Composable
fun WatchedMark(modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(4.px)).background(Color.Black.copy(.62f)).padding(horizontal = 10.px, vertical = 4.px)) {
        T("✓ Watched", 16f, weight = 500, color = Color.White)
    }
}
