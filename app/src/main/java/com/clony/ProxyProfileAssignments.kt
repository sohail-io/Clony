package com.clony

import java.util.Locale
import top.niunaijun.blackbox.core.network.CloneProxyConfig

internal data class ProxyProfileAssignments(
    val namesByProfile: Map<Long, List<String>>,
    val ambiguousProfiles: Set<Long>
)

internal fun indexProxyProfileAssignments(
    profiles: Map<Long, CloneProxyConfig>,
    clones: List<Pair<String, CloneProxyConfig>>
): ProxyProfileAssignments {
    val names = mutableMapOf<Long, MutableList<String>>()
    val ambiguous = mutableSetOf<Long>()
    for ((name, config) in clones) {
        if (config.type == 0) continue
        val ids = if (config.profileId > 0L) {
            listOf(config.profileId).filter(profiles::containsKey)
        } else {
            // Older assignments stored endpoint/credentials but not the profile ID.
            // A clone can use the alternate transport selected by the existing probe.
            profiles.filterValues { it.matchesProfileEndpoint(config) }.keys.toList()
        }
        when (ids.size) {
            0 -> Unit
            1 -> names.getOrPut(ids.single()) { mutableListOf() }.add(name)
            else -> ambiguous.addAll(ids)
        }
    }
    return ProxyProfileAssignments(names, ambiguous)
}

private fun CloneProxyConfig.matchesProfileEndpoint(other: CloneProxyConfig): Boolean =
    host.trimEnd('.').lowercase(Locale.ROOT) == other.host.trimEnd('.').lowercase(Locale.ROOT) &&
        port == other.port && username == other.username && password == other.password
