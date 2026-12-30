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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** The five places, in menu order. */
/** [icon]: Lucide's (ISC licence), 24 x 24, as SVG path data. */
internal class Section(val label: String, val screen: Screen, vararg icons: String) { val icon = icons.toList() }
internal val SECTIONS = listOf(
    Section("Home", Screen.Home,
        "M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8",
        "M3 10a2 2 0 0 1 .709-1.528l7-6a2 2 0 0 1 2.582 0l7 6A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"),
    Section("Explore", Screen.Browse("explore"),
        "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0",
        "m16.24 7.76-1.804 5.411a2 2 0 0 1-1.265 1.265L7.76 16.24l1.804-5.411a2 2 0 0 1 1.265-1.265z"),
    Section("Search", Screen.Search,
        "m21 21-4.34-4.34",
        "M3 11a8 8 0 1 0 16 0a8 8 0 1 0-16 0"),
    Section("Library", Screen.Browse("saved"),
        "M17 3a2 2 0 0 1 2 2v15a1 1 0 0 1-1.496.868l-4.512-2.578a2 2 0 0 0-1.984 0l-4.512 2.578A1 1 0 0 1 5 20V5a2 2 0 0 1 2-2z"),
    Section("Settings", Screen.Settings,
        "M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33 4.033 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915",
        "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0"),
)

/**
 * The side menu (round 22 "Edge rail, always open", with Will's round 23 changes). Hidden until Left is pressed with
 * nothing further left to go to, on every page but the player; on Home, Back opens it too. While it's open the page
 * steps back to the right ([sidePage]), so nothing is covered or cut off.
 *
 * Resting on a button fades its page in behind the menu, and Right, OK or Back lands on it (Will, v42). The five
 * sections' pages are real [Entry]s, built while the remote is quiet ([ready]) and kept for good, on the stack or in
 * [extra]: showing one is only a fade, the first time too.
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
    /** Pages alive off the stack: the sections' pages waiting for a visit, and one fading out after a choice. */
    val extra = mutableStateListOf<Entry>()

    /** The section [e] is the page of, or -1. */
    private fun sectionOf(e: Entry) = SECTIONS.indexOfFirst { it.screen == e.screen }

    /**
     * Builds the sections' pages that aren't there yet, one at a time, each once the remote has been quiet for a moment (a
     * page takes a long frame to build). With the menu open the ones around focus come first.
     */
    suspend fun ready() {
        while (true) {
            val quiet = if (open) 260L else 1200L
            val wait = nav.lastKey + quiet - android.os.SystemClock.uptimeMillis()
            if (wait > 0) { delay(wait); continue }
            val next = if (!nav.still || Greeting.phase.value != GreetPhase.Done || settling || switching?.isActive == true || Images.lowMemory || android.os.SystemClock.uptimeMillis() < notBefore || nav.top.screen.let { it is Screen.Player || it is Screen.Sources || it is Screen.TrailerFull }) null
                else missing().minByOrNull { s -> kotlin.math.abs(SECTIONS.indexOfFirst { it.screen == s } - (if (open) sel else 0)) }
            if (next != null) { warm(next); extra += nav.newEntry(next); withFrameNanos { } }
            delay(if (next != null) 200 else 600)
        }
    }

    private fun missing() = SECTIONS.map { it.screen }.filter { s -> nav.stack.none { it.screen == s } && extra.none { it.screen == s } }

    /** What the pages open on starts loading (titles, posters, artwork), all in the background. */
    fun preload() { if (enabled) SECTIONS.forEach { warm(it.screen) } }
    /** Every page built behind the greeting's still words (Will, v43), one at a time, so the menu is quick from the first press. */
    suspend fun buildAll(step: (Float) -> Unit = {}) {
        if (!enabled || Images.lowMemory) return
        val all = missing()
        all.forEachIndexed { i, s -> step((i + 1f) / all.size); extra += nav.newEntry(s); repeat(3) { withFrameNanos { } } }
    }

    /** A section's page has left the stack: kept, back to how it opens. False: not one to keep. */
    internal fun keep(e: Entry): Boolean {
        if (sectionOf(e) < 0 || extra.any { it !== e && it.screen == e.screen }) return false
        e.putAway(); e.leaving = false; e.vis.floatValue = 1f
        if (e !in extra) extra += e
        return true
    }
    /** The page kept for [s], taken out to go on the stack. */
    internal fun take(s: Screen): Entry? = extra.firstOrNull { it.screen == s && it !== peek && it !== prev }?.also { extra -= it }

    private var notBefore = 0L
    /** Let go of the pages nobody is looking at. [low]: memory is short, so they aren't built again for ten minutes. */
    fun trim(low: Boolean) {
        if (low) notBefore = android.os.SystemClock.uptimeMillis() + 600_000L
        if (!open && !settling) { val gone = extra.toList(); extra.clear(); gone.forEach { nav.forget(it) } } }

    /** Will's original Home (Settings > Developer) brings its own menu, so this one stays away. */
    val enabled get() = !Settings.originalHome.value

    // ---- Sides switched (Settings > Developer; Will, round 25): Home's large clock and buttons are this menu, enlarged.
    // They stand on Home's main screen all the time, with focus or without, and grow or shrink as you move to or from it.
    val switched get() = im.wills.mirror.BuildConfig.SIDES_SWITCHED && enabled && Settings.sidesSwitched.value
    /** Whether Home's rows are open (set by Home). */
    var homeRows by mutableStateOf<() -> Boolean>({ false })
    /** The page on show, or being moved to, is Home's main screen: the buttons are, or are becoming, large. */
    val big: Boolean get() = switched && !homeRows() && (if (open && moved) sel == 0 else under().screen == Screen.Home)
    /** The page on top, or the one a leaving page is uncovering. */
    private fun under(): Entry { val s = nav.stack; val e = s.last(); return if (s.size > 1 && (e.leaving || e.phase == Phase.Closing)) s[s.size - 2] else e }
    /** 0 = the menu's size, 1 = Home's. */
    val grow = Animatable(1f)
    /** How far the menu is in view: [t], but on Sides switched it's also there while Home is at rest. */
    private val seen = Animatable(0f)
    val shown get() = if (switched) seen.value else t.value
    /** Title pages grow out of Home's art and shrink back into it: the buttons only fade then. */
    var soft by mutableStateOf(false)
        private set
    /** Where the page beside the menu starts. */
    fun pageEdge() = if (switched) PAGE_X + (PAGE_X_BIG - PAGE_X) * grow.value else PAGE_X

    /** Runs the two while Sides switched is on. */
    internal suspend fun drive() = kotlinx.coroutines.coroutineScope {
        // nothing to grow while the menu is away: it comes in at the right size. Leaving, it keeps the size it had.
        launch { snapshotFlow { if (open || big) big else null }.collectLatest { b ->
            val to = when (b) { null -> return@collectLatest; true -> 1f; false -> 0f }
            if (seen.value < .02f) grow.snapTo(to) else grow.animateTo(to, tween(OPEN_MS, easing = FlyEase))
        } }
        launch { snapshotFlow { open || big }.collectLatest { on ->
            soft = (if (on) big else grow.value > .5f) && sectionOf(nav.top) < 0
            if (on) seen.animateTo(1f, if (soft) tween(300, if (nav.top.phase == Phase.Closing) Nav.CLOSE_DELAY else 0, CssEase) else tween(OPEN_MS, easing = FlyEase))
            else seen.animateTo(0f, if (soft) tween(200, easing = CssEase) else tween(CLOSE_MS, easing = FlyEase))
        } }
    }
    /** Home is out of sight behind another section's page: the next visit starts at its main screen. */
    private fun restHome() { if (switched) nav.stack.first().putAway() }

    private var byBack = false
    /** Focus has been moved to another button: from then on every button shows its own page. */
    private var moved by mutableStateOf(false)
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
            // Will (v42): Back lands on the page you're looking at, like Right
            Key.Back -> if (byBack && !moved) return false else settle(target(moved))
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
        if (e != null && e.screen != Screen.Home) restHome()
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
        if (to != null) extra -= to
        // pages dropped from the stack: sections are kept, others go once they've faded out
        for (e in gone) if (sectionOf(e) >= 0 && extra.none { it.screen == e.screen } && e !in extra) extra += e
        if (keep != null && keep !in nav.stack && keep !in extra) extra += keep
        scope.launch {
            try {
                if (!same) { withFrameNanos { }; withFrameNanos { } }
                animate(fade, 1f, animationSpec = tween(FADE_MS, easing = CssEase)) { v, _ -> fade = v }
            } finally {
                peek = null; prev = null; settling = false
                if (sectionOf(nav.top) > 0) restHome()
                gone.forEach { if (!(it in extra && keep(it))) { extra -= it; nav.forget(it) } }
            }
        }
    }

    /** Back twice: Home, whatever was open (under the curtain). */
    internal fun reset() {
        rest?.cancel(); switching?.cancel()
        open = false; peek = null; prev = null; fade = 1f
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
    internal fun warm(s: Screen) {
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
/** The same beside Home's large buttons (Sides switched). */
internal const val PAGE_X_BIG = 480f
private const val PAGE_RIGHT = 1920f - 72f
internal const val SIDE_K = (PAGE_RIGHT - PAGE_X) / (PAGE_RIGHT - 72f) // ≈ .87

/**
 * A page's content (everything but its backdrop) steps back to make room for the menu: scaled about the right margin,
 * so whole rows stay whole and the right edge doesn't move. Only a layer changes, nothing is laid out again.
 */
fun Modifier.sidePage(nav: Nav): Modifier = graphicsLayer {
    val k = 1f - (nav.side.pageEdge() - 72f) / (PAGE_RIGHT - 72f) * nav.side.t.value
    Canvas.sideK = k
    stepBack(k)
}

private fun androidx.compose.ui.graphics.GraphicsLayerScope.stepBack(k: Float) {
    scaleX = k; scaleY = k
    transformOrigin = TransformOrigin(PAGE_RIGHT / Canvas.W, .5f)
}

/** [sidePage] for Home on Sides switched: its main screen has room for the buttons already, only its open rows ([rows], 0 to 1) step back. */
internal fun Modifier.sideHome(nav: Nav, rows: () -> Float): Modifier = graphicsLayer { stepBack(1f - (1f - SIDE_K) * nav.side.t.value * rows()) }

/** Focus shows on [e]: it's on the stack and the menu isn't open. Pages waiting off the stack don't notice the menu at all. */
@Composable
fun Nav.focusOn(e: Entry): androidx.compose.runtime.State<Boolean> =
    androidx.compose.runtime.remember(e) { androidx.compose.runtime.derivedStateOf { e in stack && !side.open } }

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

/** The icons are on (Settings > Menu icons): they stand for the way to the menu, so the pages' own left arrows stay away. */
internal fun sideIcons() = Settings.menuIcons.value && !Settings.originalHome.value

private const val ICON = 28f

/** The one place that decides whether the icons show on the page that's open. */
private fun iconsOn(nav: Nav) = sideIcons() && !nav.side.big && nav.stack.last().screen.let { it !is Screen.Player && it !is Screen.TrailerFull }

/** The menu while it's away (Will, v43): its icons down the middle of the left margin, level with its words, the open page's one white. */
@Composable
private fun SideIcons(nav: Nav) {
    val side = nav.side
    val show by remember { derivedStateOf { iconsOn(nav) } }
    val vis = animateFloatAsState(if (show) 1f else 0f, tween(250, easing = CssEase), label = "si")
    val at by remember { derivedStateOf { nav.stack.map { e -> SECTIONS.indexOfFirst { it.screen == e.screen } }.lastOrNull { it >= 0 } ?: 0 } }
    // they leave towards the menu's words as it opens
    Box(Modifier.fillMaxSize().graphicsLayer { val t = side.shown; alpha = vis.value * (1f - 2.5f * t).coerceIn(0f, 1f); translationX = 70f.spx * t; compositingStrategy = CompositingStrategy.ModulateAlpha }) {
        SECTIONS.forEachIndexed { i, s ->
            val a = animateFloatAsState(if (i == at) 1f else .45f, tween(200, easing = CssEase), label = "sia")
            val y = Canvas.H / 2 + (i - (SECTIONS.size - 1) / 2f) * STEP
            Lucide(s.icon, ICON, Color.White, Modifier.offset((72f / 2 - ICON / 2).px, (y - ICON / 2).px).graphicsLayer { alpha = a.value; compositingStrategy = CompositingStrategy.ModulateAlpha })
        }
    }
}

@Composable
fun SideMenuLayer(nav: Nav) {
    val side = nav.side
    if (!side.enabled) return
    SideIcons(nav)
    if (side.switched) { GrowingMenu(side); return }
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
                }.item(s.label) { side.open && i == side.sel }, contentAlignment = Alignment.CenterStart) { T(s.label, TEXT, colorProducer = { color }) }
            }
        }
    }
}

// ---------- Sides switched: the menu and Home's large buttons are one ----------

private const val BIG_STEP = 100f
private const val BIG_TEXT = 58f
/** The middle of the first large button; the last one ends level with the art's bottom. */
private const val BIG_FIRST = 347.6f
private const val BIG_CLOCK = 149f
/** The large digits' own margin, taken off so they line up with the words. */
private const val BIG_CLOCK_X = MENU_X - 6f
/** From the top of a clock of [size] to its date (see [Clock]: DM Sans lines are 1.302 em tall, pulled up .062 em). */
private fun dateBelow(size: Float) = size * (1.302f - .062f) + 2f

private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/** The menu at any size between its own and Home's. Everything is laid out large, once; growing only moves and scales layers. */
@Composable
private fun GrowingMenu(side: SideMenu) {
    LaunchedEffect(side) { side.drive() }
    val small = remember { TransformOrigin(0f, 0f) }
    // over a page the words need a darker edge; beside Home's art they have the background to themselves
    Box(Modifier.fillMaxHeight().width(560.px).graphicsLayer { alpha = side.shown * (1f - side.grow.value) }
        .background(remember { Brush.horizontalGradient(0f to Color.Black.copy(.55f), .5f to Color.Black.copy(.35f), 1f to Color.Transparent) }))
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = side.shown; compositingStrategy = CompositingStrategy.ModulateAlpha; translationX = if (side.soft) 0f else -110f.spx * (1f - side.shown) }) {
        Clock(Modifier.graphicsLayer {
            val g = side.grow.value
            translationX = mix(MENU_X, BIG_CLOCK_X, g).spx; translationY = mix(CLOCK_Y, 72f, g).spx
            val k = mix(CLOCK / BIG_CLOCK, 1f, g); scaleX = k; scaleY = k; transformOrigin = small
        }, size = BIG_CLOCK, date = false)
        // the long date and the short one trade places half way
        for (long in listOf(true, false)) ClockDate(Modifier.graphicsLayer {
            val g = side.grow.value
            translationX = MENU_X.spx; translationY = mix(CLOCK_Y + dateBelow(CLOCK), 72f + dateBelow(BIG_CLOCK), g).spx
            val k = mix(20f / 24f, 1f, g); scaleX = k; scaleY = k; transformOrigin = small
            alpha = (((if (long) g else 1f - g) - .5f) * 4f).coerceIn(0f, 1f); compositingStrategy = CompositingStrategy.ModulateAlpha
        }, 24f, short = !long)
        val home by remember { derivedStateOf { side.big } }
        SECTIONS.forEachIndexed { i, s ->
            val on by remember { derivedStateOf { side.open && side.sel == i } }
            // on Home with focus on the posters, Home's own word stays bright and the others rest
            val color = animateColorAsState(if (on) Color.White else if (side.open) Ink60 else if (i == 0 && home) Ink else Ink45, tween(180, easing = CssEase), label = "gm")
            val focus = animateFloatAsState(if (on) 1.07f else 1f, tween(220, easing = Ease), label = "gms")
            Box(Modifier.offset(MENU_X.px, 0.px).height(BIG_STEP.px).graphicsLayer {
                val g = side.grow.value
                translationY = (mix(Canvas.H / 2 + (i - (SECTIONS.size - 1) / 2f) * STEP, BIG_FIRST + i * BIG_STEP, g) - BIG_STEP / 2).spx
                val k = mix(TEXT / BIG_TEXT, 1f, g) * focus.value; scaleX = k; scaleY = k; transformOrigin = TransformOrigin(0f, .5f)
            }.item(s.label) { on }, contentAlignment = Alignment.CenterStart) { T(s.label, BIG_TEXT, colorProducer = { color.value }) }
        }
    }
}
