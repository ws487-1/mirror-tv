package im.wills.mirror.ui

import android.content.Context
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import coil3.toBitmap
import im.wills.mirror.data.Item
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Decoded images. Backdrops are TMDB "original" decoded at screen size; posters, stills and faces use small TMDB sizes.
 * Backdrops and logos are kept in small bounded LRU caches so the card, the fly and Details share one bitmap
 * (no second decode, no pop), and neighbours can be warmed ahead of focus.
 */
object Images {
    lateinit var app: Context
    private val loader: ImageLoader get() = SingletonImageLoader.get(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Bitmap plus whether it was decoded at its natural size (logos, for CSS max-width/max-height sizing). */
    class Bmp(val image: ImageBitmap, val natural: Boolean)

    // Backdrops stay full quality (a 1080p backdrop is ~8 MB in memory), so only a handful are kept.
    private val backdrops = LruCache<String, ImageBitmap>(6)
    private val logos = LruCache<String, Bmp>(24)

    private const val LOGO_W = 1000
    private const val LOGO_H = 400

    fun peekBackdrop(url: String?): ImageBitmap? = url?.let { backdrops.get(it) }
    fun peekLogo(url: String?): Bmp? = url?.let { logos.get(it) }

    private suspend fun decode(url: String, w: Int, h: Int): ImageBitmap? {
        // kept in our own LRU, so Coil's memory cache is left to the posters
        val req = ImageRequest.Builder(app).data(url).size(w, h).scale(Scale.FILL).precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.DISABLED).build()
        val r = loader.execute(req)
        return (r as? SuccessResult)?.image?.toBitmap()?.asImageBitmap()
    }

    suspend fun backdrop(url: String): ImageBitmap? {
        backdrops.get(url)?.let { return it }
        val b = decode(url, Canvas.screenW, Canvas.screenH) ?: return null
        backdrops.put(url, b)
        return b
    }

    suspend fun logo(url: String): Bmp? {
        logos.get(url)?.let { return it }
        // the web app used w500 logos; their natural size drives the CSS-like max-width/max-height sizing
        val req = ImageRequest.Builder(app).data(url.replace("/original/", "/w500/")).size(LOGO_W, LOGO_H).scale(Scale.FIT).precision(Precision.INEXACT)
            .memoryCachePolicy(CachePolicy.DISABLED).build()
        val r = loader.execute(req) as? SuccessResult ?: return null
        val bm = r.image.toBitmap()
        val b = Bmp(bm.asImageBitmap(), natural = bm.width < LOGO_W && bm.height < LOGO_H)
        logos.put(url, b)
        return b
    }

    fun preloadBackdrop(url: String?) {
        if (url == null || backdrops.get(url) != null) return
        scope.launch { runCatching { backdrop(url) } }
    }

    /** Warm the backdrop and the logo (file and image) of an item. */
    fun warm(it: Item) {
        preloadBackdrop(img(it.backdrop))
        scope.launch {
            runCatching { img(Tmdb.logo(it.type, it.id))?.let { u -> logo(u) } }
        }
    }

    /**
     * Posters, stills and faces: the smallest TMDB size at least as wide as the image is drawn on screen
     * (w154 / w185 for Home posters on a 1080p box, w342 on a 4K one), never "original". Decoded to exactly that size.
     */
    /**
     * Focus has settled on a title: fetch what its Details page will show (data, backdrop, logo, first cast photos)
     * so opening it is instant. Runs in the caller's coroutine, so moving focus on cancels it.
     */
    suspend fun prefetch(it: Item) {
        val d = runCatching { Tmdb.details(it.type, it.id) }.getOrNull()
        img(it.backdrop)?.let { u -> runCatching { backdrop(u) } }
        img(d?.logo ?: Tmdb.logo(it.type, it.id))?.let { u -> runCatching { logo(u) } }
        val face = (140 * Canvas.pxPerUnit).toInt()
        d?.cast?.take(6)?.forEach { c -> img(c.photo)?.let { u -> runCatching { loader.execute(posterRequest(u, face, face)) } } }
    }

    /** Fetch an episode still ahead of time: decoded into memory when [decode], otherwise only onto the disk. */
    suspend fun prefetchStill(url: String, wPx: Int, hPx: Int, decode: Boolean) {
        val r = posterRequest(url, wPx, hPx).newBuilder()
        if (!decode) r.memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
        runCatching { loader.execute(r.build()) }
    }

    /** The system is short of memory: let go of decoded images (they reload from the disk cache). */
    fun trim() {
        backdrops.evictAll()
        logos.evictAll()
        loader.memoryCache?.clear()
    }

    fun posterRequest(url: String, wPx: Int, hPx: Int) =
        ImageRequest.Builder(app).data(sized(url, wPx)).size(wPx, hPx).scale(Scale.FILL).precision(Precision.EXACT).build()

    private val ladder = intArrayOf(92, 154, 185, 342, 500, 780)
    fun sized(url: String, wPx: Int): String {
        if (!url.contains("/original/")) return url
        val need = (wPx * 1.08f).toInt() // the focused poster grows by 8%
        val w = ladder.firstOrNull { it >= need } ?: return url.replace("/original/", "/w1280/")
        return url.replace("/original/", "/w$w/")
    }
}

/** Size a logo like an <img> with max-width/max-height: natural size, scaled down to fit, never up. In canvas px. */
fun logoSize(b: Images.Bmp, maxW: Float, maxH: Float): Pair<Float, Float> {
    val w = b.image.width.toFloat()
    val h = b.image.height.toFloat()
    if (w <= 0f || h <= 0f) return 0f to 0f
    val s = if (b.natural) minOf(1f, maxW / w, maxH / h) else minOf(maxW / w, maxH / h)
    return w * s to h * s
}

private class Layer(val id: Int, val url: String, val bmp: ImageBitmap, alpha: Float) {
    val alpha = Animatable(alpha)
}

/**
 * Image that crossfades when url changes (ui.jsx Crossfade).
 * A new image is decoded first, then laid on top and faded in over 420ms. Layers underneath keep their opacity,
 * so an interrupted fade never snaps; they are dropped once the top layer is fully shown.
 * The first image is shown straight away. onReady(url) fires once the new image is on screen. instant = no fade.
 */
@Composable
fun Crossfade(
    url: String?,
    modifier: Modifier = Modifier,
    instant: Boolean = false,
    onReady: ((String) -> Unit)? = null,
    colorFilter: ColorFilter? = null,
) {
    val ready by rememberUpdatedState(onReady)
    val scope = rememberCoroutineScope()
    val state = remember { object { var n = 0; var shown: String? = null; var reportedFirst = false } }
    val layers = remember {
        mutableStateListOf<Layer>().also { l ->
            val b = Images.peekBackdrop(url)
            if (url != null && b != null) { l += Layer(0, url, b, 1f); state.shown = url }
        }
    }
    LaunchedEffect(url) {
        if (url == null) { layers.clear(); state.shown = null; return@LaunchedEffect }
        if (state.shown == url) {
            if (!state.reportedFirst) { state.reportedFirst = true; ready?.invoke(url) }
            return@LaunchedEffect
        }
        val bmp = Images.backdrop(url) ?: return@LaunchedEffect
        val first = layers.isEmpty() && state.shown == null
        state.shown = url
        state.reportedFirst = true
        val fade = !instant && !first
        val l = Layer(++state.n, url, bmp, if (fade) 0f else 1f)
        while (layers.size > 4) layers.removeAt(0)
        layers += l
        ready?.invoke(url)
        if (!fade) {
            layers.removeAll { it !== l }
        } else {
            scope.launch {
                l.alpha.animateTo(1f, tween(420, easing = CssEase))
                if (layers.lastOrNull() === l) layers.removeAll { it !== l }
            }
        }
    }
    Box(modifier) {
        for (l in layers) {
            key(l.id) {
                Image(
                    bitmap = l.bmp,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.Center,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = l.alpha.value },
                )
            }
        }
    }
}

/** Loads a logo bitmap for a url (null while loading or when it fails). */
@Composable
fun rememberLogo(url: String?): Images.Bmp? {
    var b by remember(url) { mutableStateOf(Images.peekLogo(url)) }
    LaunchedEffect(url) {
        if (url != null && b == null) b = runCatching { Images.logo(url) }.getOrNull()
    }
    return b
}
