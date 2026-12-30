package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onGloballyPositioned
import im.wills.mirror.data.Item
import im.wills.mirror.data.img
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** LongOk: OK held. On a poster: the quick actions (QuickMenu). On Play or an episode: choose the source yourself. Elsewhere it acts as OK. */
enum class Key { Up, Down, Left, Right, Ok, Back, LongOk }
enum class Phase { Opening, Open, Closing }
enum class Dir { Open, Close }

/** A rectangle in canvas px. */
data class Rect(val x: Float, val y: Float, val w: Float, val h: Float) {
    fun lerp(o: Rect, t: Float) = Rect(x + (o.x - x) * t, y + (o.y - y) * t, w + (o.w - w) * t, h + (o.h - h) * t)
    /** Grown by [k] about its centre (a focused item drawn at its focus scale). */
    fun scaled(k: Float) = Rect(x - w * (k - 1) / 2, y - h * (k - 1) / 2, w * k, h * k)
}

val FULL = Rect(0f, 0f, Canvas.W, Canvas.H)

/** Track an element's rectangle in canvas px (like getBoundingClientRect on the scaled canvas). */
fun Modifier.trackRect(onRect: (Rect) -> Unit) = onGloballyPositioned { c ->
    val a = c.localToRoot(Offset.Zero)
    val b = c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat()))
    val k = Canvas.pxPerUnit
    onRect(Rect((a.x - Canvas.originX) / k, (a.y - Canvas.originY) / k, (b.x - a.x) / k, (b.y - a.y) / k).withoutSide())
}

/**
 * What an artwork card (or poster) shows right now, for the fly: its rectangle, and its logo (if on screen) as a
 * box relative to the card, or the title text fallback.
 */
class CardSnap(
    val rect: Rect,
    val logo: Images.Bmp? = null,
    /** Logo box relative to the card, as fractions of its width and height. */
    val logoBox: Rect? = null,
    val text: String? = null,
    /** Text fallback placement (canvas px inside the card) and size. */
    val textLeft: Float = ART_LOGO_LEFT,
    val textBottom: Float = ART_LOGO_BOTTOM,
    val textSize: Float = 44f,
    /** Opening from (or closing into) a poster rather than an artwork card: the poster image, its request size. */
    val poster: String? = null,
    val posterW: Float = 0f,
    val posterH: Float = 0f,
    val posterTop: Boolean = false,
) {
    val hasLogo get() = (logo != null && logoBox != null) || text != null
}

class SourcesArgs(
    val backdrop: String?, val title: String, val sub: String, val runtime: Int,
    val logo: String? = null,
    /** Episodes: the chosen episode's still, drawn under the logo. */
    val still: String? = null,
    val type: String = "movie",
    val imdb: String? = null,
    val season: Int = 0,
    val episode: Int = 0,
    /** Player: the stream picked in Sources (null = the mock player). */
    val stream: im.wills.mirror.data.Stream? = null,
    /** Opened by holding OK: always show the list, even with "Play the first source" on. */
    val manual: Boolean = false,
    /** Player: the sources to try next if this one doesn't start (Settings > Try the next source). */
    val alts: List<im.wills.mirror.data.Stream> = emptyList(),
    /** The title itself (for watch history: Home's Continue watching). */
    val item: Item? = null,
    /** Player: start here (seconds) instead of the saved resume point; -1 = resume as usual. Streams panel switches. */
    val startAt: Int = -1,
    /** Sources: the player's next / previous episode. Plays the first source straight away, from this addon if it has one. */
    val binge: String? = null,
    /** Player: this is the stream last used for this title (Resume with the last stream); if it fails, find sources. */
    val lastLink: Boolean = false,
    /** Sources: asked for by voice ([Voice]): plays the first source whatever Settings > Play the first source says. */
    val now: Boolean = false,
) {
    fun with(stream: im.wills.mirror.data.Stream?, sub: String = this.sub, alts: List<im.wills.mirror.data.Stream> = emptyList(), startAt: Int = -1, lastLink: Boolean = false) =
        SourcesArgs(backdrop, title, sub, runtime, logo, still, type, imdb, season, episode, stream, manual, alts, item, startAt, lastLink = lastLink)
    fun manual() = SourcesArgs(backdrop, title, sub, runtime, logo, still, type, imdb, season, episode, stream, true, alts, item)
}

sealed class Screen {
    data object Home : Screen()
    data class Details(val item: Item) : Screen()
    data object Settings : Screen()
    data class Browse(val section: String) : Screen()
    data object Search : Screen()
    data object Addons : Screen()
    data class Person(val id: Int, val face: String?) : Screen()
    data class Episodes(val item: Item) : Screen()
    class Sources(val args: SourcesArgs) : Screen()
    class Player(val args: SourcesArgs) : Screen()
    /** A title's trailer full screen (Details > Trailer). */
    data class TrailerFull(val item: Item) : Screen()
}

class Hero(val url: String, val bmp: ImageBitmap, val rect: Rect, val card: Boolean, val from: CardSnap? = null)

class Entry(val uid: Int, val screen: Screen, phase: Phase = Phase.Open, val hero: Hero? = null,
            /** Built behind the side menu, which does the fading. */
            still: Boolean = false) {
    var phase by mutableStateOf(phase)
    /** Details: its own backdrop is on screen (the fly can go). */
    var bgReady by mutableStateOf(false)
    /** Fading out over the screen below (Back from screens other than Details, or a replace). */
    var leaving by mutableStateOf(false)
    /** Fades in over the screen below. */
    var fadeIn by mutableStateOf(!still && screen !is Screen.Home && !(screen is Screen.Details && hero != null))
    /** How far it has faded in, or out as it leaves. */
    val vis = androidx.compose.runtime.mutableFloatStateOf(if (fadeIn) 0f else 1f)
    /** The card this screen would expand from / shrink back into, measured on demand. */
    var cardSnap: (() -> CardSnap?)? = null
    /** The shortest time between steps of a held arrow. */
    var repeatMs: () -> Long = { 90 }
    /** An arrow kept down (true, with every repeat) or let go (false): a page that scrolls by itself while it's held returns true. */
    var hold: ((Key, Boolean) -> Boolean)? = null
    /** Back to how it opens (its lists, not deep in a grid): the page is put away, kept for its next visit. */
    var putAway: () -> Unit = {}
    /** The poster under focus, for the pop-up a held OK opens; null when focus isn't on one. */
    var quick: (() -> QuickTarget?)? = null
}

class FlyState(val uid: Int, val dir: Dir, val bmp: ImageBitmap, val from: Rect, val to: Rect, val snap: CardSnap?, val key: String? = null) {
    val t = Animatable(0f)
    val radius = Animatable(if (dir == Dir.Open) 4f else 0f)
    /** The card's light shade. */
    val art = Animatable(if (dir == Dir.Open) 1f else 0f)
    /** The Details gradient. */
    val shade = Animatable(if (dir == Dir.Open) 0f else 1f)
    val logo = Animatable(if (dir == Dir.Open) 1f else 0f)
    /** Close: the moving image takes over only once the Details content has left. */
    var shown by mutableStateOf(dir == Dir.Open)
    /** Poster-shaped ends: the poster's own image over the backdrop (1 = all poster), so the hand-off is seamless. */
    val poster = Animatable(if (dir == Dir.Open) 1f else 0f)
}

/** Cast photo <-> person portrait morph. */
class MorphState(val dir: Dir, val url: String?, val from: Rect, val to: Rect, val face: String?) {
    val t = Animatable(0f)
}

/**
 * The screen stack (App.jsx). Only the top screen gets input; screens underneath stay alive so Back returns to the
 * same focus. Opening Details expands the artwork card into the full-screen backdrop (the "fly"); Back shrinks it.
 */
class Nav(private val scope: CoroutineScope) {
    private var uid = 0
    val stack = mutableStateListOf(Entry(++uid, Screen.Home))
    var fly by mutableStateOf<FlyState?>(null)
        private set
    var morph by mutableStateOf<MorphState?>(null)
        private set
    private var busy = false

    /** The quick actions pop-up, over whichever screen is on top (see QuickMenu). */
    var menu by mutableStateOf<QuickMenu?>(null)
        private set
    private var menuJob: kotlinx.coroutines.Job? = null
    internal fun showMenu(m: QuickMenu) { menuJob = null; if (fly == null && !busy) menu = m }
    internal fun closeMenu(m: QuickMenu? = menu) { if (menu === m) menu = null }

    /** The menu on the left edge, on every page. */
    val side = SideMenu(this, scope)
    /** When the last key came (uptime, ms). */
    var lastKey = 0L
    /** The key being handled is an arrow held down: it scrolls, but never opens the menu. */
    var held = false
    /** Nothing is moving between pages. */
    internal val still get() = fly == null && !busy && !homing && morph == null && menu == null && !top.leaving && top.phase == Phase.Open
    internal fun newEntry(s: Screen) = Entry(++uid, s, still = true)
    /** The menu's choice: [e] straight on top of Home (or Home itself). Returns the pages dropped, for [forget]. */
    internal fun goTo(e: Entry): List<Entry> {
        val drop = stack.filterIndexed { i, x -> i > 0 && x !== e }
        if (e !in stack) stack += e
        stack.removeAll(drop)
        return drop
    }
    internal fun forget(e: Entry) { handlers.remove(e.uid) }

    private val handlers = HashMap<Int, (Key) -> Boolean>()
    fun handler(uid: Int, h: (Key) -> Boolean) { handlers[uid] = h }

    val top get() = stack.last()

    /** Whether the card under the moving image must hide its own logo (the fly carries it). */
    fun logoHeld(e: Entry): Boolean {
        val f = fly ?: return false
        if (f.snap?.hasLogo != true) return false
        val i = stack.indexOf(e)
        if (i < 0 || i != stack.size - 2) return false
        return f.dir == Dir.Close || (f.dir == Dir.Open && top.phase == Phase.Opening)
    }

    /** A held arrow, for pages that move at their own even pace rather than by the remote's repeats (see [Entry.hold]). */
    fun hold(k: Key, down: Boolean): Boolean {
        val h = top.hold ?: return false
        if (!down) return h(k, false)
        if (side.open || !still) return false
        lastKey = android.os.SystemClock.uptimeMillis()
        return h(k, true)
    }

    /** Returns false when the key was not used (Back on Home's menu: leave the app). */
    fun key(k: Key): Boolean {
        lastKey = android.os.SystemClock.uptimeMillis()
        if (side.open) return side.key(k)
        val t = top
        if (fly != null || busy || t.phase != Phase.Open) return true
        // A leaving screen hands input to the screen below once it starts leaving.
        val live = stack.lastOrNull { !it.leaving } ?: t
        menuJob?.cancel(); menuJob = null // any key while it's still being prepared
        menu?.let { it.key(this, k); return true }
        if (k == Key.LongOk) live.quick?.invoke()?.let { q -> menuJob = QuickMenu.open(this, q, scope); return true }
        val kk = if (k == Key.LongOk && live.screen !is Screen.Details && live.screen !is Screen.Episodes) Key.Ok else k
        return handlers[live.uid]?.invoke(kk) ?: true
    }

    /**
     * Continue watching, and Settings > Skip the Details page: a poster plays straight away ([manual]: the source list
     * shows whatever the settings say). Movies play from the start (or resume); a
     * series plays the episode in progress, the one after the last finished, or its first episode.
     */
    fun play(item: Item, manual: Boolean = false) {
        val t = top
        if (fly != null || busy || t.leaving || t.phase != Phase.Open) return
        busy = true
        scope.launch {
            try {
                val tm = im.wills.mirror.data.Tmdb
                val d = tm.details(item.type, item.id)
                val args = if (item.type != "tv") sourcesArgs(item, d, null)
                else {
                    val last = im.wills.mirror.data.Library.lastEpisode(d.imdbId ?: d.item.title)
                    val ep = when {
                        last != null && !last.done -> tm.season(item.id, last.season).firstOrNull { it.n == last.episode }
                        last != null -> tm.season(item.id, last.season).firstOrNull { it.n == last.episode + 1 }
                            ?: d.seasons.firstOrNull { it.number > last.season }?.let { tm.season(item.id, it.number).firstOrNull() }
                        else -> null
                    } ?: d.seasons.firstOrNull()?.let { tm.season(item.id, it.number).firstOrNull() }
                    sourcesArgs(item, d, ep)
                }
                busy = false
                push(Screen.Sources(if (manual) args.manual() else args))
            } catch (e: Exception) {
                busy = false
                // can't reach TMDB: fall back to the Details page, which has its own retry
                stack += Entry(++uid, Screen.Details(item), Phase.Open)
            }
        }
    }

    /** What Sources needs for a movie, or for episode [ep] of a series. */
    internal fun sourcesArgs(item: Item, d: im.wills.mirror.data.Details, ep: im.wills.mirror.data.Episode?, now: Boolean = false) =
        if (item.type != "tv") SourcesArgs(img(item.backdrop), d.item.title, "", d.runtime.takeIf { it > 0 } ?: 110, logo = img(d.logo), type = "movie", imdb = d.imdbId, item = d.item, now = now)
        else SourcesArgs(img(ep?.still) ?: img(item.backdrop), d.item.title, if (ep != null) "S${ep.season} E${ep.n} · ${ep.name}" else "",
            ep?.runtime?.takeIf { it > 0 } ?: 45, logo = img(d.logo), still = img(ep?.still), type = "tv", imdb = d.imdbId, season = ep?.season ?: 0, episode = ep?.n ?: 0, item = d.item, now = now)

    /**
     * [Voice]: closes whatever is open, down to Home, so something else can play. A player saves its place and lets go of the
     * video before this returns. False: Mirror never came to rest.
     */
    internal suspend fun clear(): Boolean {
        if (TextEntry.active) TextEntry.stop()
        val ok = Voice.waitUntil(8000) {
            menuJob?.cancel(); menuJob = null; menu = null
            if (stack.size > 1) { if (!busy) home() } else if (side.open) side.reset()
            stack.size == 1 && fly == null && !busy && morph == null && !side.open && !top.leaving
        }
        repeat(2) { withFrameNanos { } } // the closed pages are gone from the screen too
        return ok
    }

    /** Back pressed twice quickly: straight home from however deep the chain of titles and people goes. */
    /** Black curtain over everything for the double-Back fade to Home (0 = clear). */
    val curtain = androidx.compose.animation.core.Animatable(0f)
    private var homing = false

    fun home() {
        // Will (round 12): a soft fade rather than a cut. The screen fades to black, the stack drops to Home under the
        // curtain (whatever animation was running is dropped there, unseen), and Home fades up.
        if (stack.size < 2 || homing) return
        homing = true
        menuJob?.cancel(); menuJob = null; menu = null
        scope.launch {
            try {
                curtain.animateTo(1f, androidx.compose.animation.core.tween(220, easing = CssEase))
                morph = null; fly = null; busy = false; side.reset()
                val drop = stack.subList(1, stack.size).toList()
                stack.removeAll(drop)
                drop.forEach { if (!side.keep(it)) handlers.remove(it.uid) }
                delay(60)
                curtain.animateTo(0f, androidx.compose.animation.core.tween(380, easing = CssEase))
            } finally { homing = false }
        }
    }

    fun push(screen: Screen) {
        val t = top
        if (fly != null || busy || t.leaving || t.phase != Phase.Open) return
        if (t.screen == screen) return // a repeated push of the same screen (double key press)
        // a section's page may be waiting already (see SideMenu.ready)
        stack += side.take(screen)?.also { it.vis.floatValue = 0f; it.fadeIn = true } ?: Entry(++uid, screen)
    }

    /**
     * Sources <-> Player: the new screen goes underneath [old] and the old one fades out over it. The new one is solid from
     * its first frame: fading in as well, it let the page further down (Home) show through for a moment. [old] may itself
     * still be covered by one that's leaving (a source found at once).
     */
    fun replace(screen: Screen, old: Entry = top) {
        val at = stack.indexOf(old)
        if (old.leaving || at < 0) return
        stack.add(at, Entry(++uid, screen).apply { fadeIn = false; vis.floatValue = 1f })
        old.leaving = true
        scope.launch { delay(300); stack.remove(old); handlers.remove(old.uid) }
    }

    /** Person from a cast photo: the photo travels to the portrait while the page fades in. */
    fun openPerson(id: Int, faceUrl: String?, faceKey: String?) {
        val t = top
        if (fly != null || busy || t.leaving || t.phase != Phase.Open || morph != null) return
        stack += Entry(++uid, Screen.Person(id, faceKey))
        // the focused photo is drawn 7% larger, so the morph starts (and later lands) at that size
        val from = faceKey?.let { faceRects[it] }?.scaled(FACE_FOCUS)
        if (from != null) {
            val m = MorphState(Dir.Open, faceUrl, from, PORTRAIT, faceKey)
            morph = m
            scope.launch {
                m.t.animateTo(1f, tween(MORPH_MS, easing = FlyEase))
                delay(60)
                if (morph === m) morph = null
            }
        }
    }

    /** [force]: the Details page even with Skip the Details page on (View Details in the pop-up). */
    fun open(item: Item, snap: CardSnap?, card: Boolean = true, force: Boolean = false) {
        if (!force && im.wills.mirror.data.Settings.skipDetails.value && !item.isPerson) { play(item); return }
        val t = top
        TrailerHandoff.opening = item.key // a trailer playing in this title's hero carries on into its Details page
        if (fly != null || busy || t.leaving || (t.screen is Screen.Details && t.phase != Phase.Open)) return
        val url = img(item.backdrop ?: item.poster)
        busy = true
        scope.launch {
            // the moving image needs the decoded backdrop; it is usually warm already
            val bmp = Images.peekBackdrop(url) ?: url?.let { withTimeoutOrNull(600) { runCatching { Images.backdrop(it) }.getOrNull() } }
            busy = false
            if (url == null || bmp == null || snap == null) {
                stack += Entry(++uid, Screen.Details(item), Phase.Open)
                return@launch
            }
            val e = Entry(++uid, Screen.Details(item), Phase.Opening, Hero(url, bmp, snap.rect, card = card, from = snap))
            stack += e
            val f = FlyState(e.uid, Dir.Open, bmp, snap.rect, FULL, snap, item.key)
            fly = f
            launch { f.t.animateTo(1f, tween(FLY_MS, easing = FlyEase)) }
            launch { f.radius.animateTo(0f, tween(FLY_MS, easing = CssEase)) }
            launch { f.art.animateTo(0f, tween(SHADE_MS, SHADE_DELAY, CssEase)) }
            launch { f.shade.animateTo(1f, tween(SHADE_MS, SHADE_DELAY, CssEase)) }
            launch { f.logo.animateTo(0f, tween(300, easing = CssEase)) }
            if (snap.poster != null) launch { f.poster.animateTo(0f, tween(FLY_MS * 2 / 5, easing = CssEase)) }
            delay((SHADE_DELAY + SHADE_MS + 30).toLong())
            e.phase = Phase.Open
            // keep the moving image until Details' own backdrop is painted underneath
            withTimeoutOrNull(500) { snapshotFlow { e.bgReady }.first { it } }
            // a trailer carried in the moving picture: keep it until Details has taken it over and drawn a frame
            if (TrailerHandoff.parked?.first == item.key) {
                withTimeoutOrNull(1500) { snapshotFlow { TrailerHandoff.parked?.first != item.key }.first { it } }
                repeat(4) { withFrameNanos { } }
            }
            withFrameNanos { }
            withFrameNanos { }
            if (fly === f) fly = null
        }
    }

    fun pop() {
        val s = stack
        if (s.size < 2 || fly != null || busy) return
        val t = s.last()
        if (t.leaving) return
        val sc = t.screen
        if (sc is Screen.Details) {
            if (t.phase != Phase.Open) return
            val hero = t.hero
            if (hero == null) { fadeOut(t); return }
            t.phase = Phase.Closing
            // Refresh the landing rect and logo from the card underneath, in case it changed.
            val under = s[s.size - 2]
            val fresh = if (hero.card) under.cardSnap?.invoke() else null
            val snap = fresh ?: hero.from ?: CardSnap(hero.rect)
            val f = FlyState(t.uid, Dir.Close, Images.peekBackdrop(hero.url) ?: hero.bmp, FULL, snap.rect, snap)
            fly = f
            scope.launch {
                // Details content sinks out first over its own backdrop; then the image takes over and shrinks.
                delay(CLOSE_DELAY.toLong())
                f.shown = true
                launch { f.t.animateTo(1f, tween(FLY_MS, easing = FlyEase)) }
                launch { f.radius.animateTo(4f, tween(FLY_MS, easing = CssEase)) }
                launch { f.art.animateTo(1f, tween(SHADE_MS, easing = CssEase)) }
                launch { f.shade.animateTo(0f, tween(SHADE_MS, easing = CssEase)) }
                launch { f.logo.animateTo(1f, tween(300, 200, CssEase)) }
                // into a poster: the poster's own image fades in over the shrinking backdrop, done just before it lands
                if (snap.poster != null) launch { f.poster.animateTo(1f, tween(FLY_MS * 55 / 100, FLY_MS * 35 / 100, CssEase)) }
                // keep the fly until its carried logo has fully faded in, so the hand-off never restarts the fade
                delay(maxOf(FLY_MS + 20, if (snap.hasLogo) 540 else 0).toLong())
                stack.remove(t)
                handlers.remove(t.uid)
                if (fly === f) fly = null
            }
        } else if (sc is Screen.Person && sc.face != null && morph == null) {
            val back = faceRects[sc.face]?.scaled(FACE_FOCUS)
            if (back != null) {
                val m = MorphState(Dir.Close, faceUrls[sc.face], PORTRAIT, back, sc.face)
                morph = m
                scope.launch { m.t.animateTo(1f, tween(MORPH_MS, easing = FlyEase)); delay(60); if (morph === m) morph = null }
            }
            fadeOut(t)
        } else fadeOut(t)
    }

    private fun fadeOut(t: Entry) {
        t.leaving = true
        scope.launch {
            delay(300)
            stack.remove(t)
            if (!side.keep(t)) handlers.remove(t.uid)
        }
    }

    /** Last known cast photo rectangles and urls, by face key, for the morph. */
    val faceRects = HashMap<String, Rect>()
    val faceUrls = HashMap<String, String?>()

    companion object {
        const val FLY_MS = 460
        const val SHADE_MS = 420
        const val SHADE_DELAY = 180
        const val CLOSE_DELAY = 300
        const val MORPH_MS = 480
        const val FACE_FOCUS = 1.07f
        val PORTRAIT = Rect(96f, 84f, 440f, 620f)
    }
}
