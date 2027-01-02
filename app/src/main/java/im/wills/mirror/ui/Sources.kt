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
import im.wills.mirror.data.RemoteAddons
import im.wills.mirror.data.Stream
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Library
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.key
import androidx.compose.ui.draw.drawBehind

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
private const val VISIBLE = 7

/**
 * Sources: the streams your addons offer for this title (movies by IMDb id, episodes by imdb:season:episode).
 * Without addons it shows the placeholder list. From Episodes the chosen still sits under the logo, where the
 * Episodes screen slid it.
 */
@Composable
fun SourcesScreen(nav: Nav, entry: Entry, args: SourcesArgs) {
    val srcCtx = androidx.compose.ui.platform.LocalContext.current
    var i by remember { mutableIntStateOf(0) }
    val streams = remember { mutableStateListOf<Stream>() }
    var pending by remember { mutableIntStateOf(0) }
    var failed by remember { mutableIntStateOf(0) }
    var round by remember { mutableIntStateOf(0) } // bumped by Refresh
    /** The addon whose sources are shown (null = All). */
    var filter by remember { mutableStateOf<String?>(null) }
    var onBar by remember { mutableStateOf(false) }
    var barI by remember { mutableIntStateOf(0) }
    val real = Addons.list.isNotEmpty()

    // Settings > Resume with the last stream (as Nuvio's "Reuse last link" and Stremio's last stream per video): a title
    // you're part-way through plays the stream you were watching, straight away. Holding OK (manual) skips it.
    // Decided before the first frame, so the source list never flashes up on the way.
    val last: Stream? = remember {
        val hours = Settings.resumeStream.value
        if (hours <= 0 || args.manual || args.stream != null || args.binge != null || !real) return@remember null
        val key = Library.progressKey(args.imdb ?: args.title, args.season, args.episode)
        if (Library.resumeAt(key) <= 0) null else Library.lastStream(key, hours * 3_600_000L)?.takeIf { it.playable }
    }
    LaunchedEffect(Unit) { if (real && Settings.player.value == "vlc") VlcEngine.warm(srcCtx) }
    LaunchedEffect(round) {
        if (last != null) return@LaunchedEffect
        streams.clear(); failed = 0; i = 0
        val imdb = args.imdb ?: return@LaunchedEffect
        val id = Addons.streamId(args.type, imdb, args.season, args.episode)
        val addons = Addons.list.toList()
        pending = addons.size
        for (a in addons) launch {
            try {
                val got = Addons.streams(a, args.type, id, fresh = round > 0)
                // playable streams first, keeping each addon's own order
                streams += got.filter { it.playable } + got.filter { !it.playable }
            } catch (_: Exception) { failed++ }
            pending--
        }
    }
    val shown = if (filter == null) streams.toList() else streams.filter { it.addon == filter }

    LaunchedEffect(Unit) { if (last != null) nav.replace(Screen.Player(args.with(last, lastLink = true)), entry) }

    /** Play a source; the playable ones after it are kept to try next. Settings > Player > External hands it to the
     * chosen app instead (Mirror plays it itself if that app isn't there any more). */
    fun play(s: Stream, rest: List<Stream>) {
        val title = args.title + if (args.sub.isNotEmpty()) " · " + args.sub else ""
        if (Settings.player.value == "external" && openExternal(srcCtx, s, title)) { Voice.report(true, "Opened in another app"); return }
        nav.replace(Screen.Player(args.with(s, alts = rest)), entry)
    }
    // Settings > Play the first source: once every addon has answered (or after 8 s with something playable), play
    // the first playable source without showing the choice. Holding OK on Play or an episode opens the list instead.
    var autoDone by remember { mutableStateOf(false) }
    /** Nothing playable turned up: the list shows after all, so you can see why. */
    var autoFailed by remember { mutableStateOf(false) }
    val auto = real && (Settings.autoSource.value || args.binge != null || args.now) && !args.manual
    LaunchedEffect(auto, round) {
        if (!auto || autoDone || last != null) return@LaunchedEffect
        val t0 = System.currentTimeMillis()
        while (true) {
            val ok = streams.filter { it.playable }
            if (ok.isNotEmpty() && (pending == 0 || System.currentTimeMillis() - t0 > 8000)) {
                autoDone = true
                // next / previous episode from the player: the same addon as the episode before, when it has one
                val first = ok.firstOrNull { it.addon == args.binge } ?: ok[0]
                play(first, ok.filter { it !== first }); break
            }
            if (pending == 0 && ok.isEmpty()) { autoFailed = true; Voice.report(false, "No source found for ${args.title}"); break }
            kotlinx.coroutines.delay(100)
        }
    }
    val count = if (real) shown.size else PLACEHOLDER.size
    // the bar above the list: All, each addon, Refresh
    val bar = if (real) listOf<String?>(null) + Addons.list.map { it.name } + listOf(REFRESH) else emptyList()

    val listed = !(last != null || auto && !autoFailed) // the list is on screen, not a stream about to start
    val here by nav.focusOn(entry)
    nav.handler(entry.uid) { k ->
        if (k == Key.Back) { nav.pop(); return@handler true }
        if (onBar) {
            when (k) {
                Key.Left -> if (barI > 0) barI-- else if (listed) nav.side.show()
                Key.Right -> barI = (barI + 1).coerceAtMost(bar.size - 1)
                Key.Down -> if (count > 0) onBar = false
                Key.Ok -> when (val b = bar.getOrNull(barI)) {
                    REFRESH -> { filter = null; round++ }
                    else -> { filter = b; i = 0; if (count > 0) onBar = false }
                }
                else -> {}
            }
            return@handler true
        }
        when (k) {
            Key.Up -> if (i == 0 && real) { onBar = true; barI = bar.indexOf(filter).coerceAtLeast(0) } else i = (i - 1).coerceAtLeast(0)
            Key.Down -> i = (i + 1).coerceAtMost(maxOf(0, count - 1))
            Key.Left -> if (listed) nav.side.show()
            Key.Ok -> if (!real) {
                nav.replace(Screen.Player(args.with(null, args.sub.ifEmpty { "Source ${i + 1} · ${PLACEHOLDER[i].q}" })), entry)
            } else shown.getOrNull(i)?.takeIf { it.playable }?.let { s -> play(s, shown.drop(i + 1).filter { it.playable }) }
            else -> {}
        }
        true
    }

    // Play the first source: the list never shows; this looks exactly like the player starting (black, spinner)
    if (last != null || auto && !autoFailed) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { Spinner(44f) }
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        BlurBackdrop(args.backdrop, heavyShade = true)
        // everything but the backdrop makes room for the side menu
        Box(Modifier.fillMaxSize().sidePage(nav)) {
        // left: logo (or title), the episode still, then the episode line
        Box(Modifier.offset(96.px, 0.px).size(560.px, 1080.px)) {
            val logo = rememberLogo(args.logo)
            if (logo != null) {
                val (w, h) = logoSize(logo, 300f, 100f)
                LogoImage(logo, Modifier.offset(0.px, (230 - h).px).size(w.px, h.px).says(args.title))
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
                Row(Modifier.padding(top = 26.px), verticalAlignment = Alignment.CenterVertically) {
                    if (real && args.imdb != null && pending > 0) { Spinner(); Spacer(Modifier.width(14.px)) }
                    val note = when {
                        !real -> "Placeholder list. Add your addons in Settings > Addons to see real sources."
                        args.imdb == null -> "This title has no IMDb id, so addons can't look it up."
                        pending > 0 -> "Loading ${pending} addon${if (pending == 1) "" else "s"}"
                        streams.isEmpty() -> if (failed > 0) "Your addons didn't answer. Try Refresh." else "No sources found."
                        filter != null -> "${shown.size} of ${streams.size} sources"
                        else -> "${streams.size} sources"
                    }
                    T(note, 21f, weight = 400, color = Ink45, lineHeight = 1.5f)
                }
            }
        }
        // right: filter bar, then the list (it scrolls so the focused row stays in view)
        if (real) Row(Modifier.offset(796.px, 120.px), verticalAlignment = Alignment.CenterVertically) {
            bar.forEachIndexed { n, b ->
                if (n > 0) Spacer(Modifier.width(34.px))
                val sel = b == filter && b != REFRESH
                val foc = here && onBar && n == barI
                val c by animateColorAsState(if (foc) Color.White else if (sel) Ink80 else Ink45, tween(200, easing = CssEase), label = "fb")
                val sc by animateFloatAsState(if (foc) 1.08f else 1f, tween(250, easing = Ease), label = "fs")
                Column(Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(0f, .5f) }.item(b ?: "All", tab = if (b == REFRESH) null else sel) { foc }) {
                    T(b ?: "All", 24f, weight = 400, colorProducer = { c }, maxLines = 1)
                    Box(Modifier.padding(top = 8.px).size(24.px, 3.px).clip(RoundedCornerShape(2.px)).background(if (sel) Color.White else Color.Transparent))
                }
            }
        }
        val top = if (real) 200f else 120f
        val first = (i - VISIBLE + 2).coerceIn(0, maxOf(0, count - VISIBLE))
        val ty by animateFloatAsState(-first * (ROW_H + ROW_GAP), tween(RAIL_MS, easing = RailEase), label = "src")
        Box(Modifier.offset(760.px, top.px).size(1100.px, (VISIBLE * (ROW_H + ROW_GAP)).px).graphicsLayer { clip = true }) {
            // unbounded height: every row is laid out (the box only clips), so the whole list scrolls
            Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer { translationY = ty.spx }, verticalArrangement = Arrangement.spacedBy(ROW_GAP.px)) {
                if (real) shown.forEachIndexed { n, s ->
                    key(s.addon, s.name, s.title, s.url, s.infoHash) {
                        if (n in (first - 3)..(first + VISIBLE + 3)) Cascade(n - first) { StreamRow(s, here && n == i && !onBar) } else Box(Modifier.height(ROW_H.px))
                    }
                }
                else PLACEHOLDER.forEachIndexed { n, s -> SourceRow("Source ${n + 1}", "${s.q} · ${s.v} · ${s.size}", s.a, here && n == i, true) }
            }
        }
        }
    }
}

private const val REFRESH = "Refresh"

/** Rows arrive in a quick cascade: each fades and rises a little, 28ms after the one above. */
@Composable
private fun Cascade(slot: Int, content: @Composable () -> Unit) {
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { delay(slot.coerceIn(0, 10) * 28L); a.animateTo(1f, tween(200, easing = Ease)) }
    Box(Modifier.graphicsLayer { alpha = a.value; translationY = (1f - a.value) * 14.spx }) { content() }
}

/** A small spinning arc. */
@Composable
fun Spinner(size: Float = 22f) {
    val t = rememberInfiniteTransition(label = "spin")
    val r by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "r")
    Box(Modifier.size(size.px).graphicsLayer { rotationZ = r }.drawBehind {
        val sw = 2.5f.spx
        drawArc(Ink60, 0f, 270f, false, topLeft = androidx.compose.ui.geometry.Offset(sw / 2, sw / 2),
            size = androidx.compose.ui.geometry.Size(this.size.width - sw, this.size.height - sw), style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    })
}

@Composable
private fun StreamRow(s: Stream, on: Boolean) {
    val lines = s.title.lines().map { it.trim() }.filter { it.isNotEmpty() }
    SourceRow(
        s.name.lines().joinToString(" ") { it.trim() }.ifEmpty { s.addon },
        lines.take(2).joinToString("  ·  ").ifEmpty { s.addon },
        if (!s.playable) "Torrent, can't play here" else listOf(s.sizeText, s.addon).filter { it.isNotEmpty() }.joinToString("\n"),
        on, s.playable,
    )
}

@Composable
private fun SourceRow(name: String, spec: String, aud: String, on: Boolean, playable: Boolean) {
    val scale by animateFloatAsState(if (on) 1.03f else 1f, tween(250, easing = Ease), label = "ss")
    val col by animateColorAsState(if (on && playable) Color.White else if (playable) Ink80 else Ink45, tween(200, easing = CssEase), label = "sc")
    val audC by animateColorAsState(if (on) Ink80 else Ink45, tween(200, easing = CssEase), label = "sa")
    Row(
        Modifier.fillMaxWidth().height(ROW_H.px).item(listOf(name, spec, aud.replace("\n", ", ")).filter { it.isNotEmpty() }.joinToString(" · ")) { on }.graphicsLayer { scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0f, .5f) }.padding(horizontal = 36.px),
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
            Key.Left -> nav.side.show()
            Key.Up -> i = (i - 1).coerceAtLeast(0)
            Key.Down -> i = (i + 1).coerceAtMost(maxOf(0, Addons.list.size - 1))
            else -> {}
        }
        true
    }
    val here by nav.focusOn(entry)
    val qr = remember(address) { address?.let { qrBitmap(it, 360) } }
    Box(Modifier.fillMaxSize().background(Color.Black).sidePage(nav)) {
        Column(Modifier.offset(96.px, 140.px).width(900.px)) {
            T("Settings", 22f, weight = 400, color = Ink60, letterSpacingEm = .02f)
            T("Addons", 56f, weight = 700, modifier = Modifier.padding(top = 12.px, bottom = 30.px))
            T("On a phone or computer on the same Wi-Fi, scan the code or open this address, then paste your Stremio addon manifest URLs, or the address of a remote list to follow. They're saved on this box only.",
                26f, color = Ink80, lineHeight = 1.5f)
            T(address ?: if (tried) "Connect this box to your network to add addons." else "", 40f, weight = 500, modifier = Modifier.padding(top = 36.px))
            T("The page stays available while this screen is open.", 21f, color = Ink45, modifier = Modifier.padding(top = 14.px))
            T("Installed", 24f, weight = 400, modifier = Modifier.padding(top = 60.px, bottom = 16.px))
            if (RemoteAddons.following.value) T("Following a remote list" + RemoteAddons.status.value.let { if (it.isEmpty()) "" else " · $it" }, 21f, color = Ink45, modifier = Modifier.padding(bottom = 12.px))
            if (Addons.list.isEmpty()) T("None yet", 26f, color = Ink45)
            Addons.list.forEachIndexed { n, a ->
                T(a.name, 30f, weight = if (n == i) 400 else 300, color = if (n == i) Color.White else Ink60, modifier = Modifier.item(a.name) { n == i && here }.padding(vertical = 6.px))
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
