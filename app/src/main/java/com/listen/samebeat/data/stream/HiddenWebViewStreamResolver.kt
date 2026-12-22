package com.listen.samebeat.data.stream

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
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
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class InterceptedAudioStream(
    val cleanUrl: String,
    val userAgent: String,
    val headers: Map<String, String>,
    val mimeType: String
)

/**
 * Off-screen, strictly on-device hidden WebView fallback for when InnerTube/NewPipe API clients
 * are blocked by YouTube BotGuard ("Sign in to confirm you're not a bot" / "The page needs to be reloaded").
 *
 * - Never displays any UI or video surface; runs muted off-screen.
 * - Reuses the device's existing local `music.youtube.com` WebView session cookies (never uploaded).
 * - Intercepts the real `googlevideo.com/videoplayback` audio stream URL (with valid PO-token &
 *   deciphered `n`-parameter), strips transient `range`/`rn` query params, immediately destroys
 *   the WebView, and hands the clean audio URL + exact WebView headers to ExoPlayer/Media3.
 */
class HiddenWebViewStreamResolver(
    private val appContext: Context
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    suspend fun interceptAudioStream(
        videoId: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): InterceptedAudioStream? {
        if (videoId.isBlank()) return null
        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val completed = AtomicBoolean(false)
                    var webView: WebView? = null

                    fun destroyWebViewSafely() {
                        val wv = webView ?: return
                        webView = null
                        val cleanup = Runnable {
                            runCatching {
                                wv.stopLoading()
                                wv.webViewClient = WebViewClient()
                                wv.loadUrl("about:blank")
                                wv.clearHistory()
                                wv.destroy()
                            }
                        }
                        if (Looper.myLooper() == Looper.getMainLooper()) {
                            cleanup.run()
                        } else {
                            mainHandler.post(cleanup)
                        }
                    }

                    fun finish(result: InterceptedAudioStream?) {
                        if (completed.compareAndSet(false, true)) {
                            destroyWebViewSafely()
                            if (cont.isActive) {
                                cont.resume(result)
                            }
                        }
                    }

                    cont.invokeOnCancellation {
                        completed.set(true)
                        destroyWebViewSafely()
                    }

                    try {
                        val wv = WebView(appContext)
                        webView = wv

                        @SuppressLint("SetJavaScriptEnabled")
                        wv.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            loadsImagesAutomatically = false
                            blockNetworkImage = true
                            cacheMode = WebSettings.LOAD_DEFAULT
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        }

                        runCatching {
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(wv, true)
                        }

                        val webViewUserAgent = wv.settings.userAgentString.orEmpty()
                            .ifBlank { FALLBACK_WEBVIEW_UA }

                        wv.webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val rawUrl = request?.url?.toString() ?: return null
                                if (!completed.get() && isAudioGoogleVideoUrl(rawUrl)) {
                                    val cleanUrl = cleanInterceptedGoogleVideoUrl(rawUrl)
                                    val mime = extractMimeFromGoogleVideoUrl(rawUrl)
                                    val reqHeaders = request.requestHeaders ?: emptyMap()
                                    val effectiveUa = reqHeaders.entries
                                        .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                                        ?.value
                                        ?.takeIf { it.isNotBlank() }
                                        ?: webViewUserAgent

                                    val headers = buildMap {
                                        put("Origin", "https://music.youtube.com")
                                        put("Referer", "https://music.youtube.com/")
                                        put("Accept", "*/*")
                                    }

                                    runCatching {
                                        Log.i(
                                            TAG,
                                            "[SameBeatPlayback] HiddenWebView intercepted audio stream for $videoId mime=$mime"
                                        )
                                    }
                                    finish(
                                        InterceptedAudioStream(
                                            cleanUrl = cleanUrl,
                                            userAgent = effectiveUa,
                                            headers = headers,
                                            mimeType = mime
                                        )
                                    )
                                    // Abort the WebView's own media fetch since ExoPlayer will stream it
                                    return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), null)
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (completed.get()) return
                                // Keep WebView completely muted and kick playback so YouTube requests the audio stream
                                view?.evaluateJavascript(
                                    """
                                    (function() {
                                      try {
                                        var els = document.querySelectorAll('video, audio');
                                        for (var i = 0; i < els.length; i++) {
                                          els[i].muted = true;
                                          els[i].volume = 0;
                                          var p = els[i].play();
                                          if (p && p.catch) p.catch(function(){});
                                        }
                                        var playBtn = document.querySelector('.play-pause-button, #play-pause-button, button[aria-label="Play"]');
                                        if (playBtn) playBtn.click();
                                      } catch (e) {}
                                    })();
                                    """.trimIndent(),
                                    null
                                )
                            }
                        }

                        wv.loadUrl("https://music.youtube.com/watch?v=$videoId")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        runCatching {
                            Log.w(TAG, "[SameBeatPlayback] HiddenWebView setup failed: ${e.message}")
                        }
                        finish(null)
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "SameBeatHiddenWebView"
        private const val DEFAULT_TIMEOUT_MS = 14_000L
        private const val FALLBACK_WEBVIEW_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

        private val AUDIO_ITAGS = setOf("140", "139", "141", "251", "250", "249", "599", "600")
        private val STRIP_QUERY_PARAMS = setOf("range", "rn", "rbuf", "ump", "srfvp")

        fun isAudioGoogleVideoUrl(url: String): Boolean {
            if (!url.contains("googlevideo.com/videoplayback", ignoreCase = true)) return false
            val lower = url.lowercase()
            if (lower.contains("mime=video") || lower.contains("mime=video%2f")) return false
            if (lower.contains("mime=audio") || lower.contains("mime=audio%2f")) return true
            val itag = Regex("""[?&]itag=(\d+)""").find(lower)?.groupValues?.getOrNull(1)
            return itag != null && itag in AUDIO_ITAGS
        }

        fun extractMimeFromGoogleVideoUrl(url: String): String {
            val rawMime = Regex("""[?&]mime=([^&]+)""", RegexOption.IGNORE_CASE)
                .find(url)?.groupValues?.getOrNull(1)
            val decoded = rawMime?.let {
                runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
            }
            if (!decoded.isNullOrBlank()) return decoded
            val itag = Regex("""[?&]itag=(\d+)""").find(url)?.groupValues?.getOrNull(1)
            return when (itag) {
                "140", "139", "141", "599" -> "audio/mp4"
                "251", "250", "249", "600" -> "audio/webm"
                else -> "audio/mp4"
            }
        }

        /**
         * Strips transient byte-range / WebView streaming params (`range`, `rn`, `rbuf`, `ump`, `srfvp`)
         * while preserving signature, `n`, `pot`, `expire`, `itag`, and `mime` so ExoPlayer can stream
         * the full track from byte 0 with its own chunked Range requests.
         */
        fun cleanInterceptedGoogleVideoUrl(rawUrl: String): String {
            val qIdx = rawUrl.indexOf('?')
            if (qIdx < 0) return rawUrl
            val base = rawUrl.substring(0, qIdx)
            val query = rawUrl.substring(qIdx + 1)
            val kept = query.split('&').filter { pair ->
                if (pair.isBlank()) return@filter false
                val key = pair.substringBefore('=').lowercase()
                key !in STRIP_QUERY_PARAMS
            }
            return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
        }
    }
}
