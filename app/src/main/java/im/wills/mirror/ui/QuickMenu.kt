package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.Details
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.Trailers
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import im.wills.mirror.data.img
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The poster a held OK is about, as the screen shows it right now. */
class QuickTarget(
    val item: Item,
    /** The focused card on screen (at its focus size): it stays bright while everything else dims. */
    val rect: Rect,
    /** Where View Details expands from (as an ordinary OK would). */
    val snap: CardSnap?,
    val card: Boolean = true,
    /** Home's Continue watching: adds choosing the source and removing it from the row. */
    val resume: Boolean = false,
)

private enum class Act { Details, Episodes, Library, Trailer, Watched, Source, Forget }

class QuickMenu internal constructor(val target: QuickTarget, private val details: Details?, private val scope: CoroutineScope) {
    private val item = target.item
    private val tv = item.type == "tv"
    /** The key watch progress is kept under. */
    private val show = details?.let { it.imdbId ?: it.item.title } ?: Library.history().firstOrNull { it.item.key == item.key }?.show
    private val watched = show != null && Library.isWatched(show, tv, details?.lastAired)
    private val saved = Library.isSaved(item.type, item.id)
    private val rows: List<Pair<Act, String>> = buildList {
        // View Details first, for everything (Will, round 25)
        add(Act.Details to "View Details")
        if (target.resume) add(Act.Source to "Choose a Source")
        if (tv) add(Act.Episodes to "Episodes")
        add(Act.Library to if (saved) "Remove from Library" else "Add to Library")
        if (!Trailers.knownNone(item.type, item.id)) add(Act.Trailer to "Play Trailer")
        // a series that hasn't started airing has nothing to mark
        if (show != null && (!tv || watched || details?.lastAired != null)) add(Act.Watched to if (watched) "Mark as Unwatched" else "Mark as Watched")
        if (target.resume) add(Act.Forget to "Remove from Continue Watching")
    }
    val labels: List<String> = rows.map { it.second }
    internal val icons: List<List<String>> = rows.map { (a, _) -> when (a) {
        Act.Details -> I_INFO; Act.Source -> I_LAYERS; Act.Episodes -> I_EPISODES; Act.Trailer -> I_TRAILER; Act.Forget -> I_X
        Act.Library -> if (saved) I_CHECK else I_PLUS
        Act.Watched -> I_EYE
    } }
    var sel by mutableIntStateOf(0)
        private set
    /** What was just done, in place of the chosen line for a moment before the pop-up closes. */
    var done by mutableStateOf<String?>(null)
        private set
    val onTrailer get() = rows[sel].first == Act.Trailer

    internal fun key(nav: Nav, k: Key) {
        if (done != null) { nav.closeMenu(this); return }
        when (k) {
            Key.Up -> if (sel > 0) sel--
            Key.Down -> if (sel < rows.size - 1) sel++
            Key.Back, Key.Left -> nav.closeMenu(this)
            Key.Ok, Key.LongOk -> run(nav, rows[sel].first)
            Key.Right -> {}
        }
    }

    private fun run(nav: Nav, a: Act) {
        when (a) {
            Act.Details -> { nav.closeMenu(this); nav.open(item, target.snap, target.card, force = true) }
            Act.Episodes -> { nav.closeMenu(this); nav.push(Screen.Episodes(item)) }
            Act.Trailer -> { nav.closeMenu(this); TrailerFullHandoff.wanted = item.key; nav.push(Screen.TrailerFull(item)) }
            Act.Source -> { nav.closeMenu(this); nav.play(item, manual = true) }
            Act.Library -> { Library.toggleSaved(details?.item ?: item); say(nav, if (saved) "Removed from Library" else "Added to Library") }
            Act.Watched -> { Library.markWatched(show!!, tv, details?.lastAired, !watched); say(nav, if (watched) "Marked as Unwatched" else "Marked as Watched") }
            Act.Forget -> { Library.hideFromContinue(item.key); nav.closeMenu(this) }
        }
    }

    private fun say(nav: Nav, s: String) {
        done = s
        scope.launch { delay(900); nav.closeMenu(this@QuickMenu) }
    }

    companion object {
        /** Reads what the pop-up needs to know (usually in memory already: focus fetches it), waiting briefly at most. */
        internal fun open(nav: Nav, t: QuickTarget, scope: CoroutineScope): Job = scope.launch {
            val d = Tmdb.peekDetails(t.item.type, t.item.id)
                ?: withTimeoutOrNull(800) { runCatching { Tmdb.details(t.item.type, t.item.id) }.getOrNull() }
            nav.showMenu(QuickMenu(t, d, scope))
        }
    }
}

private const val PANEL_GAP = 32f
private const val ROW_H = 62f
/** The logo's place above the rows. */
private const val HEAD_H = 146f
private const val FOOT_H = 30f
private const val SAFE = 48f
private val PANEL_SHADE = Brush.verticalGradient(0f to Color.Black.copy(.05f), 1f to Color.Black.copy(.35f))
/** The art behind the actions: blurred, and dark enough for white words on any picture. */
private val PANEL_FILTER = ColorFilter.colorMatrix(ColorMatrix().apply {
    setToSaturation(1.3f)
    timesAssign(ColorMatrix(floatArrayOf(.4f, 0f, 0f, 0f, 0f, 0f, .4f, 0f, 0f, 0f, 0f, 0f, .4f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
})

/**
 * Hold OK on a poster: the quick actions beside it, everything but that poster dimmed. "In its own colours" (Will, round 25):
 * the panel is filled with the title's own blurred art, under its logo; the chosen row is the player's white with dark words.
 */
@Composable
fun QuickMenuLayer(nav: Nav) {
    val now = nav.menu
    // the last one stays up while it fades out
    var last by remember { mutableStateOf<QuickMenu?>(null) }
    if (now != null && last !== now) last = now
    val a = remember { Animatable(0f) }
    LaunchedEffect(now) {
        if (now != null) a.animateTo(1f, tween(170, easing = Ease)) else { a.animateTo(0f, tween(140, easing = CssEase)); last = null }
    }
    val m = last ?: return
    // like the Details page: the links are looked up as soon as Play Trailer has focus
    LaunchedEffect(m, m.onTrailer) {
        if (m.onTrailer) Trailers.candidates(m.target.item.type, m.target.item.id, if (Settings.trailerQuality.value >= 2160) 2160 else 1080)
    }
    val r = m.target.rect
    val PANEL_W = if (m.target.resume) 540f else 480f // "Remove from Continue Watching" needs the room
    val h = HEAD_H + m.labels.size * ROW_H + FOOT_H
    val right = r.x + r.w + PANEL_GAP + PANEL_W <= Canvas.W - SAFE
    val x = if (right) r.x + r.w + PANEL_GAP else r.x - PANEL_GAP - PANEL_W
    val y = (r.y + r.h / 2 - h / 2).coerceIn(SAFE, Canvas.H - SAFE - h)
    val pic = androidx.compose.runtime.key(m) { rememberPicture(img(m.target.item.backdrop ?: m.target.item.poster), blurred = true) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a.value }.drawBehind {
            val o = 8.spx // room for the focus outline
            val hole = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
                addRoundRect(RoundRect(r.x.spx - o, r.y.spx - o, (r.x + r.w).spx + o, (r.y + r.h).spx + o, CornerRadius(12.spx)))
            }
            drawPath(hole, Color.Black.copy(.66f))
        })
        Column(
            Modifier.offset(x.px, y.px).width(PANEL_W.px).height(h.px)
                .graphicsLayer {
                    alpha = a.value
                    val s = .96f + .04f * a.value
                    scaleX = s; scaleY = s
                    transformOrigin = TransformOrigin(if (right) 0f else 1f, .5f)
                }
                .clip(RoundedCornerShape(14.px)).background(Color(0xFF111111)).drawBehind { with(pic) { paint(PANEL_FILTER) }; drawRect(PANEL_SHADE) }
        ) {
            Box(Modifier.height(HEAD_H.px).padding(start = 44.px, end = 44.px, top = 36.px, bottom = 24.px), contentAlignment = Alignment.CenterStart) {
                val path by androidx.compose.runtime.produceState(Tmdb.cachedLogo(m.target.item), m) { value = runCatching { Tmdb.logo(m.target.item.type, m.target.item.id) }.getOrNull() }
                val logo = img(path)
                if (logo != null) LateLogo(logo, show = true, instant = true, maxW = 330f, maxH = 86f, modifier = Modifier.says(m.target.item.title))
                else T(m.target.item.title, 34f, weight = 500, color = Color.White, lineHeight = 1.1f, maxLines = 2, ellipsis = true)
            }
            m.labels.forEachIndexed { i, label ->
                val on = i == m.sel
                val said = m.done.takeIf { on }
                val ink = if (on) Color(0xFF0C0D0E) else Ink
                Row(Modifier.padding(horizontal = 22.px).fillMaxWidth().height(ROW_H.px).item(said ?: label) { on && nav.menu === m }.clip(RoundedCornerShape(10.px)).background(if (on) Ink else Color.Transparent).padding(start = 25.px), verticalAlignment = Alignment.CenterVertically) {
                    Lucide(if (said != null) I_CHECK else m.icons[i], 26f, ink)
                    T(said ?: label, 26f, weight = 400, color = ink, maxLines = 1, modifier = Modifier.padding(start = 19.px))
                }
            }
        }
    }
}

// Lucide's icons (ISC licence), as SVG path data
private val I_INFO = listOf("M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0", "M12 16v-4", "M12 8h.01")
private val I_LAYERS = listOf("M12.83 2.18a2 2 0 0 0-1.66 0L2.6 6.08a1 1 0 0 0 0 1.83l8.58 3.91a2 2 0 0 0 1.66 0l8.58-3.9a1 1 0 0 0 0-1.83z", "M2 12a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 12", "M2 17a1 1 0 0 0 .58.91l8.6 3.91a2 2 0 0 0 1.65 0l8.58-3.9A1 1 0 0 0 22 17")
private val I_EPISODES = listOf("M21 5H3", "M10 12H3", "M10 19H3", "M15 12.003a1 1 0 0 1 1.517-.859l4.997 2.997a1 1 0 0 1 0 1.718l-4.997 2.997a1 1 0 0 1-1.517-.86z")
private val I_PLUS = listOf("M5 12h14", "M12 5v14")
private val I_CHECK = listOf("M20 6 9 17l-5-5")
private val I_TRAILER = listOf("m12.296 3.464 3.02 3.956", "M20.2 6 3 11l-.9-2.4c-.3-1.1.3-2.2 1.3-2.5l13.5-4c1.1-.3 2.2.3 2.5 1.3z", "M3 11h18v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", "m6.18 5.276 3.1 3.899")
private val I_EYE = listOf("M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0")
private val I_X = listOf("M18 6 6 18", "m6 6 12 12")

/** One of Lucide's 24 x 24 line icons. */
@Composable
internal fun Lucide(icon: List<String>, size: Float, color: Color, modifier: Modifier = Modifier) {
    val paths = remember(icon) { icon.map { androidx.compose.ui.graphics.vector.PathParser().parsePathString(it).toPath() } }
    Box(modifier.size(size.px).drawBehind {
        val k = this.size.width / 24f
        scale(k, k, androidx.compose.ui.geometry.Offset.Zero) { for (p in paths) drawPath(p, color, style = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
    })
}
