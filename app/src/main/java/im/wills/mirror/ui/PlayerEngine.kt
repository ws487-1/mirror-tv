package im.wills.mirror.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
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

/** One audio or subtitle choice. id "off" turns subtitles off. [detail] is the second line (codec, channels, kind). */
class TrackOpt(val id: String, val label: String, val selected: Boolean, val detail: String = "")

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
        p.prepare()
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
                out += TrackOpt("${out.size}", l, g.isTrackSelected(i), d) to (g to i)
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

class VlcEngine(ctx: Context, private val s: Stream, startMs: Long) : Engine {
    override val name = "VLC"
    override val scalesItself = true
    override var onFirstFrame: () -> Unit = {}
    override var onError: (String, Boolean) -> Unit = { _, _ -> }
    override var onCues: (List<SubCue>) -> Unit = {}
    // Subtitle look from the Subtitles panel (VLC draws its own subtitles): text scale and lift, read when it starts.
    private val lib = LibVLC(ctx.applicationContext, arrayListOf(
        "--http-reconnect", "--network-caching=2000", "--file-caching=1000", "--audio-time-stretch",
        "--sub-text-scale=" + (SUB_SIZES[Settings.subSize.value.coerceIn(0, SUB_SIZES.size - 1)] / 46f * 100).toInt(),
        "--sub-margin=" + Settings.subPos.value * 11,
        "--freetype-background-opacity=" + if (Settings.subBg.value == "box") 160 else 0,
        "--freetype-outline-thickness=" + if (Settings.subBg.value == "none") 0 else 4,
    ))
    private val mp = MediaPlayer(lib)
    @Volatile private var buf = true
    @Volatile private var released = false
    private var length = 0L
    private var started = false
    private var subsChecked = false
    private val media = Media(lib, Uri.parse(s.url!!)).apply {
        s.headers["User-Agent"]?.let { addOption(":http-user-agent=$it") }
        (s.headers["Referer"] ?: s.headers["referer"])?.let { addOption(":http-referrer=$it") }
        if (startMs > 0) addOption(":start-time=${startMs / 1000}")
        addOption(":audio-language=" + Settings.audioLang.value)
        if (Settings.subLang.value == "off") addOption(":no-sub-autodetect-file") else addOption(":sub-language=" + Settings.subLang.value)
        // hardware video only: a cheap box can never decode 4K in software, and trying is what runs it out of memory
        setHWDecoderEnabled(true, true)
    }

    init {
        mp.setEventListener { e ->
            if (released) return@setEventListener
            when (e.type) {
                MediaPlayer.Event.Buffering -> buf = e.buffering < 100f
                MediaPlayer.Event.Playing -> {
                    buf = false
                    if (!subsChecked) { subsChecked = true; if (Settings.subLang.value == "off") mp.setSpuTrack(-1); mp.setAudioDelay(Settings.audioDelay.value * 1000L) }
                }
                MediaPlayer.Event.Vout -> if (e.voutCount > 0) onFirstFrame()
                MediaPlayer.Event.LengthChanged -> length = e.lengthChanged
                MediaPlayer.Event.EncounteredError -> onError("VLC couldn't play this source either", false)
            }
        }
    }

    override fun view(ctx: Context): View = VLCVideoLayout(ctx).also { layout ->
        mp.attachViews(layout, null, true, false)
        if (!started) { started = true; mp.media = media; media.release(); mp.play() }
    }
    override fun positionMs() = if (released) 0L else mp.time.coerceAtLeast(0L)
    override fun durationMs() = if (released) 0L else (if (length > 0) length else mp.length).coerceAtLeast(0L)
    override fun buffering() = buf
    override var playing: Boolean
        get() = !released && mp.isPlaying
        set(v) { if (released) return; if (v) mp.play() else mp.pause() }
    override fun seekTo(ms: Long) { if (!released) mp.setTime(ms) }
    override fun audio(): List<TrackOpt> {
        if (released) return emptyList()
        val cur = mp.audioTrack
        val info = tracks().filterIsInstance<IMedia.AudioTrack>()
        return (mp.audioTracks ?: emptyArray()).filter { it.id >= 0 }.mapIndexed { n, t ->
            val a = info.getOrNull(n)
            TrackOpt(t.id.toString(), t.name.substringBefore(" - [").ifBlank { "Audio ${n + 1}" }, t.id == cur,
                listOfNotNull(vlcCodec(a?.codec), a?.channels?.let { channels(it) }, a?.rate?.takeIf { it > 0 }?.let { "${it / 1000} kHz" }).joinToString(" · "))
        }
    }
    override fun subs(): List<TrackOpt> {
        if (released) return emptyList()
        val cur = mp.spuTrack
        return listOf(TrackOpt("off", "Off", cur < 0)) + (mp.spuTracks ?: emptyArray()).filter { it.id >= 0 }.map {
            TrackOpt(it.id.toString(), it.name.substringBefore(" - [").ifBlank { "Subtitles" }, it.id == cur, "Embedded")
        }
    }
    override fun selectAudio(id: String) { if (!released) mp.setAudioTrack(id.toInt()) }
    override fun selectSub(id: String) { if (!released) mp.setSpuTrack(if (id == "off") -1 else id.toInt()) }
    override fun setSpeed(s: Float) { if (!released) mp.setRate(s) }
    override fun setFit(mode: Int) {
        if (released) return
        mp.videoScale = when (mode) { 1 -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN; 2 -> MediaPlayer.ScaleType.SURFACE_FILL; else -> MediaPlayer.ScaleType.SURFACE_BEST_FIT }
    }
    override fun aspect() = 0f
    override fun setAudioDelay(ms: Int) { if (!released) mp.setAudioDelay(ms * 1000L) }
    override fun setSubDelay(ms: Int) { if (!released) mp.setSpuDelay(ms * 1000L) }

    private fun tracks(): List<IMedia.Track> {
        val m = runCatching { mp.media }.getOrNull() ?: return emptyList()
        return try { (0 until m.trackCount).mapNotNull { m.getTrack(it) } } catch (_: Throwable) { emptyList() } finally { m.release() }
    }
    override fun info(): PlayInfo {
        if (released) return PlayInfo(name)
        val v = runCatching { mp.currentVideoTrack }.getOrNull()
        val a = tracks().filterIsInstance<IMedia.AudioTrack>().let { l -> l.getOrNull((mp.audioTracks ?: emptyArray()).filter { it.id >= 0 }.indexOfFirst { it.id == mp.audioTrack }) ?: l.firstOrNull() }
        val st = runCatching { mp.media?.let { m -> try { m.stats } finally { m.release() } } }.getOrNull()
        val dur = durationMs().takeIf { it > 0 }
        return PlayInfo(
            name, vlcCodec(v?.codec), v?.width ?: 0, v?.height ?: 0,
            if (v != null && v.frameRateDen > 0) v.frameRateNum.toFloat() / v.frameRateDen else 0f, null,
            vlcCodec(a?.codec), a?.channels ?: 0, a?.rate ?: 0, a?.language?.let { langName(it) },
            "Chosen by VLC",
            0, 0, ((st?.inputBitrate ?: 0f) * 8_000_000).toLong(), st?.lostPictures ?: 0,
            s.size?.let { sz -> dur?.let { sz * 8 * 1000 / it } } ?: 0L,
        )
    }
    override fun release() {
        if (released) return
        released = true
        mp.setEventListener(null)
        runCatching { mp.stop() }; runCatching { mp.detachViews() }; mp.release(); lib.release()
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
