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
import androidx.compose.ui.layout.onSizeChanged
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
private val dateFmtShort = DateTimeFormatter.ofPattern("EEE d MMMM", Locale.UK)
private val dateFmt = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.UK)

@Composable
fun Clock(modifier: Modifier = Modifier, size: Float = 124f, shadow: androidx.compose.ui.graphics.Shadow? = null, dateAlpha: () -> Float = { 1f },
          dateSize: Float = 24f, shortDate: Boolean = false,
          /** The time's own width (px), without the date. */
          onTimeWidth: (Int) -> Unit = {}) {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) { delay(10_000); now = LocalDateTime.now() }
    }
    Column(modifier) {
        // DM Sans at line height 1: the digits' tops sit ~0.062em below the box top; pull them up so they line up
        if (im.wills.mirror.data.Settings.clock24.value)
            T(now.format(timeFmt24), size, weight = 300, lineHeight = 1f, letterSpacingEm = -.02f, shadow = shadow, modifier = Modifier.offset(y = (-.062f * size).px).onSizeChanged { onTimeWidth(it.width) })
        else androidx.compose.foundation.layout.Row(Modifier.offset(y = (-.062f * size).px).onSizeChanged { onTimeWidth(it.width) }, verticalAlignment = Alignment.Bottom) {
            // 12-hour: "9:40" with a small "pm" on its baseline
            T(now.format(timeFmt12), size, weight = 300, lineHeight = 1f, letterSpacingEm = -.02f, shadow = shadow)
            T(now.format(ampmFmt).lowercase(), size * .28f, weight = 400, color = Ink60, shadow = shadow, modifier = Modifier.padding(start = (size * .08f).px, bottom = (size * .1f).px))
        }
        T(now.format(if (shortDate) dateFmtShort else dateFmt), dateSize, color = if (shadow != null) Ink80 else Ink60, shadow = shadow, modifier = Modifier.offset(y = (-.062f * size).px).padding(top = 2.px).graphicsLayer { alpha = dateAlpha() })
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
    /** Where the card is right now, while it moves: read as it's laid out, so nothing is composed again per frame. */
    moving: (() -> Rect)? = null,
) {
    val logoFade = androidx.compose.animation.core.animateFloatAsState(if (fadeLogo) 0f else 1f, androidx.compose.animation.core.tween(500, easing = CssEase), label = "lf")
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
        (if (moving == null) Modifier.offset(rect.x.px, rect.y.px).size(rect.w.px, rect.h.px) else Modifier.layout { m, _ ->
            val r = moving()
            val p = m.measure(Constraints.fixed(r.w.spx.toInt().coerceAtLeast(1), r.h.spx.toInt().coerceAtLeast(1)))
            layout(p.width, p.height) { p.place(r.x.spx.toInt(), r.y.spx.toInt()) }
        }).clip(RoundedCornerShape(radius.px)).background(Color(0xFF0D0D0D))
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
        else Box(Modifier.align(Alignment.BottomStart).padding(start = logoLeft.px, bottom = logoBottom.px).graphicsLayer { alpha = if (hideLogo) 0f else logoFade.value }) {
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
// Letterboxd FF8000 / 00E054 / 40BCF4.
private val ImdbYellow = Color(0xFFF5C518)
private val TmdbGreen = Color(0xFF90CEA1)
private val TmdbBlue = Color(0xFF01B4E4)
private val LbOrange = Color(0xFFFF8000)
private val LbGreen = Color(0xFF00E054)
private val LbBlue = Color(0xFF40BCF4)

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
