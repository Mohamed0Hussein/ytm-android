package io.github.mohamed0hussein.ytm

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Sign-in in a WebView, as ytm-rs does in its sign-in windows. Google: once the page lands
 * back on music.youtube.com, the session's cookies go to the core, which keeps them.
 * Spotify ([SPOTIFY]): once open.spotify.com has the `sp_dc` cookie, that goes to the core's
 * transfer, which reads the library with it.
 */
class LoginActivity : Activity() {
    companion object {
        /** Intent extra: sign in to Spotify (for Import from Spotify) instead of Google. */
        const val SPOTIFY = "spotify"
    }

    private val scope = MainScope()
    private var done = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val spotify = intent.getBooleanExtra(SPOTIFY, false)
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
                if (spotify) return spotifyFinished(url)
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
        // Android 15 draws apps under the status and navigation bars, and a WebView ignores
        // its own padding: pad a frame around it instead, clear of the bars plus a margin.
        val frame = FrameLayout(this).apply { addView(web, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
        val margin = (12 * resources.displayMetrics.density).toInt()
        if (Build.VERSION.SDK_INT >= 30) {
            frame.setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top + margin, bars.right, bars.bottom + margin)
                WindowInsets.CONSUMED
            }
            // Light status bar icons over Aeri's dark background.
            window.insetsController?.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        } else frame.setPadding(0, margin, 0, margin)
        setContentView(frame)
        if (spotify) return web.loadUrl("https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F")
        web.loadUrl("https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F")
    }

    private fun spotifyFinished(url: String) {
        if (done || !url.startsWith("https://open.spotify.com")) return
        val spDc = CookieManager.getInstance().getCookie("https://open.spotify.com")
            ?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("sp_dc=") }?.removePrefix("sp_dc=") ?: return
        done = true
        scope.launch {
            try {
                Core.obj("spotifySignIn", "cookie" to spDc)
                Toast.makeText(this@LoginActivity, "Signed in to Spotify", Toast.LENGTH_SHORT).show()
                setResult(RESULT_OK)
                finish()
            } catch (e: Exception) {
                done = false
                Toast.makeText(this@LoginActivity, "Spotify sign-in failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
