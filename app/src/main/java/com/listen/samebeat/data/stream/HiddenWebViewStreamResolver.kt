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
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.net.URLDecoder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

enum class GoogleVideoKind {
    AUDIO_HIGH,
    AUDIO_LOW,
    MUXED_FALLBACK,
    VIDEO_ONLY,
    OTHER
}

data class GoogleVideoDiagnosticParams(
    val itag: String,
    val mime: String,
    val clientParam: String,
    val hasSig: Boolean,
    val isSabr: Boolean = false,
    val isUmp: Boolean = false
) {
    fun toConciseSummary(): String = buildString {
        append("itag=").append(itag.ifBlank { "-" })
        append(",mime=").append(mime.ifBlank { "-" })
        append(",c=").append(clientParam.ifBlank { "-" })
        append(",hasSig=").append(hasSig)
        if (isSabr) append(",sabr=1")
        if (isUmp) append(",ump=1")
    }
}

data class InterceptedAudioStream(
    val cleanUrl: String,
    val userAgent: String,
    val headers: Map<String, String>,
    val mimeType: String,
    val diagnosticParams: String = ""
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
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        fallbackSwitchDelayMs: Long = FALLBACK_SWITCH_DELAY_MS
    ): HiddenWebViewOutcome {
        if (videoId.isBlank()) {
            return HiddenWebViewOutcome(failureReason = "Empty videoId")
        }

        val pageLoaded = AtomicBoolean(false)
        val mediaElementFound = AtomicBoolean(false)
        val totalGoogleVideoSeen = AtomicInteger(0)
        val onFallbackPage = AtomicBoolean(false)
        val sabrOnCurrentPage = AtomicInteger(0)
        val firstSabrOnCurrentPageMs = AtomicLong(0L)
        val seenGvSummaries = java.util.Collections.synchronizedList(mutableListOf<String>())
        val pendingCandidate = AtomicReference<Pair<GoogleVideoKind, InterceptedAudioStream>?>(null)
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
                    var graceRunnable: Runnable? = null
                    val fallbackUrl = "https://music.youtube.com/watch?v=$videoId"

                    fun stopScheduledTasks() {
                        kickRunnable?.let { mainHandler.removeCallbacks(it) }
                        kickRunnable = null
                        fallbackUrlRunnable?.let { mainHandler.removeCallbacks(it) }
                        fallbackUrlRunnable = null
                        graceRunnable?.let { mainHandler.removeCallbacks(it) }
                        graceRunnable = null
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

                    fun switchToFallbackPage(triggerReason: String) {
                        if (completed.get() || webView == null || pendingCandidate.get() != null) return
                        if (!onFallbackPage.compareAndSet(false, true)) return
                        fallbackUrlRunnable?.let { mainHandler.removeCallbacks(it) }
                        fallbackUrlRunnable = null
                        sabrOnCurrentPage.set(0)
                        firstSabrOnCurrentPageMs.set(0L)
                        pageLoaded.set(false)
                        mediaElementFound.set(false)
                        runCatching {
                            Log.i(
                                TAG,
                                "[SameBeatPlayback] HiddenWebView switching to music.youtube.com fallback for $videoId ($triggerReason, gv=${totalGoogleVideoSeen.get()})"
                            )
                        }
                        currentUrl.set(fallbackUrl)
                        webView?.loadUrl(fallbackUrl)
                    }

                    fun maybeActOnSabrOnly() {
                        val actionBlock = Runnable {
                            if (completed.get() || webView == null || pendingCandidate.get() != null) return@Runnable
                            val firstMs = firstSabrOnCurrentPageMs.get()
                            val elapsedMs = if (firstMs > 0L) (System.currentTimeMillis() - firstMs).coerceAtLeast(0L) else 0L
                            when (
                                evaluateSabrFallbackAction(
                                    hasPlayableCandidate = pendingCandidate.get() != null,
                                    pageLoaded = pageLoaded.get(),
                                    mediaElementFound = mediaElementFound.get(),
                                    sabrRequestsOnCurrentPage = sabrOnCurrentPage.get(),
                                    elapsedSinceFirstSabrMs = elapsedMs,
                                    alreadyOnFallbackPage = onFallbackPage.get()
                                )
                            ) {
                                SabrFallbackAction.SWITCH_TO_FALLBACK_PAGE -> {
                                    switchToFallbackPage("sabr_only x${sabrOnCurrentPage.get()} after ${elapsedMs}ms")
                                }
                                SabrFallbackAction.ABORT_SABR_ONLY -> {
                                    earlyAbortReason.set("sabr_only")
                                    runCatching {
                                        Log.w(
                                            TAG,
                                            "[SameBeatPlayback] HiddenWebView fast-aborting SABR-only fallback for $videoId (sabr=${sabrOnCurrentPage.get()}, elapsed=${elapsedMs}ms)"
                                        )
                                    }
                                    finish(null)
                                }
                                SabrFallbackAction.WAIT -> Unit
                            }
                        }
                        if (Looper.myLooper() == Looper.getMainLooper()) {
                            actionBlock.run()
                        } else {
                            mainHandler.post(actionBlock)
                        }
                    }

                    fun scheduleGraceResolve(delayMs: Long) {
                        graceRunnable?.let { mainHandler.removeCallbacks(it) }
                        val runnable = Runnable {
                            if (!completed.get()) {
                                val chosen = pendingCandidate.get()?.second
                                if (chosen != null) {
                                    runCatching {
                                        Log.i(
                                            TAG,
                                            "[SameBeatPlayback] HiddenWebView resolving grace-window candidate for $videoId mime=${chosen.mimeType} [${chosen.diagnosticParams}]"
                                        )
                                    }
                                    finish(chosen)
                                }
                            }
                        }
                        graceRunnable = runnable
                        mainHandler.postDelayed(runnable, delayMs)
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

                        fun buildStreamHeaders(effectiveUa: String): Map<String, String> {
                            val curLower = currentUrl.get().lowercase()
                            val originHost = when {
                                curLower.contains("music.youtube.com") -> "https://music.youtube.com"
                                curLower.contains("m.youtube.com") -> "https://m.youtube.com"
                                else -> "https://www.youtube.com"
                            }
                            val webViewCookies = runCatching {
                                CookieManager.getInstance().getCookie(originHost)
                            }.getOrNull()?.takeIf { it.isNotBlank() }
                            return buildMap {
                                put("User-Agent", effectiveUa)
                                put("Origin", originHost)
                                put("Referer", "$originHost/")
                                put("Accept", "*/*")
                                if (webViewCookies != null) {
                                    put("Cookie", webViewCookies)
                                }
                            }
                        }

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
                                            val directUrl = extractDirectCandidateFromJsResult(rawResult)
                                            if (directUrl != null) {
                                                val cleanUrl = cleanInterceptedGoogleVideoUrl(directUrl)
                                                val mime = extractMimeFromGoogleVideoUrl(directUrl)
                                                val summary = extractDiagnosticParams(directUrl).toConciseSummary()
                                                val candidate = InterceptedAudioStream(
                                                    cleanUrl = cleanUrl,
                                                    userAgent = webViewUserAgent,
                                                    headers = buildStreamHeaders(webViewUserAgent),
                                                    mimeType = mime,
                                                    diagnosticParams = summary
                                                )
                                                runCatching {
                                                    Log.i(
                                                        TAG,
                                                        "[SameBeatPlayback] HiddenWebView captured direct JS audio URL for $videoId [$summary]"
                                                    )
                                                }
                                                finish(candidate)
                                                return@evaluateJavascript
                                            }
                                            val status = rawResult?.trim('"').orEmpty()
                                            if (status.startsWith("KICKED:")) {
                                                val mediaCount = status.removePrefix("KICKED:").toIntOrNull() ?: 0
                                                if (mediaCount > 0) mediaElementFound.set(true)
                                                maybeActOnSabrOnly()
                                            } else if (status.startsWith("UNPLAYABLE:")) {
                                                val pending = pendingCandidate.get()?.second
                                                if (pending != null) {
                                                    finish(pending)
                                                    return@evaluateJavascript
                                                }
                                                earlyAbortReason.set(status)
                                                runCatching {
                                                    Log.w(
                                                        TAG,
                                                        "[SameBeatPlayback] HiddenWebView aborting early for $videoId ($status)"
                                                    )
                                                }
                                                finish(null)
                                            } else {
                                                maybeActOnSabrOnly()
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
                                if (!isGoogleVideoPlaybackRequest(rawUrl)) {
                                    return super.shouldInterceptRequest(view, request)
                                }
                                val gvIndex = totalGoogleVideoSeen.incrementAndGet()
                                val kind = classifyGoogleVideoUrl(rawUrl)
                                val params = extractDiagnosticParams(rawUrl)
                                val summary = params.toConciseSummary()
                                synchronized(seenGvSummaries) {
                                    if (seenGvSummaries.size < MAX_LOGGED_GV_SUMMARIES) {
                                        seenGvSummaries.add(summary)
                                    }
                                }
                                runCatching {
                                    Log.i(
                                        TAG,
                                        "[SameBeatPlayback] HiddenWebView gv#$gvIndex for $videoId kind=$kind $summary"
                                    )
                                }

                                if (params.isSabr) {
                                    firstSabrOnCurrentPageMs.compareAndSet(0L, System.currentTimeMillis())
                                    sabrOnCurrentPage.incrementAndGet()
                                    maybeActOnSabrOnly()
                                }

                                if (completed.get() || kind == GoogleVideoKind.VIDEO_ONLY || kind == GoogleVideoKind.OTHER) {
                                    return super.shouldInterceptRequest(view, request)
                                }

                                val cleanUrl = cleanInterceptedGoogleVideoUrl(rawUrl)
                                val mime = extractMimeFromGoogleVideoUrl(rawUrl)
                                val reqHeaders = request.requestHeaders ?: emptyMap()
                                val effectiveUa = reqHeaders.entries
                                    .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
                                    ?.value
                                    ?.takeIf { it.isNotBlank() }
                                    ?: webViewUserAgent

                                val headers = buildStreamHeaders(effectiveUa)
                                val candidate = InterceptedAudioStream(
                                    cleanUrl = cleanUrl,
                                    userAgent = effectiveUa,
                                    headers = headers,
                                    mimeType = mime,
                                    diagnosticParams = summary
                                )

                                when (kind) {
                                    GoogleVideoKind.AUDIO_HIGH -> {
                                        runCatching {
                                            Log.i(
                                                TAG,
                                                "[SameBeatPlayback] HiddenWebView captured immediate audio stream for $videoId [$summary]"
                                            )
                                        }
                                        finish(candidate)
                                        return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), null)
                                    }
                                    GoogleVideoKind.AUDIO_LOW -> {
                                        val prevKind = pendingCandidate.get()?.first
                                        if (shouldReplaceCandidate(prevKind, kind)) {
                                            pendingCandidate.set(kind to candidate)
                                            scheduleGraceResolve(AUDIO_GRACE_WINDOW_MS)
                                        }
                                    }
                                    GoogleVideoKind.MUXED_FALLBACK -> {
                                        val prevKind = pendingCandidate.get()?.first
                                        if (shouldReplaceCandidate(prevKind, kind)) {
                                            pendingCandidate.set(kind to candidate)
                                            scheduleGraceResolve(MUXED_GRACE_WINDOW_MS)
                                        }
                                    }
                                    else -> Unit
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

                        // Primary: lighter www.youtube.com watch page; fallback to music.youtube.com at ~6s
                        // (or faster when SABR-only requests are detected) if NO usable audio/muxed candidate arrives.
                        val primaryUrl = "https://www.youtube.com/watch?v=$videoId"
                        currentUrl.set(primaryUrl)
                        wv.loadUrl(primaryUrl)

                        val fbRunnable = Runnable {
                            switchToFallbackPage("no audio candidate yet")
                        }
                        fallbackUrlRunnable = fbRunnable
                        mainHandler.postDelayed(fbRunnable, fallbackSwitchDelayMs)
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
        } ?: pendingCandidate.get()?.second

        if (stream != null) {
            return HiddenWebViewOutcome(stream = stream)
        }

        val gvSnapshot = synchronized(seenGvSummaries) { seenGvSummaries.toList() }
        val reason = formatTimeoutDiagnostics(
            pageLoaded = pageLoaded.get(),
            totalGoogleVideoSeen = totalGoogleVideoSeen.get(),
            mediaElementFound = mediaElementFound.get(),
            currentUrl = currentUrl.get(),
            pageTitle = pageTitle.get(),
            abortReason = earlyAbortReason.get(),
            gvParams = gvSnapshot
        )
        return HiddenWebViewOutcome(stream = null, failureReason = reason)
    }

    companion object {
        private const val TAG = "SameBeatHiddenWebView"
        private const val DEFAULT_TIMEOUT_MS = 14_000L
        private const val FALLBACK_SWITCH_DELAY_MS = 6_000L
        const val BOT_BLOCKED_TIMEOUT_MS = 7_500L
        const val BOT_BLOCKED_FALLBACK_SWITCH_DELAY_MS = 3_500L
        const val SABR_FAST_DECISION_MS = 2_500L
        const val SABR_FAST_HIT_THRESHOLD = 2
        private const val AUDIO_GRACE_WINDOW_MS = 1_200L
        private const val MUXED_GRACE_WINDOW_MS = 2_000L
        private const val PLAY_KICK_INTERVAL_MS = 1_000L
        private const val MAX_PLAY_KICK_ATTEMPTS = 14
        private const val MAX_LOGGED_GV_SUMMARIES = 4
        private const val FALLBACK_WEBVIEW_UA =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

        private val AUDIO_HIGH_ITAGS = setOf("140", "141", "251", "171")
        private val AUDIO_LOW_ITAGS = setOf("250", "249", "139", "599", "600")
        private val AUDIO_ITAGS = AUDIO_HIGH_ITAGS + AUDIO_LOW_ITAGS
        private val MUXED_ITAGS = setOf("18", "22")
        private val STRIP_QUERY_PARAMS = setOf("range", "rn", "rbuf", "ump", "srfvp", "alr")
        private val PATH_PARAM_CACHE = mapOf(
            "itag" to Regex("""/itag/([^/?#]+)""", RegexOption.IGNORE_CASE),
            "mime" to Regex("""/mime/([^/?#]+)""", RegexOption.IGNORE_CASE),
            "c" to Regex("""/c/([^/?#]+)""", RegexOption.IGNORE_CASE),
            "sig" to Regex("""/sig/([^/?#]+)""", RegexOption.IGNORE_CASE),
            "signature" to Regex("""/signature/([^/?#]+)""", RegexOption.IGNORE_CASE),
            "lsig" to Regex("""/lsig/([^/?#]+)""", RegexOption.IGNORE_CASE),
            "sabr" to Regex("""/sabr/([^/?#]+)""", RegexOption.IGNORE_CASE),
            "ump" to Regex("""/ump/([^/?#]+)""", RegexOption.IGNORE_CASE)
        )

        enum class SabrFallbackAction {
            WAIT,
            SWITCH_TO_FALLBACK_PAGE,
            ABORT_SABR_ONLY
        }

        fun evaluateSabrFallbackAction(
            hasPlayableCandidate: Boolean,
            pageLoaded: Boolean,
            mediaElementFound: Boolean,
            sabrRequestsOnCurrentPage: Int,
            elapsedSinceFirstSabrMs: Long,
            alreadyOnFallbackPage: Boolean
        ): SabrFallbackAction {
            if (hasPlayableCandidate) return SabrFallbackAction.WAIT
            if (sabrRequestsOnCurrentPage <= 0) return SabrFallbackAction.WAIT
            val sabrOnlyConfirmed = sabrRequestsOnCurrentPage >= SABR_FAST_HIT_THRESHOLD ||
                (mediaElementFound && pageLoaded && elapsedSinceFirstSabrMs >= SABR_FAST_DECISION_MS) ||
                elapsedSinceFirstSabrMs >= SABR_FAST_DECISION_MS + 1_000L
            if (!sabrOnlyConfirmed) return SabrFallbackAction.WAIT
            return if (alreadyOnFallbackPage) {
                SabrFallbackAction.ABORT_SABR_ONLY
            } else {
                SabrFallbackAction.SWITCH_TO_FALLBACK_PAGE
            }
        }

        fun isBotCheckAbortStatus(rawStatus: String?): Boolean =
            rawStatus?.contains("UNPLAYABLE:bot_check", ignoreCase = true) == true

        fun extractDirectCandidateFromJsResult(rawJsResult: String?): String? {
            if (rawJsResult.isNullOrBlank() || rawJsResult == "null") return null
            val decoded = runCatching {
                val parsed = JsonParser.parseString(rawJsResult)
                if (parsed.isJsonPrimitive && parsed.asJsonPrimitive.isString) parsed.asString else rawJsResult
            }.getOrDefault(rawJsResult.trim('"'))
            if (!decoded.startsWith("DIRECT_URL:")) return null
            val candidateUrl = decoded.removePrefix("DIRECT_URL:").trim()
            if (!candidateUrl.startsWith("http://") && !candidateUrl.startsWith("https://")) return null
            if (!isPlayableGoogleVideoUrl(candidateUrl)) return null
            if (extractDiagnosticParams(candidateUrl).isSabr) return null
            return candidateUrl
        }

        private val PLAY_KICK_AND_ABORT_JS = """
            (function() {
              try {
                var bodyText = (document.body && document.body.innerText || '').toLowerCase();
                if (bodyText.indexOf("confirm you're not a bot") !== -1 ||
                    bodyText.indexOf("confirm you\u2019re not a bot") !== -1 ||
                    bodyText.indexOf("confirm that you're not a bot") !== -1 ||
                    bodyText.indexOf("confirm that you\u2019re not a bot") !== -1) {
                  return 'UNPLAYABLE:bot_check';
                }
                if (bodyText.indexOf('video unavailable') !== -1 ||
                    bodyText.indexOf('this video is private') !== -1 ||
                    bodyText.indexOf('sign in to confirm your age') !== -1) {
                  return 'UNPLAYABLE:restricted_or_unavailable';
                }
                var els = document.querySelectorAll('video, audio');
                for (var i = 0; i < els.length; i++) {
                  els[i].muted = true;
                  els[i].volume = 0;
                  try {
                    var src = els[i].currentSrc || '';
                    if (src.indexOf('https://') === 0 &&
                        src.indexOf('googlevideo.com/videoplayback') !== -1 &&
                        src.indexOf('sabr=1') === -1 &&
                        src.indexOf('/sabr/1') === -1) {
                      return 'DIRECT_URL:' + src;
                    }
                  } catch (_e) {}
                  if (els[i].paused) {
                    var p = els[i].play();
                    if (p && p.catch) p.catch(function(){});
                  }
                }
                try {
                  var pr = window.ytInitialPlayerResponse;
                  if ((!pr || !pr.streamingData)) {
                    var mp = document.getElementById('movie_player');
                    if (mp && mp.getPlayerResponse) {
                      pr = mp.getPlayerResponse();
                    }
                  }
                  var sd = pr && pr.streamingData;
                  if (sd) {
                    var isUsable = function(u) {
                      return typeof u === 'string' &&
                        u.indexOf('googlevideo.com/videoplayback') !== -1 &&
                        u.indexOf('sabr=1') === -1 &&
                        u.indexOf('/sabr/1') === -1;
                    };
                    var adaptive = sd.adaptiveFormats || [];
                    var bestWebm = null;
                    for (var a = 0; a < adaptive.length; a++) {
                      var af = adaptive[a];
                      if (!af || af.signatureCipher || af.cipher || !isUsable(af.url)) continue;
                      var am = (af.mimeType || '').toLowerCase();
                      if (am.indexOf('audio/mp4') === 0) return 'DIRECT_URL:' + af.url;
                      if (!bestWebm && am.indexOf('audio/webm') === 0) bestWebm = af.url;
                    }
                    if (bestWebm) return 'DIRECT_URL:' + bestWebm;
                    var fmts = sd.formats || [];
                    for (var f = 0; f < fmts.length; f++) {
                      var ff = fmts[f];
                      if (!ff || ff.signatureCipher || ff.cipher || !isUsable(ff.url)) continue;
                      var fm = (ff.mimeType || '').toLowerCase();
                      if (fm.indexOf('video/mp4') === 0 && (!ff.itag || String(ff.itag) === '18' || String(ff.itag) === '22')) {
                        return 'DIRECT_URL:' + ff.url;
                      }
                    }
                  }
                } catch (_e2) {}
                var selectors = [
                  '.ytp-large-play-button',
                  '.ytp-play-button',
                  '.ytm-play-button',
                  'button.player-control-play-pause-icon',
                  '.play-pause-button',
                  '#play-pause-button',
                  'button[aria-label="Play"]',
                  'button[aria-label*="Play" i]',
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
            abortReason: String? = null,
            gvParams: List<String> = emptyList()
        ): String {
            val shortHost = currentUrl
                .removePrefix("https://")
                .removePrefix("http://")
                .substringBefore("?")
                .take(40)
            val safeTitle = pageTitle.replace("\"", "'").trim().take(36)
            val prefix = if (!abortReason.isNullOrBlank()) "aborted($abortReason)" else "timeout"
            val gvDetail = if (gvParams.isNotEmpty()) {
                "gv=$totalGoogleVideoSeen[${gvParams.joinToString("; ")}]"
            } else {
                "gv=$totalGoogleVideoSeen"
            }
            return "$prefix (loaded=$pageLoaded, $gvDetail, media=$mediaElementFound, url=\"$shortHost\", title=\"$safeTitle\")"
        }

        fun isGoogleVideoPlaybackRequest(url: String): Boolean {
            return url.contains("googlevideo.com/videoplayback", ignoreCase = true)
        }

        /** Safely extracts a query or path-style parameter from a googlevideo URL without failing on stray `%`. */
        internal fun extractGoogleVideoParam(url: String, key: String): String? {
            val query = url.substringAfter('?', "").substringBefore('#')
            if (query.isNotEmpty()) {
                for (pair in query.split('&')) {
                    val eq = pair.indexOf('=')
                    if (eq > 0 && pair.substring(0, eq).equals(key, ignoreCase = true)) {
                        val raw = pair.substring(eq + 1)
                        return safeUrlDecode(raw).takeIf { it.isNotBlank() }
                    }
                }
            }
            val pathPart = url.substringBefore('?').substringBefore('#')
            val pathRegex = PATH_PARAM_CACHE[key.lowercase()]
            val match = pathRegex?.find(pathPart)?.groupValues?.getOrNull(1)
            return match?.let { safeUrlDecode(it) }?.takeIf { it.isNotBlank() }
        }

        private fun safeUrlDecode(raw: String): String {
            return runCatching { URLDecoder.decode(raw, "UTF-8") }
                .getOrElse {
                    raw.replace("%2F", "/", ignoreCase = true)
                        .replace("%3B", ";", ignoreCase = true)
                        .replace("%3D", "=", ignoreCase = true)
                }
        }

        fun extractDiagnosticParams(url: String): GoogleVideoDiagnosticParams {
            val itag = extractGoogleVideoParam(url, "itag").orEmpty()
            val mime = extractGoogleVideoParam(url, "mime").orEmpty().substringBefore(';').trim()
            val clientParam = extractGoogleVideoParam(url, "c").orEmpty()
            val hasSig = !extractGoogleVideoParam(url, "sig").isNullOrBlank() ||
                !extractGoogleVideoParam(url, "signature").isNullOrBlank() ||
                !extractGoogleVideoParam(url, "lsig").isNullOrBlank()
            val sabrVal = extractGoogleVideoParam(url, "sabr")
            val umpVal = extractGoogleVideoParam(url, "ump")
            return GoogleVideoDiagnosticParams(
                itag = itag,
                mime = mime,
                clientParam = clientParam,
                hasSig = hasSig,
                isSabr = sabrVal == "1" || sabrVal.equals("true", ignoreCase = true),
                isUmp = umpVal == "1" || umpVal.equals("true", ignoreCase = true)
            )
        }

        /**
         * Classifies a `googlevideo.com/videoplayback` URL so HiddenWebView can immediately capture
         * high-bitrate pure audio (`140`/`251`/`141`/`171`), give a short grace window for low-bitrate
         * audio (`139`/`249`/`250`) or muxed MP4 (`18`/`22` used by `m.youtube.com`), and ignore
         * video-only streams (`137`/`248`/etc.) as well as `sabr=1` streams that ExoPlayer cannot GET.
         */
        fun classifyGoogleVideoUrl(url: String): GoogleVideoKind {
            if (!isGoogleVideoPlaybackRequest(url)) return GoogleVideoKind.OTHER
            val params = extractDiagnosticParams(url)
            if (params.isSabr) return GoogleVideoKind.OTHER
            val mimeLower = params.mime.lowercase()
            val itag = params.itag

            if (mimeLower.startsWith("audio/")) {
                return if (itag in AUDIO_LOW_ITAGS) GoogleVideoKind.AUDIO_LOW else GoogleVideoKind.AUDIO_HIGH
            }
            if (itag in AUDIO_HIGH_ITAGS) return GoogleVideoKind.AUDIO_HIGH
            if (itag in AUDIO_LOW_ITAGS) return GoogleVideoKind.AUDIO_LOW
            if (itag in MUXED_ITAGS) return GoogleVideoKind.MUXED_FALLBACK
            if (mimeLower.startsWith("video/")) return GoogleVideoKind.VIDEO_ONLY
            return GoogleVideoKind.OTHER
        }

        /**
         * Returns true when [nextKind] strictly outranks [existingKind] during the capture grace window.
         */
        fun shouldReplaceCandidate(existingKind: GoogleVideoKind?, nextKind: GoogleVideoKind): Boolean {
            fun priority(kind: GoogleVideoKind?): Int = when (kind) {
                GoogleVideoKind.AUDIO_HIGH -> 3
                GoogleVideoKind.AUDIO_LOW -> 2
                GoogleVideoKind.MUXED_FALLBACK -> 1
                else -> 0
            }
            return priority(nextKind) > priority(existingKind)
        }

        /**
         * Matches pure `googlevideo.com/videoplayback` audio URLs flexibly (handles URL-encoded
         * `mime=audio%2Fmp4`, `mime=audio%2Fwebm`, path-style params, and known audio itags
         * `140`, `139`, `251`, `250`, `249`, `171`, `141`, `599`, `600`).
         */
        fun isAudioGoogleVideoUrl(url: String): Boolean {
            return when (classifyGoogleVideoUrl(url)) {
                GoogleVideoKind.AUDIO_HIGH, GoogleVideoKind.AUDIO_LOW -> true
                else -> false
            }
        }

        /** Matches both pure audio and muxed audio+video MP4 fallback streams (`itag=18`/`22`). */
        fun isPlayableGoogleVideoUrl(url: String): Boolean {
            return when (classifyGoogleVideoUrl(url)) {
                GoogleVideoKind.AUDIO_HIGH, GoogleVideoKind.AUDIO_LOW, GoogleVideoKind.MUXED_FALLBACK -> true
                else -> false
            }
        }

        fun extractMimeFromGoogleVideoUrl(url: String): String {
            val decoded = extractGoogleVideoParam(url, "mime")
            if (!decoded.isNullOrBlank()) return decoded
            return when (extractGoogleVideoParam(url, "itag")) {
                "140", "139", "141", "599" -> "audio/mp4"
                "251", "250", "249", "171", "600" -> "audio/webm"
                "18", "22" -> "video/mp4"
                else -> "audio/mp4"
            }
        }

        /**
         * Strips transient byte-range / WebView streaming params (`range`, `rn`, `rbuf`, `ump`, `srfvp`, `alr`)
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
