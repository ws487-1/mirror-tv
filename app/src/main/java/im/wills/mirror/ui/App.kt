package im.wills.mirror.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

@Composable
fun MirrorRoot(nav: Nav) {
    KeepReadable()
    Box(Modifier.fillMaxSize().readable().background(Color.Black), contentAlignment = Alignment.Center) {
        Box(Modifier.size(Canvas.W.px, Canvas.H.px).clipToBounds().onGloballyPositioned { c ->
            val p = c.positionInRoot()
            Canvas.originX = p.x
            Canvas.originY = p.y
        }) {
            val stack = nav.stack
            val top = stack.lastIndex
            val topE = stack[top]
            // Details is opaque once open: skip drawing what is underneath.
            val covered = topE.screen is Screen.Details && topE.phase == Phase.Open && nav.fly == null
            val side = nav.side
            // the pages the side menu shows behind it join the stack's own; choosing one moves it over without rebuilding it
            (stack + side.extra.filter { it !in stack }).forEachIndexed { i, e ->
                key(e.uid) {
                    // A screen stays alive (keeps its focus) but is only drawn when on top or directly underneath.
                    val visible = i >= minOf(top - 1, stack.indexOfLast { !it.leaving }) && !(covered && i < top)
                    LaunchedEffect(e.fadeIn) { if (e.fadeIn) { animate(e.vis.floatValue, 1f, animationSpec = tween(450, easing = Ease)) { v, _ -> e.vis.floatValue = v }; e.fadeIn = false } }
                    LaunchedEffect(e.leaving) { if (e.leaving) { e.fadeIn = false; animate(e.vis.floatValue, 0f, animationSpec = tween(280, easing = CssEase)) { v, _ -> e.vis.floatValue = v } } }
                    Box(Modifier.fillMaxSize().zIndex(side.zOf(e) ?: (10f + i * 10)).graphicsLayer { alpha = side.alphaOf(e) ?: if (visible) e.vis.floatValue else 0f }.outOfSight { !nav.facing(e) }) {
                        when (val s = e.screen) {
                            Screen.Home -> if (im.wills.mirror.data.Settings.originalHome.value) OriginalHome(nav, e) else HomeScreen(nav, e)
                            is Screen.Details -> DetailsScreen(nav, e, s.item)
                            Screen.Settings -> SettingsScreen(nav, e)
                            is Screen.Browse -> if (s.section == "saved") LibraryScreen(nav, e) else ExploreScreen(nav, e)
                            Screen.Search -> SearchScreen(nav, e)
                            Screen.Addons -> AddonsScreen(nav, e)
                            is Screen.Person -> PersonScreen(nav, e, s.id, s.face)
                            is Screen.Episodes -> EpisodesScreen(nav, e, s.item)
                            is Screen.Sources -> SourcesScreen(nav, e, s.args)
                            is Screen.Player -> PlayerScreen(nav, e, s.args)
                            is Screen.TrailerFull -> TrailerScreen(nav, e, s.item)
                        }
                    }
                }
            }
            // once the first screen is up, the other sections' pages get built while the remote is quiet
            LaunchedEffect(Unit) {
                androidx.compose.runtime.snapshotFlow { Greeting.phase.value }.first { it == GreetPhase.Done }
                nav.side.ready()
            }
            nav.fly?.let { f -> if (f.shown) key(f.uid, f.dir) { Fly(f) } }
            nav.morph?.let { m -> key(m) { Morph(m) } }
            Box(Modifier.fillMaxSize().zIndex(2500f).outOfSight { nav.behind() }) { SideMenuLayer(nav) }
            Box(Modifier.fillMaxSize().zIndex(3000f)) { QuickMenuLayer(nav) }
            if (nav.curtain.value > 0f) Box(Modifier.fillMaxSize().zIndex(4000f).graphicsLayer { alpha = nav.curtain.value }.background(androidx.compose.ui.graphics.Color.Black))
            Box(Modifier.fillMaxSize().zIndex(5000f)) { GreetingOverlay(nav) }
            Box(Modifier.fillMaxSize().zIndex(5500f)) { UpdatePrompt(hidden = updatePromptHidden(nav) || im.wills.mirror.ui.Greeting.phase.value != GreetPhase.Done) }
            Box(Modifier.fillMaxSize().zIndex(6000f)) { ScreensaverLayer(playing = topE.screen is Screen.Player || topE.screen is Screen.TrailerFull) }
        }
    }
}

/**
 * The moving image of the expand / shrink: the card's backdrop animated between the card rectangle and the full
 * screen, carrying the card's logo, with the card's light shade and the Details gradient cross-blending on it.
 */
@Composable
private fun Fly(f: FlyState) {
    Box(Modifier.fillMaxSize().zIndex(1000f)) {
        Box(
            Modifier
                .layout { m, _ ->
                    val r = f.from.lerp(f.to, f.t.value)
                    val p = m.measure(Constraints.fixed(r.w.spx.roundToInt().coerceAtLeast(1), r.h.spx.roundToInt().coerceAtLeast(1)))
                    layout(p.width, p.height) { p.place(0, 0) }
                }
                .graphicsLayer {
                    val r = f.from.lerp(f.to, f.t.value)
                    translationX = r.x.spx
                    translationY = r.y.spx
                    shape = RoundedCornerShape(f.radius.value.spx)
                    clip = true
                }
                .background(Color.Black)
        ) {
            Image(bitmap = f.bmp, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            // a trailer playing in the card carries on in the expanding picture instead of the artwork; kept until the
            // fly ends (Details takes the player, this view holds its last frame meanwhile)
            if (f.dir == Dir.Open) {
                val parked = TrailerHandoff.parked
                var video by remember { mutableStateOf<androidx.media3.exoplayer.ExoPlayer?>(null) }
                if (video == null && parked != null && parked.first == f.key) video = parked.second
                video?.let { VideoSurface(it, Modifier.fillMaxSize()) }
            }
            Box(Modifier.fillMaxSize().artShade { f.art.value })
            Box(Modifier.fillMaxSize().detailsShade { f.shade.value })
            val snap = f.snap
            val pu = snap?.poster
            if (pu != null) AsyncImage(
                model = Images.posterRequest(pu, snap.posterW.spx.toInt(), snap.posterH.spx.toInt()), contentDescription = null,
                contentScale = ContentScale.Crop, alignment = if (snap.posterTop) Alignment.TopCenter else Alignment.Center,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = f.poster.value },
            )
            val lg = snap?.logo
            val box = snap?.logoBox
            if (lg != null && box != null) {
                Box(Modifier.fillMaxSize().layout { m, c ->
                    val w = c.maxWidth; val h = c.maxHeight
                    val p = m.measure(Constraints.fixed((box.w * w).roundToInt().coerceAtLeast(1), (box.h * h).roundToInt().coerceAtLeast(1)))
                    layout(w, h) { p.place((box.x * w).roundToInt(), (box.y * h).roundToInt()) }
                }) {
                    LogoImage(lg, Modifier.fillMaxSize()) { f.logo.value }
                }
            } else if (snap?.text != null) {
                Box(Modifier.fillMaxSize().layout { m, c ->
                    val w = c.maxWidth; val h = c.maxHeight
                    val p = m.measure(Constraints(maxWidth = w, maxHeight = h))
                    val x = snap.textLeft / snap.rect.w * w
                    val y = h - snap.textBottom / snap.rect.h * h - p.height
                    layout(w, h) { p.place(x.roundToInt(), y.roundToInt()) }
                }.graphicsLayer { alpha = f.logo.value }) {
                    TitleFallback(snap.text, size = snap.textSize)
                }
            }
        }
    }
}

/** A cast photo travelling to (or back from) the person portrait: circle to rounded rectangle. */
@Composable
private fun Morph(m: MorphState) {
    Box(Modifier.fillMaxSize().zIndex(1200f)) {
        Box(
            Modifier
                .layout { me, _ ->
                    val r = m.from.lerp(m.to, m.t.value)
                    val p = me.measure(Constraints.fixed(r.w.spx.roundToInt().coerceAtLeast(1), r.h.spx.roundToInt().coerceAtLeast(1)))
                    layout(p.width, p.height) { p.place(0, 0) }
                }
                .graphicsLayer {
                    val r = m.from.lerp(m.to, m.t.value)
                    translationX = r.x.spx
                    translationY = r.y.spx
                    // round at the cast end, 4px corners at the portrait end
                    val k = if (m.dir == Dir.Open) m.t.value else 1f - m.t.value
                    val circle = minOf(r.w, r.h) / 2
                    shape = RoundedCornerShape((circle + (4f - circle) * k).spx)
                    clip = true
                }
                .background(Color(0xFF111111))
        ) {
            // Two layers: the cast photo's own small image (always already in memory) under the portrait-size one, so
            // the morph never shows an empty frame while the big image loads.
            if (m.url != null) {
                AsyncImage(
                    model = Images.posterRequest(m.url, 140.spx.toInt(), 140.spx.toInt()),
                    contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                )
                AsyncImage(
                    model = Images.posterRequest(m.url, 440.spx.toInt(), 620.spx.toInt()),
                    contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                )
            } else PersonFigure() // no photo: the figure travels too, standing on the bottom edge all the way
        }
    }
}
