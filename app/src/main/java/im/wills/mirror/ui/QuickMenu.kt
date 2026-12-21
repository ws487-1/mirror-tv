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
        if (target.resume) add(Act.Source to "Choose a Source")
        add(Act.Details to "View Details")
        if (tv) add(Act.Episodes to "Episodes")
        add(Act.Library to if (saved) "Remove from Library" else "Add to Library")
        if (!Trailers.knownNone(item.type, item.id)) add(Act.Trailer to "Play Trailer")
        // a series that hasn't started airing has nothing to mark
        if (show != null && (!tv || watched || details?.lastAired != null)) add(Act.Watched to if (watched) "Mark as Unwatched" else "Mark as Watched")
        if (target.resume) add(Act.Forget to "Remove from Continue Watching")
    }
    val labels: List<String> = rows.map { it.second }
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

private const val PANEL_W = 500f
private const val PANEL_GAP = 32f
private const val PANEL_PAD = 14f
private const val ROW_H = 66f
private const val HEAD_H = 58f
private const val SAFE = 48f

/** Hold OK on a poster: the quick actions beside it, everything but that poster dimmed. */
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
    val h = HEAD_H + m.labels.size * ROW_H + 2 * PANEL_PAD
    val right = r.x + r.w + PANEL_GAP + PANEL_W <= Canvas.W - SAFE
    val x = if (right) r.x + r.w + PANEL_GAP else r.x - PANEL_GAP - PANEL_W
    val y = (r.y + r.h / 2 - h / 2).coerceIn(SAFE, Canvas.H - SAFE - h)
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
                .clip(RoundedCornerShape(10.px)).background(Color(0xF718181A)).padding(vertical = PANEL_PAD.px)
        ) {
            Box(Modifier.height(HEAD_H.px).padding(horizontal = 30.px), contentAlignment = Alignment.CenterStart) {
                T(m.target.item.title, 21f, weight = 400, color = Ink45, maxLines = 1, ellipsis = true)
            }
            m.labels.forEachIndexed { i, label ->
                val on = i == m.sel
                val said = m.done.takeIf { on }
                Row(Modifier.fillMaxWidth().height(ROW_H.px).background(Color.White.copy(if (on) .12f else 0f)).padding(horizontal = 30.px), verticalAlignment = Alignment.CenterVertically) {
                    T(if (said != null) "✓  $said" else label, 27f, weight = 400, color = if (on) Color.White else Ink80, maxLines = 1)
                }
            }
        }
    }
}
