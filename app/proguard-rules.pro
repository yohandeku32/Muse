# Preserve only Android entry points. Media3 and Compose supply consumer rules.
-keep class com.yohandeku.muse.Main { public <init>(); }
-keep class com.yohandeku.muse.Playback { public <init>(); }
