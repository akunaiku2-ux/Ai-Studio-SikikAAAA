# Aturan R8 — pemilik: PLATFORM (Treaty B.2/C.4).
# Tujuan: release ter-minify tetap menjalankan Room, Hilt, Credential Manager,
# dan jembatan UniFFI. Binding Kotlin hasil generate UniFFI dipanggil dari Rust
# mengikuti konvensi nama JNI, jadi paketnya tidak boleh diobfuskasi.

# --- UniFFI / Rust bridge ---
-keep class uniffi.** { *; }
-keep class app.aistudio.mobile.rustbridge.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn uniffi.**
-dontwarn app.aistudio.mobile.rustbridge.**

# --- Room ---
-keep class * extends androidx.room.RoomDatabase {
    <init>(...);
}
-keep @androidx.room.Entity class * { *; }
-keepclassmembers class * {
    @androidx.room.ColumnInfo <fields>;
    @androidx.room.PrimaryKey <fields>;
}
# Room.getGeneratedImplementation memuat "<Database>_Impl" lewat refleksi
# nama kelas persis — nama AiStudioDatabase_Impl wajib dipertahankan,
# jika tidak DB gagal terbuka hanya pada build release ter-R8.
-keep class app.aistudio.mobile.platform.data.db.AiStudioDatabase_Impl { *; }
-dontwarn androidx.room.paging.**

# --- Hilt / Dagger (consumer rules juga sudah menjaga sebagian besar) ---
-keep class dagger.hilt.** { *; }
-keep class dagger.internal.** { *; }
-dontwarn dagger.hilt.android.internal.**

# --- Credential Manager & Google Identity ---
-keep class androidx.credentials.** { *; }
-keep class com.google.android.gms.auth.api.identity.** { *; }
-dontwarn androidx.credentials.**
-dontwarn com.google.android.gms.auth.api.identity.**

# --- Enum (valueOf dipakai codec Room untuk enum kontrak) ---
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# --- KameraX / WorkManager: refleksi nama kelas worker dan provider ---
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
-dontwarn androidx.camera.**
