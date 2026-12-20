package im.wills.mirror.ffmpeg

import android.content.Context
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import java.nio.ByteBuffer

/** Settings > Audio output. */
enum class AudioOut(val key: String, val label: String) {
    /** Passthrough when the output takes the original, else Dolby Digital 5.1 when it takes that, else PCM. */
    AUTO("auto", "Automatic"),
    /** The original when the output takes it, otherwise decoded to PCM (all channels). Never re-encodes. */
    PASSTHROUGH("passthrough", "Passthrough"),
    /** Everything that isn't already Dolby Digital is turned into Dolby Digital 5.1 (when the output takes it). */
    DOLBY("dd", "Dolby Digital 5.1"),
    /** Decoded on the box and mixed down to two channels. */
    STEREO("stereo", "Stereo");

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key } ?: AUTO
    }
}

/**
 * How much the output may receive as a bitstream. Raised by the player's retry when the TV or receiver claimed a
 * format but failed to play it: [AC3_ONLY] then [NONE].
 */
enum class Bitstreams { ALL, AC3_ONLY, NONE }

/** What a playback attempt allows, from the setting and the retry step (0 = first try). */
fun bitstreamsFor(out: AudioOut, retry: Int): Bitstreams = when (out) {
    AudioOut.AUTO -> when (retry) { 0 -> Bitstreams.ALL; 1 -> Bitstreams.AC3_ONLY; else -> Bitstreams.NONE }
    AudioOut.PASSTHROUGH -> if (retry == 0) Bitstreams.ALL else Bitstreams.NONE
    AudioOut.DOLBY -> if (retry == 0) Bitstreams.AC3_ONLY else Bitstreams.NONE
    AudioOut.STEREO -> Bitstreams.NONE
}

/**
 * The audio sink Mirror plays through: filters which bitstreams the output may get, counts Dolby Digital frames in
 * re-encoded buffers (each buffer can hold several), and shifts the clock by the audio delay.
 */
@UnstableApi
class MirrorSink(sink: AudioSink, private val allow: Bitstreams, private val delayUs: () -> Long) : ForwardingAudioSink(sink) {
    private var reencoded = false

    private fun blocked(f: Format): Boolean {
        val m = f.sampleMimeType ?: return false
        if (m == MimeTypes.AUDIO_RAW) return false
        return when (allow) { Bitstreams.ALL -> false; Bitstreams.AC3_ONLY -> m != MimeTypes.AUDIO_AC3; Bitstreams.NONE -> true }
    }

    override fun supportsFormat(format: Format) = !blocked(format) && super.supportsFormat(format)
    override fun getFormatSupport(format: Format) = if (blocked(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val f = audioSinkConfig.format
        reencoded = f.sampleMimeType == MimeTypes.AUDIO_AC3 && audioSinkConfig.originalMimeType.let { it != null && it != MimeTypes.AUDIO_AC3 }
        super.configure(audioSinkConfig)
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean =
        super.handleBuffer(buffer, presentationTimeUs, if (reencoded) ac3Frames(buffer).coerceAtLeast(1) else encodedAccessUnitCount)

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val v = super.getCurrentPositionUs(sourceEnded)
        return if (v == AudioSink.CURRENT_POSITION_NOT_SET) v else v + delayUs()
    }

    companion object {
        private val AC3_FRAME_WORDS = intArrayOf(
            64, 64, 80, 80, 96, 96, 112, 112, 128, 128, 160, 160, 192, 192, 224, 224, 256, 256, 320, 320,
            384, 384, 448, 448, 512, 512, 640, 640, 768, 768, 896, 896, 1024, 1024, 1152, 1152, 1280, 1280,
        )

        /** Number of 48 kHz AC-3 syncframes in the buffer (from each frame's size code). */
        fun ac3Frames(b: ByteBuffer): Int {
            var p = b.position(); var n = 0
            while (p + 5 <= b.limit()) {
                if ((b.get(p).toInt() and 0xFF) != 0x0B || (b.get(p + 1).toInt() and 0xFF) != 0x77) break
                val code = b.get(p + 4).toInt() and 0x3F
                if (code >= AC3_FRAME_WORDS.size) break
                p += AC3_FRAME_WORDS[code] * 2; n++
            }
            return n
        }
    }
}

/**
 * ExoPlayer's renderers with Mirror's FFmpeg audio renderer in front of the box's own audio decoders.
 * [delayUs] is the audio delay, read on the playback thread.
 */
@UnstableApi
class MirrorRenderers(ctx: Context, private val out: AudioOut, private val allow: Bitstreams, private val delayUs: () -> Long) : DefaultRenderersFactory(ctx) {
    init { setEnableDecoderFallback(true) }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        MirrorSink(DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams).build(), allow, delayUs)

    override fun buildAudioRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
        audioSink: AudioSink, eventHandler: Handler, eventListener: AudioRendererEventListener, out: ArrayList<Renderer>,
    ) {
        if (FfmpegLibrary.isAvailable()) out.add(MirrorAudioRenderer(eventHandler, eventListener, audioSink, this.out))
        super.buildAudioRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out)
    }
}

/** Plain words for the Info page: how the playing track reaches the TV. [encoding] is the audio output's C.ENCODING_*. */
fun outputText(decoder: String?, encoding: Int): String? = when {
    decoder == null && encoding == C.ENCODING_INVALID -> null
    encoding == C.ENCODING_AC3 && decoder?.startsWith("ffmpeg") == true -> "Re-encoded on the box to Dolby Digital 5.1"
    encoding != C.ENCODING_INVALID && encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT &&
        encoding != C.ENCODING_PCM_24BIT && encoding != C.ENCODING_PCM_32BIT -> "Passthrough to the TV or receiver"
    decoder?.startsWith("ffmpeg") == true -> "Decoded on the box (FFmpeg)"
    else -> "Decoded on the box"
}
