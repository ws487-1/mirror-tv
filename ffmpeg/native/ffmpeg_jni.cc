// Mirror's FFmpeg audio decoder: decodes TrueHD, DTS(-HD), Dolby, FLAC, Opus... on the device, and can either
// output PCM (all channels, or a stereo downmix) or re-encode to Dolby Digital 5.1 (AC-3) for TVs, soundbars and
// receivers that take Dolby Digital but not the original lossless format (HDMI ARC, optical).
//
// Based on the Media3 FFmpeg extension (androidx/media libraries/decoder_ffmpeg/src/main/jni/ffmpeg_jni.cc),
// Copyright (C) 2016 The Android Open Source Project, Apache License 2.0. Modified for Mirror: output modes,
// stereo downmix and the AC-3 re-encoder.
//
// FFmpeg itself is linked as an LGPL build (see scripts/build-ffmpeg.sh).
#include <android/log.h>
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <vector>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/audio_fifo.h>
#include <libavutil/channel_layout.h>
#include <libavutil/error.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

#define LOG_TAG "mirror_ffmpeg"
#define LOGE(...) ((void)__android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__))
#define LOGD(...) ((void)__android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__))

// Must match FfmpegAudioDecoder.java.
static const int AUDIO_DECODER_ERROR_INVALID_DATA = -1;
static const int AUDIO_DECODER_ERROR_OTHER = -2;
static const int MODE_PCM = 0;
static const int MODE_STEREO = 1;
static const int MODE_AC3 = 2;

static const int AC3_RATE = 48000;
static const int AC3_BITRATE = 640000;

static jmethodID growOutputBufferMethod;

struct Ctx {
  const AVCodec* codec = nullptr;
  AVCodecContext* dec = nullptr;
  std::vector<uint8_t> extra;
  bool outputFloat = false;
  int rawRate = 0, rawChannels = 0;
  int mode = MODE_PCM;
  // resampler / channel mixer, rebuilt when the decoded layout changes
  SwrContext* swr = nullptr;
  AVChannelLayout swrIn = {};
  int swrInRate = 0;
  AVSampleFormat swrInFmt = AV_SAMPLE_FMT_NONE;
  AVChannelLayout outLayout = {};
  int outRate = 0;
  AVSampleFormat outFmt = AV_SAMPLE_FMT_S16;
  // AC-3 re-encoder
  AVCodecContext* enc = nullptr;
  AVAudioFifo* fifo = nullptr;
  AVFrame* encFrame = nullptr;
  AVPacket* pkt = nullptr;
  uint8_t** tmp = nullptr;
  int tmpSamples = 0;
  int64_t headUs = 0;     // presentation time of the first sample waiting in the fifo
  int64_t outTimeUs = -1; // presentation time of the first AC-3 frame output by the last decode call
};

struct Grow {
  JNIEnv* env;
  jobject thiz;
  jobject buffer;
  uint8_t* operator()(int size) const {
    jobject data = env->CallObjectMethod(thiz, growOutputBufferMethod, buffer, size);
    if (env->ExceptionCheck()) {
      LOGE("growOutputBuffer() failed");
      env->ExceptionDescribe();
      return nullptr;
    }
    return static_cast<uint8_t*>(env->GetDirectBufferAddress(data));
  }
};

static void logError(const char* fn, int err) {
  char buf[256];
  av_strerror(err, buf, sizeof(buf));
  LOGE("Error in %s: %s", fn, buf);
}

static int transformError(int err) {
  return err == AVERROR_INVALIDDATA ? AUDIO_DECODER_ERROR_INVALID_DATA : AUDIO_DECODER_ERROR_OTHER;
}

static void freeTmp(Ctx* c) {
  if (c->tmp) {
    av_freep(&c->tmp[0]);
    av_freep(&c->tmp);
  }
  c->tmpSamples = 0;
}

static void freeSwr(Ctx* c) {
  swr_free(&c->swr);
  av_channel_layout_uninit(&c->swrIn);
  c->swrInRate = 0;
  c->swrInFmt = AV_SAMPLE_FMT_NONE;
}

static void freeDecoder(Ctx* c) { avcodec_free_context(&c->dec); }

static void freeEncoder(Ctx* c) {
  avcodec_free_context(&c->enc);
  if (c->fifo) av_audio_fifo_free(c->fifo);
  c->fifo = nullptr;
  av_frame_free(&c->encFrame);
  av_packet_free(&c->pkt);
}

static void freeCtx(Ctx* c) {
  if (!c) return;
  freeDecoder(c);
  freeSwr(c);
  freeEncoder(c);
  freeTmp(c);
  av_channel_layout_uninit(&c->outLayout);
  delete c;
}

static bool openDecoder(Ctx* c) {
  c->dec = avcodec_alloc_context3(c->codec);
  if (!c->dec) return false;
  c->dec->request_sample_fmt = c->outputFloat ? AV_SAMPLE_FMT_FLT : AV_SAMPLE_FMT_S16;
  if (!c->extra.empty()) {
    c->dec->extradata = (uint8_t*)av_mallocz(c->extra.size() + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!c->dec->extradata) return false;
    memcpy(c->dec->extradata, c->extra.data(), c->extra.size());
    c->dec->extradata_size = (int)c->extra.size();
  }
  if (c->dec->codec_id == AV_CODEC_ID_PCM_MULAW || c->dec->codec_id == AV_CODEC_ID_PCM_ALAW) {
    c->dec->sample_rate = c->rawRate;
    av_channel_layout_default(&c->dec->ch_layout, c->rawChannels);
  }
  c->dec->err_recognition = AV_EF_IGNORE_ERR;
  int r = avcodec_open2(c->dec, c->codec, nullptr);
  if (r < 0) {
    logError("avcodec_open2", r);
    return false;
  }
  return true;
}

static bool openEncoder(Ctx* c) {
  const AVCodec* e = avcodec_find_encoder_by_name("ac3");
  if (!e) e = avcodec_find_encoder_by_name("ac3_fixed");
  if (!e) {
    LOGE("No AC-3 encoder");
    return false;
  }
  c->enc = avcodec_alloc_context3(e);
  if (!c->enc) return false;
  const void* fmts = nullptr;
  int n = 0;
  // the float encoder takes planar float, the fixed-point one planar 16-bit
  if (avcodec_get_supported_config(nullptr, e, AV_CODEC_CONFIG_SAMPLE_FORMAT, 0, &fmts, &n) >= 0 && n > 0)
    c->enc->sample_fmt = ((const AVSampleFormat*)fmts)[0];
  else
    c->enc->sample_fmt = AV_SAMPLE_FMT_FLTP;
  c->enc->sample_rate = AC3_RATE;
  c->enc->bit_rate = AC3_BITRATE;
  av_channel_layout_copy(&c->enc->ch_layout, &c->outLayout);
  int r = avcodec_open2(c->enc, e, nullptr);
  if (r < 0) {
    logError("avcodec_open2(ac3)", r);
    return false;
  }
  c->fifo = av_audio_fifo_alloc(c->enc->sample_fmt, c->outLayout.nb_channels, c->enc->frame_size * 4);
  c->encFrame = av_frame_alloc();
  c->pkt = av_packet_alloc();
  if (!c->fifo || !c->encFrame || !c->pkt) return false;
  c->encFrame->nb_samples = c->enc->frame_size;
  c->encFrame->format = c->enc->sample_fmt;
  c->encFrame->sample_rate = AC3_RATE;
  av_channel_layout_copy(&c->encFrame->ch_layout, &c->outLayout);
  if (av_frame_get_buffer(c->encFrame, 0) < 0) return false;
  c->outFmt = c->enc->sample_fmt;
  c->outRate = AC3_RATE;
  return true;
}

/** Makes sure the resampler matches the decoded frame's layout, rate and format. */
static int ensureSwr(Ctx* c, const AVFrame* f) {
  AVSampleFormat fmt = (AVSampleFormat)f->format;
  if (c->swr && c->swrInRate == f->sample_rate && c->swrInFmt == fmt &&
      !av_channel_layout_compare(&c->swrIn, &f->ch_layout))
    return 0;
  freeSwr(c);
  freeTmp(c);
  AVChannelLayout in = {};
  if (f->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC || f->ch_layout.nb_channels == 0)
    av_channel_layout_default(&in, f->ch_layout.nb_channels > 0 ? f->ch_layout.nb_channels : c->dec->ch_layout.nb_channels);
  else
    av_channel_layout_copy(&in, &f->ch_layout);
  if (c->mode != MODE_AC3) {
    // PCM: keep the channels (or mix to stereo) and the rate; only the sample format changes
    av_channel_layout_uninit(&c->outLayout);
    if (c->mode == MODE_STEREO && in.nb_channels > 2)
      c->outLayout = AV_CHANNEL_LAYOUT_STEREO;
    else
      av_channel_layout_copy(&c->outLayout, &in);
    c->outRate = f->sample_rate;
    c->outFmt = c->outputFloat ? AV_SAMPLE_FMT_FLT : AV_SAMPLE_FMT_S16;
  }
  int r = swr_alloc_set_opts2(&c->swr, &c->outLayout, c->outFmt, c->outRate, &in, fmt, f->sample_rate, 0, nullptr);
  if (r >= 0) r = swr_init(c->swr);
  if (r < 0) {
    logError("swr_init", r);
    av_channel_layout_uninit(&in);
    freeSwr(c);
    return r;
  }
  c->swrIn = in;
  c->swrInRate = f->sample_rate;
  c->swrInFmt = fmt;
  return 0;
}

static bool ensureTmp(Ctx* c, int samples) {
  if (samples <= c->tmpSamples) return true;
  freeTmp(c);
  if (av_samples_alloc_array_and_samples(&c->tmp, nullptr, c->outLayout.nb_channels, samples, c->outFmt, 0) < 0)
    return false;
  c->tmpSamples = samples;
  return true;
}

/** Appends bytes to the output buffer, growing it when needed. */
static bool put(uint8_t*& out, int& cap, int& used, const uint8_t* data, int size, const Grow& grow) {
  if (used + size > cap) {
    cap = (used + size) * 2;
    uint8_t* base = grow(cap);
    if (!base) return false;
    out = base;
  }
  memcpy(out + used, data, size);
  used += size;
  return true;
}

/** Encodes every whole AC-3 frame waiting in the fifo. */
static int encodeFifo(Ctx* c, uint8_t*& out, int& cap, int& used, const Grow& grow) {
  const int fs = c->enc->frame_size;
  while (av_audio_fifo_size(c->fifo) >= fs) {
    if (av_frame_make_writable(c->encFrame) < 0) return AUDIO_DECODER_ERROR_OTHER;
    if (av_audio_fifo_read(c->fifo, (void**)c->encFrame->data, fs) < fs) return AUDIO_DECODER_ERROR_OTHER;
    if (c->outTimeUs < 0) c->outTimeUs = c->headUs;
    c->headUs += (int64_t)fs * 1000000 / AC3_RATE;
    int r = avcodec_send_frame(c->enc, c->encFrame);
    if (r < 0) {
      logError("avcodec_send_frame", r);
      return AUDIO_DECODER_ERROR_OTHER;
    }
    while ((r = avcodec_receive_packet(c->enc, c->pkt)) == 0) {
      bool ok = put(out, cap, used, c->pkt->data, c->pkt->size, grow);
      av_packet_unref(c->pkt);
      if (!ok) return AUDIO_DECODER_ERROR_OTHER;
    }
    if (r != AVERROR(EAGAIN)) {
      logError("avcodec_receive_packet", r);
      return AUDIO_DECODER_ERROR_OTHER;
    }
  }
  return 0;
}

static int decodePacket(Ctx* c, AVPacket* packet, int64_t timeUs, uint8_t* out, int cap, const Grow& grow) {
  int r = avcodec_send_packet(c->dec, packet);
  if (r) {
    logError("avcodec_send_packet", r);
    return transformError(r);
  }
  int used = 0;
  c->outTimeUs = -1;
  if (c->mode == MODE_AC3 && av_audio_fifo_size(c->fifo) == 0) c->headUs = timeUs;
  AVFrame* f = av_frame_alloc();
  if (!f) return AUDIO_DECODER_ERROR_OTHER;
  while (true) {
    r = avcodec_receive_frame(c->dec, f);
    if (r) {
      if (r == AVERROR(EAGAIN)) break;
      av_frame_free(&f);
      logError("avcodec_receive_frame", r);
      return transformError(r);
    }
    if (ensureSwr(c, f) < 0) {
      av_frame_free(&f);
      return AUDIO_DECODER_ERROR_INVALID_DATA;
    }
    int outSamples = swr_get_out_samples(c->swr, f->nb_samples);
    if (c->mode == MODE_AC3) {
      if (!ensureTmp(c, outSamples)) { av_frame_free(&f); return AUDIO_DECODER_ERROR_OTHER; }
      int n = swr_convert(c->swr, c->tmp, outSamples, (const uint8_t**)f->extended_data, f->nb_samples);
      if (n < 0 || av_audio_fifo_write(c->fifo, (void**)c->tmp, n) < n) {
        av_frame_free(&f);
        return AUDIO_DECODER_ERROR_INVALID_DATA;
      }
      int e = encodeFifo(c, out, cap, used, grow);
      if (e < 0) { av_frame_free(&f); return e; }
    } else {
      int bytes = av_get_bytes_per_sample(c->outFmt) * c->outLayout.nb_channels;
      if (used + outSamples * bytes > cap) {
        cap = used + outSamples * bytes;
        out = grow(cap);
        if (!out) { av_frame_free(&f); return AUDIO_DECODER_ERROR_OTHER; }
      }
      uint8_t* dst = out + used;
      int n = swr_convert(c->swr, &dst, outSamples, (const uint8_t**)f->extended_data, f->nb_samples);
      if (n < 0) {
        logError("swr_convert", n);
        av_frame_free(&f);
        return AUDIO_DECODER_ERROR_INVALID_DATA;
      }
      used += n * bytes;
    }
    av_frame_unref(f);
  }
  av_frame_free(&f);
  return used;
}

// ---- JNI ----

static const AVCodec* codecByName(JNIEnv* env, jstring name) {
  if (!name) return nullptr;
  const char* s = env->GetStringUTFChars(name, nullptr);
  const AVCodec* codec = avcodec_find_decoder_by_name(s);
  env->ReleaseStringUTFChars(name, s);
  return codec;
}

static jstring ffmpegGetVersion(JNIEnv* env, jobject) { return env->NewStringUTF(LIBAVCODEC_IDENT); }
static jint ffmpegGetInputBufferPaddingSize(JNIEnv*, jobject) { return (jint)AV_INPUT_BUFFER_PADDING_SIZE; }
static jboolean ffmpegHasDecoder(JNIEnv* env, jobject, jstring name) { return codecByName(env, name) != nullptr; }
static jboolean ffmpegHasAc3Encoder(JNIEnv*, jobject) {
  return avcodec_find_encoder_by_name("ac3") != nullptr || avcodec_find_encoder_by_name("ac3_fixed") != nullptr;
}

static jlong ffmpegInitialize(JNIEnv* env, jobject, jstring name, jbyteArray extra, jboolean outputFloat,
                              jint rawRate, jint rawChannels, jint mode) {
  Ctx* c = new Ctx();
  c->codec = codecByName(env, name);
  if (!c->codec) {
    LOGE("Codec not found.");
    delete c;
    return 0;
  }
  if (extra) {
    c->extra.resize(env->GetArrayLength(extra));
    env->GetByteArrayRegion(extra, 0, (jsize)c->extra.size(), (jbyte*)c->extra.data());
  }
  c->outputFloat = outputFloat;
  c->rawRate = rawRate;
  c->rawChannels = rawChannels;
  c->mode = mode;
  if (!openDecoder(c)) {
    freeCtx(c);
    return 0;
  }
  if (mode == MODE_AC3) {
    c->outLayout = AV_CHANNEL_LAYOUT_5POINT1;
    if (!openEncoder(c)) {
      freeCtx(c);
      return 0;
    }
  }
  return (jlong)c;
}

static jint ffmpegDecode(JNIEnv* env, jobject thiz, jlong context, jobject inputData, jint inputSize, jlong timeUs,
                         jobject outputBuffer, jobject outputData, jint outputSize) {
  Ctx* c = (Ctx*)context;
  if (!c || !inputData || !outputBuffer || !outputData || inputSize < 0 || outputSize < 0) {
    LOGE("Bad decode arguments.");
    return AUDIO_DECODER_ERROR_OTHER;
  }
  AVPacket* packet = av_packet_alloc();
  if (!packet) return AUDIO_DECODER_ERROR_OTHER;
  packet->data = (uint8_t*)env->GetDirectBufferAddress(inputData);
  packet->size = inputSize;
  int r = decodePacket(c, packet, timeUs, (uint8_t*)env->GetDirectBufferAddress(outputData), outputSize,
                       Grow{env, thiz, outputBuffer});
  av_packet_free(&packet);
  return r;
}

static jint ffmpegGetChannelCount(JNIEnv*, jobject, jlong context) {
  Ctx* c = (Ctx*)context;
  return c ? c->outLayout.nb_channels : -1;
}

static jint ffmpegGetSampleRate(JNIEnv*, jobject, jlong context) {
  Ctx* c = (Ctx*)context;
  return c ? c->outRate : -1;
}

static jlong ffmpegGetOutputTimeUs(JNIEnv*, jobject, jlong context) {
  Ctx* c = (Ctx*)context;
  return c ? c->outTimeUs : -1;
}

static jlong ffmpegReset(JNIEnv*, jobject, jlong context) {
  Ctx* c = (Ctx*)context;
  if (!c) return 0;
  if (c->dec->codec_id == AV_CODEC_ID_TRUEHD) {
    // As in Media3: flushing doesn't work for TrueHD, so the decoder is recreated.
    freeDecoder(c);
    if (!openDecoder(c)) {
      freeCtx(c);
      return 0;
    }
  } else {
    avcodec_flush_buffers(c->dec);
  }
  if (c->swr) freeSwr(c);
  if (c->fifo) av_audio_fifo_reset(c->fifo);
  c->outTimeUs = -1;
  return (jlong)c;
}

static void ffmpegRelease(JNIEnv*, jobject, jlong context) { freeCtx((Ctx*)context); }

jint JNI_OnLoad(JavaVM* vm, void*) {
  JNIEnv* env;
  if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return -1;
  jclass dec = env->FindClass("im/wills/mirror/ffmpeg/FfmpegAudioDecoder");
  if (!dec) return -1;
  growOutputBufferMethod = env->GetMethodID(dec, "growOutputBuffer",
      "(Landroidx/media3/decoder/SimpleDecoderOutputBuffer;I)Ljava/nio/ByteBuffer;");
  if (!growOutputBufferMethod) return -1;
  static const JNINativeMethod decMethods[] = {
      {"ffmpegInitialize", "(Ljava/lang/String;[BZIII)J", (void*)ffmpegInitialize},
      {"ffmpegDecode", "(JLjava/nio/ByteBuffer;IJLandroidx/media3/decoder/SimpleDecoderOutputBuffer;Ljava/nio/ByteBuffer;I)I",
       (void*)ffmpegDecode},
      {"ffmpegGetChannelCount", "(J)I", (void*)ffmpegGetChannelCount},
      {"ffmpegGetSampleRate", "(J)I", (void*)ffmpegGetSampleRate},
      {"ffmpegGetOutputTimeUs", "(J)J", (void*)ffmpegGetOutputTimeUs},
      {"ffmpegReset", "(J)J", (void*)ffmpegReset},
      {"ffmpegRelease", "(J)V", (void*)ffmpegRelease},
  };
  if (env->RegisterNatives(dec, decMethods, sizeof(decMethods) / sizeof(decMethods[0])) < 0) return -1;
  jclass lib = env->FindClass("im/wills/mirror/ffmpeg/FfmpegLibrary");
  if (!lib) return -1;
  static const JNINativeMethod libMethods[] = {
      {"ffmpegGetVersion", "()Ljava/lang/String;", (void*)ffmpegGetVersion},
      {"ffmpegGetInputBufferPaddingSize", "()I", (void*)ffmpegGetInputBufferPaddingSize},
      {"ffmpegHasDecoder", "(Ljava/lang/String;)Z", (void*)ffmpegHasDecoder},
      {"ffmpegHasAc3Encoder", "()Z", (void*)ffmpegHasAc3Encoder},
  };
  if (env->RegisterNatives(lib, libMethods, sizeof(libMethods) / sizeof(libMethods[0])) < 0) return -1;
  return JNI_VERSION_1_6;
}
