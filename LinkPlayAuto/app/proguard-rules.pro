# Proguard rules for LinkPlayAuto
-keep class com.linkplay.auto.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
