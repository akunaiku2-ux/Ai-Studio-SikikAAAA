# Keep UniFFI generated bindings and JNA runtime symbols for R8/ProGuard (incl. R8 full mode).
-keepattributes RuntimeVisibleAnnotations,InnerClasses,EnclosingMethod,Signature
-keep class uniffi.aistudio_core.** { *; }
-keep interface uniffi.aistudio_core.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * extends com.sun.jna.Structure$ByValue { *; }
-keep class * extends com.sun.jna.Structure$ByReference { *; }
-keepclassmembers class * extends com.sun.jna.Structure {
    public *;
}
-keepclassmembers class * implements com.sun.jna.Callback {
    public *;
}
-dontwarn java.awt.**
-dontwarn java.lang.foreign.**
-dontwarn java.nio.file.**
