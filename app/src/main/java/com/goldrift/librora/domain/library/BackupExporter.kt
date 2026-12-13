package com.goldrift.librora.domain.library

import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.Work
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.ContentKey
import com.goldrift.librora.core.model.LibraryFilename
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.data.settings.LibroraSettingsSnapshot
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException

class BackupExportException(message: String) : Exception(message)

data class BackupExportReport(
    val mode: BackupMode,
    val works: Int,
    val assets: Int,
    val assetSources: Int,
    val tags: Int,
    val workTags: Int,
    val sourceStates: Int,
    val filesWritten: Int,
    val skippedFileNames: List<String>,
    val lines: List<String>,
)

/**
 * Streaming ZIP backup exporter. It takes no key store or download-job access, so the TorBox
 * key, presigned URLs in job errors, and the download folder URI are structurally absent.
 */
fun interface BackupExport {
    suspend fun export(output: OutputStream, mode: BackupMode, settings: LibroraSettingsSnapshot): BackupExportReport
}

class BackupExporter(
    private val database: LibroraDatabase,
    private val openDocument: suspend (uri: String) -> InputStream?,
    private val now: () -> Long = { System.currentTimeMillis() },
) : BackupExport {
    private class OpenedFile(
        val asset: Asset,
        val stream: InputStream,
        val entry: String,
        val fileName: String,
    )

    override suspend fun export(
        output: OutputStream,
        mode: BackupMode,
        settings: LibroraSettingsSnapshot,
    ): BackupExportReport {
        val wantsFiles = mode != BackupMode.METADATA_ONLY
        val wantsMetadata = mode != BackupMode.FILES_ONLY

        // Works are always read: FILES_ONLY still derives file names for its entries and skips.
        val works = database.workDao().getAll()
        val assets = database.assetDao().getAll()
        val assetSources = if (wantsMetadata) database.assetSourceDao().getAll() else emptyList()
        val tags = if (wantsMetadata) database.tagDao().getAll() else emptyList()
        val workTags = if (wantsMetadata) database.tagDao().getAllWorkTags() else emptyList()
        val sourceStates = if (wantsMetadata) database.sourceStateDao().getAll() else emptyList()
        val worksById = works.associateBy { it.id }

        val opened = mutableListOf<OpenedFile>()
        val skippedFileNames = mutableListOf<String>()
        if (wantsFiles) {
            var number = 0
            for (asset in assets) {
                if (asset.localState != LocalState.READY) continue
                val uri = asset.localUri ?: continue
                val fileName = fileNameFor(asset, worksById[asset.workId])
                val stream = try {
                    openDocument(uri)
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    null
                }
                if (stream == null) {
                    skippedFileNames += fileName
                    continue
                }
                number += 1
                val extension = asset.format.storageValue.lowercase(Locale.ROOT)
                val entry = "files/" + number.toString().padStart(4, '0') + "." + extension
                opened += OpenedFile(asset, stream, entry, fileName)
            }
            if (mode == BackupMode.FILES_ONLY && opened.isEmpty()) {
                throw BackupExportException("FILES_ONLY backup refused: no held files could be opened")
            }
        }

        try {
            // finish() (not close()) so the caller's stream stays open.
            val zip = ZipOutputStream(output)
            if (wantsMetadata) {
                val metadata = metadataJson(mode, settings, works, assets, assetSources, tags, workTags, sourceStates, opened)
                zip.putNextEntry(ZipEntry("metadata.json"))
                zip.write(metadata)
                zip.closeEntry()
            }
            for (file in opened) {
                zip.putNextEntry(ZipEntry(file.entry))
                file.stream.copyTo(zip)
                zip.closeEntry()
            }
            zip.finish()
            zip.flush()
        } finally {
            opened.forEach { runCatching { it.stream.close() } }
        }

        val lines = mutableListOf<String>()
        if (wantsMetadata) lines += "metadata.json: Exported"
        for (file in opened) lines += "${file.fileName}: Exported"
        for (name in skippedFileNames) lines += "$name: Skipped, document could not be opened"

        return BackupExportReport(
            mode = mode,
            works = if (wantsMetadata) works.size else 0,
            assets = if (wantsMetadata) assets.size else 0,
            assetSources = assetSources.size,
            tags = tags.size,
            workTags = workTags.size,
            sourceStates = sourceStates.size,
            filesWritten = opened.size,
            skippedFileNames = skippedFileNames.toList(),
            lines = lines.toList(),
        )
    }

    private fun fileNameFor(asset: Asset, work: Work?): String {
        val hash = try {
            ContentKey.parse(asset.contentKey).hashFragment()
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            asset.canonicalHashValue ?: asset.id
        }
        // Derived from the redacted work fields so a secret in a title cannot leak via the name.
        return LibraryFilename.create(
            author = work?.author?.let { Redactor.redactText(it) },
            title = work?.title?.let { Redactor.redactText(it) }.orEmpty(),
            year = work?.year,
            extension = asset.format.storageValue.lowercase(Locale.ROOT),
            hash = hash,
        )
    }

    private fun metadataJson(
        mode: BackupMode,
        settings: LibroraSettingsSnapshot,
        works: List<Work>,
        assets: List<Asset>,
        assetSources: List<AssetSource>,
        tags: List<Tag>,
        workTags: List<WorkTag>,
        sourceStates: List<SourceState>,
        opened: List<OpenedFile>,
    ): ByteArray {
        val root = JsonObject()
        root.addProperty("formatVersion", 1)
        root.addProperty("exportedAt", now())
        root.addProperty("mode", mode.name)

        val worksArray = JsonArray()
        for (work in works) {
            val obj = JsonObject()
            obj.addProperty("id", work.id)
            obj.redacted("title", work.title)
            obj.addProperty("createdAt", work.createdAt)
            obj.addProperty("updatedAt", work.updatedAt)
            obj.redacted("sortTitle", work.sortTitle)
            obj.redacted("author", work.author)
            obj.redacted("narrator", work.narrator)
            obj.redacted("description", work.description)
            obj.redacted("coverUrl", work.coverUrl)
            obj.redacted("language", work.language)
            obj.nullableLong("year", work.year?.toLong())
            obj.redacted("publisher", work.publisher)
            obj.redacted("metadataJson", work.metadataJson)
            obj.redacted("metadataSource", work.metadataSource)
            worksArray.add(obj)
        }
        root.add("works", worksArray)

        val assetsArray = JsonArray()
        for (asset in assets) {
            val obj = JsonObject()
            obj.addProperty("id", asset.id)
            obj.addProperty("workId", asset.workId)
            obj.addProperty("mediaType", asset.mediaType.storageValue)
            obj.addProperty("format", asset.format.storageValue)
            obj.addProperty("canonicalHashType", asset.canonicalHashType.storageValue)
            obj.nullableString("canonicalHashValue", asset.canonicalHashValue)
            obj.addProperty("contentKey", asset.contentKey)
            obj.addProperty("createdAt", asset.createdAt)
            obj.addProperty("updatedAt", asset.updatedAt)
            obj.nullableString("fileMd5", asset.fileMd5)
            obj.nullableString("fileSha256", asset.fileSha256)
            obj.nullableLong("sizeBytes", asset.sizeBytes)
            obj.nullableLong("durationSeconds", asset.durationSeconds)
            obj.nullableLong("bitrate", asset.bitrate?.toLong())
            obj.redacted("localUri", asset.localUri)
            obj.addProperty("localState", asset.localState.storageValue)
            assetsArray.add(obj)
        }
        root.add("assets", assetsArray)

        val sourcesArray = JsonArray()
        for (source in assetSources) {
            val obj = JsonObject()
            obj.addProperty("id", source.id)
            obj.addProperty("assetId", source.assetId)
            obj.addProperty("sourceId", source.sourceId.storageValue)
            obj.redacted("sourceRef", source.sourceRef)
            obj.addProperty("hashType", source.hashType.storageValue)
            obj.addProperty("firstSeenAt", source.firstSeenAt)
            obj.addProperty("lastSeenAt", source.lastSeenAt)
            obj.redacted("sourceUrl", source.sourceUrl)
            obj.redacted("hashValue", source.hashValue)
            obj.addProperty("isPrimary", source.isPrimary)
            sourcesArray.add(obj)
        }
        root.add("assetSources", sourcesArray)

        val tagsArray = JsonArray()
        for (tag in tags) {
            val obj = JsonObject()
            obj.addProperty("id", tag.id)
            obj.redacted("name", tag.name)
            tagsArray.add(obj)
        }
        root.add("tags", tagsArray)

        val workTagsArray = JsonArray()
        for (workTag in workTags) {
            val obj = JsonObject()
            obj.addProperty("workId", workTag.workId)
            obj.addProperty("tagId", workTag.tagId)
            workTagsArray.add(obj)
        }
        root.add("workTags", workTagsArray)

        val statesArray = JsonArray()
        for (state in sourceStates) {
            val obj = JsonObject()
            obj.addProperty("sourceId", state.sourceId.storageValue)
            obj.addProperty("enabled", state.enabled)
            obj.redacted("health", state.health)
            obj.redacted("lastError", state.lastError)
            obj.nullableLong("lastSuccess", state.lastSuccess)
            obj.redacted("parserVersion", state.parserVersion)
            statesArray.add(obj)
        }
        root.add("sourceStates", statesArray)

        val settingsObj = JsonObject()
        settingsObj.addProperty("downloadConcurrency", settings.downloadConcurrency)
        settingsObj.addProperty("downloadWifiOnly", settings.downloadWifiOnly)
        settingsObj.addProperty("einkMode", settings.einkMode.storageValue)
        settingsObj.addProperty("einkGrayscaleCovers", settings.einkGrayscaleCovers)
        settingsObj.addProperty("appearanceMode", settings.appearanceMode.storageValue)
        settingsObj.addProperty("dynamicColor", settings.dynamicColor)
        settingsObj.addProperty("automaticUpdateCheck", settings.automaticUpdateCheck)
        settingsObj.redacted("abbBaseUrl", settings.abbBaseUrl)
        settingsObj.addProperty("legalNoticeAccepted", settings.legalNoticeAccepted)
        root.add("settings", settingsObj)

        val filesArray = JsonArray()
        for (file in opened) {
            val obj = JsonObject()
            obj.addProperty("contentKey", file.asset.contentKey)
            obj.addProperty("entry", file.entry)
            obj.addProperty("fileName", file.fileName)
            filesArray.add(obj)
        }
        root.add("files", filesArray)

        return GsonBuilder().disableHtmlEscaping().serializeNulls().create().toJson(root).toByteArray(Charsets.UTF_8)
    }

    private fun JsonObject.redacted(name: String, value: String?) {
        if (value == null) add(name, JsonNull.INSTANCE) else addProperty(name, Redactor.redactText(value))
    }

    private fun JsonObject.nullableString(name: String, value: String?) {
        if (value == null) add(name, JsonNull.INSTANCE) else addProperty(name, value)
    }

    private fun JsonObject.nullableLong(name: String, value: Long?) {
        if (value == null) add(name, JsonNull.INSTANCE) else addProperty(name, value)
    }
}