package com.goldrift.librora.data.sources.mirror

import javax.inject.Inject

/**
 * Applies the user's per-service host order and disabled set to the catalogue output. Listed
 * hosts come first in the user's order, unlisted hosts keep the catalogue's automatic order,
 * and a DOWN mirror is never selected even when the stored preferences name its host.
 */
class MirrorSelector @Inject constructor() {
    fun select(
        catalogue: List<SlumMirror>,
        preferences: MirrorPreferences,
    ): MirrorSelection {
        val byService = MirrorService.entries.associateWith { service ->
            val positions = preferences.orderFor(service)
                .distinct()
                .withIndex()
                .associate { it.value to it.index }
            val disabled = preferences.disabledFor(service)
            catalogue
                .filter { mirror ->
                    mirror.service == service &&
                        mirror.status != SlumStatus.DOWN &&
                        mirror.host !in disabled
                }
                .sortedBy { positions[it.host] ?: Int.MAX_VALUE }
        }
        return MirrorSelection(byService)
    }
}
