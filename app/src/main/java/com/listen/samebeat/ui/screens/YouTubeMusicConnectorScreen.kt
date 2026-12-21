package com.listen.samebeat.ui.screens

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.listen.samebeat.data.local.SecureCookieStore
import com.listen.samebeat.ui.theme.SameBeatColors

/**
 * In-app YouTube Music Connector using Android WebView + CookieManager.
 * Merges full cookies from music.youtube.com and youtube.com, encrypts them locally
 * on-device only, and immediately closes once SAPISID + session cookies are detected.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeMusicConnectorScreen(
    onCookiesCaptured: (String) -> Boolean,
    onClose: () -> Unit
) {
    var isLoading by remember { mutableStateOf(true) }
    var completed by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SameBeatColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SameBeatColors.SurfaceCard)
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Cancel",
                    tint = SameBeatColors.PrimaryText
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Connect YouTube Music",
                    color = SameBeatColors.PrimaryText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Private on-device encrypted cookies • Never synced to Firebase",
                    color = SameBeatColors.SecondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (isLoading) {
            LinearProgressIndicator(
                color = SameBeatColors.AuroraCyan,
                trackColor = SameBeatColors.SurfaceCard,
                modifier = Modifier.fillMaxWidth()
            )
        }

        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString =
                        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"

                    val cookieManager = CookieManager.getInstance()
                    cookieManager.setAcceptCookie(true)
                    cookieManager.setAcceptThirdPartyCookies(this, true)

                    fun checkAndCaptureCookies(url: String?) {
                        if (completed) return
                        if (url.isNullOrBlank() || !url.contains("music.youtube.com")) return
                        cookieManager.flush()
                        val mergedCookies = SecureCookieStore.mergeCookieHeaders(
                            cookieManager.getCookie("https://youtube.com"),
                            cookieManager.getCookie("https://music.youtube.com")
                        )
                        if (mergedCookies.contains("SAPISID=") || mergedCookies.contains("__Secure-3PAPISID=")) {
                            if (onCookiesCaptured(mergedCookies)) {
                                completed = true
                                post { onClose() }
                            }
                        }
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean = false

                        override fun onPageFinished(view: WebView?, url: String?) {
                            isLoading = false
                            checkAndCaptureCookies(url)
                        }

                        override fun doUpdateVisitedHistory(
                            view: WebView?,
                            url: String?,
                            isReload: Boolean
                        ) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            checkAndCaptureCookies(url)
                        }
                    }

                    loadUrl("https://music.youtube.com")
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}
