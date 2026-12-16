package im.wills.mirror.ui

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import im.wills.mirror.data.AddonServer
import im.wills.mirror.data.Addons
import im.wills.mirror.data.Stream
import kotlinx.coroutines.launch

private class Src(val q: String, val v: String, val size: String, val a: String)

private val PLACEHOLDER = listOf(
    Src("2160p", "HDR10", "24.1 GB", "English · 5.1"),
    Src("2160p", "Dolby Vision", "18.7 GB", "English · Atmos"),
    Src("1080p", "HDR10", "9.4 GB", "English · 5.1"),
    Src("1080p", "SDR", "4.2 GB", "English · 5.1"),
    Src("720p", "SDR", "1.8 GB", "English · Stereo"),
    Src("480p", "SDR", "0.9 GB", "English · Stereo"),
)

private const val ROW_H = 104f
private const val ROW_GAP = 10f
private const val VISIBLE = 8

/**
 * Sources: the streams your addons offer for this title (movies by IMDb id, episodes by imdb:season:episode).
 * Without addons it shows the placeholder list. From Episodes the chosen still sits under the logo, where the
 * Episodes screen slid it.
 */
@Composable
fun SourcesScreen(nav: Nav, entry: Entry, args: SourcesArgs) {
    var i by remember { mutableIntStateOf(0) }
    val streams = remember { mutableStateListOf<Stream>() }
    var pending by remember { mutableIntStateOf(0) }
    var failed by remember { mutableIntStateOf(0) }
    val real = Addons.list.isNotEmpty()

    LaunchedEffect(Unit) {
        val imdb = args.imdb ?: return@LaunchedEffect
        val id = Addons.streamId(args.type, imdb, args.season, args.episode)
        val addons = Addons.list.toList()
        pending = addons.size
        for (a in addons) launch {
            try {
                val got = Addons.streams(a, args.type, id)
                // playable streams first, keeping each addon's own order
                streams += got.filter { it.playable } + got.filter { !it.playable }
            } catch (_: Exception) { failed++ }
            pending--
        }
    }
    val count = if (real) streams.size else PLACEHOLDER.size

    nav.handler(entry.uid) { k ->
        when (k) {
            Key.Back -> nav.pop()
            Key.Up -> i = (i - 1).coerceAtLeast(0)
            Key.Down -> i = (i + 1).coerceAtMost(maxOf(0, count - 1))
            Key.Ok -> if (!real) {
                nav.replace(Screen.Player(args.with(null, args.sub.ifEmpty { "Source ${i + 1} · ${PLACEHOLDER[i].q}" })))
            } else streams.getOrNull(i)?.takeIf { it.playable }?.let { s -> nav.replace(Screen.Player(args.with(s))) }
            else -> {}
        }
        true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(args.backdrop, heavyShade = true)
        // left: logo (or title), the episode still, then the episode line
        Box(Modifier.offset(96.px, 0.px).size(560.px, 1080.px)) {
            val logo = rememberLogo(args.logo)
            if (logo != null) {
                val (w, h) = logoSize(logo, 300f, 100f)
                LogoImage(logo, Modifier.offset(0.px, (230 - h).px).size(w.px, h.px))
            } else if (args.logo == null) {
                T(args.title, 56f, weight = 700, lineHeight = 1.1f, maxLines = 3, modifier = Modifier.offset(0.px, 140.px).width(560.px))
            }
            val textTop = if (args.still != null) EP_LAND.y + EP_LAND.h + 28f else 300f
            if (args.still != null) {
                AsyncImage(
                    model = Images.posterRequest(args.still, 640.spx.toInt(), 360.spx.toInt()), contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.offset(0.px, EP_LAND.y.px).size(EP_LAND.w.px, EP_LAND.h.px).clip(RoundedCornerShape(6.px)).background(Color(0xFF111111)),
                )
            }
            Column(Modifier.offset(0.px, textTop.px).width(560.px)) {
                T("SOURCES", 20f, weight = 400, color = Ink60, letterSpacingEm = .12f)
                if (args.sub.isNotEmpty()) T(args.sub, 26f, weight = 400, color = Ink80, lineHeight = 1.3f, maxLines = 2, modifier = Modifier.padding(top = 10.px))
                val note = when {
                    !real -> "Placeholder list. Add your addons in Settings > Addons to see real sources."
                    args.imdb == null -> "This title has no IMDb id, so addons can't look it up."
                    pending > 0 -> "Asking ${Addons.list.size} addon${if (Addons.list.size == 1) "" else "s"}…"
                    streams.isEmpty() -> if (failed > 0) "Your addons didn't answer. Try again in a moment." else "No sources found."
                    else -> "${streams.size} sources"
                }
                T(note, 21f, weight = 400, color = Ink45, lineHeight = 1.5f, modifier = Modifier.padding(top = 26.px))
            }
        }
        // right: the list, scrolling so the focused row stays in view
        val first = (i - VISIBLE + 2).coerceIn(0, maxOf(0, count - VISIBLE))
        val ty by animateFloatAsState(-first * (ROW_H + ROW_GAP), tween(RAIL_MS, easing = RailEase), label = "src")
        Box(Modifier.offset(760.px, 120.px).size(1100.px, (VISIBLE * (ROW_H + ROW_GAP)).px).graphicsLayer { clip = true }) {
            Column(Modifier.graphicsLayer { translationY = ty.spx }, verticalArrangement = Arrangement.spacedBy(ROW_GAP.px)) {
                if (real) streams.forEachIndexed { n, s -> if (n in (first - 3)..(first + VISIBLE + 3)) StreamRow(s, n == i) else Box(Modifier.height(ROW_H.px)) }
                else PLACEHOLDER.forEachIndexed { n, s -> SourceRow("Source ${n + 1}", "${s.q} · ${s.v} · ${s.size}", s.a, n == i, true) }
            }
        }
    }
}

@Composable
private fun StreamRow(s: Stream, on: Boolean) {
    val lines = s.title.lines().map { it.trim() }.filter { it.isNotEmpty() }
    SourceRow(
        s.name.lines().joinToString(" ") { it.trim() }.ifEmpty { s.addon },
        lines.take(2).joinToString("  ·  ").ifEmpty { s.addon },
        if (s.playable) s.addon else "Torrent, can't play here",
        on, s.playable,
    )
}

@Composable
private fun SourceRow(name: String, spec: String, aud: String, on: Boolean, playable: Boolean) {
    val scale by animateFloatAsState(if (on) 1.03f else 1f, tween(250, easing = Ease), label = "ss")
    val col by animateColorAsState(if (on && playable) Color.White else if (playable) Ink80 else Ink45, tween(200, easing = CssEase), label = "sc")
    val audC by animateColorAsState(if (on) Ink80 else Ink45, tween(200, easing = CssEase), label = "sa")
    Row(
        Modifier.fillMaxWidth().height(ROW_H.px).graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) }.padding(horizontal = 36.px),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        T(name, 26f, weight = if (on) 500 else 400, colorProducer = { col }, maxLines = 2, lineHeight = 1.2f, modifier = Modifier.width(240.px))
        T(spec, 22f, weight = 300, colorProducer = { col }, maxLines = 2, lineHeight = 1.3f, modifier = Modifier.weight(1f).padding(horizontal = 20.px))
        Box(Modifier.width(220.px), contentAlignment = Alignment.CenterEnd) { T(aud, 20f, weight = 300, colorProducer = { audC }, maxLines = 2) }
    }
}

/**
 * Settings > Addons: while this is open the box serves a small page on the home network. Open it on a phone or
 * computer (or scan the code), paste manifest URLs, and they are saved on the box. The URLs are never shown here.
 */
@Composable
fun AddonsScreen(nav: Nav, entry: Entry) {
    var address by remember { mutableStateOf<String?>(null) }
    var tried by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        address = AddonServer.start(); tried = true
        onDispose { AddonServer.stop() }
    }
    var i by remember { mutableIntStateOf(0) }
    nav.handler(entry.uid) { k ->
        when (k) {
            Key.Back -> nav.pop()
            Key.Up -> i = (i - 1).coerceAtLeast(0)
            Key.Down -> i = (i + 1).coerceAtMost(maxOf(0, Addons.list.size - 1))
            else -> {}
        }
        true
    }
    val qr = remember(address) { address?.let { qrBitmap(it, 360) } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.offset(96.px, 140.px).width(900.px)) {
            T("Settings", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            T("Addons", 56f, weight = 700, modifier = Modifier.padding(top = 12.px, bottom = 30.px))
            T("On a phone or computer on the same Wi-Fi, scan the code or open this address, then paste your Stremio addon manifest URLs. They're saved on this box only.",
                26f, color = Ink80, lineHeight = 1.5f)
            T(address ?: if (tried) "Connect this box to your network to add addons." else "", 40f, weight = 500, modifier = Modifier.padding(top = 36.px))
            T("The page stays available while this screen is open.", 21f, color = Ink45, modifier = Modifier.padding(top = 14.px))
            T("Installed", 24f, weight = 400, modifier = Modifier.padding(top = 60.px, bottom = 16.px))
            if (Addons.list.isEmpty()) T("None yet", 26f, color = Ink45)
            Addons.list.forEachIndexed { n, a ->
                T(a.name, 30f, weight = if (n == i) 400 else 300, color = if (n == i) Color.White else Ink60, modifier = Modifier.padding(vertical = 6.px))
            }
        }
        if (qr != null) {
            Box(Modifier.offset(1340.px, 200.px).size(420.px, 420.px).clip(RoundedCornerShape(12.px)).background(Color.White), contentAlignment = Alignment.Center) {
                Image(qr, contentDescription = null, modifier = Modifier.size(380.px))
            }
        }
    }
}

private fun qrBitmap(text: String, size: Int) = runCatching {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (y in 0 until size) for (x in 0 until size) bmp.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    bmp.asImageBitmap()
}.getOrNull()
