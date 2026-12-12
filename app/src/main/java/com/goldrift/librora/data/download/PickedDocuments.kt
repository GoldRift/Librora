package com.goldrift.librora.data.download

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.InputStream

/** The picked-document seam behind [com.goldrift.librora.domain.library.LibraryImporter]. */
interface PickedDocuments {
    fun displayName(uri: Uri): String?

    fun open(uri: Uri): InputStream?
}

class AndroidPickedDocuments(
    private val resolver: ContentResolver,
) : PickedDocuments {
    override fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    override fun open(uri: Uri): InputStream? = runCatching {
        resolver.openInputStream(uri)
    }.getOrNull()
}
