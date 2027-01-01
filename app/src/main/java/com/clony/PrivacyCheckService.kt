package com.clony

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.os.*
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONTokener
import top.niunaijun.blackbox.core.network.CloneProxyConfig
import kotlin.coroutines.resume

/** Bound only while a profile is being tested. WebView proxy settings stay in this process. */
class PrivacyCheckService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val requests = Messenger(Handler(Looper.getMainLooper()) { message ->
        val data = message.data
        val reply = message.replyTo ?: return@Handler true
        val config = CloneProxyConfig(data.getInt("type"), data.getString("host").orEmpty(),
            data.getInt("port"), data.getString("user").orEmpty(), data.getString("password").orEmpty())
        job?.cancel()
        job = scope.launch {
            val score = try {
                withTimeoutOrNull(48000) { exclusive.withLock { checkProfile(config) } }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            runCatching { reply.send(Message.obtain().apply { arg1 = score ?: -1 }) }
        }
        true
    })

    override fun onBind(intent: Intent) = requests.binder
    override fun onUnbind(intent: Intent): Boolean {
        job?.cancel()
        return false
    }
    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun checkProfile(config: CloneProxyConfig): Int? {
        if (config.type !in 1..2 || config.port !in 1..65535) return null
        if (!initialized) {
            if (Build.VERSION.SDK_INT >= 28) WebView.setDataDirectorySuffix("privacy_check")
            initialized = true
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return null
        val browser = WebView(this)
        val controller = ProxyController.getInstance()
        try {
            browser.settings.apply {
                allowFileAccess = false
                allowContentAccess = false
                javaScriptEnabled = true
                domStorageEnabled = true
                cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
            }
            browser.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame && (request.url.scheme != "https" || request.url.host != "ip8.com")
            }
            return withContext(Dispatchers.IO) {
                PrivacyTunnel(config).use { tunnel ->
                    withContext(Dispatchers.Main) {
                        val proxy = ProxyConfig.Builder()
                            .addProxyRule("http://127.0.0.1:" + tunnel.port)
                            .removeImplicitRules().build()
                        val applied = CompletableDeferred<Unit>()
                        controller.setProxyOverride(proxy, { it.run() }) { applied.complete(Unit) }
                        applied.await()
                        browser.loadUrl("https://api4.ipify.org/")
                        val expected = withTimeoutOrNull(15000) {
                            var ip: String? = null
                            while (ip == null) {
                                delay(400)
                                ip = browser.pageText("api4.ipify.org")?.takeIf {
                                    it.matches(Regex("""(?:\d{1,3}\.){3}\d{1,3}"""))
                                }
                            }
                            ip
                        } ?: return@withContext null
                        browser.loadUrl("https://ip8.com/#privacy-index")
                        var previous: Int? = null
                        repeat(32) {
                            delay(1000)
                            val score = browser.pageText("ip8.com")?.let { completedIp8Score(it, expected) }
                            if (score != null && score == previous) return@withContext score
                            previous = score
                        }
                        null
                    }
                }
            }
        } finally {
            browser.stopLoading()
            browser.destroy()
            controller.clearProxyOverride({ it.run() }) {}
        }
    }

    private suspend fun WebView.pageText(host: String): String? {
        if (url?.let { android.net.Uri.parse(it).host } != host) return null
        return suspendCancellableCoroutine { cont ->
            evaluateJavascript("document.body && document.body.innerText.slice(0,16000)") { raw ->
                if (cont.isActive) cont.resume(runCatching {
                    (JSONTokener(raw).nextValue() as? String)?.trim()
                }.getOrNull())
            }
        }
    }

    private companion object {
        var initialized = false
        val exclusive = Mutex()
    }
}
