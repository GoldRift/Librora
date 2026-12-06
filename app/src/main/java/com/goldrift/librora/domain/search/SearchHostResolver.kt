package com.goldrift.librora.domain.search

import com.goldrift.librora.data.sources.SourceAdapter

fun interface SearchHostResolver {
    fun hostOf(adapter: SourceAdapter): String
}
