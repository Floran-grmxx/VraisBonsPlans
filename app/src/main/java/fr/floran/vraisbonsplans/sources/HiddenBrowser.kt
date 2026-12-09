package fr.floran.vraisbonsplans.sources

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.URI
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Invisible WebView for the sites whose anti-bot rejects plain HTTP clients (idealo, Ledenicheur):
 * a real browser engine passes. The page is loaded, then [script] runs inside it and must call
 * `Bridge.onResult(string)` exactly once.
 *
 * The Bridge object is visible to every frame of the page, so a call is only accepted with a
 * per-load secret token (added to the script here, never seen by iframes or other pages), and the
 * script only runs once the main page is back on the requested site (no foreign redirect).
 */
object HiddenBrowser {

    private const val TAG = "HiddenBrowser"
    private const val PAGE_SETTLE_DELAY_MILLIS = 3_000L

    private val mainHandler = Handler(Looper.getMainLooper())

    suspend fun runOnPage(context: Context, url: String, script: String, timeoutMillis: Long): String =
        withContext(Dispatchers.Main) {
            withTimeout(timeoutMillis) { loadAndRun(context.applicationContext, url, script) }
        }

    /** Forgets the cookies and storage the sites left (anti-bot tokens included), as a fresh install would. */
    suspend fun clearSiteData() = withContext(Dispatchers.Main) {
        WebStorage.getInstance().deleteAllData()
        suspendCancellableCoroutine { continuation ->
            CookieManager.getInstance().removeAllCookies { continuation.resume(Unit) }
        }
        CookieManager.getInstance().flush()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun loadAndRun(context: Context, url: String, script: String): String =
        suspendCancellableCoroutine { continuation ->
            val webView = WebView(context)
            // Anti-bots reload the page once or twice; only the script of the latest load may run.
            var loadGeneration = 0
            val token = UUID.randomUUID().toString()
            val expectedSite = siteOf(url)
            val tokenScript = script.replace("Bridge.onResult(", "Bridge.onResult('$token', ")

            fun destroyLater() = mainHandler.post { webView.destroy() }

            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.addJavascriptInterface(object {
                @JavascriptInterface
                fun onResult(receivedToken: String, result: String) {
                    if (receivedToken != token || !continuation.isActive) return
                    continuation.resume(result)
                    destroyLater()
                }
            }, "Bridge")

            webView.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        Log.w(TAG, "console error on $url: ${message.message()} @${message.lineNumber()}")
                    }
                    return true
                }
            }

            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, finishedUrl: String) {
                    val generation = ++loadGeneration
                    if (siteOf(finishedUrl) != expectedSite) {
                        Log.w(TAG, "skipping script on foreign page $finishedUrl (expected $expectedSite)")
                        return
                    }
                    // View.postDelayed would never run: an off-screen WebView is never attached to a window.
                    mainHandler.postDelayed({
                        // Checked again on run: a navigation to another site may have started meanwhile.
                        val isStillOnSite = siteOf(view.url.orEmpty()) == expectedSite
                        if (generation == loadGeneration && isStillOnSite && continuation.isActive) {
                            view.evaluateJavascript(tokenScript, null)
                        }
                    }, PAGE_SETTLE_DELAY_MILLIS)
                }
            }

            continuation.invokeOnCancellation { destroyLater() }
            try {
                webView.loadUrl(url)
            } catch (error: Exception) {
                continuation.resumeWithException(error)
                destroyLater()
            }
        }

    /** Last two labels of the host ("www.idealo.fr" → "idealo.fr"); null when the URL has no host. */
    private fun siteOf(url: String): String? =
        runCatching { URI(url).host }.getOrNull()?.lowercase()?.split('.')?.takeLast(2)?.joinToString(".")
}
