package com.clony

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import kotlinx.coroutines.*
import top.niunaijun.blackbox.core.network.CloneProxyConfig

// Chromium cannot authenticate to a SOCKS5 server. Relay only test destinations
// over the selected profile, leaving TLS termination and verification to WebView.
internal class PrivacyTunnel(private val config: CloneProxyConfig) : Closeable {
    private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val port = listener.localPort
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val permits = Semaphore(16)

    init {
        scope.launch {
            try {
                while (isActive) {
                    val client = listener.accept()
                    if (!permits.tryAcquire()) {
                        client.close()
                        continue
                    }
                    sockets.add(client)
                    launch {
                        try {
                            if (isActive) relay(client)
                        } catch (_: IOException) {
                            // Tunnel failures must not fall back to a direct connection.
                        } catch (_: SecurityException) {
                        }
                    }.invokeOnCompletion {
                        runCatching { client.close() }
                        sockets.remove(client)
                        permits.release()
                    }
                }
            } catch (_: IOException) {
                // Closing the listener interrupts accept().
            }
        }
    }

    private suspend fun relay(client: Socket) {
        client.soTimeout = 8000
        val input = client.getInputStream().buffered()
        val header = StringBuilder()
        while (!header.endsWith("\r\n\r\n")) {
            val ch = input.read()
            if (ch < 0 || header.length >= 8192) return
            header.append(ch.toChar())
        }
        val host = privacyDestination(header.toString().substringBefore("\r\n")) ?: return
        val upstream = Socket(Proxy.NO_PROXY)
        sockets.add(upstream)
        try {
            if (!scope.isActive) return
            upstream.connect(InetSocketAddress(config.host, config.port), 6000)
            upstream.soTimeout = 10000
            ProxyRegionResolver.connectPrivacyTunnel(upstream, config, host)
            client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
            client.soTimeout = 30000
            upstream.soTimeout = 30000
            coroutineScope {
                launch(Dispatchers.IO) {
                    try { input.copyTo(upstream.getOutputStream()) }
                    finally { runCatching { upstream.shutdownOutput() } }
                }
                try { upstream.getInputStream().copyTo(client.getOutputStream()) }
                finally { runCatching { client.close() } }
            }
        } finally {
            runCatching { upstream.close() }
            sockets.remove(upstream)
        }
    }

    override fun close() {
        scope.cancel()
        runCatching { listener.close() }
        sockets.forEach { runCatching { it.close() } }
    }
}

internal fun privacyDestination(request: String): String? {
    val host = Regex("""CONNECT ([a-zA-Z0-9.-]+):443 HTTP/1\.[01]""")
        .matchEntire(request)?.groupValues?.get(1)?.lowercase() ?: return null
    if (host.length > 253 || host.split('.').any { it.length !in 1..63 }) return null
    return host.takeIf {
        it == "api4.ipify.org" || it == "ip8.com" || it.endsWith(".ip8.com") ||
            it == "dnsleaktest.org" || it.endsWith(".dnsleaktest.org")
    }
}
