package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.model.SourceId

/**
 * The services whose mirrors open-slum.org monitors. The card prefix selects the cards that
 * belong to the service on pages that list more than one service, such as other.html.
 */
enum class MirrorService(
    val sourceId: SourceId,
    val slumPage: String,
    private val cardIdPrefix: String,
    private val cardId: String? = null,
) {
    ANNAS(SourceId.ANNAS, "annas.html", "annas."),
    LIBGEN(SourceId.LIBGEN, "libgen.html", "libgen."),
    ZLIBRARY(SourceId.ZLIBRARY, "zlibrary.html", "zlibrary."),
    WELIB(SourceId.WELIB, "other.html", "other.", cardId = "other.welib"),
    ;

    fun matchesCardId(id: String): Boolean =
        if (cardId != null) id == cardId else id.startsWith(cardIdPrefix)
}
