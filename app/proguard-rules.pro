# ============================================================
# SameBeat ProGuard / R8 Keep Rules (Release Minified Builds)
# ============================================================

# Preserve generic signatures, annotations, and inner classes for reflection/serialization
-keepattributes Signature,EnclosingMethod,InnerClasses,*Annotation*,SourceFile,LineNumberTable

# --- SameBeat App Models, Local Room DB, Playback & Remote DTOs ---
-keep class com.listen.samebeat.data.model.** { *; }
-keep class com.listen.samebeat.data.remote.** { *; }
-keep class com.listen.samebeat.data.local.** { *; }
-keep class com.listen.samebeat.data.lyrics.** { *; }
-keep class com.listen.samebeat.data.stream.** { *; }
-keep class com.listen.samebeat.data.update.** { *; }
-keep class com.listen.samebeat.playback.** { *; }

# --- AndroidX Core SplashScreen ---
-keep class androidx.core.splashscreen.** { *; }
-dontwarn androidx.core.splashscreen.**

# --- NewPipeExtractor + Mozilla Rhino JS Engine + NanoJson + Jsoup ---
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**
-dontwarn org.schabi.newpipe.extractor.**
-dontwarn org.jsoup.**
-dontwarn org.slf4j.**

# --- Firebase Realtime Database & Auth ---
-keepattributes Exceptions
-keepclassmembers class * {
    @com.google.firebase.database.PropertyName <fields>;
    @com.google.firebase.database.PropertyName <methods>;
}
-keep class com.google.firebase.database.** { *; }
-keep class com.google.firebase.auth.** { *; }
-dontwarn com.google.firebase.**

# --- Google Sign-In & AndroidX Credential Manager ---
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-keep class com.google.android.gms.auth.** { *; }
-keep class com.google.android.gms.common.** { *; }
-dontwarn com.google.android.gms.**

# --- Media3 / ExoPlayer, Extractors, Audio Renderers & DataSources ---
-keep class androidx.media3.** { *; }
-keep interface androidx.media3.** { *; }
-keep class androidx.media3.datasource.** { *; }
-keep class androidx.media3.extractor.** { *; }
-keep class androidx.media3.exoplayer.audio.** { *; }
-keepclassmembers class * implements androidx.media3.common.Player { *; }
-keepclassmembers class * implements androidx.media3.datasource.DataSource { *; }
-dontwarn androidx.media3.**

# --- Room Database ---
-keep class * extends androidx.room.RoomDatabase
-keep class * extends androidx.room.RoomDatabase$*
-keep class com.listen.samebeat.data.local.*_Impl { *; }
-dontwarn androidx.room.paging.**

# --- Coil Image Loading ---
-keep class coil3.** { *; }
-dontwarn coil3.**

# --- OkHttp & Okio ---
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**

# --- Gson ---
-keep class com.google.gson.** { *; }
-keep class * extends com.google.gson.TypeAdapter
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# --- EncryptedSharedPreferences & Tink Crypto ---
-keep class androidx.security.crypto.** { *; }
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**

# --- Kotlinx Coroutines & Serialization ---
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-dontwarn kotlinx.serialization.**
