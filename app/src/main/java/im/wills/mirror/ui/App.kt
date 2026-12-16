package im.wills.mirror.ui

import androidx.compose.animation.core.Animatable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

@Composable
fun MirrorRoot(nav: Nav) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Box(Modifier.size(Canvas.W.px, Canvas.H.px).clipToBounds()) {
            val stack = nav.stack
            val top = stack.lastIndex
            val topE = stack[top]
            // Details is opaque once open: skip drawing what is underneath.
            val covered = topE.screen is Screen.Details && topE.phase == Phase.Open && nav.fly == null
            stack.forEachIndexed { i, e ->
                key(e.uid) {
                    // A screen stays alive (keeps its focus) but is only drawn when on top or directly underneath.
                    val visible = i >= top - 1 && !(covered && i < top)
                    val fadeIn = e.screen is Screen.Settings
                    val enter = remember { Animatable(if (fadeIn) 0f else 1f) }
                    LaunchedEffect(Unit) { if (fadeIn) enter.animateTo(1f, tween(450, easing = Ease)) }
                    val leave = remember { Animatable(1f) }
                    LaunchedEffect(e.leaving) { if (e.leaving) leave.animateTo(0f, tween(280, easing = CssEase)) }
                    Box(Modifier.fillMaxSize().zIndex(10f + i * 10).graphicsLayer { alpha = if (visible) enter.value * leave.value else 0f }) {
                        when (val s = e.screen) {
                            Screen.Home -> HomeScreen(nav, e)
                            is Screen.Details -> DetailsScreen(nav, e, s.item)
                            Screen.Settings -> SettingsScreen(nav, e)
                        }
                    }
                }
            }
            nav.fly?.let { f -> key(f.uid, f.dir) { Fly(f) } }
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
            Box(Modifier.fillMaxSize().artShade { f.art.value })
            Box(Modifier.fillMaxSize().detailsShade { f.shade.value })
            val snap = f.snap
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
                    val x = ART_LOGO_LEFT / CARD_RECT.w * w
                    val y = h - ART_LOGO_BOTTOM / CARD_RECT.h * h - p.height
                    layout(w, h) { p.place(x.roundToInt(), y.roundToInt()) }
                }.graphicsLayer { alpha = f.logo.value }) {
                    TitleFallback(snap.text)
                }
            }
        }
    }
}
