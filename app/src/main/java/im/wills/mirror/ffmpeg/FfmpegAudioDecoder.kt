// Based on the Media3 FFmpeg extension (androidx/media libraries/decoder_ffmpeg, FfmpegAudioDecoder.java),
// Copyright (C) 2016 The Android Open Source Project, Apache License 2.0. Modified for Mirror: output modes
// (all channels, stereo downmix, or re-encoded to Dolby Digital 5.1) and output timestamps for re-encoded audio.
package im.wills.mirror.ffmpeg

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import java.nio.ByteBuffer

class FfmpegDecoderException(message: String, cause: Throwable? = null) : DecoderException(message, cause)

/** What the decoder hands to the audio output. */
enum class DecodeMode(val native: Int) {
    /** Plain sound with all of the track's channels. */
    PCM(0),
    /** Plain sound mixed down to two channels. */
    STEREO(1),
    /** Re-encoded to Dolby Digital 5.1 (AC-3, 640 kb/s), which HDMI ARC and optical carry. */
    AC3(2),
}

@UnstableApi
class FfmpegAudioDecoder(
    format: Format, inputs: Int, outputs: Int, initialInputSize: Int, outputFloat: Boolean, val mode: DecodeMode,
) : SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, FfmpegDecoderException>(
    @Suppress("UNCHECKED_CAST") (arrayOfNulls<DecoderInputBuffer>(inputs) as Array<DecoderInputBuffer>),
    @Suppress("UNCHECKED_CAST") (arrayOfNulls<SimpleDecoderOutputBuffer>(outputs) as Array<SimpleDecoderOutputBuffer>),
) {
    private val codecName = FfmpegLibrary.codecName(format.sampleMimeType!!)!!
    private val extraData = extraData(format.sampleMimeType!!, format.initializationData)
    val encoding: Int = when {
        mode == DecodeMode.AC3 -> C.ENCODING_AC3
        outputFloat -> C.ENCODING_PCM_FLOAT
        else -> C.ENCODING_PCM_16BIT
    }
    private var outputSize = if (outputFloat) 131070 else 65535
    private var native: Long
    private var hasFormat = false
    @Volatile var channelCount = 0; private set
    @Volatile var sampleRate = 0; private set

    init {
        if (!FfmpegLibrary.isAvailable()) throw FfmpegDecoderException("Failed to load decoder native libraries.")
        native = ffmpegInitialize(codecName, extraData, outputFloat, format.sampleRate, format.channelCount, mode.native)
        if (native == 0L) throw FfmpegDecoderException("Initialization failed.")
        if (mode == DecodeMode.AC3) { channelCount = 6; sampleRate = 48000; hasFormat = true }
        setInitialInputBufferSize(initialInputSize)
    }

    override fun getName() = "ffmpeg" + FfmpegLibrary.version + "-" + codecName + if (mode == DecodeMode.AC3) "-ac3" else ""

    override fun createInputBuffer() = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT, FfmpegLibrary.inputBufferPaddingSize)

    override fun createOutputBuffer() = SimpleDecoderOutputBuffer { releaseOutputBuffer(it) }

    override fun createUnexpectedDecodeException(error: Throwable) = FfmpegDecoderException("Unexpected decode error", error)

    override fun decode(input: DecoderInputBuffer, output: SimpleDecoderOutputBuffer, reset: Boolean): FfmpegDecoderException? {
        if (reset) {
            native = ffmpegReset(native)
            if (native == 0L) return FfmpegDecoderException("Error resetting (see logcat).")
        }
        val data = input.data!!
        val out = output.init(input.timeUs, outputSize)
        val result = ffmpegDecode(native, data, data.limit(), input.timeUs, output, out, outputSize)
        when {
            result == ERROR_OTHER -> return FfmpegDecoderException("Error decoding (see logcat).")
            // Bad data isn't fatal, as with MediaCodec. Nothing is output, so the sink resyncs on the next buffer.
            result == ERROR_INVALID_DATA -> { output.shouldBeSkipped = true; return null }
            result == 0 && mode != DecodeMode.AC3 -> { output.shouldBeSkipped = true; return null }
        }
        if (!hasFormat) {
            channelCount = ffmpegGetChannelCount(native)
            sampleRate = ffmpegGetSampleRate(native)
            hasFormat = true
        }
        if (mode == DecodeMode.AC3) {
            // Dolby Digital frames hold 1536 samples, so they don't line up with the source's packets: each output
            // buffer carries the time of its first frame. An empty buffer (frame not complete yet) is passed on as
            // it is; the sink ignores it, where a skipped buffer would make it resync.
            val t = ffmpegGetOutputTimeUs(native)
            if (t >= 0) output.timeUs = t
        }
        val o = output.data!!
        o.position(0)
        o.limit(result)
        return null
    }

    /** Called from native code when the output needs more room. */
    @Suppress("unused")
    private fun growOutputBuffer(output: SimpleDecoderOutputBuffer, required: Int): ByteBuffer {
        outputSize = required
        return output.grow(required)
    }

    override fun release() {
        super.release()
        ffmpegRelease(native)
        native = 0
    }

    private external fun ffmpegInitialize(codec: String, extra: ByteArray?, outputFloat: Boolean, rawRate: Int, rawChannels: Int, mode: Int): Long
    private external fun ffmpegDecode(ctx: Long, input: ByteBuffer, size: Int, timeUs: Long, output: SimpleDecoderOutputBuffer, data: ByteBuffer, outSize: Int): Int
    private external fun ffmpegGetChannelCount(ctx: Long): Int
    private external fun ffmpegGetSampleRate(ctx: Long): Int
    private external fun ffmpegGetOutputTimeUs(ctx: Long): Long
    private external fun ffmpegReset(ctx: Long): Long
    private external fun ffmpegRelease(ctx: Long)

    companion object {
        private const val ERROR_INVALID_DATA = -1
        private const val ERROR_OTHER = -2

        /** FFmpeg's codec setup data ("extradata") for the types that need it. */
        private fun extraData(mime: String, init: List<ByteArray>): ByteArray? = when (mime) {
            MimeTypes.AUDIO_AAC, MimeTypes.AUDIO_OPUS -> init.firstOrNull()
            MimeTypes.AUDIO_ALAC -> init.firstOrNull()?.let { cookie ->
                // FFmpeg wants a whole ALAC atom around the "magic cookie"
                ByteBuffer.allocate(12 + cookie.size).putInt(12 + cookie.size).putInt(0x616c6163).putInt(0).put(cookie).array()
            }
            MimeTypes.AUDIO_VORBIS -> if (init.size < 2) null else {
                val h0 = init[0]; val h1 = init[1]
                ByteArray(h0.size + h1.size + 6).also { e ->
                    e[0] = (h0.size shr 8).toByte(); e[1] = (h0.size and 0xFF).toByte()
                    System.arraycopy(h0, 0, e, 2, h0.size)
                    e[h0.size + 4] = (h1.size shr 8).toByte(); e[h0.size + 5] = (h1.size and 0xFF).toByte()
                    System.arraycopy(h1, 0, e, h0.size + 6, h1.size)
                }
            }
            MimeTypes.AUDIO_FLAC -> init.firstNotNullOfOrNull { flacStreamInfo(it) }
            else -> null
        }

        private fun flacStreamInfo(d: ByteArray): ByteArray? {
            val off = if (d.size >= 4 && d[0] == 'f'.code.toByte() && d[1] == 'L'.code.toByte() && d[2] == 'a'.code.toByte() && d[3] == 'C'.code.toByte()) 4 else 0
            if (d.size - off == 34) return d.copyOfRange(off, off + 34)
            if (d.size >= off + 4) {
                val type = d[off].toInt() and 0x7F
                val len = ((d[off + 1].toInt() and 0xFF) shl 16) or ((d[off + 2].toInt() and 0xFF) shl 8) or (d[off + 3].toInt() and 0xFF)
                if (type == 0 && len == 34 && d.size >= off + 38) return d.copyOfRange(off + 4, off + 38)
            }
            return null
        }
    }
}
