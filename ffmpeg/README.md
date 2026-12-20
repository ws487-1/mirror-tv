# Mirror's FFmpeg audio decoder

`app/src/main/jniLibs/<abi>/libmirrorffmpeg.so` is built from:

- FFmpeg (tag in `scripts/build-ffmpeg.sh`), unmodified, configured audio-only without `--enable-gpl` or
  `--enable-nonfree`, so it is licensed under the **LGPL 2.1 or later**.
- `ffmpeg/native/ffmpeg_jni.cc`, based on the Media3 FFmpeg extension (Apache 2.0) with Mirror's output modes
  (PCM, stereo downmix, Dolby Digital 5.1 re-encode).

To rebuild or relink with your own FFmpeg: install NDK 28.2 and run `scripts/build-ffmpeg.sh`.
