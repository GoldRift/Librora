package com.goldrift.librora.data.download

import com.goldrift.librora.core.model.AssetFormat
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadVerifierTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val verifier = DownloadVerifier()

    @Test
    fun everyFormatIsAcceptedFromItsOwnMagicBytes() {
        val samples = mapOf(
            AssetFormat.EPUB to "PK\u0003\u0004epub body".toByteArray(),
            AssetFormat.PDF to "%PDF-1.7\npdf body".toByteArray(),
            AssetFormat.MP3 to "ID3\u0004mp3 body".toByteArray(),
            AssetFormat.M4B to byteArrayOf(0, 0, 0, 0x20) + "ftypM4B audiobook".toByteArray(),
            AssetFormat.M4A to byteArrayOf(0, 0, 0, 0x18) + "ftypM4A ".toByteArray(),
            AssetFormat.AAC to byteArrayOf(0, 0, 0, 0x18) + "ftypaac ".toByteArray(),
            AssetFormat.FLAC to "fLaC\u0000\u0000\u0000\"flac body".toByteArray(),
            AssetFormat.OGG to "OggS\u0000\u0002ogg body".toByteArray(),
            AssetFormat.OPUS to "OggS\u0000\u0002opus body".toByteArray(),
            AssetFormat.WAV to "RIFF\u0010\u0000\u0000\u0000WAVEwav body".toByteArray(),
        )

        val failures = samples.mapNotNull { (format, bytes) ->
            val outcome = verifier.verify(write(bytes), format)
            if (outcome is VerificationResult.Verified) null else "$format -> $outcome"
        }

        assertEquals(emptyList<String>(), failures)
    }

    @Test
    fun anMp3MayStartWithAFrameSyncInsteadOfId3() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64)

        assertTrue(verifier.verify(write(bytes), AssetFormat.MP3) is VerificationResult.Verified)
    }

    @Test
    fun aPdfLabelledAsAnEpubIsAFailure() {
        val file = write("%PDF-1.7\npdf body".toByteArray())

        assertEquals(
            VerificationResult.Failed(VerificationFailure.FORMAT_MISMATCH),
            verifier.verify(file, AssetFormat.EPUB),
        )
    }

    @Test
    fun aSizeMismatchIsAFailure() {
        val file = write("PK\u0003\u0004epub body".toByteArray())

        assertEquals(
            VerificationResult.Failed(VerificationFailure.SIZE_MISMATCH),
            verifier.verify(file, AssetFormat.EPUB, expectedSize = 4_096L),
        )
    }

    @Test
    fun theDigestsMatchKnownGoodLiterals() {
        val file = write("PK\u0003\u0004Librora verifier fixture".toByteArray())

        val verified = verifier.verify(file, AssetFormat.EPUB, expectedSize = 28L)

        assertEquals(
            VerifiedFile(
                sizeBytes = 28L,
                md5 = "4a120128c006bb1690fc0c0392e16195",
                sha256 = "1567079acdf77f59fe8149a9a788470ccd64cfe37943a73e07843d3f19c120b4",
            ),
            (verified as VerificationResult.Verified).file,
        )
    }

    @Test
    fun aSha256FromTheSourceIsChecked() {
        val file = write("PK\u0003\u0004Librora verifier fixture".toByteArray())

        assertEquals(
            VerificationResult.Failed(VerificationFailure.CHECKSUM_MISMATCH),
            verifier.verify(file, AssetFormat.EPUB, expectedSha256 = "00".repeat(32)),
        )
    }

    @Test
    fun aMissingFileCannotBeVerified() {
        val missing = File(temporaryFolder.root, "absent.epub")

        assertEquals(
            VerificationResult.Failed(VerificationFailure.UNREADABLE),
            verifier.verify(missing, AssetFormat.EPUB),
        )
    }

    private fun write(bytes: ByteArray): File =
        temporaryFolder.newFile().apply { writeBytes(bytes) }
}
