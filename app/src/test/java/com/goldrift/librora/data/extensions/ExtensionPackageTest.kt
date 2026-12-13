package com.goldrift.librora.data.extensions

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExtensionPackageTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun validPackageWritesFilesByteIdentical() {
        val manifest = "{\"id\":\"com.example.books\"}".toByteArray()
        val script = "function search() { return 1; }".toByteArray()
        val nested = "{\"data\":true}".toByteArray()
        val bytes = zipBytes(
            "manifest.json" to manifest,
            "main.js" to script,
            "assets/" to null,
            "assets/data.json" to nested,
        )
        val target = File(temporaryFolder.root, "target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertEquals(
            ExtensionPackageResult.Success(
                target,
                listOf("manifest.json", "main.js", "assets/data.json"),
            ),
            result,
        )
        assertTrue(target.isDirectory)
        assertArrayEquals(manifest, File(target, "manifest.json").readBytes())
        assertArrayEquals(script, File(target, "main.js").readBytes())
        assertArrayEquals(nested, File(target, "assets/data.json").readBytes())
        assertTrue(File(target, "assets").isDirectory)
    }

    @Test
    fun missingMainScriptLeavesTargetEmpty() {
        val bytes = zipBytes("manifest.json" to "{}".toByteArray())
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.SCRIPT_MISSING)
        assertEquals(emptyList<File>(), target.listFiles()?.toList().orEmpty())
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun missingManifestLeavesTargetEmpty() {
        val bytes = zipBytes("main.js" to "// script".toByteArray())
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.MANIFEST_MISSING)
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun parentTraversalEntryRefusedAndNothingOutsideWritten() {
        val bytes = zipBytes(
            "manifest.json" to "{}".toByteArray(),
            "main.js" to "// script".toByteArray(),
            "../evil.js" to "evil".toByteArray(),
        )
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.UNSAFE_ENTRY_NAME)
        assertEquals(0, target.list()?.size)
        assertFalse(File(temporaryFolder.root, "evil.js").exists())
    }

    @Test
    fun duplicateEntryRefusedAndTargetUntouched() {
        val bytes = rawStoredZip(
            listOf(
                "manifest.json" to "{}".toByteArray(),
                "main.js" to "// one".toByteArray(),
                "main.js" to "// two".toByteArray(),
            ),
        )
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.DUPLICATE_ENTRY)
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun oversizeScriptRefusedAndTargetUntouched() {
        val bytes = zipBytes(
            "manifest.json" to "{}".toByteArray(),
            "main.js" to ByteArray(1024 * 1024 + 1) { 'a'.code.toByte() },
        )
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.SCRIPT_TOO_LARGE)
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun oversizeManifestRefusedAndTargetUntouched() {
        val bytes = zipBytes(
            "manifest.json" to ByteArray(64 * 1024 + 1) { 'a'.code.toByte() },
            "main.js" to "// script".toByteArray(),
        )
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.MANIFEST_TOO_LARGE)
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun backslashEntryNameRefusedAndTargetUntouched() {
        val bytes = zipBytes(
            "manifest.json" to "{}".toByteArray(),
            "main.js" to "// script".toByteArray(),
            "..\\evil.js" to "evil".toByteArray(),
        )
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.UNSAFE_ENTRY_NAME)
        assertEquals(0, target.list()?.size)
        assertFalse(File(temporaryFolder.root, "evil.js").exists())
    }

    @Test
    fun absoluteEntryNameRefusedAndTargetUntouched() {
        val bytes = zipBytes(
            "manifest.json" to "{}".toByteArray(),
            "main.js" to "// script".toByteArray(),
            "/evil.js" to "evil".toByteArray(),
        )
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.UNSAFE_ENTRY_NAME)
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun tooManyEntriesRefusedAndTargetUntouched() {
        val entries = mutableListOf("manifest.json" to "{}".toByteArray(), "main.js" to "// script".toByteArray())
        for (i in 0 until 15) {
            entries.add("extra$i.txt" to "x".toByteArray())
        }
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(zipBytes(*entries.toTypedArray())), target)

        assertRefused(result, ExtensionPackageRefusalReason.TOO_MANY_ENTRIES)
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun totalUncompressedSizeExceededRefusedAndTargetUntouched() {
        val chunk = ByteArray(1024 * 1024) { 'a'.code.toByte() }
        val bytes = zipBytes(
            "manifest.json" to "{}".toByteArray(),
            "main.js" to chunk,
            "extra.bin" to chunk,
            // Pushes the sum over 2 MiB even allowing for the manifest bytes.
            "extra2.bin" to ByteArray(1024) { 'b'.code.toByte() },
        )
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(bytes), target)

        assertRefused(result, ExtensionPackageRefusalReason.TOTAL_SIZE_EXCEEDED)
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun emptyAndNonZipStreamsRefusedAsMalformedWithoutCreatingTarget() {
        val nonexistent = File(temporaryFolder.root, "not-created")
        val empty = ExtensionPackage.unpack(ByteArrayInputStream(ByteArray(0)), nonexistent)
        assertRefused(empty, ExtensionPackageRefusalReason.MALFORMED_ZIP)
        assertFalse(nonexistent.exists())

        val nonZipTarget = temporaryFolder.newFolder("target")
        val nonZip = ExtensionPackage.unpack(
            ByteArrayInputStream("this is not a zip".toByteArray()),
            nonZipTarget,
        )
        assertRefused(nonZip, ExtensionPackageRefusalReason.MALFORMED_ZIP)
        assertEquals(0, nonZipTarget.list()?.size)
    }

    @Test
    fun truncatedZipRefusedAndTargetUntouched() {
        val valid = zipBytes(
            "manifest.json" to "{}".toByteArray(),
            "main.js" to ByteArray(4096) { 'a'.code.toByte() },
        )
        val truncated = valid.copyOf(valid.size / 2)
        val target = temporaryFolder.newFolder("target")

        val result = ExtensionPackage.unpack(ByteArrayInputStream(truncated), target)

        if (result !is ExtensionPackageResult.Refused) {
            fail("expected Refused but was $result")
        }
        assertEquals(0, target.list()?.size)
    }

    @Test
    fun isPackageFileNamePinsSuffixSemantics() {
        assertTrue(ExtensionPackage.isPackageFileName("foo.librora-source.zip"))
        assertFalse(ExtensionPackage.isPackageFileName("foo.zip"))
        assertFalse(ExtensionPackage.isPackageFileName(".librora-source.zip"))
        assertFalse(ExtensionPackage.isPackageFileName("   .librora-source.zip"))
        assertFalse(ExtensionPackage.isPackageFileName("foo.librora-source.ZIP"))
        // Full-string suffix only: a directory prefix keeps a non-blank stem, so it passes.
        assertTrue(ExtensionPackage.isPackageFileName("dir/foo.librora-source.zip"))
        assertFalse(ExtensionPackage.isPackageFileName("dir/.librora-source.zip"))
    }

    private fun assertRefused(result: ExtensionPackageResult, reason: ExtensionPackageRefusalReason) {
        assertTrue("expected Refused($reason) but was $result", result is ExtensionPackageResult.Refused)
        val refused = result as ExtensionPackageResult.Refused
        assertEquals(reason, refused.reason)
        assertTrue(refused.message.isNotBlank())
    }

    private fun zipBytes(vararg entries: Pair<String, ByteArray?>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (data != null) zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    // ZipOutputStream refuses duplicate names; this writes stored entries with duplicate names by hand.
    private fun rawStoredZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        for ((name, data) in entries) {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val crc = CRC32().apply { update(data) }.value
            val offset = out.size()
            writeIntLE(out, 0x04034b50)
            writeShortLE(out, 20)
            writeShortLE(out, 0)
            writeShortLE(out, 0)
            writeShortLE(out, 0)
            writeShortLE(out, 0)
            writeIntLE(out, crc.toInt())
            writeIntLE(out, data.size)
            writeIntLE(out, data.size)
            writeShortLE(out, nameBytes.size)
            writeShortLE(out, 0)
            out.write(nameBytes)
            out.write(data)

            writeIntLE(central, 0x02014b50)
            writeShortLE(central, 20)
            writeShortLE(central, 20)
            writeShortLE(central, 0)
            writeShortLE(central, 0)
            writeShortLE(central, 0)
            writeShortLE(central, 0)
            writeIntLE(central, crc.toInt())
            writeIntLE(central, data.size)
            writeIntLE(central, data.size)
            writeShortLE(central, nameBytes.size)
            writeShortLE(central, 0)
            writeShortLE(central, 0)
            writeShortLE(central, 0)
            writeShortLE(central, 0)
            writeIntLE(central, 0)
            writeIntLE(central, offset)
            central.write(nameBytes)
        }
        val centralOffset = out.size()
        val centralBytes = central.toByteArray()
        out.write(centralBytes)
        writeIntLE(out, 0x06054b50)
        writeShortLE(out, 0)
        writeShortLE(out, 0)
        writeShortLE(out, entries.size)
        writeShortLE(out, entries.size)
        writeIntLE(out, centralBytes.size)
        writeIntLE(out, centralOffset)
        writeShortLE(out, 0)
        return out.toByteArray()
    }

    private fun writeShortLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xff)
        out.write((value ushr 8) and 0xff)
    }

    private fun writeIntLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xff)
        out.write((value ushr 8) and 0xff)
        out.write((value ushr 16) and 0xff)
        out.write((value ushr 24) and 0xff)
    }
}
