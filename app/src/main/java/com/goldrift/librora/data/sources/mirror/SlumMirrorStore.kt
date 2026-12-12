package com.goldrift.librora.data.sources.mirror

import com.goldrift.librora.core.network.SourceUrlValidator
import com.goldrift.librora.core.network.UrlValidation
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The last good SLUM list. Persistence is best effort because the list is a disposable cache;
 * a failed save must not fail a catalogue read, and a corrupt file is treated as empty.
 */
interface SlumMirrorStore {
    suspend fun load(): List<SlumMirror>

    suspend fun save(mirrors: List<SlumMirror>)

    /**
     * Epoch millis of the last successful save, or 0 when nothing was ever persisted. The
     * catalogue uses it only to judge cold-start freshness; 0 means unknown, hence stale.
     */
    suspend fun savedAtMillis(): Long = 0L
}

class FileSlumMirrorStore(private val file: File) : SlumMirrorStore {
    override suspend fun load(): List<SlumMirror> = withContext(Dispatchers.IO) {
        val text = try {
            if (file.exists()) file.readText() else return@withContext emptyList()
        } catch (_: IOException) {
            return@withContext emptyList()
        }
        SlumMirrorCodec.decode(text)
    }

    override suspend fun savedAtMillis(): Long = withContext(Dispatchers.IO) {
        if (file.exists()) file.lastModified() else 0L
    }

    override suspend fun save(mirrors: List<SlumMirror>): Unit = withContext(Dispatchers.IO) {
        val encoded = SlumMirrorCodec.encode(mirrors)
        try {
            file.parentFile?.mkdirs()
            val temporary = File(file.parentFile, "${file.name}.tmp")
            temporary.writeText(encoded)
            if (!temporary.renameTo(file)) {
                file.writeText(encoded)
                temporary.delete()
            }
        } catch (_: IOException) {
            // The in-memory list stays authoritative; the next successful fetch retries the save.
        }
    }
}

internal object SlumMirrorCodec {
    fun encode(mirrors: List<SlumMirror>): String =
        mirrors.joinToString("\n") { mirror ->
            listOf(
                mirror.service.name,
                mirror.url,
                mirror.host,
                mirror.status.name,
                mirror.protection.name,
                mirror.httpStatus?.toString().orEmpty(),
                mirror.latencyMs?.toString().orEmpty(),
            ).joinToString("\t")
        }

    fun decode(text: String): List<SlumMirror> =
        text.lineSequence()
            .mapNotNull(::decodeLine)
            .toList()

    private fun decodeLine(line: String): SlumMirror? {
        if (line.isBlank()) return null
        val fields = line.split('\t')
        if (fields.size != FIELD_COUNT) return null

        val service = MirrorService.entries.firstOrNull { it.name == fields[0] } ?: return null
        val url = fields[1]
        val host = fields[2]
        val status = SlumStatus.entries.firstOrNull { it.name == fields[3] } ?: return null
        val protection = Protection.entries.firstOrNull { it.name == fields[4] } ?: return null
        val httpStatus = fields[5].toIntOrNull()?.takeIf { it in HTTP_STATUS_RANGE }
        val latencyMs = fields[6].toLongOrNull()?.takeIf { it >= 0L }

        val parsed = (validator.validateStructure(url) as? UrlValidation.Valid)?.url ?: return null
        if (!parsed.host.equals(host, ignoreCase = true)) return null

        return SlumMirror(
            service = service,
            url = parsed.toString(),
            host = parsed.host,
            status = status,
            protection = protection,
            httpStatus = httpStatus,
            latencyMs = latencyMs,
        )
    }

    private const val FIELD_COUNT = 7
    private val HTTP_STATUS_RANGE = 100..599
    private val validator = SourceUrlValidator()
}
