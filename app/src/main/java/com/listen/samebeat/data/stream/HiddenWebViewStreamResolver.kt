package com.listen.samebeat.data.stream

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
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
 * are blocked by YouTube BotGuard ("Sign in to confirm you're not a bot" / "The page needs to be reloaded")
 * or return only `signatureCipher`-protected formats.
 *
 * - Never displays any UI or video surface; runs muted off-screen.
 * - Reuses the device's existing local `music.youtube.com` WebView session cookies (never uploaded).
 * - Periodically triggers a lightweight muted play helper after `onPageFinished` so the SPA player
 *   immediately requests the real `googlevideo.com/videoplayback` audio stream.
 * - Intercepts the audio URL (matching decoded `mime=audio/mp4`, `mime=audio/webm`, and audio itags 140/139/251/250/249/171),
 *   strips transient `range`/`rn` params, immediately destroys the WebView, and returns the clean URL
 *   + exact WebView User-Agent and Origin/Referer headers to ExoPlayer/Media3.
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
                    var kickRunnable: Runnable? = null

                    fun stopPlayKicks() {
                        kickRunnable?.let { mainHandler.removeCallbacks(it) }
                        kickRunnable = null
                    }

                    fun destroyWebViewSafely() {
                        stopPlayKicks()
                        val wv = webView ?: return
                        webView = null
                        val cleanup = Runnable {
                            runCatching {
                                wv.onPause()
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

                        // Give off-screen WebView real layout bounds & active renderer state
                        // so Polymer/SPA timers and media elements initialize without throttling.
                        wv.layout(0, 0, 720, 1280)
                        wv.onResume()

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

                        fun schedulePlayKickLoop(targetView: WebView) {
                            stopPlayKicks()
                            var attempts = 0
                            val runnable = object : Runnable {
                                override fun run() {
                                    if (completed.get() || webView == null || attempts >= MAX_PLAY_KICK_ATTEMPTS) {
                                        return
                                    }
                                    attempts += 1
                                    runCatching {
                                        targetView.evaluateJavascript(PLAY_KICK_AND_ABORT_JS) { rawResult ->
                                            if (completed.get()) return@evaluateJavascript
                                            val status = rawResult?.trim('"').orEmpty()
                                            if (status.startsWith("UNPLAYABLE:")) {
                                                runCatching {
                                                    Log.w(
                                                        TAG,
                                                        "[SameBeatPlayback] HiddenWebView aborting early for $videoId ($status)"
                                                    )
                                                }
                                                finish(null)
                                            }
                                        }
                                    }
                                    if (!completed.get() && attempts < MAX_PLAY_KICK_ATTEMPTS) {
                                        mainHandler.postDelayed(this, PLAY_KICK_INTERVAL_MS)
                                    }
                                }
                            }
                            kickRunnable = runnable
                            mainHandler.post(runnable)
                        }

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
                                        put("User-Agent", effectiveUa)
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
                                if (completed.get() || view == null) return
                                schedulePlayKickLoop(view)
                            }
                        }

                        wv.loadUrl("https://music.youtube.com/watch?v=$videoId")
                    } catch (e: CancellationException) {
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
        private const val DEFAULT_TIMEOUT_MS = 18_000L
        private const val PLAY_KICK_INTERVAL_MS = 1_000L
        private const val MAX_PLAY_KICK_ATTEMPTS = 12
        private const val FALLBACK_WEBVIEW_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

        private val AUDIO_ITAGS = setOf("140", "139", "141", "251", "250", "249", "171", "599", "600")
        private val STRIP_QUERY_PARAMS = setOf("range", "rn", "rbuf", "ump", "srfvp")
        private val ITAG_REGEX = Regex("""[?&]itag=(\d+)""", RegexOption.IGNORE_CASE)
        private val MIME_REGEX = Regex("""[?&]mime=([^&]+)""", RegexOption.IGNORE_CASE)

        private val PLAY_KICK_AND_ABORT_JS = """
            (function() {
              try {
                var bodyText = (document.body && document.body.innerText || '').toLowerCase();
                if (bodyText.indexOf('video unavailable') !== -1 ||
                    bodyText.indexOf('this video is private') !== -1 ||
                    bodyText.indexOf('sign in to confirm your age') !== -1) {
                  return 'UNPLAYABLE:restricted_or_unavailable';
                }
                var els = document.querySelectorAll('video, audio');
                for (var i = 0; i < els.length; i++) {
                  els[i].muted = true;
                  els[i].volume = 0;
                  if (els[i].paused) {
                    var p = els[i].play();
                    if (p && p.catch) p.catch(function(){});
                  }
                }
                var selectors = [
                  '.play-pause-button',
                  '#play-pause-button',
                  '.ytp-play-button',
                  '.ytp-large-play-button',
                  'button[aria-label="Play"]',
                  'tp-yt-paper-icon-button[title="Play"]'
                ];
                for (var s = 0; s < selectors.length; s++) {
                  var btn = document.querySelector(selectors[s]);
                  if (btn) {
                    var label = ((btn.getAttribute('aria-label') || btn.getAttribute('title') || '')).toLowerCase();
                    if (label.indexOf('pause') === -1) {
                      btn.click();
                      break;
                    }
                  }
                }
                return 'KICKED:' + els.length;
              } catch (e) {
                return 'ERR';
              }
            })();
        """.trimIndent()

        /**
         * Matches `googlevideo.com/videoplayback` audio URLs flexibly by decoding URL-encoded
         * query parameters first (handling `mime=audio%2Fmp4`, `mime=audio%2Fwebm`, etc.) and
         * also matching known YouTube audio itags (`140`, `139`, `251`, `250`, `249`, `171`, etc.).
         */
        fun isAudioGoogleVideoUrl(url: String): Boolean {
            if (!url.contains("googlevideo.com/videoplayback", ignoreCase = true)) return false
            val decodedLower = runCatching { URLDecoder.decode(url, "UTF-8") }
                .getOrDefault(url)
                .lowercase()
            if (decodedLower.contains("mime=video/")) return false
            if (decodedLower.contains("mime=audio/")) return true
            val itag = ITAG_REGEX.find(decodedLower)?.groupValues?.getOrNull(1)
            return itag != null && itag in AUDIO_ITAGS
        }

        fun extractMimeFromGoogleVideoUrl(url: String): String {
            val rawMime = MIME_REGEX.find(url)?.groupValues?.getOrNull(1)
            val decoded = rawMime?.let {
                runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
            }
            if (!decoded.isNullOrBlank()) return decoded
            val itag = ITAG_REGEX.find(url)?.groupValues?.getOrNull(1)
            return when (itag) {
                "140", "139", "141", "599" -> "audio/mp4"
                "251", "250", "249", "171", "600" -> "audio/webm"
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
