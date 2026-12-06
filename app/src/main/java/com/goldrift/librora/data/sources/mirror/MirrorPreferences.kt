package com.goldrift.librora.data.sources.mirror

/**
 * Per-service mirror preferences. An empty order keeps the catalogue order, and an empty
 * disabled set keeps every catalogue mirror enabled.
 */
data class MirrorPreferences(
    val hostOrder: Map<MirrorService, List<String>> = emptyMap(),
    val disabledHosts: Map<MirrorService, Set<String>> = emptyMap(),
) {
    fun orderFor(service: MirrorService): List<String> = hostOrder[service].orEmpty()

    fun disabledFor(service: MirrorService): Set<String> = disabledHosts[service].orEmpty()
}
