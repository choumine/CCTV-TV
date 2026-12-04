package com.cctv.tv.player

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.cctv.tv.data.YangshipinChannelParser
import com.cctv.tv.model.ChannelCategory
import com.cctv.tv.model.QualityOption
import com.cctv.tv.model.TvChannel
import org.json.JSONObject

enum class PlaybackState {
    IDLE,
    LOADING,
    BUFFERING,
    PLAYING,
    VIP_REQUIRED,
    ERROR,
}

class LivePlayerWebViewController(
    private val webView: WebView,
    private val fullscreenContainer: FrameLayout,
    initialPreferredQualityFn: String,
    initialPreferredQualityLabel: String,
    private val onChannelsExtracted: (channels: List<TvChannel>) -> Unit,
    private val onNowPlayingUpdated: (pid: String, programTitle: String) -> Unit,
    private val onQualityStateChanged: (
        activeFn: String,
        activeLabel: String,
        options: List<QualityOption>,
    ) -> Unit,
    private val onStateChanged: (state: PlaybackState, detail: String?) -> Unit,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentUrl: String = YangshipinChannelParser.DEFAULT_CCTV13_URL
    private var loadGeneration: Int = 0
    private var pageReady: Boolean = false
    private var hasReportedPlayingForGen: Boolean = false
    private var lastExtractedSignature: String? = null
    private var preferredQualityFn: String = initialPreferredQualityFn
    private var preferredQualityLabel: String = initialPreferredQualityLabel
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    /**
     * Never blindly unmask the raw Yangshipin webpage on slow TV networks.
     * If video still hasn't started after timeout, show our opaque native retry/channel screen.
     */
    private val loadTimeoutRunnable = Runnable {
        onStateChanged(PlaybackState.ERROR, "直播加载超时，请重试或切换其他频道")
    }

    init {
        configureWebView()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.setBackgroundColor(Color.BLACK)
        webView.isFocusable = false
        webView.isFocusableInTouchMode = false
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false
        webView.overScrollMode = View.OVER_SCROLL_NEVER
        // Avoid extra full-screen FBO copy on low-end Android TV GPUs (Activity is already hardwareAccelerated)
        webView.setLayerType(View.LAYER_TYPE_NONE, null)

        val settings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(false)
        settings.builtInZoomControls = false
        settings.displayZoomControls = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.userAgentString = YangshipinChannelParser.DESKTOP_USER_AGENT

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.addJavascriptInterface(PlayerJsBridge(), JS_BRIDGE_NAME)

        webView.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(Color.BLACK)
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenContainer.removeAllViews()
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                fullscreenContainer.visibility = View.VISIBLE
            }

            override fun onHideCustomView() {
                customView?.let { fullscreenContainer.removeView(it) }
                customView = null
                fullscreenContainer.visibility = View.GONE
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val uri = request?.url ?: return true
                return shouldBlockNavigation(uri)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                val uri = url?.let(Uri::parse) ?: return true
                return shouldBlockNavigation(uri)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                pageReady = false
                onStateChanged(PlaybackState.LOADING, null)
                injectFullscreenAndBridgeScript()
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                super.onPageCommitVisible(view, url)
                injectFullscreenAndBridgeScript()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageReady = true
                injectFullscreenAndBridgeScript()
                mainHandler.postDelayed({ injectFullscreenAndBridgeScript() }, 800L)
                mainHandler.postDelayed({ injectFullscreenAndBridgeScript() }, 2000L)
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    mainHandler.removeCallbacks(loadTimeoutRunnable)
                    val desc = error?.description?.toString()
                    onStateChanged(PlaybackState.ERROR, desc)
                }
            }
        }
    }

    private fun shouldBlockNavigation(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme != "http" && scheme != "https") {
            return true
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host != "www.yangshipin.cn") return true
        return false
    }

    fun loadTvHomeAutoCctv13() {
        loadFullPage(YangshipinChannelParser.DEFAULT_CCTV13_URL)
    }

    fun switchToChannel(channel: TvChannel) {
        currentUrl = channel.liveUrl
        loadGeneration++
        hasReportedPlayingForGen = false
        val gen = loadGeneration
        mainHandler.removeCallbacks(loadTimeoutRunnable)
        onStateChanged(PlaybackState.LOADING, null)

        if (!pageReady) {
            loadFullPage(channel.liveUrl, incrementGeneration = false)
            return
        }

        val categoryKey = if (channel.category == ChannelCategory.WEISHI) "WEISHI" else "CCTV"
        val pidJson = JSONObject.quote(channel.pid)
        val streamIdJson = JSONObject.quote(channel.streamId.orEmpty())
        val switchJs = """
            (function() {
                window.__yspGen = $gen;
                window.__yspSwitchAt = Date.now();
                window.__yspExpectedPid = $pidJson;
                window.__yspExpectedStreamId = $streamIdJson;
                var curVideo = document.querySelector('video');
                window.__yspPrevSrc = curVideo ? (curVideo.currentSrc || curVideo.src || '') : '';
                window.__yspReportedGen = -1;
                window.__yspAutoRetries = 0;
                window.__yspLastRetryAt = 0;
                window.__yspQualitySwitchedKey = '';
                window.__yspPendingQualityFn = '';

                var switched = false;
                try {
                    var vm = window.__yspFindTvVm ? window.__yspFindTvVm() : null;
                    if (vm && Array.isArray(vm.tabA) && Array.isArray(vm.tabB)) {
                        var list = ('$categoryKey' === 'WEISHI') ? vm.tabB : vm.tabA;
                        var target = null;
                        if ($pidJson) {
                            for (var i = 0; i < list.length; i++) {
                                if (String(list[i].pid) === $pidJson) { target = list[i]; break; }
                            }
                        }
                        if (!target && ${channel.categoryIndex} >= 0 && ${channel.categoryIndex} < list.length) {
                            target = list[${channel.categoryIndex}];
                        }
                        if (target && typeof vm.changeTV === 'function') {
                            vm.selectIndex = ('$categoryKey' === 'WEISHI') ? 1 : 0;
                            if (vm.tvIndex && String(vm.tvIndex.pid) === String(target.pid)) {
                                if (typeof vm.init === 'function') vm.init();
                            } else {
                                vm.changeTV(target);
                            }
                            switched = true;
                        }
                    }
                } catch (e) {}

                if (!switched) {
                    try {
                        var tabs = document.querySelectorAll('.tv-main-con-r-tab > .tv-main-con-r-tab-img');
                        var tabIdx = ('$categoryKey' === 'WEISHI') ? 1 : 0;
                        if (tabs && tabs[tabIdx]) tabs[tabIdx].click();
                        var sel = ('$categoryKey' === 'WEISHI')
                            ? '.tv-main-con-r-list-left-imgb'
                            : '.tv-main-con-r-list-left-imga';
                        var items = document.querySelectorAll(sel);
                        if (items && items[${channel.categoryIndex}]) {
                            items[${channel.categoryIndex}].click();
                            switched = true;
                        }
                    } catch (e2) {}
                }

                return switched ? 'IN_PAGE' : 'RELOAD';
            })();
        """.trimIndent()

        webView.evaluateJavascript(switchJs) { rawResult ->
            val result = rawResult?.trim('"')
            if (result != "IN_PAGE") {
                loadFullPage(channel.liveUrl, incrementGeneration = false)
            } else {
                mainHandler.postDelayed(loadTimeoutRunnable, LOAD_TIMEOUT_MS)
            }
        }
    }

    fun selectQuality(option: QualityOption) {
        preferredQualityFn = option.fn
        preferredQualityLabel = option.label
        val fnJson = JSONObject.quote(option.fn)
        val labelJson = JSONObject.quote(option.label)

        val js = """
            (function() {
                window.__yspPreferredFn = $fnJson;
                window.__yspPreferredLabel = $labelJson;
                window.__yspLastQualityStateKey = '';
                try {
                    var vm = window.__yspFindTvVm ? window.__yspFindTvVm() : null;
                    var player = vm && vm.${'$'}refs ? vm.${'$'}refs.player : null;
                    if (!player) return 'NO_PLAYER';
                    var controlBar = player.myPoster && player.myPoster.${'$'}refs
                        ? player.myPoster.${'$'}refs.controlBar
                        : null;
                    var qList = (controlBar && Array.isArray(controlBar.qualityList) && controlBar.qualityList.length > 0)
                        ? controlBar.qualityList
                        : (player.videoInfo && Array.isArray(player.videoInfo.definition) ? player.videoInfo.definition : []);
                    var target = null;
                    for (var i = 0; i < qList.length; i++) {
                        if (String(qList[i].fn) === $fnJson) { target = qList[i]; break; }
                    }
                    if (!target) return 'NOT_FOUND';
                    var curPid = String((vm.tvIndex && vm.tvIndex.pid) || '');
                    window.__yspQualitySwitchedKey = curPid + ':' + target.fn;
                    window.__yspPendingQualityFn = String(target.fn);
                    window.__yspPendingQualityAt = Date.now();
                    if (controlBar && typeof controlBar.setQuality === 'function') {
                        controlBar.setQuality(target);
                        return 'SWITCHED';
                    }
                    if (typeof player.onChangeQuality === 'function') {
                        player.onChangeQuality(target);
                        return 'SWITCHED';
                    }
                } catch (e) {}
                return 'FAILED';
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    fun reload() {
        loadFullPage(currentUrl)
    }

    private fun loadFullPage(url: String, incrementGeneration: Boolean = true) {
        if (incrementGeneration) loadGeneration++
        hasReportedPlayingForGen = false
        currentUrl = url
        pageReady = false
        mainHandler.removeCallbacks(loadTimeoutRunnable)
        onStateChanged(PlaybackState.LOADING, null)
        webView.stopLoading()
        webView.loadUrl(url)
        mainHandler.postDelayed(loadTimeoutRunnable, INITIAL_LOAD_TIMEOUT_MS)
    }

    fun onResume() {
        webView.onResume()
        webView.resumeTimers()
        if (pageReady) {
            injectFullscreenAndBridgeScript()
        }
    }

    fun onPause() {
        webView.onPause()
    }

    fun destroy() {
        mainHandler.removeCallbacksAndMessages(null)
        customViewCallback?.onCustomViewHidden()
        webView.removeJavascriptInterface(JS_BRIDGE_NAME)
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.destroy()
    }

    private fun injectFullscreenAndBridgeScript() {
        val generation = loadGeneration
        webView.evaluateJavascript(
            buildYangshipinInjectJs(
                generation = generation,
                preferredFn = preferredQualityFn,
                preferredLabel = preferredQualityLabel,
            ),
            null,
        )
    }

    private inner class PlayerJsBridge {
        @JavascriptInterface
        fun onChannelsJson(signature: String, json: String) {
            if (signature == lastExtractedSignature) return
            val parsed = YangshipinChannelParser.parseExtractedChannelsJson(json)
            if (parsed.isEmpty()) return
            lastExtractedSignature = signature
            mainHandler.post {
                if (!hasReportedPlayingForGen) {
                    mainHandler.removeCallbacks(loadTimeoutRunnable)
                    mainHandler.postDelayed(loadTimeoutRunnable, LOAD_TIMEOUT_MS)
                }
                onChannelsExtracted(parsed)
            }
        }

        @JavascriptInterface
        fun onNowPlaying(pid: String, programTitle: String) {
            if (pid.isBlank() || programTitle.isBlank()) return
            mainHandler.post {
                onNowPlayingUpdated(pid, programTitle)
            }
        }

        @JavascriptInterface
        fun onQualityState(activeFn: String, activeLabel: String, optionsJson: String) {
            val options = YangshipinChannelParser.parseQualityListJson(optionsJson)
            if (options.isEmpty() && activeLabel.isBlank()) return
            mainHandler.post {
                onQualityStateChanged(activeFn, activeLabel, options)
            }
        }

        @JavascriptInterface
        fun onPlayerState(generation: Int, state: String, detail: String?) {
            mainHandler.post {
                if (generation != loadGeneration) return@post
                when (state) {
                    "PLAYING" -> {
                        hasReportedPlayingForGen = true
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        onStateChanged(PlaybackState.PLAYING, detail)
                    }
                    "BUFFERING" -> {
                        onStateChanged(PlaybackState.BUFFERING, detail)
                    }
                    "VIP_REQUIRED" -> {
                        hasReportedPlayingForGen = true
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        onStateChanged(PlaybackState.VIP_REQUIRED, detail)
                    }
                    "ERROR" -> {
                        hasReportedPlayingForGen = true
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        onStateChanged(PlaybackState.ERROR, detail)
                    }
                }
            }
        }
    }

    companion object {
        private const val JS_BRIDGE_NAME = "AndroidTvBridge"
        private const val INITIAL_LOAD_TIMEOUT_MS = 45000L
        private const val LOAD_TIMEOUT_MS = 28000L

        private fun buildYangshipinInjectJs(
            generation: Int,
            preferredFn: String,
            preferredLabel: String,
        ): String {
            val prefFnJson = JSONObject.quote(preferredFn)
            val prefLabelJson = JSONObject.quote(preferredLabel)
            return """
                (function() {
                    window.__yspGen = $generation;
                    if (typeof window.__yspSwitchAt === 'undefined') window.__yspSwitchAt = 0;
                    if (typeof window.__yspPrevSrc === 'undefined') window.__yspPrevSrc = '';
                    if (typeof window.__yspExpectedStreamId === 'undefined') window.__yspExpectedStreamId = '';
                    if (typeof window.__yspReportedGen === 'undefined') window.__yspReportedGen = -1;
                    if (typeof window.__yspAutoRetries === 'undefined') window.__yspAutoRetries = 0;
                    if (typeof window.__yspLastRetryAt === 'undefined') window.__yspLastRetryAt = 0;
                    if (typeof window.__yspPreferredFn === 'undefined') window.__yspPreferredFn = $prefFnJson;
                    if (typeof window.__yspPreferredLabel === 'undefined') window.__yspPreferredLabel = $prefLabelJson;
                    if (typeof window.__yspQualitySwitchedKey === 'undefined') window.__yspQualitySwitchedKey = '';
                    if (typeof window.__yspPendingQualityFn === 'undefined') window.__yspPendingQualityFn = '';
                    if (typeof window.__yspPendingQualityAt === 'undefined') window.__yspPendingQualityAt = 0;
                    if (typeof window.__yspLastQualityStateKey === 'undefined') window.__yspLastQualityStateKey = '';

                    var STYLE_ID = 'ysp-tv-fullscreen-style';
                    if (!document.getElementById(STYLE_ID)) {
                        var style = document.createElement('style');
                        style.id = STYLE_ID;
                        style.textContent = [
                            'html, body, #app, .tv-home, .tv-home-list, .tv, .tv-main, .tv-main-con, .tv-main-con-l {',
                            '  margin: 0 !important; padding: 0 !important;',
                            '  width: 100vw !important; height: 100vh !important;',
                            '  max-width: none !important; max-height: none !important;',
                            '  overflow: hidden !important; background: #000 !important;',
                            '}',
                            'body > *:not(#app), .own-toast,',
                            'header, .header, .top-nav, .nav, .ysp-header, .header-box, .pc-header,',
                            '.tv-main-con-r, .tv-zhan, .footer, footer, .el-message, .ant-message,',
                            '.tv-home-list > div:not(:first-child),',
                            '.y-full, .y-full-control, .y-full-bg, .video-status-tip,',
                            '.volume-muted-tip-container, .loading.black-bg,',
                            '.vjs-control-bar, .vjs-big-play-button, .vjs-loading-spinner, .vjs-text-track-display {',
                            '  display: none !important; opacity: 0 !important; visibility: hidden !important; pointer-events: none !important;',
                            '}',
                            '.loading1.black-bg {',
                            '  opacity: 0 !important; visibility: hidden !important; pointer-events: none !important;',
                            '}',
                            '.tv-main-con-l-vid {',
                            '  position: fixed !important; top: 0 !important; left: 0 !important;',
                            '  right: 0 !important; bottom: 0 !important;',
                            '  width: 100vw !important; height: 100vh !important;',
                            '  z-index: 2147483640 !important; background: #000 !important;',
                            '  margin: 0 !important; padding: 0 !important;',
                            '}',
                            '.tv-main-con-l-vid .c-container, .tv-main-con-l-vid .video-con {',
                            '  position: fixed !important; top: 0 !important; left: 0 !important;',
                            '  width: 100vw !important; height: 100vh !important;',
                            '  background: #000 !important; margin: 0 !important; padding: 0 !important;',
                            '}',
                            '.tv-main-con-l-vid video, video[id^="myvideo"] {',
                            '  position: fixed !important; top: 0 !important; left: 0 !important;',
                            '  width: 100vw !important; height: 100vh !important;',
                            '  max-width: none !important; max-height: none !important;',
                            '  object-fit: contain !important; background: #000 !important;',
                            '  z-index: 2147483641 !important;',
                            '}'
                        ].join('\n');
                        (document.head || document.documentElement).appendChild(style);
                    }

                    window.__yspFindTvVm = function() {
                        var roots = [document.querySelector('.tv'), document.querySelector('.tv-main-con-r')];
                        for (var r = 0; r < roots.length; r++) {
                            var node = roots[r];
                            while (node) {
                                var vm = node.__vue__;
                                if (vm && Array.isArray(vm.tabA) && Array.isArray(vm.tabB)) {
                                    return vm;
                                }
                                node = node.parentElement;
                            }
                        }
                        return null;
                    };

                    function notifyState(state, detail) {
                        try {
                            if (window.$JS_BRIDGE_NAME && window.$JS_BRIDGE_NAME.onPlayerState) {
                                window.$JS_BRIDGE_NAME.onPlayerState(window.__yspGen, state, detail || '');
                            }
                        } catch (e) {}
                    }

                    function pushChannelsIfReady() {
                        try {
                            if (!window.$JS_BRIDGE_NAME || !window.$JS_BRIDGE_NAME.onChannelsJson) return;
                            var vm = window.__yspFindTvVm();
                            var cctv = [];
                            var weishi = [];

                            if (vm && ((vm.tabA && vm.tabA.length) || (vm.tabB && vm.tabB.length))) {
                                var mapVmItem = function(item, idx) {
                                    return {
                                        pid: String(item.pid || ''),
                                        name: String(item.channelName || ''),
                                        logo: String(item.tvLogo || ''),
                                        streamId: String(item.streamId || ''),
                                        isVip: !!item.isVip,
                                        isLimitedFree: !!item.isLimitedFree,
                                        domIndex: idx
                                    };
                                };
                                cctv = (vm.tabA || []).map(mapVmItem);
                                weishi = (vm.tabB || []).map(mapVmItem);
                            } else {
                                var parseDomList = function(sel) {
                                    var nodes = document.querySelectorAll(sel);
                                    var out = [];
                                    for (var i = 0; i < nodes.length; i++) {
                                        var el = nodes[i];
                                        var tagEl = el.querySelector('.tv-main-con-r-list-left-tag');
                                        var tagText = tagEl ? (tagEl.textContent || '') : '';
                                        var fullText = (el.textContent || '').trim();
                                        if (!fullText) continue;
                                        out.push({
                                            pid: '',
                                            name: fullText,
                                            logo: '',
                                            streamId: '',
                                            isVip: tagText.indexOf('VIP') >= 0,
                                            isLimitedFree: tagText.indexOf('限免') >= 0,
                                            domIndex: i
                                        });
                                    }
                                    return out;
                                };
                                cctv = parseDomList('.tv-main-con-r-list-left-imga');
                                weishi = parseDomList('.tv-main-con-r-list-left-imgb');
                            }

                            if (cctv.length === 0 && weishi.length === 0) return;
                            var sig = cctv.length + ':' + weishi.length + ':'
                                + (cctv[0] ? (cctv[0].pid || cctv[0].name) : '') + ':'
                                + (weishi[0] ? (weishi[0].pid || weishi[0].name) : '');
                            if (window.__yspLastChanSig === sig) return;
                            window.__yspLastChanSig = sig;
                            window.$JS_BRIDGE_NAME.onChannelsJson(sig, JSON.stringify({ cctv: cctv, weishi: weishi }));
                        } catch (e) {}
                    }

                    function pushNowPlaying() {
                        try {
                            if (!window.$JS_BRIDGE_NAME || !window.$JS_BRIDGE_NAME.onNowPlaying) return;
                            var vm = window.__yspFindTvVm();
                            if (!vm || !vm.tvIndex) return;
                            var pid = String(vm.tvIndex.pid || '');
                            if (!pid) return;
                            var title = String(vm.nowPlayItem || '').trim();
                            var startTime = '';
                            if (Array.isArray(vm.jiemudanInfo)) {
                                for (var i = 0; i < vm.jiemudanInfo.length; i++) {
                                    if (String(vm.jiemudanInfo[i].sta) === '2') {
                                        startTime = String(vm.jiemudanInfo[i].startTime || '').trim();
                                        if (!title && vm.jiemudanInfo[i].name) {
                                            title = String(vm.jiemudanInfo[i].name).trim();
                                        }
                                        break;
                                    }
                                }
                            }
                            if (!title) {
                                var domTitle = document.querySelector('.tv-zhan-title');
                                if (domTitle) title = (domTitle.textContent || '').trim();
                            }
                            if (!title || title === String(vm.tvIndex.channelName || '').trim()) return;
                            var formatted = startTime ? (startTime + '  ' + title) : title;
                            var key = pid + '|' + formatted;
                            if (window.__yspLastEpgKey === key) return;
                            window.__yspLastEpgKey = key;
                            window.$JS_BRIDGE_NAME.onNowPlaying(pid, formatted);
                        } catch (e) {}
                    }

                    function checkVipOverlay() {
                        try {
                            var vipEl = document.querySelector('.loading1.black-bg');
                            if (vipEl && vipEl.style.display !== 'none') {
                                var txt = (vipEl.textContent || '').trim();
                                if (txt.indexOf('VIP') >= 0 || txt.indexOf('会员') >= 0 || txt.indexOf('版权') >= 0) {
                                    if (window.__yspReportedGen !== window.__yspGen) {
                                        window.__yspReportedGen = window.__yspGen;
                                        notifyState('VIP_REQUIRED', txt.indexOf('版权') >= 0 ? '该时段暂无网络直播版权' : '该频道为央视频 VIP 会员专享频道');
                                    }
                                    return true;
                                }
                            }
                        } catch (e) {}
                        return false;
                    }

                    function checkPlayerRetryError() {
                        try {
                            var root = document.querySelector('.tv-main-con-l-vid');
                            if (!root) return false;
                            var rootText = root.textContent || '';
                            if (rootText.indexOf('点击重试') < 0 && rootText.indexOf('请求数据错误') < 0) {
                                return false;
                            }
                            var now = Date.now();
                            if (now - (window.__yspLastRetryAt || 0) < 2000) return true;
                            window.__yspLastRetryAt = now;
                            window.__yspAutoRetries = (window.__yspAutoRetries || 0) + 1;

                            if (window.__yspAutoRetries <= 3) {
                                var nodes = root.querySelectorAll('div, button, span, a');
                                for (var i = 0; i < nodes.length; i++) {
                                    var el = nodes[i];
                                    if (el.children.length === 0 && (el.textContent || '').trim() === '点击重试') {
                                        try { el.click(); } catch (e) {}
                                        break;
                                    }
                                }
                                try {
                                    var vm = window.__yspFindTvVm ? window.__yspFindTvVm() : null;
                                    if (vm && typeof vm.init === 'function') vm.init();
                                } catch (e2) {}
                            } else if (window.__yspReportedGen !== window.__yspGen) {
                                window.__yspReportedGen = window.__yspGen;
                                notifyState('ERROR', '央视频直播数据请求失败，请按确认键重新加载或切换其他频道');
                            }
                            return true;
                        } catch (e) {}
                        return false;
                    }

                    function findTargetQualityItem(list) {
                        if (!Array.isArray(list) || list.length === 0) return null;
                        // 1. Exact fn saved by user choice
                        if (window.__yspPreferredFn) {
                            for (var a = 0; a < list.length; a++) {
                                if (String(list[a].fn) === window.__yspPreferredFn) return list[a];
                            }
                        }
                        // 2. Match saved label (e.g. "超清 720P", "蓝光 1080P", "高清 540P")
                        if (window.__yspPreferredLabel) {
                            var wantUpper = String(window.__yspPreferredLabel).trim().toUpperCase();
                            for (var b = 0; b < list.length; b++) {
                                var full = (String(list[b].cname || '') + ' ' + String(list[b].name || '')).trim().toUpperCase();
                                if (full === wantUpper) return list[b];
                            }
                        }
                        // 3. Default preference: 高清 540P -> 540 -> 标清/480 -> 高清
                        for (var i = 0; i < list.length; i++) {
                            var cn = String(list[i].cname || '').trim();
                            var nm = String(list[i].name || '').trim().toUpperCase();
                            if (cn.indexOf('高清') >= 0 && nm.indexOf('540') >= 0) return list[i];
                        }
                        for (var j = 0; j < list.length; j++) {
                            var combined = (String(list[j].cname || '') + ' ' + String(list[j].name || '')).toUpperCase();
                            if (combined.indexOf('540') >= 0) return list[j];
                        }
                        for (var k = 0; k < list.length; k++) {
                            var combined3 = (String(list[k].cname || '') + ' ' + String(list[k].name || '')).toUpperCase();
                            if (combined3.indexOf('标清') >= 0 || combined3.indexOf('480') >= 0) return list[k];
                        }
                        for (var n = 0; n < list.length; n++) {
                            if (String(list[n].cname || '').indexOf('高清') >= 0) return list[n];
                        }
                        return null;
                    }

                    function enforcePreferredQuality() {
                        try {
                            var vm = window.__yspFindTvVm ? window.__yspFindTvVm() : null;
                            var player = vm && vm.${'$'}refs ? vm.${'$'}refs.player : null;
                            if (!player) return false;

                            // Wrap getLiveUrlsByVid so subsequent channel switches request preferred quality directly
                            if (!player.__yspQualityPatched && typeof player.getLiveUrlsByVid === 'function') {
                                player.__yspQualityPatched = true;
                                var origGetLiveUrls = player.getLiveUrlsByVid;
                                player.getLiveUrlsByVid = function(pid, vid, defn, adjust) {
                                    var chosenDefn = defn;
                                    var chosenAdjust = adjust;
                                    if ((!chosenDefn || chosenDefn === 'fhd') && window.__yspPreferredFn) {
                                        chosenDefn = window.__yspPreferredFn;
                                        if (typeof chosenAdjust === 'undefined') chosenAdjust = 1;
                                    }
                                    return origGetLiveUrls.call(this, pid, vid, chosenDefn, chosenAdjust);
                                };
                            }

                            var controlBar = player.myPoster && player.myPoster.${'$'}refs
                                ? player.myPoster.${'$'}refs.controlBar
                                : null;
                            var qList = (controlBar && Array.isArray(controlBar.qualityList) && controlBar.qualityList.length > 0)
                                ? controlBar.qualityList
                                : (player.videoInfo && Array.isArray(player.videoInfo.definition) ? player.videoInfo.definition : null);
                            if (!qList || qList.length === 0) return false;

                            var activeFn = String((controlBar && controlBar.qualityNum) || player.currDef || '');
                            var target = findTargetQualityItem(qList);
                            if (target && target.fn) {
                                if (!window.__yspPreferredFn) {
                                    window.__yspPreferredFn = String(target.fn);
                                }
                                var curPid = String((vm.tvIndex && vm.tvIndex.pid) || '');
                                var switchKey = curPid + ':' + target.fn;

                                if (activeFn && activeFn !== String(target.fn) && window.__yspQualitySwitchedKey !== switchKey) {
                                    window.__yspQualitySwitchedKey = switchKey;
                                    window.__yspPendingQualityFn = String(target.fn);
                                    window.__yspPendingQualityAt = Date.now();
                                    if (controlBar && typeof controlBar.setQuality === 'function') {
                                        controlBar.setQuality(target);
                                    } else if (typeof player.onChangeQuality === 'function') {
                                        player.onChangeQuality(target);
                                    }
                                    return true;
                                }
                            }

                            if (window.__yspPendingQualityFn && activeFn === window.__yspPendingQualityFn) {
                                window.__yspPendingQualityFn = '';
                            }

                            // Push full quality list & active item to Android Menu popup
                            var serialized = [];
                            var activeLabel = '';
                            for (var m = 0; m < qList.length; m++) {
                                var fnStr = String(qList[m].fn || '').trim();
                                var lbl = (String(qList[m].cname || '') + ' ' + String(qList[m].name || '')).trim();
                                if (!fnStr || !lbl) continue;
                                serialized.push({ fn: fnStr, label: lbl });
                                if (fnStr === activeFn) activeLabel = lbl;
                            }
                            if (serialized.length > 0 && window.$JS_BRIDGE_NAME && window.$JS_BRIDGE_NAME.onQualityState) {
                                var stateKey = activeFn + '|' + activeLabel + '|' + serialized.map(function(x){ return x.fn + ':' + x.label; }).join(',');
                                if (window.__yspLastQualityStateKey !== stateKey) {
                                    window.__yspLastQualityStateKey = stateKey;
                                    window.$JS_BRIDGE_NAME.onQualityState(activeFn, activeLabel, JSON.stringify(serialized));
                                }
                            }
                        } catch (e) {}
                        return false;
                    }

                    function enforceVideoFullscreen() {
                        pushChannelsIfReady();
                        pushNowPlaying();
                        var justSwitchedQuality = enforcePreferredQuality();
                        if (checkVipOverlay()) return;
                        if (checkPlayerRetryError()) return;

                        var video = document.querySelector('.tv-main-con-l-vid video')
                            || document.querySelector('video[id^="myvideo"]')
                            || document.querySelector('video');
                        if (!video) return;

                        video.controls = false;
                        video.setAttribute('playsinline', 'true');
                        video.setAttribute('webkit-playsinline', 'true');

                        // Hold loading screen briefly if initial quality switch to preferred quality is still in flight
                        var waitingQuality = justSwitchedQuality || (
                            window.__yspPendingQualityFn && (Date.now() - (window.__yspPendingQualityAt || 0) < 5500)
                        );
                        if (waitingQuality) return;

                        var curSrc = video.currentSrc || video.src || '';
                        var elapsed = Date.now() - (window.__yspSwitchAt || 0);
                        var matchesNewChannel = (window.__yspSwitchAt === 0)
                            || (window.__yspExpectedStreamId && video.id === ('myvideo' + window.__yspExpectedStreamId))
                            || (curSrc && curSrc !== window.__yspPrevSrc && elapsed >= 450)
                            || (elapsed >= 2400);

                        if (!video.__yspTvBound) {
                            video.__yspTvBound = true;
                            video.addEventListener('playing', function() {
                                if (video.muted) {
                                    try { video.muted = false; video.volume = 1.0; } catch (e) {}
                                }
                            });
                            video.addEventListener('waiting', function() {
                                notifyState('BUFFERING', 'waiting');
                            });
                        }

                        if (matchesNewChannel && !video.paused && video.readyState >= 2 && video.videoWidth > 0) {
                            if (video.muted) {
                                try { video.muted = false; video.volume = 1.0; } catch (e) {}
                            }
                            if (window.__yspReportedGen !== window.__yspGen) {
                                window.__yspReportedGen = window.__yspGen;
                                notifyState('PLAYING', video.videoWidth + 'x' + video.videoHeight);
                            }
                        } else if (matchesNewChannel && video.paused && video.readyState >= 2) {
                            try {
                                video.muted = false;
                                video.volume = 1.0;
                                var p = video.play();
                                if (p && p.catch) {
                                    p.catch(function() {
                                        video.muted = true;
                                        video.play().then(function() {
                                            setTimeout(function() {
                                                try { video.muted = false; video.volume = 1.0; } catch (e) {}
                                            }, 400);
                                        }).catch(function() {});
                                    });
                                }
                            } catch (e) {}
                        }
                    }

                    enforceVideoFullscreen();

                    if (!window.__yspTvWatcherStarted) {
                        window.__yspTvWatcherStarted = true;
                        window.__yspTvTimer = setInterval(enforceVideoFullscreen, 900);
                    }
                })();
            """.trimIndent()
        }
    }
}
