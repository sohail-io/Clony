package com.clony

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.clony.ui.theme.ProxyCountryGreen
import io.nekohasekai.sagernet.database.ProxyEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONTokener
import java.util.UUID

// IP8 tests browser properties too. A disconnected profile has no browser score.
@Composable
internal fun ProxyPrivacyIndex(profile: ProxyEntity, revision: Int) {
    var open by remember(profile, revision) { mutableStateOf(false) }
    var score by remember(profile, revision) { mutableStateOf<Int?>(null) }
    Text(
        "Privacy Index : " + (score?.let { "$it%" } ?: "Check on IP8"),
        modifier = Modifier.clickable { score = null; open = true },
        style = MaterialTheme.typography.bodySmall,
        color = if (score == null) MaterialTheme.colorScheme.primary else ProxyCountryGreen
    )
    if (!open) return
    var expected by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Checking the connected proxy…") }
    LaunchedEffect(profile) {
        expected = withContext(Dispatchers.IO) {
            runCatching {
                ProxyRegionResolver.detectPublicIpv4(profile.toCloneProxyConfig(), UUID.randomUUID().toString())
            }.getOrNull()
        }
        if (expected == null) status = "Couldn’t verify the proxy IP."
    }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(score?.let { "Privacy Index : $it%" } ?: "IP8 privacy check") },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(status)
                expected?.let { ip ->
                    PrivacyBrowser(ip, { status = it }) { score = it }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } }
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PrivacyBrowser(expected: String, status: (String) -> Unit, result: (Int) -> Unit) {
    val context = LocalContext.current
    val browser = remember(expected) {
        WebView(context).apply {
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    request.isForMainFrame && (request.url.scheme != "https" || request.url.host != "ip8.com")
            }
        }
    }
    AndroidView(factory = { browser }, modifier = Modifier.fillMaxWidth().height(320.dp))
    DisposableEffect(browser) {
        onDispose { browser.stopLoading(); browser.destroy() }
    }
    LaunchedEffect(browser) {
        // Do not change the app-wide WebView proxy. Check that the active VPN actually
        // routes this browser through the selected profile before starting the test.
        browser.loadUrl("https://api4.ipify.org/")
        var verified = false
        var previous: Int? = null
        var finished = false
        repeat(45) {
            delay(1000)
            if (finished) return@LaunchedEffect
            val host = browser.url?.let { android.net.Uri.parse(it).host }
            if (browser.progress < 100 || host != (if (verified) "ip8.com" else "api4.ipify.org")) return@repeat
            browser.evaluateJavascript("document.body.innerText.slice(0, 16000)") { raw ->
                if (finished) return@evaluateJavascript
                val body = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()?.trim()
                    ?: return@evaluateJavascript
                if (!verified) {
                    if (body == expected) {
                        verified = true
                        status("Waiting for IP8’s browser checks…")
                        browser.loadUrl("https://ip8.com/#privacy-index")
                    } else if (body.matches(Regex("[0-9.]+"))) {
                        finished = true
                        status("Browser and proxy IPs differ. No score recorded.")
                    }
                } else {
                    val percent = completedIp8Score(body, expected)
                    if (percent != null && percent == previous) {
                        finished = true
                        status("IP8 score for this browser session.")
                        result(percent)
                    }
                    previous = percent
                }
            }
        }
        if (!finished) {
            finished = true
            status("IP8 did not return a verified score for this proxy.")
        }
    }
}

internal fun completedIp8Score(body: String, expected: String): Int? {
    val text = body.replace(Regex("\\s+"), " ")
    val ip = Regex("""(?i)IPv4\s*:\s*([0-9.]+)""").find(text)?.groupValues?.get(1)
    if (ip != expected) return null
    val section = text.substringAfter("Privacy & Security Overview", "")
        .substringBefore("What is IP8.com?").take(4000)
    if (section.contains("Loading", true) || section.contains("checking", true) ||
        section.contains("undefined", true) ||
        section.contains("(null)") || !section.contains("DNS", true) || !section.contains("WebRTC", true)
    ) return null
    return Regex("""(?i)(?:Score|Privacy Index)\s*:?\s*(\d{1,3})\s*%""")
        .find(section)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 0..100 }
}
