# Keep JavascriptInterface methods used by CCTV fullscreen WebView controller
-keepclassmembers class com.cctv.tv.player.LivePlayerWebViewController$PlayerJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
