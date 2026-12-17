# Keep UniFFI generated bindings and JNA runtime symbols for R8/ProGuard.
-keep class uniffi.aistudio_core.** { *; }
-keep interface uniffi.aistudio_core.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    public *;
}
-keepclassmembers class * implements com.sun.jna.Callback {
    public *;
}
-dontwarn java.awt.*
