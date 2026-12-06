package com.goldrift.librora.data.sources.zlibrary

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.mirror.MirrorPreferencesRepository
import com.goldrift.librora.data.sources.mirror.MirrorSelector
import com.goldrift.librora.data.sources.mirror.SlumMirror
import com.goldrift.librora.data.sources.mirror.SlumMirrorCatalogue
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/** The Z-Library mirrors the user currently allows. Tests pass a lambda. */
fun interface ZLibraryMirrorSource {
    suspend fun mirrors(): List<SlumMirror>
}

/**
 * SLUM owns the Z-Library host list. This applies the user's order and disabled set exactly as the
 * shared selector does for every other service.
 */
class SlumZLibraryMirrorSource @Inject constructor(
    private val catalogue: SlumMirrorCatalogue,
    private val preferencesRepository: MirrorPreferencesRepository,
    private val selector: MirrorSelector,
) : ZLibraryMirrorSource {
    override suspend fun mirrors(): List<SlumMirror> =
        selector.select(
            catalogue.mirrors(),
            preferencesRepository.preferences.first(),
        ).forSource(SourceId.ZLIBRARY)
}
