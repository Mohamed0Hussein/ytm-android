package io.github.mohamed0hussein.ytm

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Google sign-in in a WebView, as ytm-rs does in its sign-in window: once the page lands
 * back on music.youtube.com, the session's cookies go to the core, which keeps them.
 */
class LoginActivity : Activity() {
    private val scope = MainScope()
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies(null)
        val web = WebView(this)
        cookies.setAcceptThirdPartyCookies(web, true)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        // Keep WebView's own user agent. A desktop Chrome agent here contradicts what the
        // WebView still reports (Sec-CH-UA-Platform "Android", the "Android WebView" brand,
        // navigator.userAgentData), and Google refuses that mismatch with "This browser or
        // app may not be secure".
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest) = false
            override fun onPageFinished(view: WebView, url: String) {
                if (done || !url.startsWith("https://music.youtube.com")) return
                val c = cookies.getCookie("https://music.youtube.com") ?: return
                if (!c.contains("SAPISID")) return
                done = true
                cookies.flush()
                scope.launch {
                    try {
                        val acc = Core.obj("signIn", "cookie" to c)
                        Toast.makeText(this@LoginActivity, "Signed in as ${acc.optString("name")}", Toast.LENGTH_SHORT).show()
                        setResult(RESULT_OK)
                        finish()
                    } catch (e: Exception) {
                        done = false
                        Toast.makeText(this@LoginActivity, "Sign-in failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        setContentView(web)
        web.loadUrl("https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F")
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
