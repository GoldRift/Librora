package com.goldrift.librora.data.torbox

import java.util.Locale

/** One file a user can download, with the name and size the picker shows. */
data class TorBoxFileCandidate(
    val id: Long,
    val name: String,
    val size: Long,
)

/**
 * The audio files of a torrent, plus the one file the caller may take without asking. v1 downloads
 * exactly one file id, so [suggestedFileId] is set only when there is exactly one audio file; with
 * several the caller picks from [candidates] and passes the choice to the job manager.
 */
data class TorBoxFileSelection(
    val candidates: List<TorBoxFileCandidate>,
    val suggestedFileId: Long?,
    val multiFileTorrent: Boolean,
) {
    fun candidate(fileId: Long): TorBoxFileCandidate? = candidates.firstOrNull { it.id == fileId }

    companion object {
        fun of(files: List<TorBoxFile>): TorBoxFileSelection {
            val candidates = files.mapNotNull { it.audioCandidate() }
            return TorBoxFileSelection(
                candidates = candidates,
                suggestedFileId = candidates.singleOrNull()?.id,
                // A single-file torrent keeps the torrent-level BTIH; more files need the file id.
                multiFileTorrent = files.size > 1,
            )
        }
    }
}

private fun TorBoxFile.audioCandidate(): TorBoxFileCandidate? {
    val fileName = name.substringAfterLast('/')
    val extension = fileName.substringAfterLast('.', missingDelimiterValue = "")
    if (extension.lowercase(Locale.ROOT) !in AUDIO_EXTENSIONS) return null
    val baseName = fileName.substringBeforeLast('.')
    val words = baseName.lowercase(Locale.ROOT).split(NON_ALPHANUMERIC)
    // A release ships a preview clip next to the book, so a sample is never the audiobook.
    if (SAMPLE_MARKER in words) return null
    return TorBoxFileCandidate(id = id, name = name, size = size)
}

private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")

private val AUDIO_EXTENSIONS = setOf("m4b", "mp3", "m4a", "flac", "opus", "ogg", "wav", "aac")

private const val SAMPLE_MARKER = "sample"
