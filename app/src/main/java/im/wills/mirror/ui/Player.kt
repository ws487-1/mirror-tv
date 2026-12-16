package im.wills.mirror.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.data.img
import kotlinx.coroutines.delay

private class Src(val q: String, val v: String, val size: String, val a: String)

private val SOURCES = listOf(
    Src("2160p", "HDR10", "24.1 GB", "English · 5.1"),
    Src("2160p", "Dolby Vision", "18.7 GB", "English · Atmos"),
    Src("1080p", "HDR10", "9.4 GB", "English · 5.1"),
    Src("1080p", "SDR", "4.2 GB", "English · 5.1"),
    Src("720p", "SDR", "1.8 GB", "English · Stereo"),
    Src("480p", "SDR", "0.9 GB", "English · Stereo"),
)

/** Sources: a placeholder list. There are no real providers or links anywhere in this app. */
@Composable
fun SourcesScreen(nav: Nav, entry: Entry, args: SourcesArgs) {
    var i by remember { mutableIntStateOf(0) }
    nav.handler(entry.uid) { k ->
        when (k) {
            Key.Back -> nav.pop()
            Key.Up -> i = (i - 1).coerceAtLeast(0)
            Key.Down -> i = (i + 1).coerceAtMost(SOURCES.size - 1)
            Key.Ok -> nav.replace(Screen.Player(SourcesArgs(args.backdrop, args.title, args.sub.ifEmpty { "Source ${i + 1} · ${SOURCES[i].q}" }, args.runtime)))
            else -> {}
        }
        true
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(img(args.backdrop), heavyShade = true)
        Column(Modifier.offset(96.px, 140.px).width(560.px)) {
            T("SOURCES", 22f, weight = 400, color = Ink60, letterSpacingEm = .12f)
            T(args.title, 56f, weight = 700, lineHeight = 1.1f, maxLines = 3, modifier = Modifier.padding(top = 14.px, bottom = 16.px))
            if (args.sub.isNotEmpty()) T(args.sub, 24f, weight = 400, color = Ink60)
            T("Placeholder list. This app has no real providers or playback.", 21f, weight = 400, color = Ink45, lineHeight = 1.5f, modifier = Modifier.padding(top = 44.px))
        }
        Column(Modifier.offset(760.px, 140.px).width(1064.px), verticalArrangement = Arrangement.spacedBy(10.px)) {
            SOURCES.forEachIndexed { n, s -> SourceRow(n, s, n == i) }
        }
    }
}

@Composable
private fun SourceRow(n: Int, s: Src, on: Boolean) {
    val scale by animateFloatAsState(if (on) 1.03f else 1f, tween(250, easing = Ease), label = "ss")
    val col by animateColorAsState(if (on) Color.White else Ink80, tween(200, easing = CssEase), label = "sc")
    val aud by animateColorAsState(if (on) Ink80 else Ink45, tween(200, easing = CssEase), label = "sa")
    Row(
        Modifier.fillMaxWidth().height(96.px).graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) }.padding(horizontal = 36.px),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T("Source ${n + 1}", 28f, weight = if (on) 500 else 400, colorProducer = { col }, modifier = Modifier.width(200.px))
        T("${s.q} · ${s.v} · ${s.size}", 26f, weight = 300, colorProducer = { col }, modifier = Modifier.weight(1f))
        Box(Modifier.width(220.px), contentAlignment = Alignment.CenterEnd) { T(s.a, 21f, weight = 300, colorProducer = { aud }) }
    }
}

private fun clock(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val x = s % 60
    return (if (h > 0) "$h:" + m.toString().padStart(2, '0') else m.toString()) + ":" + x.toString().padStart(2, '0')
}

private val frameDim = ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(.78f, .78f, .78f, 1f) })

/**
 * Player (mock): the backdrop as a paused frame, title, progress bar, times and four buttons. Nothing plays.
 * Up = progress bar, Down = buttons. Left/Right seeks on the bar or moves between buttons. The controls hide
 * 4 s after the last key while "playing"; any key brings them back.
 */
@Composable
fun PlayerScreen(nav: Nav, entry: Entry, args: SourcesArgs) {
    val total = (if (args.runtime > 0) args.runtime else 110) * 60
    var pos by remember { mutableIntStateOf((total * .32f).toInt()) }
    var playing by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf(true) }
    var focus by remember { mutableIntStateOf(1) } // -1 = bar, buttons 0..3
    var bump by remember { mutableIntStateOf(0) }

    LaunchedEffect(playing) {
        while (playing) { delay(1000); pos = (pos + 1).coerceAtMost(total) }
    }
    LaunchedEffect(shown, playing, bump) {
        if (shown && playing) { delay(4000); shown = false }
    }
    fun seek(d: Int) { pos = (pos + d).coerceIn(0, total) }

    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { nav.pop(); return@handler true }
        bump++
        if (!shown) { shown = true; return@handler true }
        when (k) {
            Key.Up -> focus = -1
            Key.Down -> if (focus == -1) focus = 1
            Key.Left -> if (focus == -1) seek(-10) else focus = (focus - 1).coerceAtLeast(0)
            Key.Right -> if (focus == -1) seek(10) else focus = (focus + 1).coerceAtMost(3)
            Key.Ok -> when (focus) {
                0 -> seek(-10)
                1, -1 -> playing = !playing
                2 -> seek(10)
                3 -> nav.replace(Screen.Sources(args))
            }
            else -> {}
        }
        true
    }

    val osd by animateFloatAsState(if (shown) 1f else 0f, tween(500, easing = Ease), label = "osd")
    val paused by animateFloatAsState(if (!playing && shown) 1f else 0f, tween(500, easing = CssEase), label = "pm")
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Crossfade(img(args.backdrop), Modifier.fillMaxSize(), colorFilter = frameDim)
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.radialGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(.55f),
                center = Offset(size.width / 2, size.height * .4f), radius = size.width * .6f))
        })
        T("PAUSED", 22f, weight = 400, color = Ink60, letterSpacingEm = .12f, modifier = Modifier.offset(96.px, 84.px).graphicsLayer { alpha = paused })

        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .graphicsLayer { alpha = osd; translationY = (1f - osd) * 24.spx }
                .background(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Black.copy(.6f), 1f to Color.Black.copy(.9f)))
                .padding(start = 96.px, end = 96.px, top = 200.px, bottom = 70.px)
        ) {
            T(args.title, 48f, weight = 700, lineHeight = 1.1f, maxLines = 1, ellipsis = true)
            if (args.sub.isNotEmpty()) T(args.sub, 24f, weight = 400, color = Ink60, modifier = Modifier.padding(top = 10.px))
            Bar(pos.toFloat() / total, focus == -1)
            Row(Modifier.fillMaxWidth().padding(top = 18.px), horizontalArrangement = Arrangement.SpaceBetween) {
                T(clock(pos), 22f, weight = 400, color = Ink60)
                T(clock(total - pos) + " left", 22f, weight = 400, color = Ink60)
            }
            Row(Modifier.fillMaxWidth().padding(top = 18.px), horizontalArrangement = Arrangement.Center) {
                for (b in 0..3) {
                    if (b > 0) Spacer(Modifier.width(28.px))
                    PButton(focus == b) {
                        when (b) {
                            0 -> rotateIcon(false)
                            1 -> if (playing) pauseIcon() else playIcon()
                            2 -> rotateIcon(true)
                            else -> listIcon()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Bar(p: Float, on: Boolean) {
    val h by animateFloatAsState(if (on) 8f else 4f, tween(200, easing = CssEase), label = "bh")
    val knob by animateFloatAsState(if (on) 1f else 0f, tween(250, easing = Ease), label = "bk")
    Box(Modifier.padding(top = 44.px).fillMaxWidth().height(22.px).drawBehind {
        val bh = h.spx
        val y = size.height / 2 - bh / 2
        val r = androidx.compose.ui.geometry.CornerRadius(bh / 2)
        drawRoundRect(Ink20, Offset(0f, y), Size(size.width, bh), r)
        drawRoundRect(Color.White, Offset(0f, y), Size(size.width * p, bh), r)
        if (knob > 0f) drawCircle(Color.White.copy(knob), radius = 11.spx * (.4f + .6f * knob), center = Offset(size.width * p, size.height / 2))
    })
}

@Composable
private fun PButton(on: Boolean, icon: DrawScope.() -> Unit) {
    val scale by animateFloatAsState(if (on) 1.18f else 1f, tween(250, easing = Ease), label = "pb")
    val glow by animateFloatAsState(if (on) 1f else 0f, tween(200, easing = CssEase), label = "pg")
    Box(
        Modifier.size(84.px).graphicsLayer { scaleX = scale; scaleY = scale }.drawBehind {
            if (glow > 0f) drawCircle(Brush.radialGradient(0f to Color.White.copy(.14f * glow), 1f to Color.Transparent), radius = size.minDimension * .62f)
            icon()
        }
    )
}

private fun DrawScope.stroke(w: Float = 1.5f) = Stroke(width = w / 24f * 34.spx, cap = StrokeCap.Round, join = StrokeJoin.Round)

/** Icons are drawn on a 24-unit grid centred in the button (like the web's lucide icons at ~32px). */
private fun DrawScope.u(x: Float) = x / 24f * 32.spx
private fun DrawScope.at(x: Float, y: Float) = Offset(center.x + u(x - 12f), center.y + u(y - 12f))

private fun DrawScope.playIcon() {
    val p = Path().apply { val a = at(7f, 4f); moveTo(a.x, a.y); at(20f, 12f).let { lineTo(it.x, it.y) }; at(7f, 20f).let { lineTo(it.x, it.y) }; close() }
    drawPath(p, Ink, style = stroke())
}

private fun DrawScope.pauseIcon() {
    for (x in listOf(6f, 14f)) drawRoundRect(Ink, at(x, 4f), Size(u(4f), u(16f)), androidx.compose.ui.geometry.CornerRadius(u(1f)), style = stroke())
}

private fun DrawScope.rotateIcon(cw: Boolean) {
    val r = u(8.5f)
    val c = at(12f, 13f)
    // an open circle with an arrowhead at the top
    val start = if (cw) -60f else -120f
    val sweep = if (cw) -300f else 300f
    drawArc(Ink, start, sweep, false, Offset(c.x - r, c.y - r), Size(2 * r, 2 * r), style = stroke())
    val tip = Offset(c.x + r * kotlin.math.cos(Math.toRadians(start.toDouble())).toFloat(), c.y + r * kotlin.math.sin(Math.toRadians(start.toDouble())).toFloat())
    val s = if (cw) 1f else -1f
    drawLine(Ink, tip, Offset(tip.x - s * u(4.5f), tip.y - u(.5f)), strokeWidth = stroke().width, cap = StrokeCap.Round)
    drawLine(Ink, tip, Offset(tip.x - s * u(.5f), tip.y + u(4.5f)), strokeWidth = stroke().width, cap = StrokeCap.Round)
}

private fun DrawScope.listIcon() {
    val w = stroke().width
    for ((i, y) in listOf(6f, 12f, 18f).withIndex()) drawLine(Ink, at(3f, y), at(if (i == 2) 11f else 21f, y), strokeWidth = w, cap = StrokeCap.Round)
    val p = Path().apply { val a = at(15f, 15f); moveTo(a.x, a.y); at(21f, 18f).let { lineTo(it.x, it.y) }; at(15f, 21f).let { lineTo(it.x, it.y) }; close() }
    drawPath(p, Ink, style = stroke())
}
