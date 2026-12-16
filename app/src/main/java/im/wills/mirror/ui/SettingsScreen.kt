package im.wills.mirror.ui

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import im.wills.mirror.data.Library
import im.wills.mirror.update.Updater
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private val VOL_STEPS = (0..10).map { it / 10f }
private val NAME_KEYS = ('a'..'z').map { it.toString() } + listOf("space", "delete", "done")
private val KEY_LABEL = mapOf("space" to "Space", "delete" to "Delete", "done" to "Done")
private const val COLS = 9

private class SetRow(val id: String, val label: String, val value: String, val bar: Float? = null)

@Composable
fun SettingsScreen(nav: Nav, entry: Entry) {
    val ctx = LocalContext.current
    var i by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var nk by remember { mutableIntStateOf(0) }
    var cleared by remember { mutableStateOf("") }
    val upd = Updater.status.value

    val rows = listOf(
        SetRow("sounds", "Sounds", if (Library.sounds.value) "On" else "Off"),
        SetRow("volume", "Volume", (Library.volume.value * 100).roundToInt().toString() + "%", Library.volume.value),
        SetRow("outline", "Outline highlight on posters and cast", if (Library.outline.value) "On" else "Off"),
        SetRow("name", "Your name", Library.name.value),
        SetRow("player", "Player", PLAYERS.first { it.first == Library.player.value }.second),
        SetRow("addons", "Addons", im.wills.mirror.data.Addons.list.size.let { if (it == 0) "None" else "$it installed" }),
        SetRow("clear", "Clear Library and recent searches", cleared),
        SetRow("update", "Check for updates", upd.ifEmpty { Updater.version }),
        SetRow("credits", "Credits", ""),
    )

    LaunchedEffect(cleared) { if (cleared.isNotEmpty()) { delay(2000); cleared = "" } }

    fun change(dx: Int) {
        when (rows[i].id) {
            "sounds" -> Library.set(ctx, "sounds", !Library.sounds.value)
            "outline" -> Library.set(ctx, "outline", !Library.outline.value)
            "player" -> {
                val k = PLAYERS.indexOfFirst { it.first == Library.player.value }
                Library.set(ctx, "player", PLAYERS[(k + dx + PLAYERS.size) % PLAYERS.size].first)
            }
            "volume" -> {
                val v = Library.volume.value
                val k = VOL_STEPS.indices.minBy { abs(VOL_STEPS[it] - v) }
                Library.set(ctx, "volume", VOL_STEPS[(k + dx).coerceIn(0, VOL_STEPS.size - 1)])
                im.wills.mirror.Sound.play(force = true)
            }
        }
    }

    fun nameKey(k: String) {
        when (k) {
            "space" -> if (draft.length < 20) draft += " "
            "delete" -> draft = draft.dropLast(1)
            "done" -> { Library.set(ctx, "name", draft.trim().ifEmpty { "Will" }); editing = false }
            else -> if (draft.length < 20) draft += k
        }
    }

    nav.handler(entry.uid) { k ->
        if (editing) {
            when (k) {
                Key.Back -> if (draft.isNotEmpty()) draft = draft.dropLast(1) else editing = false
                Key.Left -> nk = maxOf(0, nk - 1)
                Key.Right -> nk = minOf(NAME_KEYS.size - 1, nk + 1)
                Key.Up -> nk = maxOf(0, nk - COLS)
                Key.Down -> nk = minOf(NAME_KEYS.size - 1, nk + COLS)
                Key.Ok -> nameKey(NAME_KEYS[nk])
            }
            return@handler true
        }
        when (k) {
            Key.Back -> nav.pop()
            Key.Up -> i = (i - 1).coerceIn(0, rows.size - 1)
            Key.Down -> i = (i + 1).coerceIn(0, rows.size - 1)
            Key.Left, Key.Right -> change(if (k == Key.Left) -1 else 1)
            Key.Ok -> when (rows[i].id) {
                "name" -> { draft = Library.name.value; nk = 0; editing = true }
                "clear" -> { Library.clearSaved(ctx); cleared = "Cleared" }
                "update" -> Updater.check(ctx, manual = true)
                "addons" -> nav.push(Screen.Addons)
                "volume", "credits" -> {}
                else -> change(1)
            }
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.offset(96.px, 140.px)) {
            T("Mirror", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            T("Settings", 56f, weight = 700, modifier = Modifier.padding(top = 12.px))
        }
        Column(Modifier.offset(760.px, 150.px).width(1000.px), verticalArrangement = Arrangement.spacedBy(8.px)) {
            rows.forEachIndexed { n, r -> SettingRow(r, n == i) }
        }
        T(
            "Sounds: Kenney Interface Sounds and Kenney UI Audio, CC0", 20f, color = Ink45,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 96.px, bottom = 54.px),
        )
        if (editing) NameEditor(draft, nk)
    }
}

@Composable
private fun SettingRow(r: SetRow, on: Boolean) {
    val color by animateColorAsState(if (on) Color.White else Ink80, tween(200, easing = CssEase), label = "c")
    val scale by animateFloatAsState(if (on) 1.03f else 1f, tween(250, easing = Ease), label = "s")
    val mod = Modifier.fillMaxWidth().graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) }
    if (r.id == "credits") {
        Box(mod.padding(horizontal = 36.px, vertical = 18.px)) {
            T(
                "Data and images from TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB. " +
                    "Sounds: Kenney Interface Sounds and Kenney UI Audio (CC0). Font: DM Sans (OFL).",
                19f, color = Ink45, lineHeight = 1.45f,
            )
        }
        return
    }
    Row(mod.height(92.px).padding(horizontal = 36.px), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        T(r.label, 30f, weight = if (on) 400 else 300, colorProducer = { color })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.px)) {
            if (r.bar != null) {
                Box(Modifier.width(220.px).height(4.px).clip(RoundedCornerShape(2.px)).background(Ink20)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(r.bar).clip(RoundedCornerShape(2.px)).background(Color.White))
                }
            }
            T(r.value, 26f, colorProducer = { color })
        }
    }
}

@Composable
private fun NameEditor(draft: String, nk: Int) {
    var caret by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) { while (true) { delay(550); caret = !caret } }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(.86f)), contentAlignment = Alignment.Center) {
        Column(Modifier.width(820.px)) {
            T("Your name", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            Row(Modifier.padding(top = 18.px, bottom = 40.px).heightIn(min = 64.px), verticalAlignment = Alignment.CenterVertically) {
                T(draft, 52f, weight = 400, maxLines = 1)
                Box(Modifier.padding(start = 6.px).size(2.px, 50.px).background(if (caret) Color.White else Color.Transparent))
            }
            Column(Modifier.padding(top = 10.px), verticalArrangement = Arrangement.spacedBy(10.px)) {
                NAME_KEYS.chunked(COLS).forEachIndexed { r, keys ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.px)) {
                        keys.forEachIndexed { c, k ->
                            val on = r * COLS + c == nk
                            val scale by animateFloatAsState(if (on) 1.18f else 1f, tween(250, easing = Ease), label = "k")
                            Box(Modifier.size(80.px, 70.px).graphicsLayer { scaleX = scale; scaleY = scale }, contentAlignment = Alignment.Center) {
                                T(KEY_LABEL[k] ?: k, if (k.length > 1) 24f else 30f, weight = if (on) 500 else 300, color = if (on) Color.White else Ink60)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val PLAYERS = listOf("auto" to "Built in (VLC if needed)", "vlc" to "Built in VLC", "external" to "Another app")
