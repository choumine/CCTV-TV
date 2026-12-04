# Keep JavascriptInterface methods used by WebView player controller (lite flavor)
-keepclassmembers class com.cctv.tv.player.** {
    @android.webkit.JavascriptInterface <methods>;
}
