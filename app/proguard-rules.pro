-keep class im.wills.mirror.** { *; }
-keep class org.videolan.libvlc.** { *; }
# FFmpeg JNI (ffmpeg/native/ffmpeg_jni.cc) names these classes in its native method signatures
-keep class androidx.media3.decoder.SimpleDecoderOutputBuffer { *; }
-keep class androidx.media3.decoder.DecoderInputBuffer { *; }
