package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.ImageBitmap
import im.wills.mirror.data.Item
import im.wills.mirror.data.img
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Key { Up, Down, Left, Right, Ok, Back }
enum class Phase { Opening, Open, Closing }
enum class Dir { Open, Close }

/** A rectangle in canvas px. */
data class Rect(val x: Float, val y: Float, val w: Float, val h: Float) {
    fun lerp(o: Rect, t: Float) = Rect(x + (o.x - x) * t, y + (o.y - y) * t, w + (o.w - w) * t, h + (o.h - h) * t)
}

val FULL = Rect(0f, 0f, Canvas.W, Canvas.H)

/**
 * What the artwork card shows right now, for the fly: its rectangle, and its logo (if it is on screen) as a box
 * relative to the card, or the title text fallback.
 */
class CardSnap(
    val rect: Rect,
    val logo: Images.Bmp? = null,
    /** Logo box relative to the card, as fractions of its width and height. */
    val logoBox: Rect? = null,
    val text: String? = null,
) {
    val hasLogo get() = (logo != null && logoBox != null) || text != null
}

sealed class Screen {
    data object Home : Screen()
    data class Details(val item: Item) : Screen()
    data object Settings : Screen()
}

class Hero(val url: String, val bmp: ImageBitmap, val rect: Rect, val card: Boolean)

class Entry(val uid: Int, val screen: Screen, phase: Phase = Phase.Open, val hero: Hero? = null) {
    var phase by mutableStateOf(phase)
    /** Details: its own backdrop is on screen (the fly can go). */
    var bgReady by mutableStateOf(false)
    /** Fading out over the screen below (Back from screens other than Details). */
    var leaving by mutableStateOf(false)
}

class FlyState(val uid: Int, val dir: Dir, val bmp: ImageBitmap, val from: Rect, val to: Rect, val snap: CardSnap?) {
    val t = Animatable(0f)
    val radius = Animatable(if (dir == Dir.Open) 4f else 0f)
    /** The card's light shade. */
    val art = Animatable(if (dir == Dir.Open) 1f else 0f)
    /** The Details gradient. */
    val shade = Animatable(if (dir == Dir.Open) 0f else 1f)
    val logo = Animatable(if (dir == Dir.Open) 1f else 0f)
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

    private val handlers = HashMap<Int, (Key) -> Boolean>()
    fun handler(uid: Int, h: (Key) -> Boolean) { handlers[uid] = h }

    /** The card underneath (Home), measured on demand. */
    var cardSnap: (() -> CardSnap?)? = null

    val top get() = stack.last()

    /** Whether the card underneath must hide its own logo (the fly carries it). */
    val cardLogoHeld: Boolean
        get() {
            val f = fly ?: return false
            val hasLogo = f.snap?.hasLogo == true
            return hasLogo && (f.dir == Dir.Close || (f.dir == Dir.Open && top.phase == Phase.Opening))
        }

    /** Returns false when the key was not used (Back on Home's menu: leave the app). */
    fun key(k: Key): Boolean {
        val t = top
        if (fly != null || t.phase != Phase.Open) return true
        // A leaving screen hands input to the screen below once it starts leaving.
        val live = if (t.leaving && stack.size > 1) stack[stack.size - 2] else t
        return handlers[live.uid]?.invoke(k) ?: true
    }

    fun push(screen: Screen) {
        val t = top
        if (fly != null || t.leaving || t.phase != Phase.Open) return
        if (t.screen == screen) return // a repeated push of the same screen (double key press)
        stack += Entry(++uid, screen)
    }

    fun open(item: Item, snap: CardSnap?) {
        val t = top
        if (fly != null || (t.screen is Screen.Details && t.phase != Phase.Open)) return
        val url = img(item.backdrop ?: item.poster)
        val bmp = Images.peekBackdrop(url)
        if (url == null || bmp == null || snap == null) {
            stack += Entry(++uid, Screen.Details(item), Phase.Open)
            return
        }
        val e = Entry(++uid, Screen.Details(item), Phase.Opening, Hero(url, bmp, snap.rect, card = true))
        stack += e
        val f = FlyState(e.uid, Dir.Open, bmp, snap.rect, FULL, snap)
        fly = f
        scope.launch {
            launch { f.t.animateTo(1f, tween(FLY_MS, easing = FlyEase)) }
            launch { f.radius.animateTo(0f, tween(FLY_MS, easing = CssEase)) }
            launch { f.art.animateTo(0f, tween(SHADE_MS, SHADE_DELAY, CssEase)) }
            launch { f.shade.animateTo(1f, tween(SHADE_MS, SHADE_DELAY, CssEase)) }
            launch { f.logo.animateTo(0f, tween(300, easing = CssEase)) }
            delay((SHADE_DELAY + SHADE_MS + 30).toLong())
            e.phase = Phase.Open
            // keep the moving image until Details' own backdrop is painted underneath
            withTimeoutOrNull(500) { snapshotFlow { e.bgReady }.first { it } }
            withFrameNanos { }
            withFrameNanos { }
            if (fly === f) fly = null
        }
    }

    fun pop() {
        val s = stack
        if (s.size < 2) return
        val t = s.last()
        if (t.screen is Screen.Details) {
            if (t.phase != Phase.Open || fly != null) return
            t.phase = Phase.Closing
            val hero = t.hero
            if (hero == null) { s.remove(t); return }
            // Refresh the landing rect and logo from the card underneath, in case it changed.
            val snap = if (hero.card) cardSnap?.invoke() else null
            val to = snap?.rect ?: hero.rect
            val f = FlyState(t.uid, Dir.Close, Images.peekBackdrop(hero.url) ?: hero.bmp, FULL, to, snap)
            fly = f
            scope.launch {
                launch { f.t.animateTo(1f, tween(FLY_MS, CLOSE_DELAY, FlyEase)) }
                launch { f.radius.animateTo(4f, tween(FLY_MS, CLOSE_DELAY, CssEase)) }
                launch { f.art.animateTo(1f, tween(SHADE_MS, CLOSE_DELAY, CssEase)) }
                launch { f.shade.animateTo(0f, tween(SHADE_MS, CLOSE_DELAY, CssEase)) }
                launch { f.logo.animateTo(1f, tween(300, 450, CssEase)) }
                // keep the fly until its carried logo has fully faded in, so the hand-off never restarts the fade
                delay(maxOf(CLOSE_DELAY + FLY_MS + 20, if (snap?.hasLogo == true) 790 else 0).toLong())
                stack.remove(t)
                handlers.remove(t.uid)
                if (fly === f) fly = null
            }
        } else {
            if (t.leaving) return
            t.leaving = true
            scope.launch {
                delay(300)
                stack.remove(t)
                handlers.remove(t.uid)
            }
        }
    }

    companion object {
        const val FLY_MS = 460
        const val SHADE_MS = 420
        const val SHADE_DELAY = 180
        const val CLOSE_DELAY = 250
    }
}
