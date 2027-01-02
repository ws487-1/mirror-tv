package im.wills.mirror.ui

import im.wills.mirror.ffmpeg.AudioOut

import android.os.Handler
import android.os.Looper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import coil3.compose.AsyncImage
import im.wills.mirror.data.Addons
import im.wills.mirror.data.Crashes
import im.wills.mirror.data.Episode
import im.wills.mirror.data.Library
import im.wills.mirror.data.Settings
import im.wills.mirror.data.Stream
import im.wills.mirror.data.Tmdb
import im.wills.mirror.data.WatchRules
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime

private fun clock(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val x = s % 60
    return (if (h > 0) "$h:" + m.toString().padStart(2, '0') else m.toString()) + ":" + x.toString().padStart(2, '0')
}

private val frameDim = ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(.78f, .78f, .78f, 1f) })
val SPEEDS = listOf(.5f, .75f, 1f, 1.25f, 1.5f, 2f)
private const val SPEED_1X = 2
private fun speedText(s: Float) = (if (s == s.toInt().toFloat()) "${s.toInt()}" else "$s") + "×"
private fun signed(ms: Int) = if (ms == 0) "0 s" else (if (ms > 0) "+" else "−") + "%.2f".format(kotlin.math.abs(ms) / 1000f).trimEnd('0').trimEnd('.') + " s"

/** Tests drive the player with a stand-in engine (no stream or decoder needed). */
object PlayerHooks {
    var engine: ((android.content.Context, Stream?) -> Engine?)? = null
}

// ---------- the button row (lucide icons, Will's order) ----------

private class Btn(val id: String, val icon: String, val label: String)

private const val CC = "closed-caption"

// ---------- panels: columns of options, steppers and choice rows ----------

private sealed class PItem {
    /** One choice in a list (a track, a stream). */
    class Option(val label: String, val detail: String, val selected: Boolean, val act: () -> Unit) : PItem()
    /** − value + */
    class Step(val title: String, val value: String, val minus: () -> Unit, val plus: () -> Unit) : PItem()
    /** A row of pills, one selected. */
    class Choice(val title: String, val options: List<String>, val selected: Int, val pick: (Int) -> Unit) : PItem()
    val cells get() = when (this) { is Option -> 1; is Step -> 2; is Choice -> options.size }
}

private class PCol(val width: Float, val items: List<PItem>, val note: String? = null, val empty: String? = null)
private class PanelSpec(val title: String, val width: Float, val cols: List<PCol>)

/**
 * Player. ExoPlayer by default; when ExoPlayer or the box can't decode a stream (no playable audio or video track,
 * a decoder or format error) it hands over to libVLC at the same point. Settings > Player can pick VLC outright.
 * Without a stream it's the mock (the backdrop as a paused frame).
 *
 * Round 18 layout (Will): logo and episode top left, clock / ends at / what's playing top right; the bar, then one
 * row of icons: play-pause, next episode, previous episode | subtitles, audio, streams, another app, info, and the
 * playback cog on the right. Each icon opens its panel in place.
 *
 * Keys with the controls hidden: Left/Right skip 10 s, OK pauses (or skips the intro / plays Up next when those
 * show), anything else shows the controls. With them: Up = the bar (Left/Right seek, faster while held), Up again =
 * Skip intro while there is one, Down = the row.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun PlayerScreen(nav: Nav, entry: Entry, args: SourcesArgs) {
    val ctx = LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val main = remember { Handler(Looper.getMainLooper()) }
    val stream = args.stream?.takeIf { it.playable }
    val resumeKey = remember { Library.progressKey(args.imdb ?: args.title, args.season, args.episode) }
    val resumeAt = remember { if (stream == null) 0 else if (args.startAt >= 0) args.startAt else Library.resumeAt(resumeKey) }
    val isEpisode = args.season > 0
    // seconds really played (not seeked) before this session and in it; see WatchRules
    val playedBefore = remember { Library.savedProgress(resumeKey)?.played ?: 0 }
    var playedNow by remember { mutableFloatStateOf(0f) }
    // IntroDB timings for this movie or episode (intro, recap, credits)
    var segs by remember { mutableStateOf<im.wills.mirror.data.IntroDb.Segments?>(null) }
    LaunchedEffect(Unit) { if (stream != null) segs = im.wills.mirror.data.IntroDb.segments(args.imdb, args.season, args.episode) }

    var engine by remember {
        mutableStateOf(PlayerHooks.engine?.invoke(ctx, stream) ?: stream?.let {
            if (Settings.player.value == "vlc") VlcEngine(ctx, it, resumeAt * 1000L) else ExoEngine(ctx, it)
        })
    }
    /** Engines already saved and released by a hand-over (their onDispose must not save position 0). */
    val handedOver = remember { HashSet<Engine>() }
    var total by remember { mutableIntStateOf((if (args.runtime > 0) args.runtime else 110) * 60) }
    var pos by remember { mutableIntStateOf(if (engine != null) 0 else (total * .38f).toInt()) }
    var bufferedTo by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var buffering by remember { mutableStateOf(engine != null) }
    var firstFrame by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var noteAt by remember { mutableLongStateOf(0L) }
    var cues by remember { mutableStateOf<List<SubCue>>(emptyList()) }
    var aspect by remember { mutableFloatStateOf(0f) }
    var fit by remember { mutableIntStateOf(0) }
    var speed by remember { mutableIntStateOf(SPEED_1X) }
    var subDelay by remember { mutableIntStateOf(0) }
    var audioDelay by remember { mutableIntStateOf(Settings.audioDelay.value) }
    var info by remember { mutableStateOf<PlayInfo?>(null) }
    // Will (v45): the controls never show by themselves, only when asked for
    var shown by remember { mutableStateOf(false) }
    var focus by remember { mutableStateOf("play") } // "bar" = the progress bar
    var bump by remember { mutableIntStateOf(0) }
    var panel by remember { mutableStateOf<String?>(null) }
    var pc by remember { mutableIntStateOf(0) }
    var pr by remember { mutableIntStateOf(0) }
    var px by remember { mutableIntStateOf(0) }
    var infoOpen by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(resumeAt <= 0 || engine is VlcEngine) }
    var lastSeek by remember { mutableLongStateOf(0L) }
    var seekRun by remember { mutableIntStateOf(0) }
    var seekShownAt by remember { mutableLongStateOf(0L) }
    // series: the episodes either side (aired ones only), for the row and Up next
    var nextEp by remember { mutableStateOf<Episode?>(null) }
    var prevEp by remember { mutableStateOf<Episode?>(null) }
    var upDismissed by remember { mutableStateOf(false) }
    // Episodes side list (mockup ep-B): seasons, episodes per season, focus (-1 = the season tabs)
    var epOpen by remember { mutableStateOf(false) }
    var epSeasons by remember { mutableStateOf<List<Int>>(emptyList()) }
    val epLists = remember { androidx.compose.runtime.mutableStateMapOf<Int, List<Episode>>() }
    var epSeason by remember { mutableIntStateOf(args.season) }
    var epRow by remember { mutableIntStateOf(0) }
    var epTop by remember { mutableIntStateOf(0) }
    /** Up next's countdown, 0..1, moved on every frame. */
    val upT = remember { mutableFloatStateOf(0f) }
    // the next (or previous) episode is being found while this one stays on screen; then its picture covers this one
    var switching by remember { mutableStateOf<Episode?>(null) }
    val switchJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    var coverArt by remember { mutableStateOf<String?>(null) }
    val cover = remember { androidx.compose.animation.core.Animatable(0f) }
    val ahead = remember { HashMap<Pair<Int, Int>, kotlinx.coroutines.Deferred<List<Stream>>>() }
    val head = remember { Playhead() }
    // the Streams panel's list, loaded when it first opens
    val streams = remember { mutableStateListOf<Stream>() }
    var streamsPending by remember { mutableIntStateOf(-1) }

    fun say(s: String) { note = s; noteAt = System.currentTimeMillis() }
    val exit = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    /** Another source is being picked by voice. */
    val sourceJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    /** Back: the picture eases back and fades to black, then the screen underneath fades in. */
    fun leave() {
        if (exit.isRunning || exit.value > 0f) return
        scope.launch { exit.animateTo(1f, tween(320, easing = CssEase)); nav.pop() }
    }
    /**
     * Saves watch progress, but only once the title counts as started (WatchRules), so opening something and leaving
     * within seconds leaves no trace. Past the credits (or the end) it's marked finished: no resume point, and a
     * series moves on to its next episode on the Details page.
     */
    fun record(p: Int, d: Int, ended: Boolean) {
        if (stream == null || d <= 0) return
        val played = playedBefore + playedNow.toInt()
        val prev = Library.savedProgress(resumeKey)
        if (prev == null && !WatchRules.started(played, d)) return
        val done = ended || p >= WatchRules.finishAt(d, isEpisode, segs?.outro?.start)
        Library.saveProgress(resumeKey, Library.Progress(if (done) 0 else p, d, played, System.currentTimeMillis(), done))
        val show = args.imdb ?: args.title
        if (isEpisode) Library.saveLastEpisode(show, Library.LastEp(args.season, args.episode, args.sub, args.still, args.runtime, done))
        args.item?.let { Library.touchHistory(it, show) }
    }
    /** Saves and releases the engine playing now, so another can start (VLC hand-over, Player or Output change). */
    fun handOver(): Long {
        val e = engine ?: return 0L
        val at = e.positionMs()
        if (at > 0) record((at / 1000).toInt(), (e.durationMs() / 1000).toInt(), false)
        handedOver += e
        e.release()
        engine = null
        firstFrame = false; cues = emptyList(); buffering = true; info = null
        return at
    }
    /** Settings > Try the next source: this one failed or showed nothing in time. */
    fun next(): Boolean {
        if (sourceJob[0]?.isActive == true && (args.lastLink || args.alts.isNotEmpty())) Voice.request?.handed = true
        if (args.lastLink || args.alts.isNotEmpty()) handOver()
        // the stream remembered from last time no longer plays: forget it and find sources the usual way
        if (args.lastLink) {
            Library.forgetLastStream(resumeKey)
            nav.replace(Screen.Sources(args.with(null)), entry)
            return true
        }
        val n = args.alts.firstOrNull() ?: return false
        nav.replace(Screen.Player(args.with(n, alts = args.alts.drop(1))), entry)
        return true
    }
    /** Playback > Player, Audio > Output: a fresh engine at the same point. */
    fun rebuild(vlc: Boolean) {
        val s = stream ?: return say("Nothing playing in the preview")
        val at = handOver().takeIf { it > 0 } ?: (resumeAt * 1000L)
        resumed = true
        engine = if (vlc) VlcEngine(ctx, s, at) else ExoEngine(ctx, s, at)
    }
    // a remembered stream that shows nothing within 15 s: find sources instead (a dead debrid link, say)
    LaunchedEffect(engine) {
        if (!args.lastLink || engine == null) return@LaunchedEffect
        delay(15_000)
        if (!firstFrame) next()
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
            e.onFirstFrame = { main.post {
                firstFrame = true
                if (engine === e) Voice.report(true)
                // Settings > Resume with the last stream: this one plays, so it's the one to come back to
                if (stream != null && engine === e) Library.saveLastStream(resumeKey, stream)
            } }
            e.onCues = { c -> main.post { if (engine === e) cues = c } }
            if (e is ExoEngine && stream != null) e.onAudioRetry = { next, msg -> main.post {
                if (engine !== e) return@post
                val at = handOver().takeIf { it > 0 } ?: (resumeAt * 1000L)
                resumed = true
                Crashes.player("ExoPlayer: audio output failed (${e.out}, step ${e.retry}). Restarting at ${clock((at / 1000).toInt())}, step $next")
                engine = ExoEngine(ctx, stream, at, next)
                say(msg)
            } }
            e.onError = { msg, fallback -> main.post {
                if (engine !== e) return@post
                if (fallback && e is ExoEngine && stream != null) {
                    // Release ExoPlayer first: two players holding decoders and buffers at once is too much for a
                    // 2 GB box with a 60-80 GB REMUX (round 18 crash).
                    val at = handOver().takeIf { it > 0 } ?: (resumeAt * 1000L)
                    resumed = true
                    Crashes.player("ExoPlayer: $msg. Handing over to VLC at ${clock((at / 1000).toInt())} · ${stream.sizeText}")
                    engine = VlcEngine(ctx, stream, at)
                    say("$msg, so it's playing in VLC")
                } else if (args.lastLink) next()
                else if (Settings.nextAfter.value <= 0 || !next()) { error = msg; Voice.report(false, msg) }
            } }
            e.setAudioDelay(audioDelay)
            e.setSubDelay(subDelay)
            Crashes.player("${e.name} starting · ${stream?.sizeText ?: "preview"}")
        }
        view.keepScreenOn = e != null
        onDispose {
            e?.let { x ->
                if (x !in handedOver) {
                    val p = (x.positionMs() / 1000).toInt(); val t = (x.durationMs() / 1000).toInt()
                    record(p, t, t > 0 && p >= t - 2)
                }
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
            var noted = false
            while (true) {
                val nowMs = e.positionMs()
                // really played: moving forward at about normal speed, not a seek
                val dt = nowMs - lastMs
                if (dt in 1..1500 && !e.buffering()) playedNow += dt / 1000f
                lastMs = nowMs
                pos = (nowMs / 1000).toInt()
                // Settings > Skip intros: Automatic
                if (Settings.skipSegments.value == "auto" && firstFrame) activeSegment(segs, pos)?.let { (name, sg) ->
                    if (skipped.add(name)) { e.seekTo((sg.end * 1000).toLong()); say(if (name == "recap") "Skipped the recap" else "Skipped the intro") }
                }
                val d = (e.durationMs() / 1000).toInt()
                if (d > 0) total = d
                buffering = e.buffering()
                aspect = e.aspect()
                if (n % 4 == 0) {
                    val i = runCatching { e.info() }.getOrElse { PlayInfo(e.name) }; info = i
                    bufferedTo = (i.bufferedPosMs / 1000).toInt()
                    if (!noted && i.width > 0) {
                        noted = true
                        Crashes.player("${e.name} playing · ${listOfNotNull(resolutionText(i.width, i.height), i.videoCodec, i.hdr, i.audioCodec, channelsText(i.channels)).joinToString(" ")} · ${stream?.sizeText ?: ""}")
                    }
                }
                if (!resumed && d > 0) {
                    resumed = true
                    if (resumeAt > 30 && (args.startAt >= 0 || resumeAt < WatchRules.finishAt(d, isEpisode, segs?.outro?.start))) {
                        e.seekTo(resumeAt * 1000L); pos = resumeAt
                        if (args.startAt < 0) say("Resumed at ${clock(resumeAt)}" + if (args.lastLink) " on the stream you were watching" else "")
                    }
                }
                if (++n % 60 == 0) record(pos, d, false) // every 15 s
                delay(250)
            }
        } else if (stream == null) while (playing) { delay(1000); pos = (pos + 1).coerceAtMost(total) }
    }
    // Info page: live while it's open, whatever changes underneath (player switch, audio track or output, buffer,
    // network speed, pause). Twice a second, straight from the engine playing now.
    LaunchedEffect(infoOpen, engine) {
        val e = engine ?: return@LaunchedEffect
        while (infoOpen) { info = runCatching { e.info() }.getOrElse { PlayInfo(e.name) }; delay(500) }
    }
    LaunchedEffect(shown, playing, bump, panel, focus) {
        if (shown && playing && panel == null) { delay(if (focus == "bar") 3000 else 5000); shown = false }
    }
    LaunchedEffect(noteAt) { if (note != null) { delay(5000); note = null } }

    // series: the next and previous aired episodes (crossing seasons, never into specials)
    LaunchedEffect(Unit) {
        val id = args.item?.id ?: return@LaunchedEffect
        if (!isEpisode) return@LaunchedEffect
        runCatching {
            val today = LocalDate.now().toString()
            fun aired(e: Episode) = e.airDate.isNotEmpty() && e.airDate <= today
            val eps = Tmdb.season(id, args.season)
            val lastInSeason = eps.none { it.n > args.episode }
            val firstInSeason = args.episode <= (eps.minOfOrNull { it.n } ?: 1)
            val seasons = Tmdb.details("tv", id).seasons.map { it.number }.filter { it > 0 }.sorted()
            epSeasons = seasons
            epLists[args.season] = eps
            nextEp = eps.firstOrNull { it.n == args.episode + 1 }?.takeIf(::aired)
                ?: if (lastInSeason) seasons.firstOrNull { it > args.season }?.let { Tmdb.season(id, it).firstOrNull()?.takeIf(::aired) } else null
            prevEp = eps.firstOrNull { it.n == args.episode - 1 }
                ?: if (firstInSeason) seasons.lastOrNull { it < args.season }?.let { Tmdb.season(id, it).lastOrNull() } else null
        }
    }

    fun seek(d: Int) {
        pos = (pos + d).coerceIn(0, total)
        engine?.seekTo(pos * 1000L)
        seekShownAt = System.currentTimeMillis()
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
    fun episodeArgs(ep: Episode): SourcesArgs {
        val still = ep.still?.let { "https://image.tmdb.org/t/p/w1280$it" }
        return SourcesArgs(still ?: args.backdrop, args.title, "S${ep.season} E${ep.n} · ${ep.name}",
            ep.runtime.takeIf { it > 0 } ?: args.runtime, logo = args.logo, still = im.wills.mirror.data.img(ep.still), type = "tv", imdb = args.imdb,
            season = ep.season, episode = ep.n, item = args.item, binge = stream?.addon ?: "")
    }
    /** That episode's streams, asked for once. */
    fun streamsOf(ep: Episode, imdb: String) = ahead.getOrPut(ep.season to ep.n) {
        Images.preloadBackdrop(episodeArgs(ep).backdrop)
        scope.async { runCatching { Addons.find("tv", imdb, ep.season, ep.n, stream?.addon) }.getOrDefault(emptyList()) }
    }
    /**
     * Next / previous episode, playing its first source straight away (from the same addon if it can). Will (v45): the
     * controls leave and that's all you see. This episode stays on screen while the next one's sources are found, then
     * the next one's picture fades in over it and the new player starts behind that very picture.
     */
    fun goEpisode(ep: Episode) {
        if (switching != null) return
        shown = false; panel = null; epOpen = false; infoOpen = false
        val next = episodeArgs(ep)
        val imdb = args.imdb
        if (stream == null || imdb == null || Addons.list.isEmpty() || Settings.player.value == "external") {
            handOver()
            nav.replace(Screen.Sources(next), entry)
            return
        }
        switching = ep
        switchJob[0] = scope.launch {
            val found = streamsOf(ep, imdb).await()
            coverArt = next.backdrop
            cover.animateTo(1f, tween(350, easing = CssEase))
            // let go of this player first: two at once is too much for a 2 GB box
            handOver()
            // nothing to play: the source list says so
            nav.replace(if (found.isEmpty()) Screen.Sources(next.manual()) else Screen.Player(next.with(found[0], alts = found.drop(1))), entry)
        }
    }
    fun stay() {
        switchJob[0]?.cancel(); switching = null; upDismissed = true
        scope.launch { cover.animateTo(0f, tween(200, easing = CssEase)) }
    }
    fun loadStreams() {
        if (streamsPending >= 0) return
        val imdb = args.imdb
        val addons = Addons.list.toList()
        if (imdb == null || addons.isEmpty()) { streamsPending = 0; return }
        val id = Addons.streamId(args.type, imdb, args.season, args.episode)
        streamsPending = addons.size
        addons.forEach { a ->
            scope.launch {
                val got = runCatching { Addons.streams(a, args.type, id) }.getOrDefault(emptyList())
                streams += got.filter { it.playable }
                streamsPending--
            }
        }
    }
    fun switchTo(s: Stream, alts: List<Stream> = streams.filter { it !== s }) {
        if (s.url == stream?.url) { panel = null; return }
        val at = (handOver() / 1000).toInt().takeIf { it > 0 } ?: resumeAt
        nav.replace(Screen.Player(args.with(s, alts = alts, startAt = at)), entry)
    }

    val btns = buildList {
        add(Btn("play", if (playing) "pause" else "play", if (playing) "Pause" else "Play"))
        if (nextEp != null) add(Btn("next", "skip-forward", "Next episode"))
        if (prevEp != null) add(Btn("prev", "rewind", "Previous episode"))
        if (isEpisode && args.item != null) add(Btn("episodes", "list-video", "Episodes"))
        add(Btn("subs", CC, "Subtitles"))
        add(Btn("audio", "audio-lines", "Audio"))
        add(Btn("streams", "cloud", "Streams"))
        add(Btn("external", "external-link", "Open in another app"))
        add(Btn("info", "info", "Info"))
        add(Btn("cog", "settings", "Playback"))
    }

    fun panelSpec(kind: String): PanelSpec {
        val e = engine
        val vlc = e is VlcEngine
        return when (kind) {
            "subs" -> PanelSpec("Subtitles", 1600f, listOf(
                PCol(640f, e?.subs().orEmpty().map { t -> PItem.Option(t.label, t.detail, t.selected) { e?.selectSub(t.id) } },
                    empty = if (e == null) "No subtitles in the preview" else "Looking for subtitles…"),
                PCol(720f, listOf(
                    PItem.Step("Delay", signed(subDelay), { subDelay = (subDelay - 100).coerceAtLeast(if (vlc) -10_000 else 0); e?.setSubDelay(subDelay); if (!vlc && subDelay == 0) say("ExoPlayer can only show subtitles later. VLC can show them earlier (Playback > Player)") },
                        { subDelay = (subDelay + 100).coerceAtMost(10_000); e?.setSubDelay(subDelay) }),
                    PItem.Step("Size", SUB_SIZE_NAMES[Settings.subSize.value.coerceIn(0, SUB_SIZES.size - 1)],
                        { Settings.subSize.value = (Settings.subSize.value - 1).coerceAtLeast(0) }, { Settings.subSize.value = (Settings.subSize.value + 1).coerceAtMost(SUB_SIZES.size - 1) }),
                    PItem.Step("Position", if (Settings.subPos.value == 0) "Bottom" else "${Settings.subPos.value * 2}% up",
                        { Settings.subPos.value = (Settings.subPos.value - 1).coerceAtLeast(0) }, { Settings.subPos.value = (Settings.subPos.value + 1).coerceAtMost(10) }),
                    PItem.Choice("Background", SUB_BGS.map { it.second }, SUB_BGS.indexOfFirst { it.first == Settings.subBg.value }.coerceAtLeast(0)) { Settings.subBg.value = SUB_BGS[it].first },
                ), note = if (vlc) "VLC draws its own subtitles: size, position and background apply the next time a video starts in VLC. Delay works straight away, both ways."
                    else "Delay can push subtitles later. Picture subtitles (PGS) keep their own look."),
            ))
            "audio" -> PanelSpec("Audio", 1600f, listOf(
                PCol(700f, e?.audio().orEmpty().map { t -> PItem.Option(t.label, t.detail, t.selected) { e?.selectAudio(t.id) } },
                    empty = if (e == null) "No audio tracks in the preview" else "Looking for audio tracks…"),
                PCol(640f, listOfNotNull(
                    PItem.Step("Audio delay", signed(audioDelay),
                        { audioDelay = (audioDelay - 50).coerceAtLeast(-3000); Settings.audioDelay.value = audioDelay; e?.setAudioDelay(audioDelay) },
                        { audioDelay = (audioDelay + 50).coerceAtMost(3000); Settings.audioDelay.value = audioDelay; e?.setAudioDelay(audioDelay) }),
                    if (vlc) null else PItem.Choice("Output", AudioOut.entries.map { it.label }, AudioOut.of(Settings.audioOut.value).ordinal) {
                        val v = AudioOut.entries[it]
                        if (v.key != Settings.audioOut.value) { Settings.audioOut.value = v.key; rebuild(false); say("Sound output: ${v.label}") }
                    },
                ), note = "Delay is remembered on this box. Sound behind the picture (a soundbar on optical, say): go below 0. " +
                    "Automatic sends the sound as it is when your TV or receiver takes it, otherwise turns it into Dolby Digital 5.1, otherwise plain sound. Stereo mixes everything down to two channels."),
            ))
            "streams" -> PanelSpec("Streams", 1600f, listOf(
                PCol(1488f, streams.map { s ->
                    val lines = s.title.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    val now = s.url == stream?.url
                    PItem.Option(lines.take(2).joinToString("  ·  ").ifEmpty { s.name.lines().joinToString(" ") },
                        listOf(s.name.lines().joinToString(" ") { it.trim() }, s.addon, s.sizeText).filter { it.isNotEmpty() }.distinct().joinToString(" · ") + if (now) " · playing now" else "",
                        now) { switchTo(s) }
                }, note = "Switching keeps your place.",
                    empty = when {
                        Addons.list.isEmpty() -> "No addons yet: Settings > Addons"
                        args.imdb == null -> "No streams for the preview"
                        streamsPending != 0 -> "Looking for streams…"
                        else -> "No playable streams found"
                    }),
            ))
            else -> PanelSpec("Playback", 1100f, listOf(
                PCol(980f, listOf(
                    PItem.Choice("Speed", SPEEDS.map(::speedText), speed) { speed = it },
                    PItem.Choice("Picture", FIT_MODES, fit) { fit = it },
                    PItem.Choice("Player", listOf("ExoPlayer", "VLC"), if (vlc) 1 else 0) { if ((it == 1) != vlc) rebuild(it == 1) },
                    PItem.Choice("Up next", listOf("Plays by itself", "Wait for me"), if (Settings.autoNextEp.value) 0 else 1) { Settings.autoNextEp.value = it == 0 },
                ), note = "Switching player keeps your place. Up next shows in the credits of an episode."),
            ))
        }
    }
    fun openPanel(kind: String) {
        panel = kind
        if (kind == "streams") loadStreams()
        if (kind == "cog" && stream != null) VlcEngine.warm(ctx) // the player switch is in here: have VLC ready
        val spec = panelSpec(kind)
        // focus starts on what's selected in the first column
        pc = 0; px = 0
        pr = spec.cols[0].items.indexOfFirst { it is PItem.Option && it.selected }.coerceAtLeast(0)
        if (spec.cols[0].items.isEmpty() && spec.cols.size > 1) pc = 1
        if (spec.cols[pc].items.getOrNull(pr) is PItem.Choice) px = (spec.cols[pc].items[pr] as PItem.Choice).selected
    }
    fun loadSeason(n: Int) {
        val id = args.item?.id ?: return
        if (epLists.containsKey(n)) return
        scope.launch { runCatching { Tmdb.season(id, n) }.getOrNull()?.let { epLists[n] = it } }
    }
    fun openEpisodes() {
        epSeason = args.season
        loadSeason(args.season)
        val l = epLists[args.season].orEmpty()
        epRow = l.indexOfFirst { it.n == args.episode }.coerceAtLeast(0)
        epTop = (epRow - 1).coerceAtLeast(0)
        epOpen = true
        shown = false
    }
    fun press(b: String) {
        when (b) {
            "episodes" -> openEpisodes()
            "play" -> toggle()
            "next" -> nextEp?.let(::goEpisode)
            "prev" -> prevEp?.let(::goEpisode)
            "subs", "audio", "streams", "cog" -> openPanel(b)
            "info" -> { infoOpen = true; info = engine?.let { runCatching { it.info() }.getOrNull() } }
            "external" -> {
                val s = stream ?: return say("Nothing to open in the preview")
                playing = false; engine?.playing = false
                val title = args.title + if (args.sub.isNotEmpty()) " · " + args.sub else ""
                if (!openExternal(ctx, s, title)) say("No other video app on this box takes this link")
            }
        }
    }
    /** "This source isn't working": the Streams panel opens, moves to one not tried yet and plays it from the same place. */
    fun otherSource(r: Voice.Request) {
        val bad = stream ?: return r.end(false, "Nothing is playing in Mirror")
        if (switching != null) return r.end(false, "The next episode is on its way")
        sourceJob[0]?.cancel()
        sourceJob[0] = scope.launch {
            infoOpen = false; epOpen = false
            openPanel("streams")
            // every addon has answered, or 8 s have passed and there's something to choose from
            val t0 = android.os.SystemClock.uptimeMillis()
            Voice.waitUntil(25_000) { panel != "streams" || streamsPending == 0 || android.os.SystemClock.uptimeMillis() - t0 > 8000 && Voice.untried(streams).any { it.url != bad.url } }
            if (panel != "streams") return@launch r.end(false, "The Streams panel was closed")
            Voice.tried(resumeKey, bad)
            pc = 0; px = 0
            pr = streams.indexOfFirst { it.url == bad.url }.coerceAtLeast(0)
            delay(500)
            val left = Voice.untried(streams)
            val to = left.firstOrNull()
            if (to == null) {
                panel = null; Voice.forgetTried(); say("There's no other source to try")
                return@launch r.end(false, "There's no other source to try")
            }
            pr = streams.indexOf(to)
            delay(700) // long enough to see which one
            if (panel != "streams") return@launch r.end(false, "The Streams panel was closed")
            r.handed = true
            switchTo(to, left.drop(1))
        }.also { it.invokeOnCompletion { if (!r.handed) r.end(false, "The player was closed") } }
    }
    /** The play and pause keys, and [Voice]: the same as OK on Play. null: whichever it isn't. */
    fun setPlaying(on: Boolean?) {
        if (switching != null || on == playing) return
        toggle(); bump++
        if (!playing && panel == null && !epOpen && !infoOpen) { shown = true; focus = "play" }
    }
    DisposableEffect(Unit) {
        val link = Voice.PlayerLink(args, state = {
            org.json.JSONObject().put("state", when {
                error != null -> "error"; !firstFrame -> "loading"; !playing -> "paused"; buffering -> "buffering"; else -> "playing"
            }).put("position", pos).put("length", total).put("error", error ?: "")
                .put("source", stream?.let { s -> (s.addon + " · " + s.name + " · " + s.title).replace(Regex("\\s+"), " ").take(200) } ?: "")
        }, play = ::setPlaying, otherSource = ::otherSource,
            tracks = { k -> engine?.let { if (k == "subs") it.subs() else it.audio() }.orEmpty() },
            select = { k, id -> engine?.let { if (k == "subs") it.selectSub(id) else it.selectAudio(id) } })
        Voice.player = link
        // the next player is there before this one goes
        onDispose { if (Voice.player === link) { Voice.player = null; Voice.report(false, "The player was closed") } }
    }
    val upNow = isEpisode && nextEp != null && !upDismissed && firstFrame && total > 60 &&
        pos >= ((segs?.outro?.start?.toInt()?.takeIf { it > total / 2 } ?: (total - 30)))
    LaunchedEffect(upNow, Settings.autoNextEp.value) {
        upT.floatValue = 0f
        if (!upNow || !Settings.autoNextEp.value) return@LaunchedEffect
        val ep = nextEp ?: return@LaunchedEffect
        // its sources are found during the countdown, so it can start as soon as that ends
        if (stream != null && Settings.player.value != "external" && Addons.list.isNotEmpty()) args.imdb?.let { streamsOf(ep, it) }
        var last = 0L
        while (upT.floatValue < 1f) withFrameNanos { n ->
            val dt = if (last == 0L) 0f else ((n - last) / 1e9f).coerceIn(0f, .1f)
            last = n
            // it waits while you're doing something else
            if (!shown && playing && panel == null && !epOpen && !infoOpen) upT.floatValue = (upT.floatValue + dt / UP_NEXT_S).coerceAtMost(1f)
        }
        goEpisode(ep)
    }

    // Skip intro / Skip recap (IntroDB): the words stay for 10 s from when the intro starts (or is seeked into), their line
    // filling as they do, then leave the picture alone. With the controls up they're there for as long as the intro lasts.
    val seg = if (Settings.skipSegments.value == "button" && firstFrame && error == null) activeSegment(segs, pos) else null
    val segT = remember { mutableFloatStateOf(0f) }
    val segFresh by remember { androidx.compose.runtime.derivedStateOf { segT.floatValue < 1f } }
    LaunchedEffect(seg?.first) {
        segT.floatValue = 0f
        if (seg == null) return@LaunchedEffect
        var last = 0L
        while (segT.floatValue < 1f) withFrameNanos { n ->
            val dt = if (last == 0L) 0f else ((n - last) / 1e9f).coerceIn(0f, .1f)
            last = n
            if (playing && !buffering && panel == null && !epOpen && !infoOpen) segT.floatValue = (segT.floatValue + dt / SKIP_S).coerceAtMost(1f)
        }
    }
    /** On its own (controls hidden) the button is there, and takes OK, only for those 10 s. */
    fun skipAlone() = seg != null && segT.floatValue < 1f && playing
    fun skipSegment() {
        val end = seg?.second?.end ?: return
        engine?.seekTo((end * 1000).toLong()); pos = end.toInt()
        // you skipped to watch: it plays on, also from a pause
        playing = true; engine?.playing = true
        focus = "play"; shown = false
    }

    nav.handler(entry.uid) { k ->
        bump++
        if (switching != null) { if (k == Key.Back) stay(); return@handler true }
        if (infoOpen) { if (k == Key.Back || k == Key.Ok) infoOpen = false; return@handler true }
        if (epOpen) {
            val list = epLists[epSeason].orEmpty()
            val si = epSeasons.indexOf(epSeason)
            fun season(d: Int) {
                val n = epSeasons.getOrNull(si + d) ?: return
                epSeason = n; loadSeason(n); epTop = 0
            }
            when (k) {
                Key.Back -> epOpen = false
                Key.Up -> if (epRow > 0) epRow-- else epRow = -1
                Key.Down -> if (epRow < list.size - 1) epRow++
                Key.Left -> if (epRow < 0) season(-1) else epOpen = false
                Key.Right -> if (epRow < 0) season(1)
                Key.Ok, Key.LongOk -> when {
                    epRow < 0 -> { epRow = 0; epTop = 0 }
                    else -> list.getOrNull(epRow)?.let { ep ->
                        val today = LocalDate.now().toString()
                        when {
                            ep.season == args.season && ep.n == args.episode -> epOpen = false
                            ep.airDate.isEmpty() || ep.airDate > today -> say(if (ep.airDate.isEmpty()) "This episode hasn't aired yet" else "This episode airs on ${ep.airDate}")
                            else -> goEpisode(ep)
                        }
                    }
                }
                else -> {}
            }
            return@handler true
        }
        panel?.let { kind ->
            val spec = panelSpec(kind)
            val cols = spec.cols
            fun cellsAt(c: Int, r: Int) = cols[c].items.getOrNull(r)?.cells ?: 1
            when (k) {
                Key.Back -> panel = null
                Key.Up -> if (pr > 0) { pr--; px = px.coerceAtMost(cellsAt(pc, pr) - 1) }
                Key.Down -> if (pr < cols[pc].items.size - 1) { pr++; px = px.coerceAtMost(cellsAt(pc, pr) - 1) }
                Key.Left -> if (px > 0) px-- else if (pc > 0) {
                    pc--; pr = pr.coerceAtMost((cols[pc].items.size - 1).coerceAtLeast(0)); px = cellsAt(pc, pr) - 1
                } else panel = null
                Key.Right -> if (px < cellsAt(pc, pr) - 1) px++ else if (pc < cols.size - 1 && cols[pc + 1].items.isNotEmpty()) {
                    pc++; pr = pr.coerceAtMost(cols[pc].items.size - 1); px = 0
                }
                Key.Ok, Key.LongOk -> when (val it = cols[pc].items.getOrNull(pr)) {
                    is PItem.Option -> { it.act(); if (kind != "streams") Unit }
                    is PItem.Step -> if (px == 0) it.minus() else it.plus()
                    is PItem.Choice -> it.pick(px)
                    null -> {}
                }
                else -> {}
            }
            return@handler true
        }
        if (k == Key.Back) {
            when {
                shown && error == null -> shown = false
                upNow -> upDismissed = true
                else -> leave()
            }
            return@handler true
        }
        if (error != null && k == Key.Ok) { nav.replace(Screen.Sources(args.with(null)), entry); return@handler true }
        if (!shown && k == Key.Ok && skipAlone()) { skipSegment(); return@handler true }
        if (!shown && k == Key.Ok && upNow) { nextEp?.let(::goEpisode); return@handler true }
        if (!shown) {
            shown = true
            when (k) {
                Key.Left, Key.Right -> { focus = "bar"; seekHeld(if (k == Key.Left) -1 else 1) }
                Key.Ok -> { focus = "play"; toggle() }
                else -> focus = "play"
            }
            return@handler true
        }
        val i = btns.indexOfFirst { it.id == focus }
        when (k) {
            // from the bottom up: the buttons, the bar, Skip intro while there is one
            Key.Up -> focus = if (focus == "bar" && seg != null || focus == "skip") "skip" else "bar"
            Key.Down -> if (focus == "skip") focus = "bar" else if (focus == "bar") focus = "play"
            Key.Left -> if (focus == "bar") seekHeld(-1) else if (i > 0) focus = btns[i - 1].id
            Key.Right -> if (focus == "bar") seekHeld(1) else if (i >= 0 && i < btns.size - 1) focus = btns[i + 1].id
            Key.Ok, Key.LongOk -> when (focus) { "bar" -> toggle(); "skip" -> skipSegment(); else -> press(focus) }
            else -> {}
        }
        true
    }
    // the row changes when the next / previous episode turns up, and Skip intro goes when the intro ends: keep focus on something that exists
    if (focus != "bar" && !(focus == "skip" && seg != null) && btns.none { it.id == focus }) focus = "play"

    val osd by animateFloatAsState(if (shown) 1f else 0f, tween(450, easing = Ease), label = "osd")
    if (shown || osd > 0f) LaunchedEffect(engine) {
        val e = engine
        head.follow(target = { e?.positionMs() ?: (pos * 1000L) }, dur = { e?.durationMs()?.takeIf { it > 0 } ?: (total * 1000L) },
            rate = { if (playing && !buffering) SPEEDS[speed] else 0f }, buffered = { bufferedTo * 1000L })
    }
    val paused by animateFloatAsState(if (!playing) 1f else 0f, tween(500, easing = CssEase), label = "pm")
    val panelIn by animateFloatAsState(if (panel != null) 1f else 0f, tween(280, easing = Ease), label = "pn")
    val infoIn by animateFloatAsState(if (infoOpen) 1f else 0f, tween(280, easing = Ease), label = "inf")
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
        if (!firstFrame) Box(Modifier.fillMaxSize().vignette())
        // the next episode's picture, over this one until its player takes over with the same one
        if (coverArt != null) Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover.value }.background(Color.Black)) {
            Crossfade(coverArt, Modifier.fillMaxSize(), colorFilter = frameDim)
            Box(Modifier.fillMaxSize().vignette())
        }
        if (stream != null && (buffering || !firstFrame || switching != null) && error == null) Box(Modifier.align(Alignment.Center)) { Spinner(44f) }
        error?.let {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                T(it, 30f, weight = 400, color = Ink)
                T("Press OK to choose another source", 24f, color = Ink60, modifier = Modifier.padding(top = 12.px))
            }
        }

        // subtitles (ExoPlayer; VLC draws its own), lifted above the controls while they show
        val upA by animateFloatAsState(if (upNow && !shown && panel == null && switching == null) 1f else 0f, tween(400, easing = CssEase), label = "up")
        if (!infoOpen) Subtitles(cues, osd, upA)

        // dim behind the controls: top and bottom gradients
        Box(Modifier.fillMaxWidth().height(320.px).graphicsLayer { alpha = osd }
            .background(Brush.verticalGradient(0f to Color.Black.copy(.8f), .6f to Color.Black.copy(.35f), 1f to Color.Transparent)))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(520.px).graphicsLayer { alpha = osd }
            .background(Brush.verticalGradient(0f to Color.Transparent, .55f to Color.Black.copy(.7f), 1f to Color.Black.copy(.92f))))

        // top left: logo (or title) and episode; PAUSED under them
        Column(Modifier.offset(96.px, 64.px).graphicsLayer { alpha = osd; translationY = -(1f - osd) * 16.spx }) {
            Box(Modifier.height(96.px), contentAlignment = Alignment.BottomStart) {
                if (args.logo != null && Settings.logosDetails.value) LateLogo(args.logo, show = true, instant = true, maxW = 560f, maxH = 96f, modifier = Modifier.says(args.title))
                else T(args.title, 56f, weight = 400, lineHeight = 1.1f, maxLines = 1, ellipsis = true, modifier = Modifier.width(1100.px))
            }
            if (args.sub.isNotEmpty()) T(args.sub, 26f, weight = 400, color = Ink80, maxLines = 1, ellipsis = true, modifier = Modifier.padding(top = 14.px).width(1100.px))
            T("PAUSED", 18f, weight = 400, color = Ink60, letterSpacingEm = .14f, modifier = Modifier.padding(top = 16.px).graphicsLayer { alpha = paused })
        }
        // top right: clock, when it ends, what's playing
        Column(Modifier.align(Alignment.TopEnd).padding(top = 58.px, end = 96.px).graphicsLayer { alpha = osd; translationY = -(1f - osd) * 16.spx },
            horizontalAlignment = Alignment.End) {
            var now by remember { mutableStateOf(LocalTime.now()) }
            LaunchedEffect(Unit) { while (true) { delay(5000); now = LocalTime.now() } }
            if (Settings.playerClock.value) {
                T(clockText(now), 44f, weight = 300, letterSpacingEm = -.02f)
                val ends = now.plusSeconds(((total - pos) / SPEEDS[speed]).toLong())
                T("Ends at " + clockText(ends), 22f, weight = 400, color = Ink80, modifier = Modifier.padding(top = 4.px))
            }
            techLine(info)?.let { T(it, 20f, weight = 400, color = Ink60, modifier = Modifier.padding(top = 6.px)) }
        }

        val segShow = seg != null && panel == null && !epOpen && !infoOpen && switching == null && (shown || segFresh && playing)
        val segA by animateFloatAsState(if (segShow) 1f else 0f, tween(450, easing = CssEase), label = "seg")
        var segLabel by remember { mutableStateOf("Skip intro") }
        if (seg != null) segLabel = if (seg.first == "recap") "Skip recap" else "Skip intro"
        if (segA > 0f) SkipWords(segLabel, { segT.floatValue }, segA, line = segFresh, controls = shown, on = shown && focus == "skip")

        // Up next: in the credits of an episode, the next one's still with a countdown (Back keeps the credits)
        if (upA > 0f) nextEp?.let { ep -> UpNext(ep, { upT.floatValue }, Settings.autoNextEp.value, upA) }

        // Episodes: a list down the right side while the picture keeps playing on the left
        val epA by animateFloatAsState(if (epOpen) 1f else 0f, tween(320, easing = Ease), label = "ep")
        if (epA > 0f) {
            val list = epLists[epSeason].orEmpty()
            // keep the focused row on screen: rows are 112 px, the focused one 350, in 800 px of list
            if (epRow >= 0) {
                if (epRow < epTop) epTop = epRow
                while (epTop < epRow && (epRow - epTop) * 112 + 350 > 800) epTop++
            }
            EpisodesSide(list, epSeasons, epSeason, epRow, epTop, args.season, args.episode, args.imdb ?: args.title, pos, total, epA)
        }

        // notes (resumed, switched to VLC) show briefly on their own, controls or not
        val noteA by animateFloatAsState(if (note != null) 1f else 0f, tween(300, easing = CssEase), label = "nt")
        var lastNote by remember { mutableStateOf("") }
        note?.let { lastNote = it }
        if (noteA > 0f) T(lastNote, 24f, weight = 400, color = Ink80, shadow = Shadow(Color.Black, Offset(0f, 2f.spx), 8f.spx), maxLines = 2,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 250.px).width(1100.px).graphicsLayer { alpha = noteA }, align = TextAlign.Center)

        // bottom: the bar, times, the icon row
        val over = panel != null || epOpen || infoOpen
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .graphicsLayer { alpha = osd; translationY = (1f - osd) * 24.spx }.outOfSight { !shown || over }
                .padding(start = 96.px, end = 96.px, bottom = 64.px)
        ) {
            // Will (round 20): the times sit above the bar, and the bar rests just above the buttons
            Bar(head, focus == "bar", clock(pos), clock(pos), "-" + clock(total - pos))
            Box(Modifier.fillMaxWidth().padding(top = 2.px).height(120.px)) {
                Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.Bottom) {
                    btns.filter { it.id != "cog" }.forEach { b ->
                        if (b.id == "subs") Box(Modifier.padding(start = 6.px, end = 34.px, bottom = 18.px).size(1.5f.px, 36.px).background(Ink20))
                        IconButton(b, focus == b.id, big = b.id == "play")
                        Spacer(Modifier.width(if (b.id == "play") 28.px else 20.px))
                    }
                }
                Box(Modifier.align(Alignment.BottomEnd)) { IconButton(btns.last(), focus == "cog", big = false) }
            }
        }

        // panels
        if (panelIn > 0f) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = panelIn }.background(Color.Black.copy(.45f)))
            var lastKind by remember { mutableStateOf("subs") }
            panel?.let { lastKind = it }
            val spec = panelSpec(lastKind)
            PanelCard(spec, if (panel != null) pc else -1, pr, px, panelIn)
        }
        if (infoIn > 0f) InfoPage(args, stream, info?.takeIf { it.engine == engine?.name } ?: engine?.let { PlayInfo(it.name) }, infoIn, audioDelay, subDelay, engine?.subs()?.firstOrNull { it.selected }?.label, SPEEDS[speed])
    }
}

/** Skip intro stays on the picture by itself for this long. */
private const val SKIP_S = 10f

/** Up next plays by itself after this long. */
private const val UP_NEXT_S = 10f

/** Darker towards the corners: the artwork behind a loading player. */
private fun Modifier.vignette() = drawBehind {
    drawRect(Brush.radialGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(.55f),
        center = Offset(size.width / 2, size.height * .4f), radius = size.width * .6f))
}

/** "2160p · HDR10 · TrueHD 7.1 · 61 Mbps" for the top right. */
private fun techLine(i: PlayInfo?): String? {
    if (i == null) return null
    val a = listOfNotNull(i.audioCodec, channelsText(i.channels)).joinToString(" ").ifEmpty { null }
    val br = i.bitrate.takeIf { it > 0 }?.let { "${(it / 1_000_000).coerceAtLeast(1)} Mbps" }
    return listOfNotNull(resolutionText(i.width, i.height), i.hdr, a, br).joinToString(" · ").ifEmpty { null }
}

@Composable
private fun Subtitles(cues: List<SubCue>, osd: Float, up: Float) {
    if (cues.isEmpty()) return
    val bg = Settings.subBg.value
    val lift = 70f + Settings.subPos.value * 21.6f
    Box(Modifier.fillMaxSize()) {
        val text = cues.mapNotNull { it.text }.joinToString("\n")
        if (text.isNotBlank()) {
            val sz = SUB_SIZES[Settings.subSize.value.coerceIn(0, SUB_SIZES.size - 1)]
            // Up next takes the bottom right: subtitles move left of it
            Box(Modifier.align(Alignment.BottomCenter).padding(start = (240f - 144f * up).px, end = (240f + 520f * up).px).graphicsLayer { translationY = -(lift + osd * 300f).spx }
                .then(if (bg == "box") Modifier.clip(RoundedCornerShape(6.px)).background(Color.Black.copy(.62f)).padding(horizontal = 16.px, vertical = 6.px) else Modifier)) {
                T(text, sz, weight = 500, color = Color.White, lineHeight = 1.25f, align = TextAlign.Center,
                    shadow = if (bg == "shadow") Shadow(Color.Black, Offset(0f, 2f.spx), 8f.spx) else null)
            }
        }
        // picture subtitles (PGS, VobSub): placed where the disc put them, on the 1920x1080 frame
        cues.filter { it.bmp != null }.forEach { c ->
            val b = c.bmp!!
            val w = (if (c.w > 0f) c.w else b.width / 1920f) * 1920f
            val h = if (c.h > 0f) c.h * 1080f else w * b.height / b.width
            Image(b.asImageBitmap(), null, contentScale = ContentScale.FillBounds,
                modifier = Modifier.offset((c.x * 1920f).px, (c.y * 1080f).px).size(w.px, h.px)
                    .graphicsLayer { translationY = -(Settings.subPos.value * 21.6f + osd * 120f).spx })
        }
    }
}

@Composable
private fun IconButton(b: Btn, on: Boolean, big: Boolean) {
    val bg by animateFloatAsState(if (on) 1f else 0f, tween(220, easing = CssEase), label = "ib")
    val sc by animateFloatAsState(if (on && !big) 1.08f else 1f, tween(250, easing = Ease), label = "is")
    val size = if (big) 84f else 72f
    // the name: a very quick fade, nothing else (Will, round 20). Out faster than in, so two names never overlap.
    val label by animateFloatAsState(if (on) 1f else 0f, if (on) tween(120, delayMillis = 40, easing = LinearEasing) else tween(60, easing = LinearEasing), label = "il")
    Column(Modifier.item(b.label) { on }, horizontalAlignment = Alignment.CenterHorizontally) {
        // the focused icon's name, above it
        Box(Modifier.size(size.px, 44.px).graphicsLayer { alpha = if (big) 0f else label }, contentAlignment = Alignment.TopCenter) {
            T(b.label, 20f, weight = 400, color = Ink, maxLines = 1, modifier = Modifier.wrapContentWidth(Alignment.CenterHorizontally, unbounded = true))
        }
        Box(Modifier.size(size.px).graphicsLayer { scaleX = sc; scaleY = sc }.clip(CircleShape).drawBehind {
            if (big) drawCircle(Color.White.copy(.14f + .86f * bg))
            else if (bg > 0f) drawCircle(Color.White.copy(.16f * bg))
        }, contentAlignment = Alignment.Center) {
            val ink = if (big) androidx.compose.ui.graphics.lerp(Ink, Color.Black, bg) else androidx.compose.ui.graphics.lerp(Ink80, Ink, bg)
            Lucide(b.icon, if (big) 36f else 34f, ink, filled = b.icon == "play" || b.icon == "pause")
        }
    }
}

@Composable
private fun Bar(head: Playhead, on: Boolean, time: String, left: String, right: String) {
    val h by animateFloatAsState(if (on) 8f else 4f, tween(200, easing = CssEase), label = "bh")
    val knob by animateFloatAsState(if (on) 1f else 0f, tween(250, easing = Ease), label = "bk")
    Box(Modifier.fillMaxWidth().height(96.px).item("Position $time, ${right.removePrefix("-")} left") { on }) {
        // the times, resting on the bar at either end
        Row(Modifier.fillMaxWidth().align(Alignment.TopStart).padding(top = 34.px), horizontalArrangement = Arrangement.SpaceBetween) {
            T(left, 22f, weight = 400, color = Ink60, modifier = Modifier.graphicsLayer { alpha = 1f - knob })
            T(right, 22f, weight = 400, color = Ink60)
        }
        // while seeking, the time rides above the knob instead (above the times row, so it never covers them)
        if (knob > 0f) Box(Modifier.width(100.px).graphicsLayer { alpha = knob; translationX = (1728f * head.at - 50f).coerceIn(0f, 1628f).spx },
            contentAlignment = Alignment.Center) {
            Box(Modifier.clip(RoundedCornerShape(8.px)).background(Color.Black.copy(.7f)).padding(horizontal = 14.px, vertical = 4.px)) { T(time, 22f, weight = 400) }
        }
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(22.px).drawBehind {
            val bh = h.spx
            val y = size.height / 2 - bh / 2
            val r = androidx.compose.ui.geometry.CornerRadius(bh / 2)
            drawRoundRect(Ink20, Offset(0f, y), Size(size.width, bh), r)
            val p = head.at; val buffered = head.loaded
            if (buffered > p) drawRoundRect(Color.White.copy(.35f), Offset(0f, y), Size(size.width * buffered.coerceAtMost(1f), bh), r)
            drawRoundRect(Color.White, Offset(0f, y), Size(size.width * p, bh), r)
            if (knob > 0f) drawCircle(Color.White.copy(knob), radius = 11.spx * (.4f + .6f * knob), center = Offset(size.width * p, size.height / 2))
        })
    }
}

/** Mockup ep-B: the season's episodes down the right side; the focused one opens up with its still and summary. */
@Composable
private fun EpisodesSide(
    list: List<Episode>, seasons: List<Int>, season: Int, row: Int, top: Int, nowSeason: Int, nowEp: Int, showKey: String,
    pos: Int, total: Int, a: Float,
) {
    val x0 = 1124
    val today = remember { LocalDate.now().toString() }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }) {
        Box(Modifier.align(Alignment.TopEnd).size(900.px, 1080.px).background(
            Brush.horizontalGradient(0f to Color.Transparent, .18f to Color(0xE6080810), 1f to Color(0xF7080810))))
        Column(Modifier.offset(x0.px, 72.px).width(700.px).graphicsLayer { translationX = (1f - a) * 40.spx }) {
            T("EPISODES", 18f, weight = 400, color = Ink60, letterSpacingEm = .14f)
            // season tabs: the shown one is bright; underlined when the tabs have focus
            Row(Modifier.padding(top = 14.px).height(52.px), verticalAlignment = Alignment.CenterVertically) {
                val si = seasons.indexOf(season).coerceAtLeast(0)
                // a window of seasons that fits the 700 px: the shown one and its neighbours
                val from = (si - 1).coerceAtLeast(0).coerceAtMost((seasons.size - 4).coerceAtLeast(0))
                if (from > 0) NavChevron(ChevronDir.Left, Modifier.padding(end = 8.px))
                seasons.drop(from).take(4).forEach { n ->
                    val on = n == season
                    Column(Modifier.padding(end = 44.px).item("Season $n", tab = on) { on && row < 0 }) {
                        T("Season $n", 28f, weight = if (on) 500 else 400, color = if (on) Ink else Ink45)
                        Box(Modifier.padding(top = 6.px).height(3.px).width(if (on && row < 0) 120.px else 0.px).background(Ink))
                    }
                }
                if (from + 4 < seasons.size) NavChevron(ChevronDir.Right)
            }
            Box(Modifier.padding(top = 20.px).height(800.px).fillMaxWidth().clip(RoundedCornerShape(12.px))) {
                if (list.isEmpty()) T("Loading episodes…", 24f, weight = 300, color = Ink60, modifier = Modifier.padding(top = 20.px, start = 20.px))
                Column {
                    // only whole rows: none is ever cut off at the bottom edge
                    var used = 0
                    val fit = list.drop(top).withIndex().takeWhile { (k, _) -> used += if (top + k == row) 350 else 112; used <= 800 }.map { it.value }
                    fit.forEachIndexed { k, e ->
                        val i = top + k
                        val prog = Library.progressOf(Library.progressKey(showKey, e.season, e.n))
                        val playing = e.season == nowSeason && e.n == nowEp
                        val done = prog?.done == true
                        val part = when {
                            playing && total > 0 -> pos.toFloat() / total
                            prog != null && !done && prog.dur > 0 -> prog.pos.toFloat() / prog.dur
                            else -> 0f
                        }
                        val aired = e.airDate.isNotEmpty() && e.airDate <= today
                        val when_ = if (aired) null else if (e.airDate.isEmpty()) "Not aired yet" else "Airs ${e.airDate}"
                        val sub = listOfNotNull(if (playing) "Playing now" else null, when_, e.runtime.takeIf { it > 0 }?.let { "${it}m" }).joinToString(" · ")
                        key(e.season, e.n) {
                            val said = Modifier.item("Episode ${e.n}: ${e.name}" + (if (playing) ", playing now" else if (done) ", watched" else "") + if (when_ != null) ", $when_" else "") { i == row }
                            if (i == row) Column(said.padding(bottom = 20.px).width(700.px).height(330.px).clip(RoundedCornerShape(12.px))
                                    .background(Ink.copy(.08f)).padding(20.px)) {
                                Row {
                                    EpStill(e, 300f, 169f, part, done)
                                    Column(Modifier.padding(start = 24.px).width(336.px)) {
                                        T("Episode ${e.n}", 20f, weight = 400, color = Ink60, modifier = Modifier.padding(top = 2.px))
                                        T(e.name, 30f, weight = 500, maxLines = 2, ellipsis = true, lineHeight = 1.2f, modifier = Modifier.padding(top = 8.px))
                                        T(sub, 20f, weight = 400, color = if (playing) Ink else Ink60, modifier = Modifier.padding(top = 14.px))
                                    }
                                }
                                if (e.overview.isNotBlank()) T(e.overview, 20f, weight = 400, color = Ink80, lineHeight = 1.45f, maxLines = 3, ellipsis = true,
                                    modifier = Modifier.padding(top = 22.px).width(660.px))
                            } else Row(said.height(112.px).padding(start = 20.px).graphicsLayer { alpha = if (aired) 1f else .55f }) {
                                EpStill(e, 160f, 90f, part, done)
                                T("${e.n}", 22f, weight = 400, color = Ink45, modifier = Modifier.padding(start = 24.px, top = 14.px).width(40.px))
                                Column(Modifier.padding(top = 14.px)) {
                                    T(e.name, 24f, weight = 400, color = if (playing) Ink else Ink80, maxLines = 1, ellipsis = true, modifier = Modifier.width(430.px))
                                    T(sub, 18f, weight = 400, color = if (playing) Ink else Ink45, modifier = Modifier.padding(top = 6.px))
                                }
                            }
                        }
                    }
                }
            }
        }
        val below = list.isNotEmpty() && run {
            var h = 0; var i = top
            while (i < list.size && h <= 800) { h += if (i == row) 350 else 112; i++ }
            h > 800
        }
        if (below) NavChevron(ChevronDir.Down, Modifier.offset((x0 + 332).px, 1000.px))
    }
}

@Composable
private fun EpStill(e: Episode, w: Float, h: Float, part: Float, done: Boolean) {
    Box(Modifier.size(w.px, h.px).clip(RoundedCornerShape(6.px)).background(Color(0xFF16161A))) {
        if (e.still != null) AsyncImage("https://image.tmdb.org/t/p/${if (w > 200) "w780" else "w300"}${e.still}", null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        if (done) Box(Modifier.align(Alignment.TopEnd).padding(8.px).size(30.px).clip(CircleShape).background(Color.Black.copy(.55f)),
            contentAlignment = Alignment.Center) { Lucide("check", 18f, Ink, stroke = 2.4f) }
        if (part > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(part.coerceIn(0f, 1f)).height(5.px).background(Color.White))
    }
}

/** "Skip intro" as words, like Mirror's other text buttons, over a thin line that fills while they stay. Bottom right; just above the bar when the controls show. */
@Composable
private fun SkipWords(label: String, t: () -> Float, a: Float, line: Boolean, controls: Boolean, on: Boolean) {
    val lift by animateFloatAsState(if (controls) 1f else 0f, tween(450, easing = Ease), label = "sl")
    val color by animateColorAsState(if (on || !controls) Color.White else Ink60, tween(250, easing = CssEase), label = "sc")
    val scale by animateFloatAsState(if (on) 1.07f else 1f, tween(300, easing = Ease), label = "ss")
    val lineA by animateFloatAsState(if (line) 1f else 0f, tween(450, easing = CssEase), label = "la")
    Box(Modifier.fillMaxSize()) {
        // a soft shade in the corner, so the words read on a bright picture; the controls bring their own
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = a * (1f - lift) }.drawBehind {
            drawRect(Brush.radialGradient(0f to Color.Black.copy(.62f), .5f to Color.Black.copy(.28f), 1f to Color.Transparent,
                center = Offset(size.width, size.height), radius = size.width * .42f))
        })
        Column(Modifier.align(Alignment.BottomEnd).padding(end = 96.px, bottom = 76.px).graphicsLayer {
            alpha = a; translationY = -lift * 200.spx
            scaleX = scale; scaleY = scale; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, .5f)
        }.width(androidx.compose.foundation.layout.IntrinsicSize.Max)) {
            T(label, 42f, modifier = Modifier.item(label) { on || !controls }, weight = if (on || !controls) 400 else 300, colorProducer = { color }, maxLines = 1, shadow = Shadow(Color.Black.copy(.5f), Offset(0f, 1f.spx), 10f.spx))
            Box(Modifier.padding(top = 10.px).fillMaxWidth().height(3.px).drawBehind {
                drawRect(Color.White.copy(.25f * lineA))
                drawRect(color.copy(alpha = color.alpha * lineA), size = Size(size.width * t(), size.height))
            })
        }
    }
}

@Composable
private fun UpNext(ep: Episode, t: () -> Float, auto: Boolean, a: Float) {
    val left by remember { androidx.compose.runtime.derivedStateOf { kotlin.math.ceil((1f - t()) * UP_NEXT_S - .001f).toInt().coerceAtLeast(0) } }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }.drawBehind {
        drawRect(Brush.radialGradient(0f to Color.Black.copy(.88f), .55f to Color.Black.copy(.5f), 1f to Color.Transparent,
            center = Offset(size.width, size.height), radius = size.width * .7f))
    }) {
        Column(Modifier.align(Alignment.BottomEnd).padding(end = 96.px, bottom = 64.px).width(560.px).graphicsLayer { translationY = (1f - a) * 30.spx }.item("Up next: S${ep.season} E${ep.n} · ${ep.name}") { true }) {
            T(if (auto) "Up next in $left s" else "Up next", 20f, weight = 400, color = Ink60, letterSpacingEm = .06f)
            T("S${ep.season} E${ep.n} · ${ep.name}", 30f, weight = 400, maxLines = 1, ellipsis = true, modifier = Modifier.padding(top = 6.px, bottom = 20.px))
            Box(Modifier.size(560.px, 315.px).border(3.px, Ink.copy(.9f), RoundedCornerShape(10.px)).clip(RoundedCornerShape(10.px)).background(Color(0xFF111111))) {
                if (ep.still != null) AsyncImage("https://image.tmdb.org/t/p/w780${ep.still}", null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                if (auto) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(6.px).graphicsLayer { }.drawBehind {
                    drawRect(Color.White.copy(.25f))
                    drawRect(Color.White, size = Size(size.width * t(), size.height))
                })
            }
            T("OK plays it · Back keeps the credits", 20f, weight = 400, color = Ink60, modifier = Modifier.padding(top = 14.px))
        }
    }
}

@Composable
private fun PanelCard(spec: PanelSpec, fc: Int, fr: Int, fx: Int, a: Float) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.width(spec.width.px).graphicsLayer { alpha = a; translationY = (1f - a) * 30.spx }
            .clip(RoundedCornerShape(18.px)).background(Color(0xFF0C0C10)).padding(start = 56.px, end = 56.px, top = 44.px, bottom = 48.px)) {
            T(spec.title, 36f, weight = 500)
            Row(Modifier.padding(top = 36.px), horizontalArrangement = Arrangement.spacedBy(80.px)) {
                spec.cols.forEachIndexed { c, col ->
                    Column(Modifier.width(col.width.px)) {
                        val scroll = col.items.all { it is PItem.Option } && col.items.size > 6
                        Box(Modifier.height(if (col.items.all { it is PItem.Option }) (minOf(col.items.size.coerceAtLeast(1), 6) * 92).px else androidx.compose.ui.unit.Dp.Unspecified)
                            .then(if (scroll) Modifier.clip(RoundedCornerShape(12.px)) else Modifier)) {
                            Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true)
                                .graphicsLayer { if (scroll && c == fc) translationY = -(fr - 4).coerceIn(0, col.items.size - 6) * 92f.spx }) {
                                if (col.items.isEmpty()) col.empty?.let { T(it, 26f, weight = 300, color = Ink60, modifier = Modifier.padding(top = 18.px, start = 22.px)) }
                                col.items.forEachIndexed { r, it ->
                                    val on = c == fc && r == fr
                                    when (it) {
                                        is PItem.Option -> OptionRow(it, on)
                                        is PItem.Step -> StepRow(it, if (on) fx else -1)
                                        is PItem.Choice -> ChoiceRow(it, if (on) fx else -1)
                                    }
                                }
                            }
                        }
                        col.note?.let { T(it, 18f, weight = 400, color = Ink45, lineHeight = 1.4f, modifier = Modifier.padding(top = 20.px)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionRow(o: PItem.Option, on: Boolean) {
    val bg by animateFloatAsState(if (on) 1f else 0f, tween(180, easing = CssEase), label = "or")
    val ink = androidx.compose.ui.graphics.lerp(Ink, Color.Black, bg)
    Row(Modifier.padding(bottom = 8.px).fillMaxWidth().height(84.px).item(if (o.detail.isEmpty()) o.label else "${o.label}, ${o.detail}", checked = o.selected) { on }.clip(RoundedCornerShape(12.px)).background(Ink.copy(bg)).padding(horizontal = 22.px),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(o.label, 26f, weight = 400, color = ink, maxLines = 1, ellipsis = true)
            if (o.detail.isNotEmpty()) T(o.detail, 18f, weight = 400, color = androidx.compose.ui.graphics.lerp(Ink45, Color.Black.copy(.6f), bg), maxLines = 1, ellipsis = true, modifier = Modifier.padding(top = 4.px))
        }
        if (o.selected) Lucide("check", 26f, ink, stroke = 2.2f)
    }
}

@Composable
private fun StepRow(s: PItem.Step, f: Int) {
    Column(Modifier.padding(bottom = 26.px)) {
        T(s.title, 22f, weight = 400, color = Ink60)
        Row(Modifier.padding(top = 10.px), verticalAlignment = Alignment.CenterVertically) {
            StepBox("minus", "Less ${s.title.lowercase()}", f == 0)
            T(s.value, 30f, weight = 400, align = TextAlign.Center, modifier = Modifier.width(220.px))
            StepBox("plus", "More ${s.title.lowercase()}", f == 1)
        }
    }
}

@Composable
private fun StepBox(icon: String, name: String, on: Boolean) {
    val bg by animateFloatAsState(if (on) 1f else 0f, tween(180, easing = CssEase), label = "sb")
    Box(Modifier.size(80.px, 60.px).item(name) { on }.clip(RoundedCornerShape(12.px)).background(Ink.copy(bg))
        .border(1.5f.px, Ink20.copy(alpha = .2f * (1f - bg)), RoundedCornerShape(12.px)), contentAlignment = Alignment.Center) {
        Lucide(icon, 28f, androidx.compose.ui.graphics.lerp(Ink, Color.Black, bg), stroke = 2f)
    }
}

@Composable
private fun ChoiceRow(c: PItem.Choice, f: Int) {
    Column(Modifier.padding(bottom = 26.px)) {
        T(c.title, 22f, weight = 400, color = Ink60)
        Row(Modifier.padding(top = 10.px), horizontalArrangement = Arrangement.spacedBy(14.px)) {
            c.options.forEachIndexed { n, l ->
                val on = n == f
                val bg by animateFloatAsState(if (on) 1f else 0f, tween(180, easing = CssEase), label = "cr")
                val ink = androidx.compose.ui.graphics.lerp(Ink, Color.Black, bg)
                Row(Modifier.height(64.px).item("${c.title}: $l", checked = n == c.selected) { on }.clip(RoundedCornerShape(12.px)).background(Ink.copy(bg))
                    .border(1.5f.px, if (n == c.selected) Ink.copy(.7f * (1f - bg)) else Ink20.copy(alpha = .2f * (1f - bg)), RoundedCornerShape(12.px))
                    .padding(horizontal = 24.px), verticalAlignment = Alignment.CenterVertically) {
                    if (n == c.selected) { Lucide("check", 22f, ink, stroke = 2.2f); Spacer(Modifier.width(10.px)) }
                    T(l, 24f, weight = 400, color = ink, maxLines = 1)
                }
            }
        }
    }
}

/** Info: the source and what the box is doing with it (codecs, buffer, network, dropped frames). */
@Composable
private fun InfoPage(args: SourcesArgs, s: Stream?, i: PlayInfo?, a: Float, audioDelay: Int, subDelay: Int, subTrack: String?, speed: Float) {
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }.background(Color.Black.copy(.95f))) {
        Column(Modifier.padding(start = 96.px, top = 140.px, end = 96.px)) {
            @Composable fun head(t: String, top: Float) = T(t, 18f, weight = 400, color = Ink45, letterSpacingEm = .14f, modifier = Modifier.padding(top = top.px))
            @Composable fun blocks(vararg kv: Pair<String, String?>) = Row(Modifier.padding(top = 14.px), horizontalArrangement = Arrangement.spacedBy(64.px)) {
                kv.filter { it.second != null }.forEach { (k, v) ->
                    Column { T(k, 18f, weight = 400, color = Ink45); T(v!!, 28f, weight = 400, modifier = Modifier.padding(top = 4.px)) }
                }
            }
            head("SOURCE", 0f)
            T(s?.let { (listOf(it.addon) + it.name.lines().map { l -> l.trim() }).filter { x -> x.isNotEmpty() }.distinct().joinToString(" · ") } ?: "Preview, no stream",
                34f, weight = 400, maxLines = 1, ellipsis = true, modifier = Modifier.padding(top = 10.px))
            s?.title?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.take(2)?.joinToString("  ·  ")?.let {
                T(it, 22f, weight = 400, color = Ink60, maxLines = 2, ellipsis = true, modifier = Modifier.padding(top = 8.px))
            }
            blocks("Size" to s?.sizeText?.ifEmpty { null }, "Player" to (i?.engine ?: "None"),
                "Buffer" to i?.bufferedMs?.takeIf { it > 0 }?.let { "${it / 1000} s ahead" }, "Title" to (args.title + if (args.sub.isNotEmpty()) " · " + args.sub.substringBefore(" · ") else ""))
            head("VIDEO", 36f)
            blocks("Codec" to (i?.videoCodec ?: "—"), "Resolution" to i?.width?.takeIf { it > 0 }?.let { "$it × ${i.height}" },
                "HDR" to (i?.hdr ?: if (i?.width ?: 0 > 0) "None" else null), "Frame rate" to i?.fps?.takeIf { it > 0 }?.let { "%.3f".format(it).trimEnd('0').trimEnd('.') },
                "Bitrate" to i?.bitrate?.takeIf { it > 0 }?.let { "%.1f Mbps".format(it / 1e6) })
            head("AUDIO", 36f)
            blocks("Codec" to (i?.audioCodec ?: "—"), "Channels" to i?.channels?.let { channelsText(it) }, "Sample rate" to i?.sampleRate?.takeIf { it > 0 }?.let { "${it / 1000} kHz" },
                "Language" to i?.audioLang, "Output" to i?.output, "Delay" to signed(audioDelay))
            head("SUBTITLES AND PLAYBACK", 36f)
            blocks("Subtitles" to (subTrack ?: "Off"), "Subtitle delay" to signed(subDelay), "Speed" to speedText(speed))
            head("NETWORK", 36f)
            blocks("Speed now" to i?.bandwidth?.takeIf { it > 0 }?.let { "%.0f Mbps".format(it / 1e6) }, "Dropped frames" to (i?.dropped ?: 0).toString())
        }
        T("Back or OK closes", 22f, weight = 400, color = Ink45, modifier = Modifier.align(Alignment.BottomStart).padding(start = 96.px, bottom = 72.px))
    }
}

// ---------- lucide icons (ISC licence), drawn from their 24-unit paths ----------

private val ICONS: Map<String, List<String>> = mapOf(
    "play" to listOf("M5 5a2 2 0 0 1 3.008-1.728l11.997 6.998a2 2 0 0 1 .003 3.458l-12 7A2 2 0 0 1 5 19z"),
    "pause" to listOf("M15 3h3a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1h-3a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z", "M6 3h3a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z"),
    "skip-forward" to listOf("M21 4v16", "M6.029 4.285A2 2 0 0 0 3 6v12a2 2 0 0 0 3.029 1.715l9.997-5.998a2 2 0 0 0 .003-3.432z"),
    "rewind" to listOf("M12 6a2 2 0 0 0-3.414-1.414l-6 6a2 2 0 0 0 0 2.828l6 6A2 2 0 0 0 12 18z", "M22 6a2 2 0 0 0-3.414-1.414l-6 6a2 2 0 0 0 0 2.828l6 6A2 2 0 0 0 22 18z"),
    CC to listOf("M10 9.17a3 3 0 1 0 0 5.66", "M17 9.17a3 3 0 1 0 0 5.66", "M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z"),
    "list-video" to listOf("M21 5H3", "M10 12H3", "M10 19H3", "M15 12.003a1 1 0 0 1 1.517-.859l4.997 2.997a1 1 0 0 1 0 1.718l-4.997 2.997a1 1 0 0 1-1.517-.86z"),
    "audio-lines" to listOf("M2 10v3", "M6 6v11", "M10 3v18", "M14 8v7", "M18 5v13", "M22 10v3"),
    "cloud" to listOf("M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9"),
    "external-link" to listOf("M15 3h6v6", "M10 14 21 3", "M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6"),
    "info" to listOf("M22 12a10 10 0 1 1-20 0a10 10 0 1 1 20 0z", "M12 16v-4", "M12 8h.01"),
    "settings" to listOf("M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33 4.033 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915", "M15 12a3 3 0 1 1-6 0a3 3 0 1 1 6 0z"),
    "check" to listOf("M20 6 9 17l-5-5"),
    "minus" to listOf("M5 12h14"),
    "plus" to listOf("M5 12h14", "M12 5v14"),
)
private val iconPaths = HashMap<String, List<Path>>()
private fun paths(name: String) = iconPaths.getOrPut(name) { ICONS[name].orEmpty().map { PathParser().parsePathString(it).toPath() } }

@Composable
private fun Lucide(name: String, sizePx: Float, color: Color, filled: Boolean = false, stroke: Float = 1.6f) {
    Box(Modifier.size(sizePx.px).drawBehind {
        val k = size.width / 24f
        scale(k, k, Offset.Zero) {
            for (p in paths(name)) {
                if (filled) drawPath(p, color, style = Fill)
                drawPath(p, color, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    })
}

/** The intro or recap being played now (IntroDB), with a couple of seconds' margin at its end. */
private fun activeSegment(s: im.wills.mirror.data.IntroDb.Segments?, pos: Int): Pair<String, im.wills.mirror.data.IntroDb.Segment>? {
    if (s == null) return null
    for ((n, sg) in listOf("recap" to s.recap, "intro" to s.intro)) if (sg != null && pos >= sg.start && pos < sg.end - 2) return n to sg
    return null
}
