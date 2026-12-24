package com.solisreel.android

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class SniffedMedia(
    val url: String,
    val headers: Map<String, String>
)

object AndroidWebSniffer {

    private val MEDIA_PATH_REGEX = Regex(
        """(?i)(\.(m3u8|mp4|flv|mkv|webm|mpd)(\b|$)|/(hls|m3u8|liveplay|livestream)\b)"""
    )

    private val MEDIA_QUERY_REGEX = Regex(
        """(?i)((^|&)(type=m3u8|mime=video|format=m3u8|format=flv)(&|$)|video/mp4|application/vnd\.apple\.mpegurl|application/x-mpegurl)"""
    )

    private val IGNORED_PATH_REGEX = Regex(
        """(?i)\.(js|css|png|jpg|jpeg|gif|webp|svg|ico|woff2?|ttf|json|html?|shtml|php|aspx?|jsp)(\b|$)"""
    )

    private val IGNORED_HOST_OR_URL_REGEX = Regex(
        """(?i)(hm\.baidu\.com|doubleclick|google-analytics|favicon)"""
    )

    private val PARSER_WRAPPER_QUERY_REGEX = Regex(
        """(?i)(^|&)(url|v|play|src)=https?(%3a|:)"""
    )

    private val WV_UA_TOKEN_REGEX = Regex("""\s*;\s*wv\b""")

    private fun isMediaUrl(url: String): Boolean {
        if (url.isBlank()) return false
        if (IGNORED_HOST_OR_URL_REGEX.containsMatchIn(url)) return false
        val uri = runCatching { android.net.Uri.parse(url) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val path = uri.path.orEmpty()
        val query = uri.encodedQuery.orEmpty()
        // 拒绝 .php/.html 等网页路径以及 ?url=http... 类解析包装页（避免把解析页 HTML 误判为媒体流）
        if (IGNORED_PATH_REGEX.containsMatchIn(path)) return false
        if (query.isNotEmpty() && PARSER_WRAPPER_QUERY_REGEX.containsMatchIn(query)) return false
        if (MEDIA_PATH_REGEX.containsMatchIn(path)) return true
        return query.isNotEmpty() && MEDIA_QUERY_REGEX.containsMatchIn(query)
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniff(
        context: Context,
        pageUrl: String,
        initialHeaders: Map<String, String> = emptyMap(),
        timeoutMs: Long = 10_000L
    ): SniffedMedia? {
        val appContext = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())
        val destroyed = AtomicBoolean(false)
        var webView: WebView? = null

        fun destroyWebView() {
            if (!destroyed.compareAndSet(false, true)) return
            val cleanup = Runnable {
                runCatching {
                    webView?.apply {
                        stopLoading()
                        loadUrl("about:blank")
                        clearHistory()
                        removeAllViews()
                        destroy()
                    }
                }
                webView = null
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                cleanup.run()
            } else {
                mainHandler.post(cleanup)
            }
        }

        return try {
            withTimeoutOrNull(timeoutMs) {
                withContext(Dispatchers.Main.immediate) {
                    suspendCancellableCoroutine<SniffedMedia?> { cont ->
                        val resumed = AtomicBoolean(false)
                        val wv = WebView(appContext)
                        webView = wv
                        wv.layout(0, 0, 1280, 720)

                        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

                        val desktopChromeUa = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                        wv.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            val customUa = initialHeaders.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
                            userAgentString = if (!customUa.isNullOrBlank()) customUa else desktopChromeUa
                        }

                        wv.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val scheme = request?.url?.scheme?.lowercase() ?: return true
                                return scheme != "http" && scheme != "https"
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.evaluateJavascript(
                                    """
                                    (function(){
                                      try {
                                        var vids = document.querySelectorAll('video');
                                        for (var i = 0; i < vids.length; i++) {
                                          vids[i].muted = true;
                                          try { vids[i].play(); } catch(e){}
                                        }
                                        var btns = document.querySelectorAll('.vjs-big-play-button, .play-btn, [class*="play"]');
                                        for (var j = 0; j < Math.min(btns.length, 3); j++) {
                                          try { btns[j].click(); } catch(e){}
                                        }
                                      } catch(e){}
                                    })();
                                    """.trimIndent(),
                                    null
                                )
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString() ?: return null
                                if (isMediaUrl(reqUrl) && resumed.compareAndSet(false, true)) {
                                    val mergedHeaders = LinkedHashMap<String, String>()
                                    request.requestHeaders?.let { mergedHeaders.putAll(it) }
                                    if (mergedHeaders.keys.none { it.equals("Referer", ignoreCase = true) }) {
                                        mergedHeaders["Referer"] = pageUrl
                                    }
                                    val cookie = runCatching {
                                        CookieManager.getInstance().getCookie(reqUrl)
                                    }.getOrNull()
                                    if (!cookie.isNullOrBlank()) {
                                        mergedHeaders["Cookie"] = cookie
                                    }
                                    destroyWebView()
                                    if (cont.isActive) {
                                        cont.resume(SniffedMedia(reqUrl, mergedHeaders))
                                    }
                                }
                                return null
                            }
                        }

                        cont.invokeOnCancellation {
                            destroyWebView()
                        }

                        if (initialHeaders.isNotEmpty()) {
                            wv.loadUrl(pageUrl, initialHeaders)
                        } else {
                            wv.loadUrl(pageUrl)
                        }
                    }
                }
            }
        } finally {
            destroyWebView()
        }
    }
}
