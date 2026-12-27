package dev.ai.elements.demo.ui

import android.annotation.SuppressLint
import android.webkit.*
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import dev.ai.elements.demo.R

/** Runs only after a user action. Each new document or explicit retry has its own origin. */
@Composable
internal fun OfflinePage(data: String, capture: (android.graphics.Bitmap) -> Unit) {
    var generation by remember(data) { mutableIntStateOf(0) }
    key(data, generation) {
        OfflineSession(data, capture) { generation++ }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OfflineSession(data: String, capture: (android.graphics.Bitmap) -> Unit, retry: () -> Unit) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    val onFrame by rememberUpdatedState(capture)
    var error by remember { mutableStateOf(false) }
    var lost by remember { mutableStateOf(false) }
    if (lost) {
        Text(stringResource(dev.ai.elements.ui.R.string.ai_preview_closed))
        TextButton(onClick = retry) { Text(stringResource(dev.ai.elements.ui.R.string.ai_retry)) }
        return
    }
    if (error) Text(stringResource(R.string.art_script_error))
    AndroidView(modifier = Modifier.fillMaxSize().testTag("offline-page"), factory = { context ->
        WebView(context).apply {
            // A WRAP_CONTENT WebView lets Chromium resolve percentage heights against
            // zero even when Compose has already measured a full-screen AndroidView.
            layoutParams = android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                blockNetworkLoads = true
                domStorageEnabled = false
                setGeolocationEnabled(false)
                javaScriptEnabled = true
            }
            setDownloadListener { _, _, _, _, _ -> }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) error = true
                    return true
                }
            }
            val origin = "https://${java.util.UUID.randomUUID()}.invalid/index.html"
            val headers = mapOf(
                "Content-Security-Policy" to "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data: blob:; base-uri 'none'; form-action 'none'; frame-src 'none'",
                "Cache-Control" to "no-store",
            )
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    lost = true
                    return true
                }
                // One bounded, in-memory frame from the explicitly opened page only.
                override fun onPageCommitVisible(view: WebView, url: String) {
                    if (url != origin || window == null) return
                    view.postDelayed({
                        if (lost || !view.isAttachedToWindow || !view.hasWindowFocus() || error) return@postDelayed
                        val bounds = android.graphics.Rect()
                        if (!view.getLocalVisibleRect(bounds) || bounds.isEmpty) return@postDelayed
                        val location = IntArray(2)
                        view.getLocationInWindow(location)
                        bounds.offset(location[0], location[1])
                        val height = minOf(bounds.height(), (bounds.width() * 1.18f).toInt())
                        if (height < 1) return@postDelayed
                        val top = bounds.top + (bounds.height() - height) / 2
                        bounds.top = top
                        bounds.bottom = top + height
                        val bitmap = createBitmap(512,
                            (512 * height / bounds.width()).coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
                        try {
                            android.view.PixelCopy.request(window, bounds, bitmap, { result ->
                                if (result == android.view.PixelCopy.SUCCESS && !lost && view.isAttachedToWindow) onFrame(bitmap)
                            }, view.handler)
                        } catch (_: IllegalArgumentException) { /* Dialog closed before the copy. */ }
                    }, 850)
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    if (request.isForMainFrame && request.url.toString() == origin)
                        WebResourceResponse("text/html", "UTF-8", 200, "OK", headers, data.byteInputStream())
                    else WebResourceResponse("text/plain", "UTF-8", null)
            }
            post { if (!lost && isAttachedToWindow) loadUrl(origin) }
        }
    }, onRelease = { it.destroy() })
}
