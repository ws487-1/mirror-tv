package im.wills.mirror.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import im.wills.mirror.data.Library
import im.wills.mirror.data.WatchRules
import im.wills.mirror.data.Settings
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private fun clock(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val x = s % 60
    return (if (h > 0) "$h:" + m.toString().padStart(2, '0') else m.toString()) + ":" + x.toString().padStart(2, '0')
}

private val frameDim = ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(.78f, .78f, .78f, 1f) })
private val hhmm = DateTimeFormatter.ofPattern("HH:mm")
private val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, .75f)
private val SUB_SIZES = listOf(38f, 48f, 60f)
private val SUB_SIZE_NAMES = listOf("Small", "Medium", "Large")

// Bottom row, left to right: Audio, Subtitles | back 10 s, play/pause, forward 10 s (centred on the screen) | Fit, Speed, Sources
private const val B_AUDIO = 0
private const val B_SUBS = 1
private const val B_BACK = 2
private const val B_PLAY = 3
private const val B_FWD = 4
private const val B_FIT = 5
private const val B_SPEED = 6
private const val B_SOURCES = 7

/** A side panel: audio or subtitle choices. */
private class Panel(val kind: String, val title: String, val rows: List<TrackOpt>)

/**
 * Player. ExoPlayer by default; when ExoPlayer or the box can't decode a stream (no playable audio or video track,
 * a decoder or format error) it hands over to libVLC at the same point. Settings > Player can pick VLC outright.
 * Without a stream it's the mock (the backdrop as a paused frame).
 *
 * Keys with the controls hidden: Left/Right skip 10 s, OK pauses, anything else shows the controls.
 * With them shown: Up = progress bar (Left/Right seek, faster while held), Down = the button row.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun PlayerScreen(nav: Nav, entry: Entry, args: SourcesArgs) {
    val ctx = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val main = remember { Handler(Looper.getMainLooper()) }
    val stream = args.stream?.takeIf { it.playable }
    val resumeKey = remember { Library.progressKey(args.imdb ?: args.title, args.season, args.episode) }
    val resumeAt = remember { if (stream != null) Library.resumeAt(resumeKey) else 0 }
    val isEpisode = args.season > 0
    // seconds really played (not seeked) before this session and in it; see WatchRules
    val playedBefore = remember { Library.progressOf(resumeKey)?.played ?: 0 }
    var playedNow by remember { mutableFloatStateOf(0f) }
    // IntroDB timings for this movie or episode (intro, recap, credits)
    var segs by remember { mutableStateOf<im.wills.mirror.data.IntroDb.Segments?>(null) }
    LaunchedEffect(Unit) { if (stream != null) segs = im.wills.mirror.data.IntroDb.segments(args.imdb, args.season, args.episode) }

    var engine by remember {
        mutableStateOf<Engine?>(stream?.let { if (Settings.player.value == "vlc") VlcEngine(ctx, it, resumeAt * 1000L) else ExoEngine(ctx, it) })
    }
    var total by remember { mutableIntStateOf((if (args.runtime > 0) args.runtime else 110) * 60) }
    var pos by remember { mutableIntStateOf(if (stream != null) 0 else (total * .32f).toInt()) }
    var playing by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(stream != null) }
    var firstFrame by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var noteAt by remember { mutableLongStateOf(0L) }
    var cues by remember { mutableStateOf("") }
    var aspect by remember { mutableFloatStateOf(0f) }
    var fit by remember { mutableIntStateOf(0) }
    var speed by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf(true) }
    var focus by remember { mutableIntStateOf(B_PLAY) } // -1 = bar
    var bump by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var pi by remember { mutableIntStateOf(0) }
    var resumed by remember { mutableStateOf(resumeAt <= 0 || Settings.player.value == "vlc") }
    var lastSeek by remember { mutableLongStateOf(0L) }
    var seekRun by remember { mutableIntStateOf(0) }

    fun say(s: String) { note = s; noteAt = System.currentTimeMillis() }
    val exit = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    /** Back: the picture eases back and fades to black, then the screen underneath fades in. */
    fun leave() {
        if (exit.isRunning || exit.value > 0f) return
        scope.launch { exit.animateTo(1f, tween(320, easing = CssEase)); nav.pop() }
    }
    /** Settings > Try the next source: this one failed or showed nothing in time. */
    fun next(): Boolean {
        val n = args.alts.firstOrNull() ?: return false
        nav.replace(Screen.Player(args.with(n, alts = args.alts.drop(1))))
        return true
    }
    /**
     * Saves watch progress, but only once the title counts as started (WatchRules), so opening something and leaving
     * within seconds leaves no trace. Past the credits (or the end) it's marked finished: no resume point, and a
     * series moves on to its next episode on the Details page.
     */
    fun record(p: Int, d: Int, ended: Boolean) {
        if (stream == null || d <= 0) return
        val played = playedBefore + playedNow.toInt()
        val prev = Library.progressOf(resumeKey)
        if (prev == null && !WatchRules.started(played, d)) return
        val done = ended || p >= WatchRules.finishAt(d, isEpisode, segs?.outro?.start)
        Library.saveProgress(resumeKey, Library.Progress(if (done) 0 else p, d, played, System.currentTimeMillis(), done))
        val show = args.imdb ?: args.title
        if (isEpisode) Library.saveLastEpisode(show, Library.LastEp(args.season, args.episode, args.sub, args.still, args.runtime, done))
        args.item?.let { Library.touchHistory(it, show) }
    }
    LaunchedEffect(engine) {
        val wait = Settings.nextAfter.value
        if (engine == null || wait <= 0) return@LaunchedEffect
        delay(wait * 1000L)
        if (!firstFrame && args.alts.isNotEmpty()) next()
    }

    DisposableEffect(engine) {
        val e = engine
        if (e != null) {
            e.onFirstFrame = { main.post { firstFrame = true } }
            e.onCues = { c -> main.post { cues = c } }
            e.onError = { msg, fallback -> main.post {
                if (engine !== e) return@post
                if (fallback && e is ExoEngine && stream != null) {
                    val at = e.positionMs().takeIf { it > 0 } ?: (resumeAt * 1000L)
                    firstFrame = false; cues = ""; buffering = true
                    engine = VlcEngine(ctx, stream, at)
                    say("$msg, so it's playing in VLC")
                } else if (Settings.nextAfter.value <= 0 || !next()) error = msg
            } }
        }
        view.keepScreenOn = e != null
        onDispose {
            e?.let { x ->
                val p = (x.positionMs() / 1000).toInt(); val t = (x.durationMs() / 1000).toInt()
                record(p, t, t > 0 && p >= t - 2)
                x.release()
            }
            view.keepScreenOn = false
        }
    }
    LaunchedEffect(engine, fit) { engine?.setFit(fit) }
    LaunchedEffect(engine, speed) { engine?.setSpeed(SPEEDS[speed]) }
    LaunchedEffect(engine, playing) {
        val e = engine
        if (e != null) {
            var n = 0
            var lastMs = e.positionMs()
            val skipped = HashSet<String>()
            while (true) {
                val nowMs = e.positionMs()
                // really played: moving forward at about normal speed, not a seek
                val dt = nowMs - lastMs
                if (dt in 1..1500 && !e.buffering()) playedNow += dt / 1000f
                lastMs = nowMs
                pos = (nowMs / 1000).toInt()
                // Settings > Skip intros: Automatic
                if (Settings.skipSegments.value == "auto") activeSegment(segs, pos)?.let { (name, sg) ->
                    if (skipped.add(name)) { e.seekTo((sg.end * 1000).toLong()); say(if (name == "recap") "Skipped the recap" else "Skipped the intro") }
                }
                val d = (e.durationMs() / 1000).toInt()
                if (d > 0) total = d
                buffering = e.buffering()
                aspect = e.aspect()
                if (!resumed && d > 0) {
                    resumed = true
                    if (resumeAt > 30 && resumeAt < WatchRules.finishAt(d, isEpisode, segs?.outro?.start)) { e.seekTo(resumeAt * 1000L); pos = resumeAt; say("Resumed at ${clock(resumeAt)}") }
                }
                if (++n % 60 == 0) record(pos, d, false) // every 15 s
                delay(250)
            }
        } else while (playing) { delay(1000); pos = (pos + 1).coerceAtMost(total) }
    }
    LaunchedEffect(shown, playing, bump, panel) {
        if (shown && playing && panel == null) { delay(4500); shown = false }
    }
    LaunchedEffect(noteAt) { if (note != null) { delay(5000); note = null } }

    fun seek(d: Int) {
        pos = (pos + d).coerceIn(0, total)
        engine?.seekTo(pos * 1000L)
    }
    /** Held arrows on the bar: 10 s steps, then 30 s, then a minute. */
    fun seekHeld(dir: Int) {
        val now = System.currentTimeMillis()
        seekRun = if (now - lastSeek < 350) seekRun + 1 else 0
        lastSeek = now
        seek(dir * when { seekRun < 5 -> 10; seekRun < 14 -> 30; else -> 60 })
    }
    fun toggle() {
        playing = !playing
        engine?.playing = playing
    }
    fun openPanel(kind: String) {
        val e = engine ?: return say("No tracks in the preview")
        val rows = if (kind == "audio") e.audio() else e.subs() + TrackOpt("size", "Text size: " + SUB_SIZE_NAMES[Settings.subSize.value], false)
        if (rows.isEmpty() || (kind == "audio" && rows.size < 1)) return say("No audio tracks to choose from yet")
        panel = Panel(kind, if (kind == "audio") "Audio" else "Subtitles", rows)
        pi = rows.indexOfFirst { it.selected }.coerceAtLeast(0)
    }

    nav.handler(entry.uid) { k ->
        bump++
        panel?.let { pn ->
            when (k) {
                Key.Back, Key.Left -> panel = null
                Key.Up -> pi = (pi - 1).coerceAtLeast(0)
                Key.Down -> pi = (pi + 1).coerceAtMost(pn.rows.size - 1)
                Key.Ok -> {
                    val r = pn.rows[pi]
                    if (r.id == "size") {
                        Settings.subSize.value = (Settings.subSize.value + 1) % SUB_SIZES.size
                        panel = Panel(pn.kind, pn.title, pn.rows.dropLast(1) + TrackOpt("size", "Text size: " + SUB_SIZE_NAMES[Settings.subSize.value], false))
                    } else {
                        if (pn.kind == "audio") engine?.selectAudio(r.id) else engine?.selectSub(r.id)
                        panel = null
                    }
                }
                else -> {}
            }
            return@handler true
        }
        if (k == Key.Back) { if (shown && error == null) shown = false else leave(); return@handler true }
        if (error != null && k == Key.Ok) { nav.replace(Screen.Sources(args.with(null))); return@handler true }
        val seg = if (Settings.skipSegments.value == "button") activeSegment(segs, pos) else null
        if (!shown && k == Key.Ok && seg != null) {
            engine?.seekTo((seg.second.end * 1000).toLong()); pos = seg.second.end.toInt()
            return@handler true
        }
        if (!shown) {
            shown = true
            when (k) {
                Key.Left, Key.Right -> { focus = -1; seekHeld(if (k == Key.Left) -1 else 1) }
                Key.Ok -> toggle()
                else -> {}
            }
            return@handler true
        }
        when (k) {
            Key.Up -> focus = -1
            Key.Down -> if (focus == -1) focus = B_PLAY
            Key.Left -> if (focus == -1) seekHeld(-1) else focus = (focus - 1).coerceAtLeast(0)
            Key.Right -> if (focus == -1) seekHeld(1) else focus = (focus + 1).coerceAtMost(B_SOURCES)
            Key.Ok -> when (focus) {
                -1, B_PLAY -> toggle()
                B_BACK -> seek(-10)
                B_FWD -> seek(10)
                B_AUDIO -> openPanel("audio")
                B_SUBS -> openPanel("subs")
                B_FIT -> fit = (fit + 1) % FIT_MODES.size
                B_SPEED -> speed = (speed + 1) % SPEEDS.size
                B_SOURCES -> nav.replace(Screen.Sources(args.with(null)))
            }
            else -> {}
        }
        true
    }

    val osd by animateFloatAsState(if (shown) 1f else 0f, tween(450, easing = Ease), label = "osd")
    val paused by animateFloatAsState(if (!playing) 1f else 0f, tween(500, easing = CssEase), label = "pm")
    val panelIn by animateFloatAsState(if (panel != null) 1f else 0f, tween(300, easing = Ease), label = "pn")
    Box(Modifier.fillMaxSize().background(Color.Black).graphicsLayer {
        val x = exit.value
        alpha = 1f - x; scaleX = 1f - .06f * x; scaleY = 1f - .06f * x
    }) {
        // the picture: ExoPlayer's surface is sized here to keep the video's shape; VLC scales its own
        val e = engine
        if (e != null) key(e) {
            if (e.scalesItself || fit == 2 || aspect <= 0f) AndroidView(factory = { c -> e.view(c) }, modifier = Modifier.fillMaxSize())
            else BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val screen = maxWidth / maxHeight
                val m = if (fit == 0) {
                    if (aspect > screen) Modifier.fillMaxWidth().aspectRatio(aspect) else Modifier.fillMaxHeight().aspectRatio(aspect)
                } else {
                    if (aspect > screen) Modifier.requiredSize(maxHeight * aspect, maxHeight) else Modifier.requiredSize(maxWidth, maxWidth / aspect)
                }
                AndroidView(factory = { c -> e.view(c) }, modifier = m)
            }
        }
        if (!firstFrame) Crossfade(args.backdrop, Modifier.fillMaxSize(), colorFilter = frameDim)
        if (!firstFrame) Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.radialGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(.55f),
                center = Offset(size.width / 2, size.height * .4f), radius = size.width * .6f))
        })
        if (e != null && (buffering || !firstFrame) && error == null) Box(Modifier.align(Alignment.Center)) { Spinner(44f) }
        error?.let {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                T(it, 30f, weight = 400, color = Ink)
                T("Press OK to choose another source", 24f, color = Ink60, modifier = Modifier.padding(top = 12.px))
            }
        }

        // subtitles (ExoPlayer; VLC draws its own), lifted above the controls while they show
        if (cues.isNotBlank()) {
            val sz = SUB_SIZES[Settings.subSize.value]
            T(cues, sz, weight = 500, color = Color.White, lineHeight = 1.25f, align = TextAlign.Center,
                shadow = Shadow(Color.Black, Offset(0f, 2f.spx), 8f.spx),
                modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 240.px).graphicsLayer { translationY = -(70f + osd * 300f).spx })
        }

        // top, only with the controls: PAUSED on the left, the time on the right. While playing with the controls
        // hidden, nothing at all is drawn over the picture (subtitles aside).
        Box(Modifier.fillMaxWidth().height(260.px).graphicsLayer { alpha = osd }
            .background(Brush.verticalGradient(0f to Color.Black.copy(.55f), 1f to Color.Transparent))) {
            Column(Modifier.offset(96.px, 72.px).graphicsLayer { alpha = paused }) {
                T("PAUSED", 20f, weight = 400, color = Ink60, letterSpacingEm = .14f)
            }
            if (Settings.playerClock.value) {
                var now by remember { mutableStateOf(LocalTime.now()) }
                LaunchedEffect(Unit) { while (true) { delay(5000); now = LocalTime.now() } }
                T(clockText(now), 44f, weight = 300, letterSpacingEm = -.02f, modifier = Modifier.align(Alignment.TopEnd).padding(top = 60.px, end = 96.px))
            }
        }
        // Skip intro / Skip recap (IntroDB): bottom right, for the first 8 s of the segment and whenever the controls
        // are up; OK skips while the controls are hidden
        val segNow = if (Settings.skipSegments.value == "button") activeSegment(segs, pos) else null
        val segShow = segNow != null && (pos - segNow.second.start < 8 || shown)
        val segA by androidx.compose.animation.core.animateFloatAsState(if (segShow) 1f else 0f, tween(300, easing = CssEase), label = "seg")
        if (segA > 0f) Box(Modifier.align(Alignment.BottomEnd).padding(end = 96.px, bottom = if (shown) 300.px else 96.px).graphicsLayer { alpha = segA }
            .clip(RoundedCornerShape(30.px)).background(Color.White.copy(.92f)).padding(horizontal = 34.px, vertical = 14.px)) {
            T(if (segNow?.first == "recap") "Skip recap" else "Skip intro", 26f, weight = 400, color = Color.Black)
        }
        // notes (resumed, switched to VLC) show briefly on their own, controls or not
        note?.let { T(it, 24f, weight = 400, color = Ink80, shadow = Shadow(Color.Black, Offset(0f, 2f.spx), 8f.spx), modifier = Modifier.offset(96.px, 112.px)) }

        // bottom: title, progress, buttons
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .graphicsLayer { alpha = osd; translationY = (1f - osd) * 24.spx }
                .background(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Black.copy(.6f), 1f to Color.Black.copy(.9f)))
                .padding(start = 96.px, end = 96.px, top = 200.px, bottom = 64.px)
        ) {
            T(args.title, 44f, weight = 400, lineHeight = 1.1f, maxLines = 1, ellipsis = true)
            if (args.sub.isNotEmpty()) T(args.sub, 24f, weight = 400, color = Ink60, modifier = Modifier.padding(top = 8.px))
            Bar(pos.toFloat() / total.coerceAtLeast(1), focus == -1)
            Row(Modifier.fillMaxWidth().padding(top = 14.px), horizontalArrangement = Arrangement.SpaceBetween) {
                T(clock(pos), 22f, weight = 400, color = Ink60)
                val left = total - pos
                val ends = LocalTime.now().plusSeconds((left / SPEEDS[speed]).toLong()).let { clockText(it) }
                T("-" + clock(left) + if (Settings.playerClock.value) "   ·   ends at $ends" else "", 22f, weight = 400, color = Ink60)
            }
            Box(Modifier.fillMaxWidth().padding(top = 14.px).height(84.px)) {
                Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                    OsdText("Audio", focus == B_AUDIO)
                    Spacer(Modifier.width(44.px))
                    OsdText("Subtitles", focus == B_SUBS)
                }
                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                    for (b in B_BACK..B_FWD) {
                        if (b > B_BACK) Spacer(Modifier.width(36.px))
                        Box(contentAlignment = Alignment.Center) {
                            PButton(focus == b) {
                                when (b) {
                                    B_BACK -> skipIcon(false)
                                    B_PLAY -> if (playing) pauseIcon() else playIcon()
                                    else -> skipIcon(true)
                                }
                            }
                            if (b != B_PLAY) T("10", 15f, weight = 600, color = Ink, modifier = Modifier.offset(y = 1.px))
                        }
                    }
                }
                Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                    OsdText(FIT_MODES[fit], focus == B_FIT, endAnchor = true)
                    Spacer(Modifier.width(44.px))
                    OsdText(SPEEDS[speed].let { if (it == 1f) "1×" else "${it}×".replace(".0×", "×") }, focus == B_SPEED, endAnchor = true)
                    Spacer(Modifier.width(44.px))
                    OsdText("Sources", focus == B_SOURCES, endAnchor = true)
                }
            }
        }

        // audio / subtitles panel
        if (panelIn > 0f) {
            val pn = panel
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = panelIn }.background(Color.Black.copy(.35f)))
            Column(
                Modifier.align(Alignment.CenterEnd).width(620.px).fillMaxHeight()
                    .graphicsLayer { alpha = panelIn; translationX = (1f - panelIn) * 60.spx }
                    .background(Brush.horizontalGradient(0f to Color.Black.copy(.6f), .3f to Color.Black.copy(.88f)))
                    .padding(start = 80.px, end = 72.px, top = 120.px)
            ) {
                if (pn != null) {
                    T(pn.title, 22f, weight = 400, color = Ink60, letterSpacingEm = .14f)
                    Column(Modifier.padding(top = 28.px).wrapContentHeight(Alignment.Top, unbounded = true)
                        .graphicsLayer { translationY = -maxOf(0, pi - 9) * 62f.spx }) {
                        pn.rows.forEachIndexed { n, r ->
                            val on = n == pi
                            val c by animateColorAsState(if (on) Color.White else Ink60, tween(200, easing = CssEase), label = "pr")
                            Row(Modifier.height(62.px), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(10.px).clip(CircleShape).background(if (r.selected) Color.White else Color.Transparent))
                                Spacer(Modifier.width(22.px))
                                T(r.label, 28f, weight = if (on) 400 else 300, colorProducer = { c }, maxLines = 1, ellipsis = true)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A text button in the player's row: dim, and white and a little larger when focused (like Details' buttons). */
@Composable
private fun OsdText(label: String, on: Boolean, endAnchor: Boolean = false) {
    val c by animateColorAsState(if (on) Color.White else Ink45, tween(220, easing = CssEase), label = "oc")
    val sc by animateFloatAsState(if (on) 1.1f else 1f, tween(250, easing = Ease), label = "os")
    T(label, 28f, weight = if (on) 400 else 300, colorProducer = { c },
        modifier = Modifier.graphicsLayer { scaleX = sc; scaleY = sc; transformOrigin = TransformOrigin(if (endAnchor) 1f else 0f, .5f) })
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

// Skip 10 s: lucide's rotate-ccw / rotate-cw (a 3/4 circle with a corner arrow), with "10" set inside by the button.
private val skipBack by lazy { listOf("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5").map { androidx.compose.ui.graphics.vector.PathParser().parsePathString(it).toPath() } }
private val skipFwd by lazy { listOf("M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8", "M21 3v5h-5").map { androidx.compose.ui.graphics.vector.PathParser().parsePathString(it).toPath() } }

private fun DrawScope.skipIcon(fwd: Boolean) {
    val k = u(1f) * 1.25f // a little larger than the other icons so the number fits inside
    translate(center.x - 12f * k, center.y - 12f * k) {
        scale(k, k, Offset.Zero) {
            for (p in if (fwd) skipFwd else skipBack) drawPath(p, Ink, style = Stroke(width = 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** The intro or recap being played now (IntroDB), with a couple of seconds' margin at its end. */
private fun activeSegment(s: im.wills.mirror.data.IntroDb.Segments?, pos: Int): Pair<String, im.wills.mirror.data.IntroDb.Segment>? {
    if (s == null) return null
    for ((n, sg) in listOf("recap" to s.recap, "intro" to s.intro)) if (sg != null && pos >= sg.start && pos < sg.end - 2) return n to sg
    return null
}
