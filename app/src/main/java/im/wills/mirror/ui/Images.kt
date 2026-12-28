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
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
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
import kotlinx.coroutines.async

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
    private val logos = LruCache<String, Bmp>(32)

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

    /**
     * The quick backdrop: TMDB's w300 file decoded small. It's in memory in a few milliseconds, so backgrounds and
     * artwork change the instant focus moves however fast you scroll; the full image fades in over it once ready.
     */
    /** Any TMDB size of an image (original, w780...) maps to its one quick w300 file, so every page shares it. */
    private val sizeSeg = Regex("/t/p/[a-z0-9]+/")
    fun quickUrl(url: String) = url.replace(sizeSeg, "/t/p/w300/")
    fun quickRequest(url: String) =
        ImageRequest.Builder(app).data(quickUrl(url)).size(300, 169).scale(Scale.FILL).precision(Precision.INEXACT)
            .allowHardware(false).build() // its blurred copy is made from its pixels

    // Quick images live in their own small LRU (about 100 of them in 20 MB: Explore's two lists and a page of its grid),
    // so a page can hand one to the screen in the same frame focus moves: no request, no callback, nothing to wait for.
    private val quicks = object : LruCache<String, ImageBitmap>(20 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    /** Time for telling fast scrolling apart from single steps (a test swaps in its own clock). */
    var clock: () -> Long = { android.os.SystemClock.uptimeMillis() }
    fun peekQuick(url: String?): ImageBitmap? = url?.let { quicks.get(quickUrl(it)) }
    // Their blurred copies (page backgrounds): about 60 KB each, blurred once off the UI thread, so a background costs
    // the graphics chip no more than any small picture. A live blur of the whole screen ran again on every frame of every fade.
    private val blurs = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    fun peekBlur(url: String?): ImageBitmap? = url?.let { blurs.get(quickUrl(it)) }
    private suspend fun blur(url: String, b: ImageBitmap) {
        if (blurs.get(url) != null) return
        // .bg-blur: 48 px standard deviation on a 1920 px screen
        blurs.put(url, kotlinx.coroutines.withContext(Dispatchers.Default) { SoftBlur.blurredBitmap(b.asAndroidBitmap(), 48f * b.width / 1920f).asImageBitmap() })
    }

    /** The quick image, decoded, with its blurred copy. */
    suspend fun quick(url0: String): ImageBitmap? {
        val url = quickUrl(url0)
        quicks.get(url)?.let { blur(url, it); return it }
        val r = loader.execute(quickRequest(url).newBuilder().memoryCachePolicy(CachePolicy.DISABLED).build()) as? SuccessResult ?: return null
        val b = r.image.toBitmap().asImageBitmap()
        quicks.put(url, b)
        blur(url, b)
        return b
    }
    fun warmQuick(url: String?) { if (url != null && (peekQuick(url) == null || peekBlur(url) == null)) scope.launch { runCatching { quick(url) } } }

    /** Warm just the logo (its file name from TMDB, then the image). */
    fun warmLogo(it: Item) {
        scope.launch { runCatching { img(Tmdb.logo(it.type, it.id))?.let { u -> logo(u) } } }
    }

    /** Warm the backdrop and the logo (file and image) of an item. */
    fun warm(it: Item) {
        warmQuick(img(it.backdrop))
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
        img(d?.logo ?: runCatching { Tmdb.logo(it.type, it.id) }.getOrNull())?.let { u -> runCatching { logo(u) } }
        val face = (140 * Canvas.pxPerUnit).toInt()
        d?.cast?.take(6)?.forEach { c -> img(c.photo)?.let { u -> runCatching { loader.execute(posterRequest(u, face, face)) } } }
    }

    /**
     * Focus has settled on a cast photo: fetch that person's page (data, portrait, blurred background, the first
     * page of posters) so the photo-to-portrait animation runs on a page that is already in memory.
     */
    suspend fun prefetchPerson(id: Int, face: String?) {
        val k = Canvas.pxPerUnit
        face?.let { u -> runCatching { loader.execute(posterRequest(u, (440 * k).toInt(), (620 * k).toInt())) } }
        val p = runCatching { Tmdb.person(id) }.getOrNull() ?: return
        img(p.backdrop)?.let { u -> runCatching { quick(u) } }
        if (face == null) img(p.profile)?.let { u -> runCatching { loader.execute(posterRequest(u, (440 * k).toInt(), (620 * k).toInt())) } }
        p.credits.take(10).forEach { c -> img(c.poster)?.let { u -> runCatching { loader.execute(posterRequest(u, (172 * k).toInt(), (258 * k).toInt())) } } }
    }

    /** Decode a page of posters at the size a row draws them (canvas px), so they're in memory before they show. */
    fun warmPosters(items: List<Item>, w: Float, h: Float) {
        val k = Canvas.pxPerUnit
        for (it in items) img(it.poster)?.let { u -> scope.launch { runCatching { loader.execute(posterRequest(u, w.spx.toInt(), h.spx.toInt())) } } }
    }

    /** Every one of these posters is decoded: they'd show in the same frame. */
    fun postersReady(items: List<Item>, w: Float): Boolean {
        val have = loader.memoryCache?.keys?.mapTo(HashSet()) { it.key } ?: return false
        return items.all { val u = img(it.poster); u == null || sized(u, w.spx.toInt()) in have }
    }

    /** Fetch posters onto the box's storage only (they take no memory; showing them is then a few ms each). */
    suspend fun stockPosters(items: List<Item>, w: Float, h: Float) {
        for (it in items) img(it.poster)?.let { u ->
            runCatching { loader.execute(posterRequest(u, w.spx.toInt(), h.spx.toInt()).newBuilder().size(8, 12).precision(Precision.INEXACT).memoryCachePolicy(CachePolicy.DISABLED).build()) }
        }
    }

    /** [warmPosters], waiting until every one is decoded. */
    suspend fun warmPostersNow(items: List<Item>, w: Float, h: Float) = kotlinx.coroutines.coroutineScope {
        items.mapNotNull { img(it.poster) }.map { u -> async { runCatching { loader.execute(posterRequest(u, w.spx.toInt(), h.spx.toInt())) } } }.forEach { d -> d.await() }
    }

    /** [warmPostersNow] for landscape cards: their pictures (TMDB paths) at the size the row draws them. */
    suspend fun warmStillsNow(paths: List<String?>, w: Float, h: Float) = kotlinx.coroutines.coroutineScope {
        paths.mapNotNull { img(it) }.map { u -> async { runCatching { loader.execute(posterRequest(u, w.spx.toInt(), h.spx.toInt())) } } }.forEach { d -> d.await() }
    }

    /** Fetch an episode still ahead of time: decoded into memory when [decode], otherwise only onto the disk. */
    suspend fun prefetchStill(url: String, wPx: Int, hPx: Int, decode: Boolean) {
        val r = posterRequest(url, wPx, hPx).newBuilder()
        if (!decode) r.memoryCachePolicy(coil3.request.CachePolicy.DISABLED)
        runCatching { loader.execute(r.build()) }
    }

    /** Settings > Clear image cache: every downloaded and decoded image (they download again as needed). */
    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    /** Settings > Clear cache: images, and anything else in Mirror's cache folder (old update files, player leftovers). */
    fun clearCache() {
        trim()
        runCatching { loader.diskCache?.clear() }
        Tmdb.clearApiCache()
        runCatching { app.cacheDir.listFiles()?.forEach { f -> if (f.name != "img" && f.name != "api") f.deleteRecursively() } }
    }

    /** Everything in Mirror's cache folder, in MB (what Android's app info calls cache). */
    fun cacheMb(): Int = (folderSize(app.cacheDir) / (1024 * 1024)).toInt()

    private fun folderSize(f: java.io.File): Long = if (f.isFile) f.length() else (f.listFiles()?.sumOf { folderSize(it) } ?: 0L)

    /** Pages kept ready off screen go too (set by MainActivity). */
    var onTrim: (low: Boolean) -> Unit = {}
    /** A small box (Android's own low-RAM flag): pages are built when they're visited, not ahead. */
    val lowMemory by lazy { (app.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice }

    /** The system is short of memory: let go of decoded images (they reload from the disk cache). */
    fun trim(low: Boolean = false) {
        onTrim(low)
        backdrops.evictAll()
        logos.evictAll()
        quicks.evictAll()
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
    quick: Boolean = true,
    /** Wait this long before decoding a full image that isn't ready (the quick one shows meanwhile). -1 = automatic:
     *  only while the image is changing fast (steps under 250 ms apart), so fast scrolling never queues full decodes. */
    fullDelay: Long = -1,
    /** Fade-in time of the full image. */
    fadeMs: Int = 420,
) {
    val ready by rememberUpdatedState(onReady)
    val scope = rememberCoroutineScope()
    val state = remember { object { var n = 0; var shown: String? = null; var reportedFirst = false; var lastChange = 0L } }
    val layers = remember {
        mutableStateListOf<Layer>().also { l ->
            val b = Images.peekBackdrop(url)
            if (url != null && b != null) { l += Layer(0, url, b, 1f); state.shown = url }
        }
    }
    LaunchedEffect(url) {
        // Will (round 13): the art keeps up with scrolling, however fast. While focus is still moving (steps under
        // 250 ms apart) the old full image goes at once and the new full one waits for focus to rest.
        val now = Images.clock()
        val rapid = now - state.lastChange < 250
        state.lastChange = now
        if (url == null) { layers.clear(); state.shown = null; return@LaunchedEffect }
        if (state.shown == url) {
            if (!state.reportedFirst) { state.reportedFirst = true; ready?.invoke(url) }
            return@LaunchedEffect
        }
        // Not decoded yet: the previous image steps aside at once, so the quick (small) version of the new one shows
        // straight away underneath while the full one decodes.
        if (quick && Images.peekBackdrop(url) == null && layers.isNotEmpty()) {
            val old = layers.toList()
            state.shown = null
            if (rapid) layers.clear() else scope.launch {
                old.forEach { l -> launch { l.alpha.animateTo(0f, tween(110, easing = CssEase)) } }
                kotlinx.coroutines.delay(150)
                layers.removeAll { it in old && it.alpha.value == 0f }
            }
        }
        val wait = if (fullDelay >= 0) fullDelay else if (rapid) 200L else 0L
        if (wait > 0 && quick && Images.peekBackdrop(url) == null) kotlinx.coroutines.delay(wait)
        val bmp = Images.backdrop(url) ?: return@LaunchedEffect
        val first = layers.isEmpty() && state.shown == null && !quick
        state.shown = url
        state.reportedFirst = true
        // while focus is moving, an image that's already decoded goes straight up (no fade to trail behind)
        val fade = !instant && !first && !rapid
        val l = Layer(++state.n, url, bmp, if (fade) 0f else 1f)
        while (layers.size > 4) layers.removeAt(0)
        layers += l
        ready?.invoke(url)
        if (!fade) {
            layers.removeAll { it !== l }
        } else {
            scope.launch {
                l.alpha.animateTo(1f, tween(if (rapid) minOf(fadeMs, 180) else fadeMs, easing = CssEase))
                if (layers.lastOrNull() === l) layers.removeAll { it !== l }
            }
        }
    }
    Box(modifier) {
        if (quick && url != null) QuickArt(url, Modifier.fillMaxSize(), colorFilter)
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

/**
 * The small, instant version of a backdrop (see [Images.quickRequest]). When it's already decoded (pages warm every
 * title in view) it swaps in the very frame the url changes. A single step fades over 110 ms; while focus is moving
 * fast (steps under 250 ms apart) it swaps outright, so the art never trails behind the focus.
 */
private class QuickState {
    var url: String? = null
    var bmp: ImageBitmap? = null
    var prev: ImageBitmap? = null
    var anim: Animatable<Float, *>? = null
    var last = 0L
    var gen by mutableStateOf(0)
    fun swap(u: String?, b: ImageBitmap?) {
        val now = Images.clock()
        val rapid = now - last < 250
        last = now
        prev = if (rapid || bmp == null || b == null) null else bmp
        anim = if (prev != null) Animatable(0f) else null
        url = u; bmp = b
        gen++
    }
}

@Composable
fun QuickArt(url: String?, modifier: Modifier = Modifier, colorFilter: ColorFilter? = null,
             /** The blurred copy instead (page backgrounds). */
             blurred: Boolean = false,
             /** Blurred less than that: this much (CSS px on a 1920 px screen, standard deviation). */
             softBlur: Float = 0f) {
    val st = remember { QuickState() }
    var loaded by remember { mutableStateOf(0) }
    loaded // a finished load recomposes, which swaps the image in below
    if (url != st.url) {
        val b = if (blurred) Images.peekBlur(url) else Images.peekQuick(url)
        if (url == null || b != null) st.swap(url, b)
    }
    LaunchedEffect(url) { if (url != null && st.url != url && runCatching { Images.quick(url) }.getOrNull() != null) loaded++ }
    val gen = st.gen
    LaunchedEffect(gen) {
        val a = st.anim ?: return@LaunchedEffect
        a.animateTo(1f, tween(110, easing = CssEase))
        if (st.gen == gen) { st.prev = null; st.anim = null; loaded++ }
    }
    // about a millisecond, once per picture
    fun soft(b: ImageBitmap) = if (softBlur <= 0f) b else SoftBlur.blurred("q" + System.identityHashCode(b), b, softBlur * b.width / 1920f)
    Box(modifier) {
        st.prev?.let { Image(soft(it), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = colorFilter) }
        st.bmp?.let { b ->
            val a = st.anim
            Image(soft(b), null, Modifier.fillMaxSize().graphicsLayer { alpha = a?.value ?: 1f }, contentScale = ContentScale.Crop, colorFilter = colorFilter)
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
