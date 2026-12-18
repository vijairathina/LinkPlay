# Keep Go / gomobile bindings for embedded Tailscale
-keep class go.** { *; }
-keep class tsbridge.** { *; }
-dontwarn go.**
-dontwarn tsbridge.**

# Keep Kotlin Metadata & Reflection (required by Moshi KotlinJsonAdapterFactory & Retrofit)
-keep class kotlin.Metadata { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault

# Keep Retrofit2 interfaces, suspend continuations & annotations
-keepattributes Exceptions
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-dontwarn retrofit2.**
-dontwarn okhttp3.**

# Keep Moshi & App Models
-keep class com.squareup.moshi.** { *; }
-keepclassmembers class * {
    @com.squareup.moshi.* <fields>;
}
-keep class com.tvfilehub.core.models.** { *; }
-keep class com.tvfilehub.core.network.** { *; }
-keep class com.tvfilehub.core.database.** { *; }

# Keep Media3 / ExoPlayer
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# Keep libtorrent4j SWIG JNI classes and callbacks
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**
