package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.Library
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The five places, in menu order. */
internal class Section(val label: String, val screen: Screen)
internal val SECTIONS = listOf(
    Section("Home", Screen.Home),
    Section("Explore", Screen.Browse("explore")),
    Section("Search", Screen.Search),
    Section("Library", Screen.Browse("saved")),
    Section("Settings", Screen.Settings),
)

/**
 * The side menu (round 22 "Edge rail, always open", with Will's round 23 changes). Hidden until Left is pressed with
 * nothing further left to go to, on every page but the player; on Home, Back opens it too. While it's open the page
 * steps back to the right ([sidePage]), so nothing is covered or cut off.
 *
 * Resting on a button fades its page in behind the menu. That page is a real [Entry], kept in [extra] until you either
 * enter it (Right or OK: it takes the place of what was open) or leave with Back (everything is as it was).
 */
class SideMenu(private val nav: Nav, private val scope: CoroutineScope) {
    var open by mutableStateOf(false)
        private set
    var sel by mutableIntStateOf(0)
        private set
    /** 0 = away, 1 = fully open. */
    val t = Animatable(0f)

    /** The page shown instead of the stack's top one (null: the stack as usual), and the one it's fading in over. */
    var peek by mutableStateOf<Entry?>(null)
        private set
    var prev by mutableStateOf<Entry?>(null)
        private set
    var fade by mutableFloatStateOf(1f)
        private set
    /** Pages alive for the menu only: those rested on, and one fading out after a choice. */
    val extra = mutableStateListOf<Entry>()

    /** Will's original Home (Settings > Developer) brings its own menu, so this one stays away. */
    val enabled get() = !Settings.originalHome.value

    private var byBack = false
    /** Focus has been moved to another button: from then on every button shows its own page. */
    private var moved = false
    private var rest: Job? = null
    private var switching: Job? = null
    private var settling = false

    /** False when it can't open now (a held arrow running into the edge, something still animating). */
    fun show(back: Boolean = false): Boolean {
        if (!enabled || open || settling || nav.held || !nav.still) return false
        byBack = back; moved = false
        sel = nav.stack.map { e -> SECTIONS.indexOfFirst { it.screen == e.screen } }.last { it >= 0 }
        open = true
        scope.launch { t.animateTo(1f, tween(OPEN_MS, easing = FlyEase)) }
        warmAround()
        return true
    }

    /** Returns false for "leave the app": Back on Home opened the menu, and Back is pressed again. */
    internal fun key(k: Key): Boolean {
        when (k) {
            Key.Up -> move(sel - 1)
            Key.Down -> move(sel + 1)
            Key.Left -> {}
            Key.Right -> settle(target(moved))
            // on a title's page, OK on the untouched button goes to that section itself
            Key.Ok, Key.LongOk -> settle(target(true))
            Key.Back -> if (byBack && !moved) return false else settle(null)
        }
        return true
    }

    private fun move(i: Int) {
        if (i !in SECTIONS.indices) return
        sel = i; moved = true
        warmAround()
        // skimming past a button doesn't build its page; resting on it for a moment does
        rest?.cancel()
        rest = scope.launch {
            delay(REST_MS)
            if (switching?.isActive != true) switching = scope.launch {
                while (open) { val e = target(moved); if (e === peek) break; swap(e) }
            }
        }
    }

    /** The page button [sel] stands for; null = the page already open. */
    private fun target(own: Boolean): Entry? {
        if (!own) return null
        val s = SECTIONS[sel].screen
        val e = nav.stack.lastOrNull { it.screen == s }
        if (e != null) return e.takeIf { it !== nav.top }
        return extra.firstOrNull { it.screen == s } ?: nav.newEntry(s).also { extra += it }
    }

    private suspend fun swap(e: Entry?) {
        fade = 0f
        prev = peek; peek = e
        // a page being built takes a long first frame: start the fade after it
        withFrameNanos { }; withFrameNanos { }
        animate(fade, 1f, animationSpec = tween(FADE_MS, easing = CssEase)) { v, _ -> fade = v }
        prev = null
    }

    /** Close, on [to] (null: the page the menu was opened from). It takes keys straight away, while it finishes fading in. */
    private fun settle(to: Entry?) {
        rest?.cancel(); switching?.cancel()
        open = false; settling = true
        scope.launch { t.animateTo(0f, tween(CLOSE_MS, easing = FlyEase)) }
        val old = nav.top
        val same = to === peek // it's already the page on show (perhaps still fading in)
        if (!same) { fade = 0f; prev = peek ?: old; peek = to }
        val gone = if (to == null) emptyList() else nav.goTo(to)
        val keep = prev
        extra.retainAll { it === keep }
        if (keep != null && keep !in nav.stack && keep !in extra) extra += keep
        scope.launch {
            try {
                if (!same) { withFrameNanos { }; withFrameNanos { } }
                animate(fade, 1f, animationSpec = tween(FADE_MS, easing = CssEase)) { v, _ -> fade = v }
            } finally {
                peek = null; prev = null; extra.clear(); settling = false
                gone.forEach { nav.forget(it) }
            }
        }
    }

    /** Back twice: Home, whatever was open (under the curtain). */
    internal fun reset() {
        rest?.cancel(); switching?.cancel()
        open = false; peek = null; prev = null; extra.clear(); fade = 1f
        scope.launch { t.snapTo(0f) }
    }

    /** How visible page [e] is, before its own fades; null = up to the stack. */
    internal fun alphaOf(e: Entry): Float? {
        val p = peek
        return when {
            e === p -> fade
            e === prev -> if (p != null) 1f else 1f - fade
            e !in nav.stack -> 0f
            p != null && fade >= 1f -> 0f // fully covered
            else -> null
        }
    }
    internal fun zOf(e: Entry): Float? = if (e === peek) 801f else if (e === prev) 800f else null

    /** The pages either side of focus get their first screen ready, so they fade in complete. */
    private fun warmAround() { for (i in intArrayOf(sel, sel + 1, sel - 1)) SECTIONS.getOrNull(i)?.let { warm(it.screen) } }
    private fun warm(s: Screen) {
        when (s) {
            Screen.Browse("explore") -> explorePreload(scope)
            Screen.Search -> scope.launch { runCatching { Tmdb.trendingAll() }.getOrNull()?.let { Images.warmPosters(it.take(L_PER), L_W, L_H) } }
            Screen.Browse("saved") -> scope.launch {
                val first = Library.saved.take(L_PER)
                first.forEach { Images.warmQuick(img(it.backdrop)); Images.warmLogo(it) }
                Images.warmPosters(first, L_W, L_H)
                Tmdb.warmInfo(first)
            }
            else -> {}
        }
    }

    companion object {
        const val OPEN_MS = 420
        const val CLOSE_MS = 360
        const val FADE_MS = 180
        const val REST_MS = 110L
    }
}

// ---------- the page beside the menu ----------

/** Where pages start while the menu is open (their usual 72 px margin moves here), and the edge that stays put. */
private const val PAGE_X = 300f
private const val PAGE_RIGHT = 1920f - 72f
internal const val SIDE_K = (PAGE_RIGHT - PAGE_X) / (PAGE_RIGHT - 72f) // ≈ .87

/**
 * A page's content (everything but its backdrop) steps back to make room for the menu: scaled about the right margin,
 * so whole rows stay whole and the right edge doesn't move. Only a layer changes, nothing is laid out again.
 */
fun Modifier.sidePage(nav: Nav): Modifier = graphicsLayer {
    val k = 1f - (1f - SIDE_K) * nav.side.t.value
    Canvas.sideK = k
    scaleX = k; scaleY = k
    transformOrigin = TransformOrigin(PAGE_RIGHT / Canvas.W, .5f)
}

/** A list that runs off the bottom of the screen ends above it while the page is stepped back: it fades out there instead. */
fun Modifier.sideFade(nav: Nav): Modifier = graphicsLayer {
    compositingStrategy = if (nav.side.t.value > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithContent {
    drawContent()
    val t = nav.side.t.value
    if (t > 0f) drawRect(Brush.verticalGradient(.86f to Color.Black, .97f to Color.Black.copy(alpha = 1f - t)), blendMode = BlendMode.DstIn)
}

/** Undoes [sidePage] on a measured rectangle: where it is with the menu away. */
internal fun Rect.withoutSide(): Rect {
    val k = Canvas.sideK
    if (k == 1f) return this
    return Rect(PAGE_RIGHT + (x - PAGE_RIGHT) / k, Canvas.H / 2 + (y - Canvas.H / 2) / k, w / k, h / k)
}

// ---------- the menu itself ----------

private const val MENU_X = 72f
private const val STEP = 76f
private const val TEXT = 42f
private const val CLOCK = 75f
/** The clock's digits line up with the top of the page beside it. */
private const val CLOCK_Y = Canvas.H / 2 - (Canvas.H / 2 - 72f) * SIDE_K

@Composable
fun SideMenuLayer(nav: Nav) {
    val side = nav.side
    if (!side.enabled) return
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = side.t.value }) {
        // over a title's full-screen art the words need a darker edge; on the blurred pages it barely shows
        Box(Modifier.fillMaxHeight().width(560.px).background(Brush.horizontalGradient(0f to Color.Black.copy(.55f), .5f to Color.Black.copy(.35f), 1f to Color.Transparent)))
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = -110f.spx * (1f - side.t.value) }) {
            Clock(Modifier.offset(MENU_X.px, CLOCK_Y.px), size = CLOCK, dateSize = 20f, shortDate = true)
            SECTIONS.forEachIndexed { i, s ->
                val on = i == side.sel
                val color by animateColorAsState(if (on) Color.White else Ink60, tween(180, easing = CssEase), label = "sm")
                val scale by animateFloatAsState(if (on) 1.07f else 1f, tween(220, easing = Ease), label = "sms")
                val mid = Canvas.H / 2 + (i - (SECTIONS.size - 1) / 2f) * STEP
                Box(Modifier.offset(MENU_X.px, (mid - STEP / 2).px).height(STEP.px).graphicsLayer {
                    scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f)
                }, contentAlignment = Alignment.CenterStart) { T(s.label, TEXT, colorProducer = { color }) }
            }
        }
    }
}
