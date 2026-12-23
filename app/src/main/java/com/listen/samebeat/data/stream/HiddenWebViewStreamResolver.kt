package com.listen.samebeat.data.stream

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

data class InterceptedAudioStream(
    val cleanUrl: String,
    val userAgent: String,
    val headers: Map<String, String>,
    val mimeType: String
)

data class HiddenWebViewOutcome(
    val stream: InterceptedAudioStream? = null,
    val failureReason: String? = null
)

/**
 * Off-screen, strictly on-device hidden WebView fallback for when InnerTube/NewPipe API clients
 * are blocked by YouTube BotGuard ("Sign in to confirm you're not a bot" / "The page needs to be reloaded")
 * or return undecipherable formats.
 *
 * - Attaches a 1x1 px, `alpha = 0f`, non-clickable/non-focusable WebView to the active Activity's
 *   decorView while resolving so Android never throttles JS timers or media initialization, then
 *   removes and destroys it immediately on success, timeout, or cancellation.
 * - Loads `https://www.youtube.com/watch?v=<videoId>` (lighter than music.youtube.com SPA) with the
 *   user's local cookies, and automatically falls back to `https://music.youtube.com/watch?v=<videoId>`
 *   if no `googlevideo.com` request fires within ~8s.
 * - Tracks `pageLoaded`, `totalGoogleVideoSeen`, `mediaElementFound`, `currentUrl`, and `pageTitle`
 *   so any timeout surfaces the exact blocker in Playback Diagnostics.
 */
class HiddenWebViewStreamResolver(
    private val appContext: Context
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var hostActivityRef: WeakReference<Activity>? = null

    fun attachActivity(activity: Activity) {
        hostActivityRef = WeakReference(activity)
    }

    fun detachActivity(activity: Activity) {
        if (hostActivityRef?.get() === activity) {
            hostActivityRef = null
        }
    }

    suspend fun interceptAudioStream(
        videoId: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): InterceptedAudioStream? = interceptAudioStreamWithDiagnostics(videoId, timeoutMs).stream

    suspend fun interceptAudioStreamWithDiagnostics(
        videoId: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): HiddenWebViewOutcome {
        if (videoId.isBlank()) {
            return HiddenWebViewOutcome(failureReason = "Empty videoId")
        }

        val pageLoaded = AtomicBoolean(false)
        val mediaElementFound = AtomicBoolean(false)
        val totalGoogleVideoSeen = AtomicInteger(0)
        val currentUrl = AtomicReference("https://www.youtube.com/watch?v=$videoId")
        val pageTitle = AtomicReference("")
        val earlyAbortReason = AtomicReference<String?>(null)

        val stream = withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<InterceptedAudioStream?> { cont ->
                    val completed = AtomicBoolean(false)
                    var webView: WebView? = null
                    var attachedParent: ViewGroup? = null
                    var kickRunnable: Runnable? = null
                    var fallbackUrlRunnable: Runnable? = null

                    fun stopScheduledTasks() {
                        kickRunnable?.let { mainHandler.removeCallbacks(it) }
                        kickRunnable = null
                        fallbackUrlRunnable?.let { mainHandler.removeCallbacks(it) }
                        fallbackUrlRunnable = null
                    }

                    fun destroyWebViewSafely() {
                        stopScheduledTasks()
                        val wv = webView ?: return
                        val parent = attachedParent
                        webView = null
                        attachedParent = null
                        val cleanup = Runnable {
                            runCatching {
                                wv.onPause()
                                wv.stopLoading()
                                wv.webViewClient = WebViewClient()
                                wv.loadUrl("about:blank")
                                wv.clearHistory()
                                (wv.parent as? ViewGroup)?.removeView(wv)
                                parent?.removeView(wv)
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
                        val hostActivity = hostActivityRef?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
                        val wv = WebView(hostActivity ?: appContext)
                        webView = wv

                        // Attach as 1x1 px transparent non-interactive view to Activity decorView
                        // so Android Chromium never throttles JS timers or media loading.
                        val decorGroup = hostActivity?.window?.decorView as? ViewGroup
                        if (decorGroup != null) {
                            wv.alpha = 0f
                            wv.isClickable = false
                            wv.isFocusable = false
                            wv.isFocusableInTouchMode = false
                            val lp = FrameLayout.LayoutParams(1, 1)
                            decorGroup.addView(wv, lp)
                            attachedParent = decorGroup
                        } else {
                            wv.layout(0, 0, 720, 1280)
                        }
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
                            kickRunnable?.let { mainHandler.removeCallbacks(it) }
                            var attempts = 0
                            val runnable = object : Runnable {
                                override fun run() {
                                    if (completed.get() || webView == null || attempts >= MAX_PLAY_KICK_ATTEMPTS) {
                                        return
                                    }
                                    attempts += 1
                                    runCatching {
                                        targetView.title?.takeIf { it.isNotBlank() }?.let { pageTitle.set(it) }
                                        targetView.url?.takeIf { it.isNotBlank() }?.let { currentUrl.set(it) }
                                        targetView.evaluateJavascript(PLAY_KICK_AND_ABORT_JS) { rawResult ->
                                            if (completed.get()) return@evaluateJavascript
                                            val status = rawResult?.trim('"').orEmpty()
                                            if (status.startsWith("KICKED:")) {
                                                val mediaCount = status.removePrefix("KICKED:").toIntOrNull() ?: 0
                                                if (mediaCount > 0) mediaElementFound.set(true)
                                            } else if (status.startsWith("UNPLAYABLE:")) {
                                                earlyAbortReason.set(status)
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
                                if (rawUrl.contains("googlevideo.com/videoplayback", ignoreCase = true)) {
                                    totalGoogleVideoSeen.incrementAndGet()
                                }
                                if (!completed.get() && isAudioGoogleVideoUrl(rawUrl)) {
                                    val cleanUrl = cleanInterceptedGoogleVideoUrl(rawUrl)
                                    val mime = extractMimeFromGoogleVideoUrl(rawUrl)
                                    val reqHeaders = request.requestHeaders ?: emptyMap()
                                    val effectiveUa = reqHeaders.entries
                                        .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                                        ?.value
                                        ?.takeIf { it.isNotBlank() }
                                        ?: webViewUserAgent

                                    val originHost = if (currentUrl.get().contains("music.youtube.com", ignoreCase = true)) {
                                        "https://music.youtube.com"
                                    } else {
                                        "https://www.youtube.com"
                                    }
                                    val headers = buildMap {
                                        put("User-Agent", effectiveUa)
                                        put("Origin", originHost)
                                        put("Referer", "$originHost/")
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
                                pageLoaded.set(true)
                                url?.takeIf { it.isNotBlank() }?.let { currentUrl.set(it) }
                                view.title?.takeIf { it.isNotBlank() }?.let { pageTitle.set(it) }
                                schedulePlayKickLoop(view)
                            }
                        }

                        // Primary: lighter www.youtube.com watch page; fallback to music.youtube.com at ~8s if no googlevideo request fired
                        val primaryUrl = "https://www.youtube.com/watch?v=$videoId"
                        val fallbackUrl = "https://music.youtube.com/watch?v=$videoId"
                        currentUrl.set(primaryUrl)
                        wv.loadUrl(primaryUrl)

                        val fbRunnable = Runnable {
                            if (!completed.get() && webView != null && totalGoogleVideoSeen.get() == 0) {
                                runCatching {
                                    Log.i(
                                        TAG,
                                        "[SameBeatPlayback] HiddenWebView switching to music.youtube.com fallback for $videoId"
                                    )
                                }
                                currentUrl.set(fallbackUrl)
                                webView?.loadUrl(fallbackUrl)
                            }
                        }
                        fallbackUrlRunnable = fbRunnable
                        mainHandler.postDelayed(fbRunnable, FALLBACK_SWITCH_DELAY_MS)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        earlyAbortReason.set(e.localizedMessage ?: e.javaClass.simpleName)
                        runCatching {
                            Log.w(TAG, "[SameBeatPlayback] HiddenWebView setup failed: ${e.message}")
                        }
                        finish(null)
                    }
                }
            }
        }

        if (stream != null) {
            return HiddenWebViewOutcome(stream = stream)
        }

        val reason = formatTimeoutDiagnostics(
            pageLoaded = pageLoaded.get(),
            totalGoogleVideoSeen = totalGoogleVideoSeen.get(),
            mediaElementFound = mediaElementFound.get(),
            currentUrl = currentUrl.get(),
            pageTitle = pageTitle.get(),
            abortReason = earlyAbortReason.get()
        )
        return HiddenWebViewOutcome(stream = null, failureReason = reason)
    }

    companion object {
        private const val TAG = "SameBeatHiddenWebView"
        private const val DEFAULT_TIMEOUT_MS = 18_000L
        private const val FALLBACK_SWITCH_DELAY_MS = 8_000L
        private const val PLAY_KICK_INTERVAL_MS = 1_000L
        private const val MAX_PLAY_KICK_ATTEMPTS = 14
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
                  '.ytp-large-play-button',
                  '.ytp-play-button',
                  '.play-pause-button',
                  '#play-pause-button',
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

        fun formatTimeoutDiagnostics(
            pageLoaded: Boolean,
            totalGoogleVideoSeen: Int,
            mediaElementFound: Boolean,
            currentUrl: String,
            pageTitle: String,
            abortReason: String? = null
        ): String {
            val shortHost = currentUrl
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore("?")
                .take(40)
            val safeTitle = pageTitle.replace("\"", "'").trim().take(36)
            val prefix = if (!abortReason.isNullOrBlank()) "aborted($abortReason)" else "timeout"
            return "$prefix (loaded=$pageLoaded, gv=$totalGoogleVideoSeen, media=$mediaElementFound, url=\"$shortHost\", title=\"$safeTitle\")"
        }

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
