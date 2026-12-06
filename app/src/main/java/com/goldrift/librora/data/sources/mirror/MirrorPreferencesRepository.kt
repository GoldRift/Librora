package com.goldrift.librora.data.sources.mirror

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Singleton
class MirrorPreferencesRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    val preferences: Flow<MirrorPreferences> = dataStore.data
        .map { it.toMirrorPreferences() }
        .distinctUntilChanged()

    suspend fun setHostOrder(service: MirrorService, hosts: List<String>) {
        val normalized = hosts.mapNotNull(::normalizeHost).distinct()
        dataStore.edit { preferences ->
            val key = orderKey(service)
            if (normalized.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = normalized.joinToString("\n")
            }
        }
    }

    suspend fun setHostEnabled(service: MirrorService, host: String, enabled: Boolean) {
        val normalized = normalizeHost(host) ?: return
        dataStore.edit { preferences ->
            val key = disabledKey(service)
            val disabled = decodeHosts(preferences[key]).toMutableSet()
            if (enabled) {
                disabled.remove(normalized)
            } else {
                disabled.add(normalized)
            }
            if (disabled.isEmpty()) {
                preferences.remove(key)
            } else {
                preferences[key] = disabled.sorted().joinToString("\n")
            }
        }
    }
}

private fun Preferences.toMirrorPreferences(): MirrorPreferences {
    val hostOrder = MirrorService.entries.mapNotNull { service ->
        val hosts = decodeHosts(this[orderKey(service)])
        if (hosts.isEmpty()) null else service to hosts
    }.toMap()
    val disabledHosts = MirrorService.entries.mapNotNull { service ->
        val hosts = decodeHosts(this[disabledKey(service)]).toSet()
        if (hosts.isEmpty()) null else service to hosts
    }.toMap()
    return MirrorPreferences(hostOrder = hostOrder, disabledHosts = disabledHosts)
}

private fun decodeHosts(value: String?): List<String> =
    value?.lineSequence()?.mapNotNull(::normalizeHost)?.toList().orEmpty()

private fun normalizeHost(value: String): String? {
    val trimmed = value.trim()
    return trimmed
        .takeIf { it.isNotEmpty() && it.none { character -> character.isWhitespace() } }
        ?.lowercase(Locale.ROOT)
}

private fun orderKey(service: MirrorService) =
    stringPreferencesKey("sources.mirrors.${service.name}.order")

private fun disabledKey(service: MirrorService) =
    stringPreferencesKey("sources.mirrors.${service.name}.disabled")
