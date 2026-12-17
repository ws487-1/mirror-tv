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
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import im.wills.mirror.data.Stream
import im.wills.mirror.data.Settings
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.Locale

/** One audio or subtitle choice. id "off" turns subtitles off. */
class TrackOpt(val id: String, val label: String, val selected: Boolean)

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
    fun release()

    var onFirstFrame: () -> Unit
    /** fallback = the format is the problem (VLC may play it), not the network or the source. */
    var onError: (message: String, fallback: Boolean) -> Unit
    var onCues: (String) -> Unit
}

private fun langName(code: String?): String? {
    if (code.isNullOrBlank() || code == "und") return null
    return Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifBlank { code }
}

private fun channels(n: Int) = when (n) { 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> if (n > 0) "$n ch" else null }

private fun codec(mime: String?) = when (mime) {
    "audio/ac3" -> "Dolby Digital"; "audio/eac3", "audio/eac3-joc" -> "Dolby Digital+"; "audio/true-hd" -> "TrueHD"
    "audio/vnd.dts", "audio/vnd.dts.hd" -> "DTS"; "audio/mp4a-latm" -> "AAC"; "audio/opus" -> "Opus"; "audio/flac" -> "FLAC"
    else -> null
}

@UnstableApi
class ExoEngine(ctx: Context, s: Stream) : Engine {
    override val name = "ExoPlayer"
    override val scalesItself = false
    override var onFirstFrame: () -> Unit = {}
    override var onError: (String, Boolean) -> Unit = { _, _ -> }
    override var onCues: (String) -> Unit = {}
    private var size: VideoSize = VideoSize.UNKNOWN

    private val p: ExoPlayer = run {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(s.headers)
            .setUserAgent(s.headers["User-Agent"] ?: "Mirror").setConnectTimeoutMs(15000).setReadTimeoutMs(20000)
        // A smaller buffer than ExoPlayer's default (up to 128 MB for video): boxes with 1.5-2 GB of RAM.
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(15_000, 40_000, 2_000, 4_000)
            .setTargetBufferBytes(64 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false)
            .setBackBuffer(10_000, true).build()
        ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(ctx).setDataSourceFactory(http))
            .setLoadControl(load).build().also { x ->
                // Settings > Playback: preferred audio language; subtitles off, or a preferred language
                val sub = Settings.subLang.value
                x.trackSelectionParameters = x.trackSelectionParameters.buildUpon()
                    .setPreferredAudioLanguage(Settings.audioLang.value)
                    .apply { if (sub == "off") setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true) else setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(sub) }
                    .build()
            }
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() = onFirstFrame()
        override fun onVideoSizeChanged(v: VideoSize) { size = v }
        override fun onCues(g: CueGroup) = onCues(g.cues.mapNotNull { it.text?.toString() }.joinToString("\n"))
        override fun onPlayerError(e: PlaybackException) {
            val format = e.errorCode in 4001..4005 || e.errorCode in 3001..3004
            onError("This source couldn't be played (" + e.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ') + ")", format)
        }
        override fun onTracksChanged(t: Tracks) {
            // ExoPlayer plays on silently when no audio track can be decoded (DTS, TrueHD on most boxes): hand over to VLC.
            for (type in intArrayOf(C.TRACK_TYPE_AUDIO, C.TRACK_TYPE_VIDEO)) {
                val g = t.groups.filter { it.type == type }
                if (g.isNotEmpty() && g.none { gr -> (0 until gr.length).any { gr.isTrackSupported(it) } })
                    onError(if (type == C.TRACK_TYPE_AUDIO) "This box can't decode the audio" else "This box can't decode the video", true)
            }
        }
    }

    init {
        p.addListener(listener)
        p.setMediaItem(MediaItem.fromUri(s.url!!))
        p.playWhenReady = true
        p.prepare()
    }

    override fun view(ctx: Context): View = SurfaceView(ctx).also { p.setVideoSurfaceView(it) }
    override fun positionMs() = p.currentPosition
    override fun durationMs() = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
    override fun buffering() = p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_IDLE
    override var playing: Boolean
        get() = p.playWhenReady
        set(v) { p.playWhenReady = v }
    override fun seekTo(ms: Long) = p.seekTo(ms)

    private fun opts(type: Int, label: (Format) -> String): List<Pair<TrackOpt, Pair<Tracks.Group, Int>>> {
        val out = ArrayList<Pair<TrackOpt, Pair<Tracks.Group, Int>>>()
        for (g in p.currentTracks.groups) {
            if (g.type != type) continue
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                out += TrackOpt("${out.size}", label(g.getTrackFormat(i)), g.isTrackSelected(i)) to (g to i)
            }
        }
        return out
    }
    private fun audioOpts() = opts(C.TRACK_TYPE_AUDIO) { f ->
        listOfNotNull(f.label ?: langName(f.language) ?: "Audio", codec(f.sampleMimeType), channels(f.channelCount)).distinct().joinToString(" · ")
    }
    private fun subOpts() = opts(C.TRACK_TYPE_TEXT) { f ->
        listOfNotNull(f.label ?: langName(f.language) ?: "Subtitles", if (f.selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" else null).distinct().joinToString(" · ")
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
        if (id == "off") { b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true); onCues("") } else {
            val (g, i) = subOpts().firstOrNull { it.first.id == id }?.second ?: return
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
        }
        p.trackSelectionParameters = b.build()
    }
    override fun setSpeed(s: Float) { p.playbackParameters = PlaybackParameters(s) }
    override fun setFit(mode: Int) {}
    override fun aspect() = if (size.width > 0 && size.height > 0) size.width * size.pixelWidthHeightRatio / size.height else 0f
    override fun release() { p.removeListener(listener); p.release() }
}

class VlcEngine(ctx: Context, s: Stream, startMs: Long) : Engine {
    override val name = "VLC"
    override val scalesItself = true
    override var onFirstFrame: () -> Unit = {}
    override var onError: (String, Boolean) -> Unit = { _, _ -> }
    override var onCues: (String) -> Unit = {}
    private val lib = LibVLC(ctx.applicationContext, arrayListOf("--http-reconnect", "--network-caching=3000", "--audio-time-stretch"))
    private val mp = MediaPlayer(lib)
    @Volatile private var buf = true
    private var length = 0L
    private var started = false
    private var subsChecked = false
    private val media = Media(lib, Uri.parse(s.url!!)).apply {
        s.headers["User-Agent"]?.let { addOption(":http-user-agent=$it") }
        (s.headers["Referer"] ?: s.headers["referer"])?.let { addOption(":http-referrer=$it") }
        if (startMs > 0) addOption(":start-time=${startMs / 1000}")
        addOption(":audio-language=" + Settings.audioLang.value)
        if (Settings.subLang.value == "off") addOption(":no-sub-autodetect-file") else addOption(":sub-language=" + Settings.subLang.value)
        setHWDecoderEnabled(true, false)
    }

    init {
        mp.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Buffering -> buf = e.buffering < 100f
                MediaPlayer.Event.Playing -> { buf = false; if (!subsChecked) { subsChecked = true; if (Settings.subLang.value == "off") mp.setSpuTrack(-1) } }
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
    override fun positionMs() = mp.time.coerceAtLeast(0L)
    override fun durationMs() = (if (length > 0) length else mp.length).coerceAtLeast(0L)
    override fun buffering() = buf
    override var playing: Boolean
        get() = mp.isPlaying
        set(v) { if (v) mp.play() else mp.pause() }
    override fun seekTo(ms: Long) { mp.setTime(ms) }
    override fun audio(): List<TrackOpt> {
        val cur = mp.audioTrack
        return (mp.audioTracks ?: emptyArray()).filter { it.id >= 0 }.map { TrackOpt(it.id.toString(), it.name, it.id == cur) }
    }
    override fun subs(): List<TrackOpt> {
        val cur = mp.spuTrack
        return listOf(TrackOpt("off", "Off", cur < 0)) + (mp.spuTracks ?: emptyArray()).filter { it.id >= 0 }.map { TrackOpt(it.id.toString(), it.name, it.id == cur) }
    }
    override fun selectAudio(id: String) { mp.setAudioTrack(id.toInt()) }
    override fun selectSub(id: String) { mp.setSpuTrack(if (id == "off") -1 else id.toInt()) }
    override fun setSpeed(s: Float) = mp.setRate(s)
    override fun setFit(mode: Int) {
        mp.videoScale = when (mode) { 1 -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN; 2 -> MediaPlayer.ScaleType.SURFACE_FILL; else -> MediaPlayer.ScaleType.SURFACE_BEST_FIT }
    }
    override fun aspect() = 0f
    override fun release() {
        mp.setEventListener(null)
        mp.stop(); mp.detachViews(); mp.release(); lib.release()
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
