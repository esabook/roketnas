# Our own code has no reflection or serialization by class name: the manifest entries are kept
# by AGP. The Rust engine is the exception: UniFFI's bindings reach it through JNA, which maps
# Kotlin classes, fields and methods to native ones by name.
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keep class uniffi.np_core.** { *; }
-dontwarn java.awt.**

# Readable stack traces in logcat.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Called by name from Rust (np-core uid_jni.rs).
-keep class dev.roketnas.vpn.UidBridge { native <methods>; }
-keepclassmembers class * implements dev.roketnas.vpn.UidBridge$Target { int ownerUid(int, byte[], int, byte[], int); }
