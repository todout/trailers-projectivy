package com.projectivy.trailers.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewAssetLoader

class YouTubeController(
    private val onReadyCallback: () -> Unit,
    private val onStateCallback: (Int) -> Unit,
    private val onErrorCallback: (Int) -> Unit
) {
    companion object {
        const val STATE_UNSTARTED = -1
        const val STATE_ENDED = 0
        const val STATE_PLAYING = 1
        const val STATE_PAUSED = 2
        const val STATE_BUFFERING = 3
        const val STATE_CUED = 5
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var currentVideoId: String? = null
    private var hasActiveVideo: Boolean = false

    @SuppressLint("SetJavaScriptEnabled")
    fun createWebView(context: Context): WebView {
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
            .build()

        val wv = WebView(context).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = false
            isFocusableInTouchMode = false
            setLayerType(View.LAYER_TYPE_HARDWARE, null)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_DEFAULT
            }

            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    return assetLoader.shouldInterceptRequest(request.url)
                }
            }
            webChromeClient = WebChromeClient()

            addJavascriptInterface(object {
                @JavascriptInterface
                fun onReady() {
                    mainHandler.post { onReadyCallback() }
                }

                @JavascriptInterface
                fun onStateChanged(state: Int) {
                    mainHandler.post { onStateCallback(state) }
                }

                @JavascriptInterface
                fun onError(code: Int) {
                    mainHandler.post { onErrorCallback(code) }
                }
            }, "NativePlayer")

            loadUrl("https://appassets.androidplatform.net/assets/yt_embed.html")
        }
        webView = wv
        return wv
    }

    fun loadVideo(videoId: String) {
        if (videoId.isBlank()) return
        currentVideoId = videoId
        hasActiveVideo = true
        val safeId = videoId.replace("'", "")
        eval("loadVideo('$safeId')")
    }

    fun play() {
        if (hasActiveVideo) eval("playVideo()")
    }

    fun pause() {
        if (hasActiveVideo) eval("pauseVideo()")
    }

    fun stopIfActive() {
        if (!hasActiveVideo) return
        hasActiveVideo = false
        currentVideoId = null
        eval("stopVideo()")
    }

    fun seekBy(seconds: Int) {
        if (hasActiveVideo) eval("seekBy($seconds)")
    }

    fun getLoadedVideoId(): String? = currentVideoId

    fun destroy() {
        webView?.let {
            it.stopLoading()
            it.destroy()
        }
        webView = null
        hasActiveVideo = false
        currentVideoId = null
    }

    private fun eval(js: String) {
        mainHandler.post {
            webView?.evaluateJavascript(js, null)
        }
    }
}
