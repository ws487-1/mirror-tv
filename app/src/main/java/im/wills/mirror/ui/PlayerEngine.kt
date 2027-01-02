package im.wills.mirror.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.SurfaceView
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import im.wills.mirror.data.Crashes
import im.wills.mirror.data.Stream
import im.wills.mirror.ffmpeg.AudioOut
import im.wills.mirror.ffmpeg.Bitstreams
import im.wills.mirror.ffmpeg.MirrorRenderers
import im.wills.mirror.ffmpeg.bitstreamsFor
import im.wills.mirror.ffmpeg.outputText
import im.wills.mirror.data.Settings
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import org.videolan.libvlc.interfaces.IMedia
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One audio or subtitle choice. id "off" turns subtitles off. [detail] is the second line (codec, channels, kind);
 *  [lang] is its language in English when known, also when [label] doesn't say. */
class TrackOpt(val id: String, val label: String, val selected: Boolean, val detail: String = "", val lang: String = "")

/** One subtitle on screen: text, or a picture (PGS / VobSub) placed by fractions of the frame. */
class SubCue(val text: String?, val bmp: android.graphics.Bitmap? = null, val x: Float = .5f, val y: Float = .9f, val w: Float = 0f, val h: Float = 0f)

/** What's playing, for the player's tech line and Info page. Unknown values are null / 0. */
class PlayInfo(
    val engine: String,
    val videoCodec: String? = null, val width: Int = 0, val height: Int = 0, val fps: Float = 0f, val hdr: String? = null,
    val audioCodec: String? = null, val channels: Int = 0, val sampleRate: Int = 0, val audioLang: String? = null,
    val output: String? = null,
    /** Seconds of video loaded ahead of the playhead. */
    val bufferedMs: Long = 0, val bufferedPosMs: Long = 0,
    /** Estimated network speed, bits per second. */
    val bandwidth: Long = 0, val dropped: Int = 0, val bitrate: Long = 0,
)

/** Fit keeps the whole picture, Zoom fills the screen and crops, Stretch fills it and distorts. */
val FIT_MODES = listOf("Fit", "Zoom", "Stretch")

/**
 * What the player screen drives: ExoPlayer, or libVLC when ExoPlayer (or the box) can't play a stream.
 * The screen polls the getters a few times a second.
 */
interface Engine {
    val name: String
    /** The video view; Exo's is sized by the screen to keep the aspect ratio, VLC sizes its own picture. */
    fun view(ctx: Context): View
    val scalesItself: Boolean
    fun positionMs(): Long
    fun durationMs(): Long
    fun buffering(): Boolean
    var playing: Boolean
    fun seekTo(ms: Long)
    fun audio(): List<TrackOpt>
    fun subs(): List<TrackOpt>
    fun selectAudio(id: String)
    fun selectSub(id: String)
    fun setSpeed(s: Float)
    fun setFit(mode: Int)
    /** Width / height of the picture as shown (pixel aspect applied), 0 until known. */
    fun aspect(): Float
    fun info(): PlayInfo
    /** Positive = the sound comes later than the picture, negative = earlier (for a soundbar that lags). */
    fun setAudioDelay(ms: Int)
    /** Positive = subtitles later. ExoPlayer can only show them later; VLC goes both ways. */
    fun setSubDelay(ms: Int)
    /** Safe to call more than once. */
    fun release()

    var onFirstFrame: () -> Unit
    /** fallback = the format is the problem (VLC may play it), not the network or the source. */
    var onError: (message: String, fallback: Boolean) -> Unit
    var onCues: (List<SubCue>) -> Unit
}

/** Subtitle look (Subtitles panel): text size, lift from the bottom edge, background. */
val SUB_SIZES = listOf(38f, 46f, 54f, 64f)
val SUB_SIZE_NAMES = listOf("Small", "Medium", "Large", "Largest")
val SUB_BGS = listOf("shadow" to "Shadow", "box" to "Box", "none" to "None")

private fun langName(code: String?): String? {
    if (code.isNullOrBlank() || code == "und") return null
    return Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }
}

/** VLC calls a track "Surround - [English]". */
private fun vlcLang(name: String) = name.substringAfterLast(" - [", "").removeSuffix("]")

private fun channels(n: Int) = when (n) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> if (n > 0) "$n ch" else null }

internal fun codec(mime: String?) = when (mime) {
    "audio/ac3" -> "Dolby Digital"; "audio/eac3" -> "Dolby Digital+"; "audio/eac3-joc" -> "Dolby Digital+ Atmos"; "audio/true-hd" -> "TrueHD"
    "audio/vnd.dts" -> "DTS"; "audio/vnd.dts.hd" -> "DTS-HD"; "audio/mp4a-latm" -> "AAC"; "audio/opus" -> "Opus"; "audio/flac" -> "FLAC"
    "audio/mpeg" -> "MP3"; "audio/vorbis" -> "Vorbis"; "audio/raw" -> "PCM"
    else -> null
}

internal fun videoCodec(mime: String?) = when (mime) {
    "video/hevc" -> "HEVC"; "video/avc" -> "H.264"; "video/av01" -> "AV1"; "video/x-vnd.on2.vp9" -> "VP9"; "video/dolby-vision" -> "Dolby Vision"
    "video/mpeg2" -> "MPEG-2"; "video/x-vnd.on2.vp8" -> "VP8"
    else -> mime?.substringAfter('/')?.uppercase()
}

/** VLC's fourcc names as words. */
private fun vlcCodec(c: String?) = when (c?.trim()?.lowercase()) {
    null, "" -> null
    "hevc", "h265" -> "HEVC"; "h264", "avc1" -> "H.264"; "av01" -> "AV1"; "vp90", "vp9" -> "VP9"; "mpgv" -> "MPEG-2"
    "a52", "ac-3", "ac3" -> "Dolby Digital"; "eac3" -> "Dolby Digital+"; "mlp", "trhd" -> "TrueHD"; "dts" -> "DTS"
    "mp4a" -> "AAC"; "opus" -> "Opus"; "flac" -> "FLAC"; "mpga" -> "MP3"
    else -> c.trim().uppercase()
}

fun channelsText(n: Int) = channels(n)

/** "2160p", "1080p"... from the picture height (a 1920x800 scope film is still 1080p). */
fun resolutionText(w: Int, h: Int): String? = when {
    w <= 0 || h <= 0 -> null
    w >= 3200 || h >= 1800 -> "2160p"
    w >= 2200 || h >= 1300 -> "1440p"
    w >= 1600 || h >= 900 -> "1080p"
    w >= 1100 || h >= 650 -> "720p"
    else -> "${h}p"
}

/**
 * ExoPlayer's memory budget for loaded video. Its buffer lives on the Java heap, so on boxes with 2 GB of RAM or less
 * a big REMUX (40-100 Mb/s) can't be allowed the default 128 MB. Sized from the app's heap, with a low-RAM ceiling.
 */
internal fun bufferBytes(ctx: Context): Int {
    val mb = 1024 * 1024
    val heap = Runtime.getRuntime().maxMemory()
    val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    val mem = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    val fromHeap = ((heap - 192L * mb) * 2 / 5).coerceIn(32L * mb, 128L * mb).toInt()
    val lowRam = am.isLowRamDevice || mem.totalMem < 2_600L * mb
    return if (lowRam) fromHeap.coerceAtMost(64 * mb) else fromHeap
}

/**
 * [retry] counts restarts after the TV or receiver failed to take the sound (see ffmpeg.bitstreamsFor): each step
 * sends it less as a bitstream, ending with plain sound decoded on the box.
 */
@UnstableApi
class ExoEngine(ctx: Context, private val s: Stream, startMs: Long = 0L, val retry: Int = 0) : Engine {
    override val name = "ExoPlayer"
    override val scalesItself = false
    override var onFirstFrame: () -> Unit = {}
    override var onError: (String, Boolean) -> Unit = { _, _ -> }
    override var onCues: (List<SubCue>) -> Unit = {}
    /** The output failed to start the sound: the player restarts at the same point with retry = [next]. */
    var onAudioRetry: (next: Int, message: String) -> Unit = { _, _ -> }
    private var size: VideoSize = VideoSize.UNKNOWN
    private val app = ctx.applicationContext
    private var released = false
    /** Audio delay in microseconds, read by the audio sink on the playback thread. */
    @Volatile private var delayUs = Settings.audioDelay.value * 1000L
    private var subDelayMs = 0
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Settings > Audio output, fixed for this engine (the player makes a new one when it changes). */
    val out = AudioOut.of(Settings.audioOut.value)
    private val allow = bitstreamsFor(out, retry)
    // what the sound is doing now, for the Info page
    @Volatile private var audioDecoder: String? = null
    @Volatile private var audioEncoding = C.ENCODING_INVALID

    /**
     * Mirror's renderers: FFmpeg decodes what the box and TV can't (TrueHD, DTS) and re-encodes surround to Dolby
     * Digital 5.1 when that's what the output takes. The sink shifts its clock by the audio delay: reporting later (+)
     * shows frames sooner, so the sound lands later.
     */
    private val renderers = MirrorRenderers(ctx, out, allow) { delayUs }

    private val p: ExoPlayer = run {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(s.headers)
            .setUserAgent(s.headers["User-Agent"] ?: "Mirror").setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
        // A smaller buffer than ExoPlayer's default (up to 128 MB for video): boxes with 1.5-2 GB of RAM.
        // No back buffer (it counts against the same budget: 10 s of an 80 Mb/s REMUX is 100 MB), and a byte cap
        // sized from the device rather than ExoPlayer's 128 MB default.
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 45_000, 2_500, 5_000)
            .setTargetBufferBytes(bufferBytes(ctx)).setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(0, false).build()
        ExoPlayer.Builder(ctx, renderers).setMediaSourceFactory(DefaultMediaSourceFactory(ctx).setDataSourceFactory(http))
            .setLoadControl(load).build().also { x ->
                // Settings > Playback: preferred audio language; subtitles off, or a preferred language
                val sub = Settings.subLang.value
                x.trackSelectionParameters = x.trackSelectionParameters.buildUpon()
                    .setPreferredAudioLanguage(Settings.audioLang.value)
                    .apply { if (sub == "off") setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true) else setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(sub) }
                    .build()
            }
    }

    private fun deliver(c: List<SubCue>) {
        if (subDelayMs <= 0) onCues(c) else main.postDelayed({ if (!released) onCues(c) }, subDelayMs.toLong())
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() = onFirstFrame()
        override fun onVideoSizeChanged(v: VideoSize) { size = v }
        override fun onCues(g: CueGroup) = deliver(g.cues.mapNotNull { c ->
            val b = c.bitmap
            when {
                b != null -> SubCue(null, b,
                    x = if (c.position != Cue.DIMEN_UNSET) c.position else .5f,
                    y = if (c.line != Cue.DIMEN_UNSET && c.lineType == Cue.LINE_TYPE_FRACTION) c.line else .9f,
                    w = if (c.size != Cue.DIMEN_UNSET) c.size else .5f,
                    h = if (c.bitmapHeight != Cue.DIMEN_UNSET) c.bitmapHeight else 0f)
                c.text != null -> SubCue(c.text.toString())
                else -> null
            }
        })
        override fun onPlayerError(e: PlaybackException) {
            // The TV, soundbar or receiver said it takes this sound but then failed to: restart sending it less as a
            // bitstream (Nuvio's rescue), before blaming the source or handing over to VLC.
            if (e.errorCode in 5001..5004 && allow != Bitstreams.NONE) {
                val failed = generateSequence(e as Throwable) { it.cause }.firstNotNullOfOrNull {
                    (it as? AudioSink.InitializationException)?.format ?: (it as? AudioSink.WriteException)?.format
                }?.sampleMimeType
                val next = if (out == AudioOut.AUTO && retry == 0 && failed != androidx.media3.common.MimeTypes.AUDIO_AC3) 1
                    else generateSequence(retry + 1) { it + 1 }.first { bitstreamsFor(out, it) == Bitstreams.NONE }
                val what = codec(failed) ?: "This sound"
                onAudioRetry(next, if (bitstreamsFor(out, next) == Bitstreams.AC3_ONLY) "$what didn't play through the TV, so the box turns it into Dolby Digital 5.1"
                    else "$what didn't play through the TV, so the box decodes it")
                return
            }
            val format = e.errorCode in 4001..4005 || e.errorCode in 3001..3004
            onError("This source couldn't be played (" + e.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ') + ")", format)
        }
        override fun onTracksChanged(t: Tracks) {
            // ExoPlayer plays on silently when no audio track can be decoded (DTS, TrueHD on most boxes): hand over to VLC.
            for (type in intArrayOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO)) {
                val g = t.groups.filter { it.type == type }
                if (g.isNotEmpty() && g.none { gr -> (0 until gr.length).any { gr.isTrackSupported(it) } })
                    onError(if (type == C.TRACK_TYPE_AUDIO) "This box can't decode the audio (${unsupported(g)})" else "This box can't decode the video (${unsupported(g)})", true)
            }
        }
    }

    private fun unsupported(g: List<Tracks.Group>) = g.flatMap { gr -> (0 until gr.length).map { gr.getTrackFormat(it) } }
        .map { codec(it.sampleMimeType) ?: videoCodec(it.sampleMimeType) ?: "?" }.distinct().joinToString(", ")

    private val analytics = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
        override fun onAudioDecoderInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, name: String, initializedTimestampMs: Long, initializationDurationMs: Long) { audioDecoder = name }
        override fun onAudioTrackInitialized(t: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, c: AudioSink.AudioTrackConfig) {
            audioEncoding = c.encoding
            Crashes.player("Audio out: ${c.encoding} ${c.channelConfig} ${c.sampleRate} Hz · decoder ${audioDecoder ?: "none (passthrough)"} · $out/$allow")
        }
    }

    init {
        p.addListener(listener)
        p.addAnalyticsListener(analytics)
        p.setMediaItem(MediaItem.fromUri(s.url!!), startMs)
        p.playWhenReady = true
        prepare(SystemClock.uptimeMillis())
    }

    /** Starts loading, once a VLC player that's still closing has let go of the video decoder (4 s at most). */
    private fun prepare(since: Long) {
        if (released) return
        if (VlcEngine.closing && SystemClock.uptimeMillis() - since < 4000) main.postDelayed({ prepare(since) }, 50) else p.prepare()
    }

    override fun view(ctx: Context): View = SurfaceView(ctx).also { p.setVideoSurfaceView(it) }
    override fun positionMs() = if (released) 0L else p.currentPosition
    override fun durationMs() = if (released) 0L else p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
    override fun buffering() = p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_IDLE
    override var playing: Boolean
        get() = p.playWhenReady
        set(v) { if (!released) p.playWhenReady = v }
    override fun seekTo(ms: Long) { if (!released) p.seekTo(ms) }

    private fun opts(type: Int, label: (Format) -> Pair<String, String>): List<Pair<TrackOpt, Pair<Tracks.Group, Int>>> {
        val out = ArrayList<Pair<TrackOpt, Pair<Tracks.Group, Int>>>()
        if (released) return out
        for (g in p.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val (l, d) = label(g.getTrackFormat(i))
                out += TrackOpt("${out.size}", l, g.isTrackSelected(i), d, langName(g.getTrackFormat(i).language).orEmpty()) to (g to i)
            }
        }
        return out
    }
    private fun audioOpts() = opts(C.TRACK_TYPE_AUDIO) { f ->
        (f.label ?: langName(f.language) ?: "Audio") to
            listOfNotNull(codec(f.sampleMimeType), channels(f.channelCount), f.sampleRate.takeIf { it > 0 }?.let { "${it / 1000} kHz" }).joinToString(" · ")
    }
    private fun subOpts() = opts(C.TRACK_TYPE_TEXT) { f ->
        val kind = when (f.sampleMimeType) {
            "application/pgs" -> "PGS"; "application/vobsub" -> "VobSub"; "application/x-subrip" -> "SRT"; "text/x-ssa" -> "ASS"
            "text/vtt" -> "WebVTT"; "application/ttml+xml" -> "TTML"; else -> null
        }
        (f.label?.takeIf { langName(f.language) == null || !it.equals(langName(f.language), true) }?.let { l -> langName(f.language)?.let { "$it · $l" } ?: l }
            ?: langName(f.language) ?: "Subtitles") to
            listOfNotNull("Embedded", kind, if (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" else null).joinToString(" · ")
    }
    override fun audio() = audioOpts().map { it.first }
    override fun subs(): List<TrackOpt> {
        val l = subOpts().map { it.first }
        return listOf(TrackOpt("off", "Off", l.none { it.selected })) + l
    }
    override fun selectAudio(id: String) {
        val (g, i) = audioOpts().firstOrNull { it.first.id == id }?.second ?: return
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
    }
    override fun selectSub(id: String) {
        val b = p.trackSelectionParameters.buildUpon()
        if (id == "off") { b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true); onCues(emptyList()) } else {
            val (g, i) = subOpts().firstOrNull { it.first.id == id }?.second ?: return
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
        }
        p.trackSelectionParameters = b.build()
    }
    override fun setSpeed(s: Float) { if (!released) p.playbackParameters = PlaybackParameters(s) }
    override fun setFit(mode: Int) {}
    override fun aspect() = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f
    override fun setAudioDelay(ms: Int) { delayUs = ms * 1000L }
    override fun setSubDelay(ms: Int) { subDelayMs = ms.coerceAtLeast(0) }
    override fun info(): PlayInfo {
        if (released) return PlayInfo(name)
        val v = p.videoFormat; val a = p.audioFormat
        val hdr = when {
            v?.sampleMimeType == "video/dolby-vision" -> "Dolby Vision"
            v?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR10"
            v?.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG"
            else -> null
        }
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 }
        return PlayInfo(
            name, videoCodec(v?.sampleMimeType), v?.width ?: 0, v?.height ?: 0, v?.frameRate?.takeIf { it > 0 } ?: 0f, hdr,
            codec(a?.sampleMimeType), a?.channelCount?.takeIf { it > 0 } ?: 0, a?.sampleRate?.takeIf { it > 0 } ?: 0, langName(a?.language),
            outputText(audioDecoder, audioEncoding) ?: out.label,
            p.totalBufferedDuration, p.bufferedPosition,
            DefaultBandwidthMeter.getSingletonInstance(app).bitrateEstimate,
            p.videoDecoderCounters?.droppedBufferCount ?: 0,
            // the file's average: size over length beats the container's often-missing bitrate field
            s.size?.let { sz -> dur?.let { sz * 8 * 1000 / it } } ?: (v?.bitrate?.takeIf { it > 0 }?.toLong() ?: 0L),
        )
    }
    override fun release() {
        if (released) return
        released = true
        main.removeCallbacksAndMessages(null)
        p.removeListener(listener); p.release()
    }
}

/**
 * libVLC. Every call into VLC runs on this engine's own thread, never on the screen's: VLC's calls wait on its
 * network and decoder threads (stopping a stream that is still opening can take 10 s or more), which froze Mirror
 * until Android closed it (Will's crash report, 2026-12-21). The screen only reads the values kept here.
 */
class VlcEngine(ctx: Context, private val s: Stream, startMs: Long) : Engine {
    override val name = "VLC"
    override val scalesItself = true
    override var onFirstFrame: () -> Unit = {}
    override var onError: (String, Boolean) -> Unit = { _, _ -> }
    override var onCues: (List<SubCue>) -> Unit = {}
    private val app = ctx.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("vlc").apply { start() }
    private val w = Handler(thread.looper)
    /** Opened when this engine has let go of the decoder and its memory. */
    private val gone = CountDownLatch(1)

    /** Made on the VLC thread; the screen touches it only to attach and detach the picture. */
    @Volatile private var mp: MediaPlayer? = null
    private var layout: VLCVideoLayout? = null // main thread
    private var attached = false // main thread
    @Volatile private var released = false
    @Volatile private var buf = true
    @Volatile private var shown = false
    @Volatile private var time = startMs
    @Volatile private var length = 0L
    @Volatile private var want = true
    @Volatile private var speed = 1f
    @Volatile private var fit = 0
    @Volatile private var audioDelayMs = Settings.audioDelay.value
    @Volatile private var subDelayMs = 0
    @Volatile private var audioList: List<TrackOpt> = emptyList()
    @Volatile private var subList: List<TrackOpt> = emptyList()
    @Volatile private var play = PlayInfo(name)
    private var started = false // VLC thread

    /** Runs on the VLC thread while this engine is alive. */
    private fun vlc(f: (MediaPlayer) -> Unit) { w.post { val p = mp; if (p != null && !released) runCatching { f(p) } } }
    private fun fail(msg: String) = main.post { if (!released) onError(msg, false) }

    init {
        w.post {
            // the player before this one may still be closing: two at once is too much for a 2 GB box
            before?.await(CLOSE_WAIT_S, TimeUnit.SECONDS)
            if (released) return@post
            runCatching {
                val p = MediaPlayer(library(app))
                p.setEventListener { e -> onEvent(e) } // delivered on the main thread
                mp = p
                main.post { attach() }
            }.onFailure { Crashes.player("VLC couldn't start: ${it.message}"); fail("VLC couldn't start") }
        }
        // a source VLC can't open says nothing at all: give up rather than spin for ever
        main.postDelayed({ if (!released && !shown && want && time <= startMs) onError("VLC got no picture from this source", false) }, NO_PICTURE_MS)
    }

    private fun onEvent(e: MediaPlayer.Event) {
        if (released) return
        when (e.type) {
            MediaPlayer.Event.Buffering -> buf = e.buffering < 100f
            MediaPlayer.Event.TimeChanged -> { time = e.timeChanged; buf = false }
            MediaPlayer.Event.Playing -> { buf = false; vlc { settle(it) } }
            MediaPlayer.Event.Vout -> if (e.voutCount > 0) { shown = true; onFirstFrame() }
            MediaPlayer.Event.LengthChanged -> length = e.lengthChanged
            MediaPlayer.Event.EndReached -> if (length > 0) time = length
            MediaPlayer.Event.EncounteredError -> onError("VLC couldn't play this source either", false)
        }
    }

    /** First "playing": what can only be set on a running player. */
    private var settled = false
    private fun settle(p: MediaPlayer) {
        if (settled) return
        settled = true
        if (Settings.subLang.value == "off") p.setSpuTrack(-1)
        if (audioDelayMs != 0) p.setAudioDelay(audioDelayMs * 1000L)
        if (subDelayMs != 0) p.setSpuDelay(subDelayMs * 1000L)
        if (speed != 1f) p.setRate(speed)
        if (!want) p.pause()
        poll.run()
    }

    override fun view(ctx: Context): View = VLCVideoLayout(ctx).also { layout = it; attach() }

    /** Main thread: once both the view and the player exist, join them, then start playing on the VLC thread. */
    private fun attach() {
        val p = mp ?: return
        val l = layout ?: return
        if (released || attached) return
        attached = true
        p.attachViews(l, null, true, false)
        applyFit(p)
        vlc { start(it) }
    }

    private fun start(p: MediaPlayer) {
        if (started) return
        started = true
        val media = Media(p.libVLC, Uri.parse(s.url!!)).apply {
            s.headers["User-Agent"]?.let { addOption(":http-user-agent=$it") }
            (s.headers["Referer"] ?: s.headers["referer"])?.let { addOption(":http-referrer=$it") }
            if (time > 0) addOption(":start-time=${time / 1000}")
            addOption(":audio-language=" + Settings.audioLang.value)
            if (Settings.subLang.value == "off") addOption(":no-sub-autodetect-file") else addOption(":sub-language=" + Settings.subLang.value)
            // the box's video chip first
            setHWDecoderEnabled(true, true)
        }
        p.media = media
        media.release()
        p.play()
    }

    /** Twice a second on the VLC thread: tracks and what's playing, for the panels and the Info page. */
    private val poll = object : Runnable {
        override fun run() {
            val p = mp ?: return
            if (released) return
            w.removeCallbacks(this)
            runCatching { refresh(p) }
            w.postDelayed(this, 500)
        }
    }

    private fun refresh(p: MediaPlayer) {
        val media = p.media
        val found = ArrayList<IMedia.AudioTrack>()
        var stats: IMedia.Stats? = null
        if (media != null) try {
            for (i in 0 until media.trackCount) (media.getTrack(i) as? IMedia.AudioTrack)?.let { found += it }
            stats = media.stats
        } finally { media.release() }
        val tracks = (p.audioTracks ?: emptyArray()).filter { it.id >= 0 }
        val cur = p.audioTrack
        audioList = tracks.mapIndexed { n, t ->
            val a = found.getOrNull(n)
            TrackOpt(t.id.toString(), t.name.substringBefore(" - [").ifBlank { "Audio ${n + 1}" }, t.id == cur,
                listOfNotNull(vlcCodec(a?.codec), a?.channels?.let { channels(it) }, a?.rate?.takeIf { it > 0 }?.let { "${it / 1000} kHz" }).joinToString(" · "), vlcLang(t.name))
        }
        val sub = p.spuTrack
        subList = listOf(TrackOpt("off", "Off", sub < 0)) + (p.spuTracks ?: emptyArray()).filter { it.id >= 0 }.map {
            TrackOpt(it.id.toString(), it.name.substringBefore(" - [").ifBlank { "Subtitles" }, it.id == sub, "Embedded", vlcLang(it.name))
        }
        val v = p.currentVideoTrack
        val a = found.getOrNull(tracks.indexOfFirst { it.id == cur }) ?: found.firstOrNull()
        play = PlayInfo(
            name, vlcCodec(v?.codec), v?.width ?: 0, v?.height ?: 0,
            if (v != null && v.frameRateDen > 0) v.frameRateNum.toFloat() / v.frameRateDen else 0f, null,
            vlcCodec(a?.codec), a?.channels ?: 0, a?.rate ?: 0, a?.language?.let { langName(it) },
            "Chosen by VLC",
            0, 0, ((stats?.inputBitrate ?: 0f) * 8_000_000).toLong(), stats?.lostPictures ?: 0,
            s.size?.let { sz -> length.takeIf { it > 0 }?.let { sz * 8 * 1000 / it } } ?: 0L,
        )
    }

    override fun positionMs() = if (released) 0L else time.coerceAtLeast(0L)
    override fun durationMs() = if (released) 0L else length
    override fun buffering() = buf
    override var playing: Boolean
        get() = !released && want
        set(v) { want = v; vlc { if (started) { if (v) it.play() else it.pause() } } }
    override fun seekTo(ms: Long) {
        if (released) return
        time = ms
        // held arrows: only the newest position is worth seeking to
        w.removeCallbacksAndMessages(SEEK)
        w.postAtTime({ val p = mp; if (p != null && !released && started) runCatching { p.setTime(time) } }, SEEK, SystemClock.uptimeMillis())
    }
    override fun audio() = audioList
    override fun subs() = subList
    override fun selectAudio(id: String) {
        audioList = audioList.map { TrackOpt(it.id, it.label, it.id == id, it.detail, it.lang) }
        vlc { it.setAudioTrack(id.toInt()) }
    }
    override fun selectSub(id: String) {
        subList = subList.map { TrackOpt(it.id, it.label, it.id == id, it.detail, it.lang) }
        vlc { it.setSpuTrack(if (id == "off") -1 else id.toInt()) }
    }
    override fun setSpeed(s: Float) { speed = s; vlc { if (settled) it.setRate(s) } }
    override fun setFit(mode: Int) { fit = mode; if (attached && !released) mp?.let { applyFit(it) } }
    private fun applyFit(p: MediaPlayer) {
        p.videoScale = when (fit) { 1 -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN; 2 -> MediaPlayer.ScaleType.SURFACE_FILL; else -> MediaPlayer.ScaleType.SURFACE_BEST_FIT }
    }
    override fun aspect() = 0f
    override fun setAudioDelay(ms: Int) { audioDelayMs = ms; vlc { if (settled) it.setAudioDelay(ms * 1000L) } }
    override fun setSubDelay(ms: Int) { subDelayMs = ms; vlc { if (settled) it.setSpuDelay(ms * 1000L) } }
    override fun info() = play

    override fun release() {
        if (released) return
        released = true
        before = gone
        main.removeCallbacksAndMessages(null)
        // the picture goes now, on the screen's thread; stopping and freeing VLC happens behind it
        if (attached) runCatching { mp?.vlcVout?.detachViews() }
        layout = null
        w.removeCallbacksAndMessages(null)
        w.post {
            mp?.let { p -> runCatching { p.setEventListener(null) }; runCatching { p.stop() }; runCatching { p.release() } }
            gone.countDown()
            thread.quitSafely()
        }
    }

    companion object {
        private val SEEK = Any()
        private const val CLOSE_WAIT_S = 4L
        private const val NO_PICTURE_MS = 30_000L
        /** The VLC player closed last, while it may still be closing. */
        @Volatile private var before: CountDownLatch? = null
        /** True while a closed VLC player is still letting go of the decoder. */
        val closing get() = (before?.count ?: 0L) > 0L

        // One VLC for the whole app, made once: loading it takes a second or more on a TV box. Made again only when
        // the subtitle look (which VLC reads as it starts) changes.
        private var lib: LibVLC? = null
        private var libLook = ""
        @Synchronized private fun library(app: Context): LibVLC {
            val look = listOf(
                "--sub-text-scale=" + (SUB_SIZES[Settings.subSize.value.coerceIn(0, SUB_SIZES.size - 1)] / 46f * 100).toInt(),
                "--sub-margin=" + Settings.subPos.value * 11,
                "--freetype-background-opacity=" + if (Settings.subBg.value == "box") 160 else 0,
                "--freetype-outline-thickness=" + if (Settings.subBg.value == "none") 0 else 4,
            )
            lib?.let { if (libLook == look.joinToString()) return it }
            val old = lib
            return LibVLC(app, ArrayList(listOf("--http-reconnect", "--network-caching=1500", "--file-caching=1000", "--audio-time-stretch") + look)).also {
                lib = it; libLook = look.joinToString()
                old?.release() // VLC keeps it alive until the last player using it has closed
            }
        }

        /** Loads VLC ahead of time (the Playback panel opened, or VLC is the chosen player), so switching to it is quick. */
        fun warm(ctx: Context) {
            val app = ctx.applicationContext
            if (lib == null) Thread({ runCatching { library(app) } }, "vlc-warm").start()
        }
    }
}

/**
 * Settings > Player > Another app: hand the stream to an installed player (VLC, MX Player, Just Player...).
 * Returns false when no app takes it, so Mirror plays it itself.
 */
fun openExternal(ctx: Context, s: Stream, title: String): Boolean {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(s.url), "video/*")
        .putExtra("title", title).putExtra(Intent.EXTRA_TITLE, title)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    im.wills.mirror.data.Settings.externalPkg.value.ifEmpty { null }?.let { i.setPackage(it) }
    if (s.headers.isNotEmpty()) i.putExtra("headers", s.headers.flatMap { listOf(it.key, it.value) }.toTypedArray())
    return runCatching { ctx.startActivity(i); true }.getOrDefault(false)
}

/** Apps on the box that can play a video link (for Settings > Player > External): package to name. */
fun videoApps(ctx: Context): List<Pair<String, String>> {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://example.com/video.mp4"), "video/*")
    val pm = ctx.packageManager
    return pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .filter { it.first != ctx.packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
}
