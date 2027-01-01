# Preserve only Android entry points. Media3 and Compose supply consumer rules.
-keep class com.yohandeku.muse.Main { public <init>(); }
-keep class com.yohandeku.muse.Playback { public <init>(); }

# DefaultRenderersFactory discovers the FFmpeg renderer by class name. Preserve JNI bindings.
-keep class androidx.media3.decoder.ffmpeg.** { *; }
