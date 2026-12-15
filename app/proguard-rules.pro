# Keep JavascriptInterface methods for YouTubeController
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*
-keep class com.projectivy.trailers.player.** { *; }
