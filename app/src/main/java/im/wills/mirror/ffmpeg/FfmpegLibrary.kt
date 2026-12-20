// Based on the Media3 FFmpeg extension (androidx/media libraries/decoder_ffmpeg, FfmpegLibrary.java),
// Copyright (C) 2016 The Android Open Source Project, Apache License 2.0. Modified for Mirror.
package im.wills.mirror.ffmpeg

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi

/** Mirror's FFmpeg audio library (libmirrorffmpeg.so: an LGPL, audio-only FFmpeg build; see scripts/build-ffmpeg.sh). */
@UnstableApi
object FfmpegLibrary {
    private val loaded: Boolean by lazy { runCatching { System.loadLibrary("mirrorffmpeg"); true }.getOrDefault(false) }
    private var padding = C.LENGTH_UNSET
    private val decoders = HashMap<String, Boolean>()

    fun isAvailable() = loaded

    val version: String? get() = if (loaded) ffmpegGetVersion() else null

    val inputBufferPaddingSize: Int get() {
        if (!loaded) return C.LENGTH_UNSET
        if (padding == C.LENGTH_UNSET) padding = ffmpegGetInputBufferPaddingSize()
        return padding
    }

    /** True when the library can decode this audio type. */
    fun supportsFormat(mime: String): Boolean {
        if (!loaded) return false
        val name = codecName(mime) ?: return false
        return synchronized(decoders) { decoders.getOrPut(name) { ffmpegHasDecoder(name) } }
    }

    fun hasAc3Encoder() = loaded && ffmpegHasAc3Encoder()

    fun codecName(mime: String): String? = when (mime) {
        MimeTypes.AUDIO_AAC -> "aac"
        MimeTypes.AUDIO_MPEG, MimeTypes.AUDIO_MPEG_L1, MimeTypes.AUDIO_MPEG_L2 -> "mp3"
        MimeTypes.AUDIO_AC3 -> "ac3"
        MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "eac3"
        MimeTypes.AUDIO_TRUEHD -> "truehd"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_EXPRESS, MimeTypes.AUDIO_DTS_HD -> "dca"
        MimeTypes.AUDIO_VORBIS -> "vorbis"
        MimeTypes.AUDIO_OPUS -> "opus"
        MimeTypes.AUDIO_FLAC -> "flac"
        MimeTypes.AUDIO_ALAC -> "alac"
        MimeTypes.AUDIO_MLAW -> "pcm_mulaw"
        MimeTypes.AUDIO_ALAW -> "pcm_alaw"
        else -> null
    }

    @JvmStatic private external fun ffmpegGetVersion(): String
    @JvmStatic private external fun ffmpegGetInputBufferPaddingSize(): Int
    @JvmStatic private external fun ffmpegHasDecoder(codecName: String): Boolean
    @JvmStatic private external fun ffmpegHasAc3Encoder(): Boolean
}
