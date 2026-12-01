package com.clony

import top.niunaijun.blackbox.core.NativeCore
import top.niunaijun.blackbox.core.network.CloneProxyConfig
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

internal fun proxyProbeFailureMessage(type: Int, result: Int): String {
    val stage = result / 1000
    val code = result % 1000
    if (stage !in 1..4 || code == 0) {
        return if (type == 1) {
            "SOCKS5 proxy test failed (code $result). Check address and credentials."
        } else {
            "HTTP CONNECT test failed (code $result). Check address and credentials."
        }
    }
    return when (stage) {
        1 -> "Could not connect to the proxy (code $code). Check its address, port, and availability."
        2 -> if (type == 1) {
            if (code == 13) {
                "SOCKS5 handshake was rejected (EACCES 13). Confirm this endpoint is SOCKS5, not HTTP CONNECT, " +
                    "and check the proxy authentication method and credentials."
            } else {
                "SOCKS5 TCP tunnel failed (code $code). Check credentials and CONNECT support."
            }
        } else if (code == 71) {
            "This endpoint did not reply as an HTTP proxy. Check the proxy type; a SOCKS5 endpoint must use SOCKS5 mode."
        } else if (code == 407) {
            "HTTP proxy returned 407. It requires or rejected authentication; check the credentials. " +
                "This app sends Basic proxy authentication."
        } else if (code in 100..599) {
            "HTTP CONNECT returned HTTP $code. A 2xx response is required; check credentials and proxy destination rules."
        } else {
            "HTTP CONNECT failed (code $code). Check credentials and CONNECT support."
        }
        3 -> "SOCKS5 TCP tunnel worked, but the UDP control connection failed (code $code)."
        else -> if (code == 110) {
            "SOCKS5 TCP tunnel worked, but UDP ASSOCIATE timed out (code $code). " +
                "This proxy may not support UDP/QUIC relay."
        } else {
            "SOCKS5 TCP tunnel worked, but UDP ASSOCIATE was refused (code $code). " +
                "This proxy may not support UDP/QUIC relay."
        }
    }
}

/** Checks the same TCP proxy route the cloned-app runtime installs. */
internal fun probeCloneProxy(config: CloneProxyConfig): String? {
    val result = nativeProbe(config)
    if (result == 0) return null
    proxyProbeUdpWarning(config.type, result)?.let { return it }
    val nativeFailure = IOException(proxyProbeFailureMessage(config.type, result))
    return try {
        // Some working proxies block the native probe's fixed IP destination.
        // Confirm those against the same domain based route used for IPv4 lookup.
        ProxyRegionResolver.detectPublicIpv4(config, UUID.randomUUID().toString())
        null
    } catch (lookupFailure: IOException) {
        throw IOException(
            "${nativeFailure.message} The IPv4 route check also failed: ${lookupFailure.message}",
            nativeFailure
        )
    }
}

/** A failed SOCKS5 UDP check is non-fatal when the TCP tunnel already passed. */
internal fun proxyProbeUdpWarning(type: Int, result: Int): String? {
    if (type != 1) return null
    val stage = result / 1000
    val code = result % 1000
    val relayFailure = when (stage) {
        3 -> "The SOCKS5 UDP relay control connection failed"
        4 -> if (code == 110) "SOCKS5 UDP ASSOCIATE timed out" else "SOCKS5 UDP ASSOCIATE failed"
        else -> return null
    }
    return "$relayFailure (code $code). TCP traffic will still use the proxy; UDP/QUIC may fail, " +
        "and UDP requests will not fall back to a direct connection."
}

private fun nativeProbe(config: CloneProxyConfig): Int = NativeCore.probeProxy(
        config.type,
        config.host,
        config.port,
        config.username.toByteArray(Charsets.UTF_8),
        config.password.toByteArray(Charsets.UTF_8)
    )

internal fun proxyProtocolName(type: Int) = if (type == 1) "SOCKS5" else "HTTP CONNECT"

internal class ProxyComparison(val config: CloneProxyConfig, val summary: String)

/** Compare fresh connections to the same destination. Use the profile protocol to break ties. */
internal suspend fun selectProxyProtocol(
    profile: CloneProxyConfig,
    measure: (CloneProxyConfig, String) -> Long
): ProxyComparison = coroutineScope {
    require(profile.type == 1 || profile.type == 2)
    val alternate = CloneProxyConfig(
        if (profile.type == 1) 2 else 1, profile.host, profile.port,
        profile.username, profile.password, profile.socksUdpRelayEnabled, profile.resolvedHost
    )
    for (destination in listOf("example.com", "api4.ipify.org")) {
        val results = listOf(profile, alternate).map { config ->
            async(Dispatchers.IO) {
                val samples = mutableListOf<Long>()
                for (attempt in 1..3) {
                    coroutineContext.ensureActive()
                    try {
                        samples += measure(config, destination)
                    } catch (_: IOException) {
                        if (attempt - samples.size == 2) break
                    }
                }
                samples.sort()
                val median = when (samples.size) {
                    3 -> samples[1]
                    2 -> (samples[0] + samples[1]) / 2
                    else -> null
                }
                config to median
            }
        }.awaitAll()
        val winner = results.filter { it.second != null }.minByOrNull { it.second!! } ?: continue
        val times = results.joinToString(" · ") { (config, ms) ->
            "${proxyProtocolName(config.type)} ${ms?.let { "$it ms" } ?: "unavailable"}"
        }
        return@coroutineScope ProxyComparison(winner.first, "Selected ${proxyProtocolName(winner.first.type)}. $times.")
    }
    throw IOException("Neither SOCKS5 nor HTTP CONNECT could complete the HTTPS tests. Check the proxy address and credentials.")
}

internal suspend fun compareCloneProxyProtocols(profile: CloneProxyConfig): ProxyComparison {
    val comparison = selectProxyProtocol(profile, ProxyRegionResolver::measureHttps)
    if (comparison.config.type != 1) return comparison
    val warning = proxyProbeUdpWarning(1, nativeProbe(comparison.config)) ?: return comparison
    return ProxyComparison(comparison.config, "${comparison.summary} $warning")
}
