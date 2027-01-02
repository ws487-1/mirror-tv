package im.wills.mirror.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import im.wills.mirror.update.Updater

/** The update pop-up waits while something plays (player, full-screen trailer). */
fun updatePromptHidden(nav: Nav): Boolean = nav.top.screen.let { it is Screen.Player || it is Screen.TrailerFull }

/**
 * The update pop-up (round 16), in the style of Settings' confirm dialog. Automatic downloads on: the build is
 * already downloaded, so it only asks to install. Off: one button downloads it (progress shown here) and installs.
 */
@Composable
fun UpdatePrompt(hidden: Boolean) {
    val o = Updater.offer.value
    val last = remember { mutableStateOf(o) }
    if (o != null) last.value = o
    AnimatedVisibility(o != null && !hidden, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
        val x = last.value ?: return@AnimatedVisibility
        val p = Updater.progress.value
        val ready = x.ready != null
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.82f)), contentAlignment = Alignment.Center) {
            Column(Modifier.width(860.px)) {
                T(if (ready) "Update downloaded" else "Update available", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
                T(if (ready) "Mirror v${x.code} is ready to install" else "Mirror v${x.code} is out", 48f, weight = 400, lineHeight = 1.15f, modifier = Modifier.padding(top = 14.px))
                T(when {
                    p != null -> "Downloading, $p%. Mirror installs it as soon as it's done."
                    ready -> "Install it now? Mirror closes for a few seconds and comes back updated."
                    else -> "Download it (about ${x.sizeMb} MB) and Mirror installs it straight away. It closes for a few seconds and comes back updated."
                }, 26f, color = Ink80, lineHeight = 1.45f, modifier = Modifier.padding(top = 16.px))
                if (p != null) {
                    Box(Modifier.padding(top = 40.px).fillMaxWidth().height(4.px).clip(RoundedCornerShape(2.px)).background(Color.White.copy(.16f))) {
                        Box(Modifier.fillMaxWidth(p / 100f).height(4.px).background(Color.White))
                    }
                } else Row(Modifier.padding(top = 48.px), horizontalArrangement = Arrangement.spacedBy(56.px)) {
                    listOf(if (ready) "Install now" else "Download and install", "Later").forEachIndexed { n, l ->
                        val on = n == Updater.choice.intValue
                        val sc by animateFloatAsState(if (on) 1.07f else 1f, tween(250, easing = Ease), label = "ub")
                        T(l, 38f, weight = if (on) 400 else 300, color = if (on) Color.White else Ink45,
                            modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) }.item(l) { on })
                    }
                }
            }
        }
    }
}
