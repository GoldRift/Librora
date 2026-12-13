package com.goldrift.librora.domain.search

import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.data.sources.SourceAdapter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Maps a source to its host family, the key the fan-out gate limits concurrency by.
 *
 * An adapter chooses its mirror when it makes a call, so the exact host is not known before the
 * call runs. The source host family is the coarsest stable key the gate can use, and the gate
 * compares the keys as opaque strings: two adapters share a limit exactly when they resolve to the
 * same family.
 */
@Singleton
class SourceIdHostResolver @Inject constructor() : SearchHostResolver {
    override fun hostOf(adapter: SourceAdapter): String = when (adapter.sourceId) {
        SourceId.ANNAS -> "annas-archive"
        SourceId.LIBGEN -> "libgen"
        SourceId.ZLIBRARY -> "z-library"
        SourceId.WELIB -> "welib"
        SourceId.ABB -> "audiobookbay"
        else -> adapter.sourceId.value
    }
}
