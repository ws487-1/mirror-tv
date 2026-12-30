package im.wills.mirror.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import im.wills.mirror.data.Item
import im.wills.mirror.data.Library
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.img
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** What Home's personal rows hold (Continue watching, Up next, Recommended...), and the landscape card they use. */

/** One card: the title, its landscape art (an episode still for shows in progress), label, progress 0..1, badge. */
class ExtCard(
    val item: Item, val art: String?, val label: String, val progress: Float = 0f, val badge: String? = null,
    val line: String? = null, val left: String? = null, val watched: Boolean = false,
)
class ExtRow(val id: String, val title: String, private val cards0: List<ExtCard>, val personal: Boolean = false,
             /** Will (round 15): lists from TMDB keep filling as you go right, until TMDB runs out. */
             val feed: im.wills.mirror.data.Endless? = null) {
    private var memo: List<ExtCard> = cards0
    val cards: List<ExtCard> get() {
        val l = feed?.items ?: return cards0
        if (l.size != memo.size) memo = memo + l.drop(memo.size).map { ExtCard(it, it.backdrop, it.year) }
        return memo
    }
}

object HomeExtData {
    @Volatile private var cache: Pair<Int, List<ExtRow>>? = null
    fun peek(): List<ExtRow>? = cache?.takeIf { it.first == Library.progress.intValue }?.second

    private fun leftText(sec: Int): String { val m = (sec + 59) / 60; return if (m >= 60) "${m / 60}h ${"%02d".format(m % 60)}m left" else "${m}m left" }

    /** Continue watching, from what's on the box (no network): films part-way, and shows with an episode part-way. */
    fun continueCards(): List<ExtCard> {
        val cw = ArrayList<ExtCard>()
        for (h in Library.history()) {
            if (h.hidden) continue
            if (h.item.type != "tv") {
                val p = Library.progressOf(Library.progressKey(h.show, 0, 0)) ?: continue
                if (p.done || p.pos <= 0 || p.dur <= 0) continue
                cw += ExtCard(h.item, h.item.backdrop, leftText(p.dur - p.pos), p.pos.toFloat() / p.dur, line = null, left = leftText(p.dur - p.pos))
            } else {
                val le = Library.lastEpisode(h.show) ?: continue
                if (le.done) continue
                val p = Library.progressOf(Library.progressKey(h.show, le.season, le.episode))
                val f = if (p != null && p.dur > 0) p.pos.toFloat() / p.dur else 0f
                val lt = if (p != null && p.dur > 0) leftText(p.dur - p.pos) else null
                cw += ExtCard(h.item, le.still ?: h.item.backdrop, listOfNotNull("S${le.season} E${le.episode}", lt).joinToString(" · "), f,
                    line = le.name.ifEmpty { "S${le.season} E${le.episode}" }, left = lt)
            }
        }
        return cw
    }

    suspend fun build(): List<ExtRow> = coroutineScope {
        peek()?.let { return@coroutineScope it }
        val stamp = Library.progress.intValue
        val hist = Library.history()
        val today = java.time.LocalDate.now()
        val cw = continueCards()
        val upNextJobs = ArrayList<kotlinx.coroutines.Deferred<ExtCard?>>()
        for (h in hist) {
            if (h.item.type != "tv") continue
            val le = Library.lastEpisode(h.show) ?: continue
            if (le.done) upNextJobs += async {
                    // the episode after the last one finished: the next in its season, or the first of the next season
                    runCatching {
                        val d = Tmdb.details("tv", h.item.id)
                        val ep = Tmdb.season(h.item.id, le.season).firstOrNull { it.n == le.episode + 1 }
                            ?: d.seasons.firstOrNull { it.number > le.season }?.let { Tmdb.season(h.item.id, it.number).firstOrNull() }
                            ?: return@runCatching null
                        val aired = ep.airDate.isNotEmpty() && ep.airDate <= today.toString()
                        if (!aired) return@runCatching null
                        val fresh = runCatching { java.time.LocalDate.parse(ep.airDate) >= today.minusDays(7) }.getOrDefault(false)
                        ExtCard(h.item, ep.still ?: h.item.backdrop, if (fresh) "S${ep.season} E${ep.n} · new" else "Up next · S${ep.season} E${ep.n}",
                            badge = if (fresh) "NEW" else null, line = "S${ep.season} E${ep.n} · ${ep.name}")
                    }.getOrNull()
                }
        }
        val seen = hist.map { it.item.key }.toSet()
        val recFrom = (hist.drop(1).take(3).map { it.item } + Library.saved.take(2)).distinctBy { it.key }
        val becauseOf = hist.firstOrNull()?.item
        val recJobs = recFrom.map { async { runCatching { Tmdb.details(it.type, it.id).similar }.getOrDefault(emptyList()) } }
        val becauseJob = becauseOf?.let { b -> async { runCatching { Tmdb.details(b.type, b.id).similar }.getOrDefault(emptyList()) } }
        val topJob = async { runCatching { Tmdb.trendingAll() }.getOrDefault(emptyList()) }
        val upNext = upNextJobs.awaitAll().filterNotNull()
        val recs = recJobs.awaitAll().let { ls -> (0 until (ls.maxOfOrNull { it.size } ?: 0)).flatMap { i -> ls.mapNotNull { it.getOrNull(i) } } }
            .distinctBy { it.key }.filter { it.key !in seen }.take(33)
        val because = becauseJob?.await()?.filter { it.key !in seen }?.take(33) ?: emptyList()
        val top = topJob.await()
        fun plain(l: List<Item>) = l.map { ExtCard(it, it.backdrop, it.year) }
        val rows = buildList {
            add(ExtRow("cw", "Continue watching", cw, personal = true))
            if (upNext.isNotEmpty()) add(ExtRow("up", "Up next and new episodes", upNext, personal = true))
            if (recs.isNotEmpty()) add(ExtRow("rec", "Recommended for you", plain(recs)))
            if (because.isNotEmpty() && becauseOf != null) add(ExtRow("because", "Because you watched ${becauseOf.title}", plain(because),
                feed = im.wills.mirror.data.Endless({ p -> Tmdb.moreLikePage(becauseOf.type, becauseOf.id, p).let { rp -> rp.copy(items = rp.items.filter { it.key !in seen }) } }, because, 1)))
            if (Library.saved.isNotEmpty()) add(ExtRow("lib", "Recently added to your Library", plain(Library.saved.take(33))))
            if (top.isNotEmpty()) add(ExtRow("top", "Top picks this week", plain(top), feed = im.wills.mirror.data.Endless({ p -> Tmdb.trendingAllPage(p) }, top, 1)))
        }
        cache = stamp to rows
        rows
    }
}

/** A landscape card: art, logo, a NEW badge, the progress line flush on the bottom edge, label under. */
@Composable
internal fun WideCard(c: ExtCard, w: Float, h: Float, lit: Boolean) {
    val scale by animateFloatAsState(if (lit) 1.05f else 1f, tween(300, easing = Ease), label = "wc")
    val logo by produceState(Tmdb.cachedLogo(c.item), c.item.key) { value = runCatching { Tmdb.logo(c.item.type, c.item.id) }.getOrNull() }
    Column(Modifier.zIndex(if (lit) 2f else 0f).item(listOf(c.item.title, c.label).filter { it.isNotEmpty() }.joinToString(", ")) { lit }) {
        Box(Modifier.size(w.px, h.px).graphicsLayer { scaleX = scale; scaleY = scale }.outline(lit, 4f, 6f).clip(RoundedCornerShape(6.px)).background(Color(0xFF111111))) {
            val url = img(c.art)
            // the same request Home warms ahead (Images.warmStillsNow), so the picture is there with the row
            if (url == null) Box(Modifier.fillMaxSize().background(PlaceholderBrush))
            else AsyncImage(model = Images.posterRequest(url, w.spx.toInt(), h.spx.toInt()), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Color.Black.copy(.65f))))
            img(logo)?.let { u -> LateLogo(u, show = true, instant = true, maxW = w * .5f, maxH = h * .28f, modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.px, bottom = 16.px), shadowAlpha = .8f) }
                ?: if (url == null) T(c.item.title, 26f, weight = 500, maxLines = 2, modifier = Modifier.align(Alignment.BottomStart).padding(start = 14.px, bottom = 16.px, end = 14.px)) else Unit
            c.badge?.let { b ->
                Box(Modifier.align(Alignment.TopEnd).padding(10.px).clip(RoundedCornerShape(4.px)).background(Color.Black.copy(.65f)).padding(horizontal = 10.px, vertical = 4.px)) {
                    T(b, 15f, weight = 600, letterSpacingEm = .04f)
                }
            }
            if (c.progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(c.progress.coerceIn(0f, 1f)).height(5.px).background(Color.White))
        }
        T(c.label, 20f, weight = 400, colorProducer = { androidx.compose.ui.graphics.lerp(Ink60, Color.White, ((scale - 1f) / .05f).coerceIn(0f, 1f)) }, maxLines = 1, modifier = Modifier.padding(top = 12.px).graphicsLayer { translationY = 6.spx * (scale - 1f) / .05f }.widthIn(max = (w + 40f).px))
    }
}
