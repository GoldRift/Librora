package com.goldrift.librora.data.download

import com.goldrift.librora.core.model.AssetFormat
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

enum class VerificationFailure {
    SIZE_MISMATCH,
    FORMAT_MISMATCH,
    CHECKSUM_MISMATCH,
    UNREADABLE,
}

data class VerifiedFile(
    val sizeBytes: Long,
    val md5: String,
    val sha256: String,
)

sealed interface VerificationResult {
    data class Verified(val file: VerifiedFile) : VerificationResult

    data class Failed(val reason: VerificationFailure) : VerificationResult
}

/**
 * Per-path verification of a finished `.part` file. The size comes from the source (a TorBox file
 * list entry, or a page's stated size) and the format sniff catches a file that is not what the
 * source promised. BTIH never stands in for a file hash, so the digest is always computed here and
 * always over the whole file: a resumed fragment is never hashed on its own.
 */
class DownloadVerifier {
    fun verify(
        file: File,
        format: AssetFormat,
        expectedSize: Long? = null,
        expectedSha256: String? = null,
    ): VerificationResult {
        if (!file.isFile) return VerificationResult.Failed(VerificationFailure.UNREADABLE)
        val size = file.length()
        if (expectedSize != null && expectedSize != size) {
            return VerificationResult.Failed(VerificationFailure.SIZE_MISMATCH)
        }
        if (!FileSignatures.matches(format, head(file))) {
            return VerificationResult.Failed(VerificationFailure.FORMAT_MISMATCH)
        }
        val digests = try {
            digests(file)
        } catch (_: IOException) {
            return VerificationResult.Failed(VerificationFailure.UNREADABLE)
        }
        if (expectedSha256 != null && !expectedSha256.equals(digests.sha256, ignoreCase = true)) {
            return VerificationResult.Failed(VerificationFailure.CHECKSUM_MISMATCH)
        }
        return VerificationResult.Verified(VerifiedFile(size, digests.md5, digests.sha256))
    }

    private fun head(file: File): ByteArray {
        val head = ByteArray(SIGNATURE_BYTES)
        RandomAccessFile(file, "r").use { source ->
            val read = source.read(head)
            return if (read <= 0) ByteArray(0) else head.copyOf(read)
        }
    }

    private fun digests(file: File): Digests {
        val md5 = MessageDigest.getInstance("MD5")
        val sha256 = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DIGEST_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                md5.update(buffer, 0, read)
                sha256.update(buffer, 0, read)
            }
        }
        return Digests(md5.digest().toHex(), sha256.digest().toHex())
    }

    private data class Digests(val md5: String, val sha256: String)

    private companion object {
        const val SIGNATURE_BYTES = 12
        const val DIGEST_BUFFER_BYTES = 64 * 1024
    }
}

/** Magic-byte checks per container. A wrong container is a source problem, not a retry. */
internal object FileSignatures {
    fun matches(format: AssetFormat, head: ByteArray): Boolean = when (format) {
        // An EPUB is a zip, so it starts with a local file header.
        AssetFormat.EPUB -> head.startsWith("PK")
        AssetFormat.PDF -> head.startsWith("%PDF")
        // A tagged MP3 starts with ID3; a bare one starts with an 11-bit frame sync.
        AssetFormat.MP3 -> head.startsWith("ID3") || head.isFrameSync()
        AssetFormat.M4B, AssetFormat.M4A -> head.hasBoxType("ftyp")
        // ADTS-framed AAC has a sync word where an MP4 container has its box type.
        AssetFormat.AAC -> head.hasBoxType("ftyp") || head.isFrameSync()
        AssetFormat.FLAC -> head.startsWith("fLaC")
        AssetFormat.OGG, AssetFormat.OPUS -> head.startsWith("OggS")
        AssetFormat.WAV -> head.startsWith("RIFF") && head.matchesAt(8, "WAVE")
    }

    private fun ByteArray.startsWith(marker: String): Boolean = matchesAt(0, marker)

    private fun ByteArray.matchesAt(offset: Int, marker: String): Boolean {
        if (size < offset + marker.length) return false
        return marker.indices.all { this[offset + it] == marker[it].code.toByte() }
    }

    private fun ByteArray.hasBoxType(type: String): Boolean = matchesAt(4, type)

    private fun ByteArray.isFrameSync(): Boolean =
        size >= 2 && this[0] == 0xFF.toByte() && (this[1].toInt() and 0xE0) == 0xE0
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
