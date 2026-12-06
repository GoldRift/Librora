package com.goldrift.librora.data.download

import java.io.File

/**
 * The app-private in-progress file of a job. It is never the library copy: the SAF document is
 * written from this file only once the bytes verify.
 */
interface DownloadFiles {
    fun partFile(jobId: String): File

    fun delete(jobId: String)
}

class FileSystemDownloadFiles(private val directory: File) : DownloadFiles {
    override fun partFile(jobId: String): File = File(directory, "$jobId.part")

    override fun delete(jobId: String) {
        partFile(jobId).delete()
    }
}
