// Based on the Media3 FFmpeg extension (androidx/media libraries/decoder_ffmpeg, FfmpegAudioRenderer.java),
// Copyright (C) 2016 The Android Open Source Project, Apache License 2.0. Modified for Mirror: picks between
// passing the original through, Dolby Digital 5.1 and PCM from what the TV, soundbar or receiver accepts.
package im.wills.mirror.ffmpeg

import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.decoder.CryptoConfig
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

/**
 * Decodes sound on the box with FFmpeg when the TV/receiver can't take the original and the box has no decoder for
 * it (TrueHD, DTS, DTS-HD on almost every Android TV), or when re-encoding to Dolby Digital 5.1 keeps surround that
 * would otherwise be lost (the output takes Dolby Digital but not the original, e.g. HDMI ARC or optical).
 * Placed ahead of the MediaCodec renderer; for anything else it reports "unsupported" so the box's own decoders and
 * passthrough handle it.
 */
@UnstableApi
class MirrorAudioRenderer(
    handler: Handler?, listener: AudioRendererEventListener?, sink: AudioSink, private val out: AudioOut,
) : DecoderAudioRenderer<FfmpegAudioDecoder>(handler, listener, sink) {

    override fun getName() = "MirrorAudioRenderer"

    override fun supportsFormatInternal(format: Format): Int {
        val mime = format.sampleMimeType ?: return C.FORMAT_UNSUPPORTED_TYPE
        if (!FfmpegLibrary.isAvailable() || !MimeTypes.isAudio(mime)) return C.FORMAT_UNSUPPORTED_TYPE
        if (!FfmpegLibrary.supportsFormat(mime)) return C.FORMAT_UNSUPPORTED_SUBTYPE
        if (format.cryptoType != C.CRYPTO_TYPE_NONE) return C.FORMAT_UNSUPPORTED_DRM
        if (!sinkTakesPcm(format, C.ENCODING_PCM_16BIT) && !sinkTakesPcm(format, C.ENCODING_PCM_FLOAT)) return C.FORMAT_UNSUPPORTED_SUBTYPE
        // The output takes the original as it is (passthrough): leave it to the MediaCodec renderer.
        if (sinkSupportsFormat(format)) return C.FORMAT_UNSUPPORTED_SUBTYPE
        if (wantsAc3(format) || !boxDecodes(mime)) return C.FORMAT_HANDLED
        return C.FORMAT_UNSUPPORTED_SUBTYPE
    }

    override fun supportsMixedMimeTypeAdaptation() = RendererCapabilities.ADAPTIVE_NOT_SEAMLESS

    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?): FfmpegAudioDecoder {
        val mode = when {
            out == AudioOut.STEREO -> DecodeMode.STEREO
            wantsAc3(format) -> DecodeMode.AC3
            else -> DecodeMode.PCM
        }
        val size = if (format.maxInputSize != Format.NO_VALUE) format.maxInputSize else 960 * 6
        return FfmpegAudioDecoder(format, 16, 16, size, mode == DecodeMode.PCM && outputFloat(format), mode)
    }

    override fun getOutputFormat(decoder: FfmpegAudioDecoder): Format =
        if (decoder.mode == DecodeMode.AC3) Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(6).setSampleRate(48000).build()
        else Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setChannelCount(decoder.channelCount)
            .setSampleRate(decoder.sampleRate).setPcmEncoding(decoder.encoding).build()

    /** Surround source, the output takes Dolby Digital, and the setting allows re-encoding. */
    private fun wantsAc3(format: Format): Boolean {
        if (out != AudioOut.AUTO && out != AudioOut.DOLBY) return false
        if (format.sampleMimeType == MimeTypes.AUDIO_AC3) return false
        if (format.channelCount != Format.NO_VALUE && format.channelCount <= 2) return false
        if (!FfmpegLibrary.hasAc3Encoder()) return false
        return sinkSupportsFormat(AC3_51)
    }

    private fun boxDecodes(mime: String): Boolean = runCatching {
        MediaCodecUtil.getDecoderInfos(mime, false, false).isNotEmpty()
    }.getOrDefault(false)

    private fun sinkTakesPcm(f: Format, enc: Int) = sinkSupportsFormat(Util.getPcmFormat(enc, f.channelCount.coerceAtLeast(2), f.sampleRate.coerceAtLeast(48000)))

    private fun outputFloat(f: Format): Boolean {
        if (!sinkTakesPcm(f, C.ENCODING_PCM_16BIT)) return true
        return getSinkFormatSupport(Util.getPcmFormat(C.ENCODING_PCM_FLOAT, f.channelCount.coerceAtLeast(2), f.sampleRate.coerceAtLeast(48000))) ==
            AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
    }

    companion object {
        val AC3_51: Format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AC3).setChannelCount(6).setSampleRate(48000).build()
    }
}
