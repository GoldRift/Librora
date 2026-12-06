package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.model.SourceId

data class MirrorSelection(
    val mirrorsByService: Map<MirrorService, List<SlumMirror>>,
) {
    fun forService(service: MirrorService): List<SlumMirror> = mirrorsByService[service].orEmpty()

    fun forSource(sourceId: SourceId): List<SlumMirror> {
        val service = MirrorService.entries.firstOrNull { it.sourceId == sourceId } ?: return emptyList()
        return forService(service)
    }
}
