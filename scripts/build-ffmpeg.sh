#!/bin/bash
# Builds Mirror's FFmpeg audio decoder: an audio-only, LGPL FFmpeg (no --enable-gpl, no --enable-nonfree)
# linked into libmirrorffmpeg.so with ffmpeg/native/ffmpeg_jni.cc, for arm64-v8a and armeabi-v7a.
# Output: app/src/main/jniLibs/<abi>/libmirrorffmpeg.so (committed, so normal builds don't need the NDK).
#
#   scripts/build-ffmpeg.sh [NDK_PATH]      (default: $ANDROID_HOME/ndk/28.2.13676358)
#
# LGPL note: FFmpeg's source is the unmodified tag below, configured with exactly these options, so anyone can
# rebuild and relink the library with this script.
set -eu
FFMPEG_TAG=n7.1.6
API=24  # Android 7.0+, same as minSdk
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NDK="${1:-${ANDROID_HOME:-$HOME/android-sdk}/ndk/28.2.13676358}"
WORK="${FFMPEG_WORK:-/tmp/mirror-ffmpeg}"
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
JOBS="$(nproc)"
DECODERS="ac3 eac3 dca truehd mlp flac alac aac aac_latm mp3 mp2 opus vorbis pcm_mulaw pcm_alaw"
ENCODERS="ac3 ac3_fixed"

mkdir -p "$WORK"
[ -d "$WORK/ffmpeg" ] || git clone -q --depth 1 --branch "$FFMPEG_TAG" https://github.com/FFmpeg/FFmpeg "$WORK/ffmpeg"

OPTS="--target-os=android --enable-static --disable-shared --disable-doc --disable-programs --disable-everything
  --disable-avdevice --disable-avformat --disable-swscale --disable-postproc --disable-avfilter --disable-symver
  --enable-swresample --disable-v4l2-m2m --disable-vulkan --disable-network --disable-iconv --enable-pic
  --disable-debug --enable-small"
for d in $DECODERS; do OPTS="$OPTS --enable-decoder=$d"; done
for e in $ENCODERS; do OPTS="$OPTS --enable-encoder=$e"; done

build() { # abi arch cpu triple extra-cflags
  local abi=$1 arch=$2 cpu=$3 triple=$4 cflags=$5
  local out="$WORK/out/$abi"
  if [ ! -f "$out/lib/libavcodec.a" ]; then
    (cd "$WORK/ffmpeg" && make distclean >/dev/null 2>&1 || true
     ./configure --prefix="$out" --arch=$arch --cpu=$cpu --cross-prefix="$TC/$triple$API-" \
       --cc="$TC/$triple$API-clang" --cxx="$TC/$triple$API-clang++" \
       --nm="$TC/llvm-nm" --ar="$TC/llvm-ar" --ranlib="$TC/llvm-ranlib" --strip="$TC/llvm-strip" \
       --extra-cflags="$cflags" $OPTS >/dev/null
     make -j$JOBS >/dev/null && make install >/dev/null)
  fi
  local b="$WORK/jni-$abi"
  cmake -S "$ROOT/ffmpeg/native" -B "$b" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=$abi -DANDROID_PLATFORM=android-$API \
    -DFFMPEG_DIR="$out" >/dev/null
  cmake --build "$b" >/dev/null
  mkdir -p "$ROOT/app/src/main/jniLibs/$abi"
  "$TC/llvm-strip" --strip-unneeded -o "$ROOT/app/src/main/jniLibs/$abi/libmirrorffmpeg.so" "$b/libmirrorffmpeg.so"
  ls -l "$ROOT/app/src/main/jniLibs/$abi/libmirrorffmpeg.so"
}
build arm64-v8a aarch64 armv8-a aarch64-linux-android ""
build armeabi-v7a arm armv7-a armv7a-linux-androideabi "-march=armv7-a -mfloat-abi=softfp -mfpu=neon"
