package com.goldrift.librora.data.extensions

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

enum class ExtensionPackageRefusalReason {
    MALFORMED_ZIP,
    TOO_MANY_ENTRIES,
    TOTAL_SIZE_EXCEEDED,
    MANIFEST_MISSING,
    MANIFEST_TOO_LARGE,
    SCRIPT_MISSING,
    SCRIPT_TOO_LARGE,
    DUPLICATE_ENTRY,
    UNSAFE_ENTRY_NAME,
    EMPTY_ENTRY_NAME,
    WRITE_FAILED,
}

sealed interface ExtensionPackageResult {
    data class Success(val directory: File, val entryNames: List<String>) : ExtensionPackageResult

    data class Refused(val reason: ExtensionPackageRefusalReason, val message: String) : ExtensionPackageResult
}

object ExtensionPackage {
    const val PACKAGE_SUFFIX = ".librora-source.zip"
    const val MANIFEST_ENTRY = "manifest.json"
    const val SCRIPT_ENTRY = "main.js"
    const val MAX_ENTRIES = 16
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 2 * 1024 * 1024
    const val MAX_MANIFEST_BYTES = 64 * 1024
    const val MAX_SCRIPT_BYTES = 1024 * 1024

    private val windowsDrive = Regex("^[A-Za-z]:")

    // Suffix check on the basename only: a directory prefix must not supply the stem.
    fun isPackageFileName(fileName: String): Boolean {
        val baseName = fileName.substring(maxOf(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\')) + 1)
        if (!baseName.endsWith(PACKAGE_SUFFIX)) return false
        return baseName.removeSuffix(PACKAGE_SUFFIX).isNotBlank()
    }

    fun unpack(input: InputStream, targetDir: File): ExtensionPackageResult {
        val files = mutableListOf<Pair<String, ByteArray>>()
        val seen = mutableSetOf<String>()
        var totalBytes = 0L
        try {
            ZipInputStream(input).use { zip ->
                var entryCount = 0
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_ENTRIES) {
                        return refused(
                            ExtensionPackageRefusalReason.TOO_MANY_ENTRIES,
                            "package: too many entries; at most $MAX_ENTRIES are allowed",
                        )
                    }
                    val name = entry.name
                    unsafeProblem(name)?.let { problem ->
                        val reason = if (name.isEmpty()) {
                            ExtensionPackageRefusalReason.EMPTY_ENTRY_NAME
                        } else {
                            ExtensionPackageRefusalReason.UNSAFE_ENTRY_NAME
                        }
                        return refused(reason, "package: entry name '$name' $problem")
                    }
                    if (!seen.add(name)) {
                        return refused(
                            ExtensionPackageRefusalReason.DUPLICATE_ENTRY,
                            "package: duplicate entry '$name'",
                        )
                    }
                    if (entry.isDirectory) continue

                    val entryLimit: Long = when (name) {
                        MANIFEST_ENTRY -> MAX_MANIFEST_BYTES.toLong()
                        SCRIPT_ENTRY -> MAX_SCRIPT_BYTES.toLong()
                        else -> MAX_TOTAL_UNCOMPRESSED_BYTES.toLong()
                    }
                    val data = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var entryBytes = 0L
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        if (entryBytes > entryLimit) {
                            return refusedForOversize(name)
                        }
                        if (totalBytes + entryBytes > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                            return refused(
                                ExtensionPackageRefusalReason.TOTAL_SIZE_EXCEEDED,
                                "package: total uncompressed size exceeds $MAX_TOTAL_UNCOMPRESSED_BYTES bytes",
                            )
                        }
                        data.write(buffer, 0, read)
                    }
                    totalBytes += entryBytes
                    files.add(name to data.toByteArray())
                }
                if (entryCount == 0) {
                    return refused(
                        ExtensionPackageRefusalReason.MALFORMED_ZIP,
                        "package: not a ZIP archive",
                    )
                }
            }
        } catch (_: IOException) {
            return refused(
                ExtensionPackageRefusalReason.MALFORMED_ZIP,
                "package: malformed ZIP archive",
            )
        }

        val names = files.map { it.first }
        if (MANIFEST_ENTRY !in names) {
            return refused(
                ExtensionPackageRefusalReason.MANIFEST_MISSING,
                "package: missing required entry 'manifest.json'",
            )
        }
        if (SCRIPT_ENTRY !in names) {
            return refused(
                ExtensionPackageRefusalReason.SCRIPT_MISSING,
                "package: missing required entry 'main.js'",
            )
        }

        // All validation is done above; only now does anything touch the target directory.
        try {
            if (!targetDir.mkdirs() && !targetDir.isDirectory) {
                return refused(
                    ExtensionPackageRefusalReason.WRITE_FAILED,
                    "package: could not create target directory",
                )
            }
            for ((name, data) in files) {
                val dest = File(targetDir, name)
                dest.parentFile?.mkdirs()
                dest.writeBytes(data)
            }
        } catch (_: IOException) {
            return refused(
                ExtensionPackageRefusalReason.WRITE_FAILED,
                "package: could not write package files",
            )
        }
        return ExtensionPackageResult.Success(targetDir, names)
    }

    private fun refusedForOversize(name: String): ExtensionPackageResult.Refused = when (name) {
        MANIFEST_ENTRY -> refused(
            ExtensionPackageRefusalReason.MANIFEST_TOO_LARGE,
            "package: 'manifest.json' exceeds $MAX_MANIFEST_BYTES bytes",
        )
        SCRIPT_ENTRY -> refused(
            ExtensionPackageRefusalReason.SCRIPT_TOO_LARGE,
            "package: 'main.js' exceeds $MAX_SCRIPT_BYTES bytes",
        )
        else -> refused(
            ExtensionPackageRefusalReason.TOTAL_SIZE_EXCEEDED,
            "package: total uncompressed size exceeds $MAX_TOTAL_UNCOMPRESSED_BYTES bytes",
        )
    }

    // Returns a problem suffix for the refusal message, or null when the name is safe.
    private fun unsafeProblem(name: String): String? {
        if (name.isEmpty()) return "must not be empty"
        if ('\\' in name) return "must not contain '\\'"
        if (name.startsWith("/")) return "must not be absolute"
        if (windowsDrive.containsMatchIn(name)) return "must not be absolute"
        val core = name.removeSuffix("/")
        if (core.isEmpty()) return "must not be empty"
        for (segment in core.split("/")) {
            if (segment.isEmpty()) return "must not contain empty path segments"
            if (segment == ".") return "must not contain '.' path segments"
            if (segment == "..") return "must not contain '..' path segments"
        }
        return null
    }

    private fun refused(reason: ExtensionPackageRefusalReason, message: String): ExtensionPackageResult.Refused =
        ExtensionPackageResult.Refused(reason, message)
}
