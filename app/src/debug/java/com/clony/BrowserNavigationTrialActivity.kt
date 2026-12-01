package com.clony

import android.app.Activity
import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsServiceConnection

/** Device-only comparison of Android's public browser APIs. Launch from adb in a debug build. */
class BrowserNavigationTrialActivity : Activity() {
    private var webView: WebView? = null
    private var connection: CustomTabsServiceConnection? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = if (intent.getBooleanExtra("search", false)) {
            Uri.parse("https://www.google.com/search?q=IANA+example+domains")
        } else {
            Uri.parse("https://example.com/")
        }
        when (intent.getStringExtra("mode")) {
            "custom-tabs" -> {
                if (savedInstanceState != null) finish() else openCustomTab(url)
            }
            "webview" -> {
                val view = WebView(this)
                webView = view
                view.webViewClient = WebViewClient()
                view.settings.javaScriptEnabled = true
                view.settings.domStorageEnabled = true
                setContentView(view)
                if (savedInstanceState == null || view.restoreState(savedInstanceState) == null) {
                    view.loadUrl(url.toString())
                }
            }
            else -> finish()
        }
    }

    private fun openCustomTab(url: Uri) {
        val callback = object : CustomTabsServiceConnection() {
            override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
                if (isFinishing || isDestroyed) return
                val tab = CustomTabsIntent.Builder(client.newSession(null)).setShowTitle(true).build()
                tab.intent.setPackage(name.packageName)
                tab.launchUrl(this@BrowserNavigationTrialActivity, url)
                finish()
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        if (CustomTabsClient.bindCustomTabsService(this, "com.android.chrome", callback)) {
            connection = callback
        } else {
            setContentView(TextView(this).apply { text = "Chrome Custom Tabs service unavailable" })
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView?.saveState(outState)
    }

    override fun onDestroy() {
        connection?.let { unbindService(it) }
        webView?.let { view ->
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroy()
        }
        super.onDestroy()
    }
}
