package com.goldrift.librora.data.download

import java.io.File

/**
 * The app-private in-progress file of a job. It is never the library copy: the SAF document is
 * written from this file only once the bytes verify.
 */
interface DownloadFiles {
    fun partFile(jobId: String): File

    /** The jobs that still hold bytes on disk, so a reconciler can spot the ones nobody owns. */
    fun partFileIds(): List<String>

    fun delete(jobId: String)
}

class FileSystemDownloadFiles(private val directory: File) : DownloadFiles {
    override fun partFile(jobId: String): File = File(directory, "$jobId.part")

    override fun partFileIds(): List<String> =
        directory.listFiles { file -> file.isFile && file.name.endsWith(PART_SUFFIX) }
            .orEmpty()
            .map { it.name.removeSuffix(PART_SUFFIX) }
            .filter { it.isNotEmpty() }

    override fun delete(jobId: String) {
        partFile(jobId).delete()
    }

    private companion object {
        const val PART_SUFFIX = ".part"
    }
}
