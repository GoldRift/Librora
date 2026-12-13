package com.goldrift.librora.domain.library

import androidx.room.withTransaction
import com.goldrift.librora.core.database.Asset
import com.goldrift.librora.core.database.AssetSource
import com.goldrift.librora.core.database.LibroraDatabase
import com.goldrift.librora.core.database.SourceState
import com.goldrift.librora.core.database.Tag
import com.goldrift.librora.core.database.WorkTag
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId
import com.goldrift.librora.core.security.Redactor
import com.goldrift.librora.data.download.DownloadMimeTypes
import com.goldrift.librora.data.download.SafeDocumentRequest
import com.goldrift.librora.data.download.SafeDocumentResult
import com.goldrift.librora.data.download.SafeDocumentWriter
import com.goldrift.librora.data.download.StorageFolder
import com.goldrift.librora.data.extensions.ExtensionSettingsRepository
import com.goldrift.librora.data.settings.AppearanceMode
import com.goldrift.librora.data.settings.BackupMode
import com.goldrift.librora.data.settings.EinkMode
import com.goldrift.librora.data.settings.LibroraSettings
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException

data class BackupImportReport(
    val lines: List<String>,
    val refused: Boolean = false,
)

private class BackupSettings(
    val downloadConcurrency: Int?,
    val downloadWifiOnly: Boolean?,
    val einkMode: EinkMode?,
    val einkGrayscaleCovers: Boolean?,
    val appearanceMode: AppearanceMode?,
    val dynamicColor: Boolean?,
    val automaticUpdateCheck: Boolean?,
    val legacyAbbBaseUrl: String?,
    val legalNoticeAccepted: Boolean?,
)

private class BackupFileEntry(val contentKey: String, val entry: String, val fileName: String)

private class BackupMetadata(
    val mode: BackupMode,
    val works: List<com.goldrift.librora.core.database.Work>,
    val assets: List<Asset>,
    val sources: List<AssetSource>,
    val tags: List<Tag>,
    val workTags: List<WorkTag>,
    val sourceStates: List<SourceState>,
    val settings: BackupSettings?,
    val files: List<BackupFileEntry>,
)

private class MetadataRefusal(val refusalLine: String) : Exception(refusalLine)

/**
 * Imports a plain ZIP backup container (see BackupExporter for the shape). Malformed or
 * unsupported containers are refused with zero Room and folder writes; the incoming stream is
 * copied to a temp file that is deleted on every outcome.
 */
fun interface BackupImport {
    suspend fun import(input: InputStream): BackupImportReport
}

class BackupImporter(
    private val database: LibroraDatabase,
    private val writer: SafeDocumentWriter,
    private val folder: StorageFolder,
    private val settings: LibroraSettings,
    private val extensionSettings: ExtensionSettingsRepository,
    private val tempFile: () -> File,
    private val filesImporter: BackupFileImporter,
) : BackupImport {
    override suspend fun import(input: InputStream): BackupImportReport {
        val temp = try {
            tempFile()
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            return refused("backup: Refused, backup could not be read")
        }
        try {
            try {
                temp.outputStream().use { input.copyTo(it) }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                return refused("backup: Refused, backup could not be read")
            }
            val zip = try {
                ZipFile(temp)
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                return refused("backup: Refused, not a ZIP archive")
            }
            return zip.use { importZip(it) }
        } finally {
            runCatching { temp.delete() }
        }
    }

    private suspend fun importZip(zip: ZipFile): BackupImportReport {
        val entries = zip.entries().toList()
        val fileEntries = entries.filter { !it.isDirectory && it.name.startsWith("files/") }
        val metadata = try {
            parseMetadata(zip)
        } catch (failure: MetadataRefusal) {
            return refused(failure.refusalLine)
        }
        if (metadata == null) {
            if (fileEntries.isEmpty()) {
                return refused("backup: Refused, no backup files found")
            }
            if (!folder.isAccessible()) {
                return refused("backup: Refused, library folder is inaccessible")
            }
            val lines = mutableListOf<String>()
            for (entry in fileEntries) {
                val outcome = zip.getInputStream(entry).use { stream ->
                    filesImporter.importStream(entry.name, stream)
                }
                lines += importOutcomeLine(outcome)
            }
            return BackupImportReport(lines)
        }

        val hasFiles = metadata.mode == BackupMode.BOTH && metadata.files.isNotEmpty()
        if (hasFiles && !folder.isAccessible()) {
            return refused("backup: Refused, library folder is inaccessible")
        }

        val lines = mutableListOf<String>()
        val placedUri = mutableMapOf<String, String>()
        if (metadata.mode == BackupMode.BOTH) {
            placeFiles(zip, metadata, placedUri, lines)
        }

        try {
            database.withTransaction { merge(metadata, placedUri) }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            for (uri in placedUri.values) runCatching { writer.delete(uri) }
            return refused("backup: Refused, import could not be completed")
        }
        applySettings(metadata.settings)
        return BackupImportReport(lines)
    }

    private fun refused(line: String): BackupImportReport =
        BackupImportReport(listOf(line), refused = true)

    private suspend fun placeFiles(
        zip: ZipFile,
        metadata: BackupMetadata,
        placedUri: MutableMap<String, String>,
        lines: MutableList<String>,
    ) {
        val assetsByKey = metadata.assets.associateBy { it.contentKey }
        for (file in metadata.files) {
            val asset = assetsByKey[file.contentKey]
            if (asset == null) {
                lines += file.fileName + ": Missing"
                continue
            }
            if (database.assetDao().getByContentKey(file.contentKey) != null) {
                lines += file.fileName + ": Already in library"
                continue
            }
            val entry = zip.getEntry(file.entry)
            if (entry == null) {
                lines += file.fileName + ": Missing"
                continue
            }
            var temp: File? = null
            try {
                temp = tempFile()
                zip.getInputStream(entry).use { stream ->
                    temp.outputStream().use { stream.copyTo(it) }
                }
                val written = writer.write(
                    temp,
                    SafeDocumentRequest(
                        file.fileName,
                        temp.length(),
                        DownloadMimeTypes.of(asset.format),
                    ),
                )
                when (written) {
                    is SafeDocumentResult.Written -> {
                        placedUri[file.contentKey] = written.uri
                        lines += file.fileName + ": Placed"
                    }
                    is SafeDocumentResult.Failed ->
                        lines += file.fileName + ": Refused " + Redactor.redactText(written.message)
                    is SafeDocumentResult.Revoked -> lines += file.fileName + ": Missing"
                }
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                lines += file.fileName + ": Missing"
            } finally {
                temp?.let { runCatching { it.delete() } }
            }
        }
    }

    private suspend fun merge(metadata: BackupMetadata, placedUri: Map<String, String>) {
        val existingWorks = database.workDao().getAll().associateBy { it.id }
        val existingAssets = database.assetDao().getAll()
        val existingAssetsByKey = existingAssets.associateBy { it.contentKey }
        val existingAssetsById = existingAssets.associateBy { it.id }
        val existingSources = database.assetSourceDao().getAll()
        val existingTags = database.tagDao().getAll()

        // Rule 3 mapping, computed before any insert: a backup Work whose assets all matched
        // existing assets under other Works is not inserted; its tags union onto the Work of
        // its first matched asset (backup asset order) instead.
        val workMapping = mutableMapOf<String, String>()
        for (work in metadata.works) {
            val backupAssets = metadata.assets.filter { it.workId == work.id }
            val matched = backupAssets.mapNotNull { existingAssetsByKey[it.contentKey] }
            val gainsNew = backupAssets.any { it.contentKey !in existingAssetsByKey }
            workMapping[work.id] = when {
                work.id in existingWorks -> work.id
                backupAssets.isNotEmpty() && !gainsNew && matched.isNotEmpty() &&
                    matched.all { it.workId != work.id } -> matched.first().workId
                else -> work.id
            }
        }
        for (work in metadata.works) {
            if (workMapping[work.id] == work.id && work.id !in existingWorks) {
                database.workDao().insert(work)
            }
        }

        // Tags (rule 5 mapping) are resolved before work tags below.
        val tagsById = existingTags.associateBy { it.id }.toMutableMap()
        val tagsByLowerName = existingTags.associateBy { it.name.lowercase(Locale.ROOT) }.toMutableMap()
        val tagMapping = mutableMapOf<String, String>()
        for (tag in metadata.tags) {
            val existingById = tagsById[tag.id]
            val existingByName = tagsByLowerName[tag.name.lowercase(Locale.ROOT)]
            when {
                existingById != null -> tagMapping[tag.id] = existingById.id
                existingByName != null -> tagMapping[tag.id] = existingByName.id
                else -> {
                    database.tagDao().insert(tag)
                    tagsById[tag.id] = tag
                    tagsByLowerName[tag.name.lowercase(Locale.ROOT)] = tag
                    tagMapping[tag.id] = tag.id
                }
            }
        }

        val assetTarget = mutableMapOf<String, String>()
        val assetIsNew = mutableMapOf<String, Boolean>()
        val insertedAssetIds = mutableMapOf<String, String>()
        for (backupAsset in metadata.assets) {
            val existing = existingAssetsByKey[backupAsset.contentKey]
            if (existing != null) {
                assetTarget[backupAsset.id] = existing.id
                assetIsNew[backupAsset.id] = false
                continue
            }
            val idCollision = existingAssetsById[backupAsset.id] != null ||
                (insertedAssetIds[backupAsset.id]?.let { it != backupAsset.contentKey } ?: false)
            val newId = if (idCollision) UUID.randomUUID().toString() else backupAsset.id
            insertedAssetIds[newId] = backupAsset.contentKey
            val placed = placedUri[backupAsset.contentKey]
            val (localUri, localState) = when {
                metadata.mode == BackupMode.BOTH && placed != null -> placed to LocalState.READY
                metadata.mode == BackupMode.BOTH -> null to LocalState.REMOTE
                else -> backupAsset.localUri to backupAsset.localState
            }
            database.assetDao().insert(
                backupAsset.copy(
                    id = newId,
                    workId = workMapping[backupAsset.workId] ?: backupAsset.workId,
                    localUri = localUri,
                    localState = localState,
                ),
            )
            assetTarget[backupAsset.id] = newId
            assetIsNew[backupAsset.id] = true
        }

        val sourceTriples = existingSources.map { Triple(it.assetId, it.sourceId, it.sourceRef) }.toMutableSet()
        val sourceIds = existingSources.map { it.id }.toMutableSet()
        for (source in metadata.sources) {
            val targetAssetId = assetTarget[source.assetId] ?: continue
            val triple = Triple(targetAssetId, source.sourceId, source.sourceRef)
            if (triple in sourceTriples) continue
            val newId = if (source.id in sourceIds) UUID.randomUUID().toString() else source.id
            sourceIds += newId
            sourceTriples += triple
            database.assetSourceDao().insert(
                source.copy(
                    id = newId,
                    assetId = targetAssetId,
                    sourceUrl = source.sourceUrl?.let { Redactor.redactText(it) },
                    isPrimary = if (assetIsNew[source.assetId] == true) source.isPrimary else false,
                ),
            )
        }

        for (workTag in metadata.workTags) {
            val targetWork = workMapping[workTag.workId] ?: continue
            val targetTag = tagMapping[workTag.tagId] ?: continue
            database.tagDao().addToWork(WorkTag(workId = targetWork, tagId = targetTag))
        }

        for (state in metadata.sourceStates) {
            database.sourceStateDao().upsert(
                state.copy(lastError = state.lastError?.let { Redactor.redactText(it) }),
            )
        }
    }

    private suspend fun applySettings(parsed: BackupSettings?) {
        if (parsed == null) return
        parsed.downloadConcurrency?.let { settings.setDownloadConcurrency(it) }
        parsed.downloadWifiOnly?.let { settings.setDownloadWifiOnly(it) }
        parsed.einkMode?.let { settings.setEinkMode(it) }
        parsed.einkGrayscaleCovers?.let { settings.setEinkGrayscaleCovers(it) }
        parsed.appearanceMode?.let { settings.setAppearanceMode(it) }
        parsed.dynamicColor?.let { settings.setDynamicColor(it) }
        parsed.automaticUpdateCheck?.let { settings.setAutomaticUpdateCheck(it) }
        parsed.legacyAbbBaseUrl?.let { extensionSettings.setLegacyAbbBaseUrl(it) }
        // The legal notice can only be accepted, never unset, so a false manifest value is a no-op.
        if (parsed.legalNoticeAccepted == true) settings.acceptLegalNotice()
    }

    private fun parseMetadata(zip: ZipFile): BackupMetadata? {
        val entry = zip.getEntry("metadata.json") ?: return null
        val text = try {
            zip.getInputStream(entry).use { it.readBytes().decodeToString() }
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            throw MetadataRefusal("backup: Refused, backup metadata could not be read")
        }
        return try {
            parseMetadataText(text)
        } catch (failure: MetadataRefusal) {
            throw failure
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            throw MetadataRefusal("backup: Refused, backup metadata could not be read")
        }
    }

    private fun parseMetadataText(text: String): BackupMetadata {
        val root = JsonParser.parseString(text).asJsonObject
        val version = root.req("formatVersion")
        if (!version.isJsonPrimitive || !version.asJsonPrimitive.isNumber || version.asInt != 1) {
            throw MetadataRefusal("backup: Refused, unsupported backup format version")
        }
        val mode = try {
            BackupMode.valueOf(root.reqString("mode"))
        } catch (failure: Exception) {
            throw MetadataRefusal("backup: Refused, backup metadata could not be read")
        }
        val works = root.reqArray("works").map { obj ->
            com.goldrift.librora.core.database.Work(
                id = obj.reqString("id"),
                title = obj.reqRedactedString("title"),
                createdAt = obj.reqLong("createdAt"),
                updatedAt = obj.reqLong("updatedAt"),
                sortTitle = obj.optRedactedString("sortTitle"),
                author = obj.optRedactedString("author"),
                narrator = obj.optRedactedString("narrator"),
                description = obj.optRedactedString("description"),
                coverUrl = obj.optRedactedString("coverUrl"),
                language = obj.optRedactedString("language"),
                year = obj.optInt("year"),
                publisher = obj.optRedactedString("publisher"),
                metadataJson = obj.optRedactedString("metadataJson"),
                metadataSource = obj.optRedactedString("metadataSource"),
            )
        }
        val assets = root.reqArray("assets").map { obj ->
            Asset(
                id = obj.reqString("id"),
                workId = obj.reqString("workId"),
                mediaType = MediaType.fromStorageValue(obj.reqString("mediaType")),
                format = AssetFormat.fromStorageValue(obj.reqString("format")),
                canonicalHashType = HashType.fromStorageValue(obj.reqString("canonicalHashType")),
                canonicalHashValue = obj.optString("canonicalHashValue"),
                contentKey = obj.reqString("contentKey"),
                createdAt = obj.reqLong("createdAt"),
                updatedAt = obj.reqLong("updatedAt"),
                fileMd5 = obj.optString("fileMd5"),
                fileSha256 = obj.optString("fileSha256"),
                sizeBytes = obj.optLong("sizeBytes"),
                durationSeconds = obj.optLong("durationSeconds"),
                bitrate = obj.optInt("bitrate"),
                localUri = obj.optRedactedString("localUri"),
                localState = LocalState.fromStorageValue(obj.reqString("localState")),
            )
        }
        val sources = root.reqArray("assetSources").map { obj ->
            AssetSource(
                id = obj.reqString("id"),
                assetId = obj.reqString("assetId"),
                sourceId = SourceId(obj.reqString("sourceId")),
                sourceRef = obj.reqRedactedString("sourceRef"),
                hashType = HashType.fromStorageValue(obj.reqString("hashType")),
                firstSeenAt = obj.reqLong("firstSeenAt"),
                lastSeenAt = obj.reqLong("lastSeenAt"),
                sourceUrl = obj.optRedactedString("sourceUrl"),
                hashValue = obj.optString("hashValue"),
                isPrimary = obj.reqBoolean("isPrimary"),
            )
        }
        val tags = root.reqArray("tags").map { obj ->
            Tag(id = obj.reqString("id"), name = obj.reqRedactedString("name"))
        }
        val workTags = root.reqArray("workTags").map { obj ->
            WorkTag(workId = obj.reqString("workId"), tagId = obj.reqString("tagId"))
        }
        val sourceStates = root.reqArray("sourceStates").map { obj ->
            SourceState(
                sourceId = SourceId(obj.reqString("sourceId")),
                enabled = obj.reqBoolean("enabled"),
                health = obj.optRedactedString("health") ?: SourceState.UNKNOWN_HEALTH,
                lastError = obj.optRedactedString("lastError"),
                lastSuccess = obj.optLong("lastSuccess"),
                parserVersion = obj.optRedactedString("parserVersion"),
            )
        }
        val files = root.reqArray("files").map { obj ->
            BackupFileEntry(
                contentKey = obj.reqString("contentKey"),
                entry = obj.reqString("entry"),
                fileName = obj.reqRedactedString("fileName"),
            )
        }
        val settings = parseSettings(root.get("settings"))
        return BackupMetadata(mode, works, assets, sources, tags, workTags, sourceStates, settings, files)
    }

    private fun parseSettings(element: JsonElement?): BackupSettings? {
        if (element == null || element.isJsonNull) return null
        val obj = element.asJsonObject
        return BackupSettings(
            downloadConcurrency = obj.optInt("downloadConcurrency"),
            downloadWifiOnly = obj.optBoolean("downloadWifiOnly"),
            einkMode = obj.get("einkMode")?.takeIf { !it.isJsonNull }?.let { EinkMode.fromStorageValue(it.asString) },
            einkGrayscaleCovers = obj.optBoolean("einkGrayscaleCovers"),
            appearanceMode = obj.get("appearanceMode")?.takeIf { !it.isJsonNull }?.let { AppearanceMode.fromStorageValue(it.asString) },
            dynamicColor = obj.optBoolean("dynamicColor"),
            automaticUpdateCheck = obj.optBoolean("automaticUpdateCheck"),
            legacyAbbBaseUrl = obj.optRedactedString("abbBaseUrl"),
            legalNoticeAccepted = obj.optBoolean("legalNoticeAccepted"),
        )
    }

    // FILES_ONLY entry names come from the ZIP itself, so the report surface redacts them here.
    private fun importOutcomeLine(outcome: ImportOutcome): String = when (outcome) {
        is ImportOutcome.Imported -> Redactor.redactText(outcome.fileName) + ": Imported"
        is ImportOutcome.Linked -> Redactor.redactText(outcome.fileName) + ": Linked"
        is ImportOutcome.AlreadyHeld -> Redactor.redactText(outcome.fileName) + ": Already in library"
        is ImportOutcome.Refused -> Redactor.redactText(outcome.fileName) + ": " + Redactor.redactText(outcome.reason)
    }
}

private fun JsonObject.req(name: String): JsonElement =
    get(name) ?: throw MetadataRefusal("backup: Refused, backup metadata could not be read")

private fun JsonObject.reqString(name: String): String {
    val element = req(name)
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
        throw MetadataRefusal("backup: Refused, backup metadata could not be read")
    }
    return element.asString
}

// Free-text fields are redacted at this parse sink, mirroring the exporter's redacted()
// serialization: a crafted backup must not persist secrets the exporter would have stripped.
// Hash identifiers (contentKey, *HashValue, fileMd5/fileSha256) stay verbatim; they are public.

private fun JsonObject.reqRedactedString(name: String): String = Redactor.redactText(reqString(name))

private fun JsonObject.optRedactedString(name: String): String? =
    optString(name)?.let { Redactor.redactText(it) }

private fun JsonObject.optString(name: String): String? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
        throw MetadataRefusal("backup: Refused, backup metadata could not be read")
    }
    return element.asString
}

private fun JsonObject.reqLong(name: String): Long {
    val element = req(name)
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
        throw MetadataRefusal("backup: Refused, backup metadata could not be read")
    }
    return element.asLong
}

private fun JsonObject.optLong(name: String): Long? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
        throw MetadataRefusal("backup: Refused, backup metadata could not be read")
    }
    return element.asLong
}

private fun JsonObject.optInt(name: String): Int? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
        throw MetadataRefusal("backup: Refused, backup metadata could not be read")
    }
    return element.asInt
}

private fun JsonObject.reqBoolean(name: String): Boolean {
    val element = req(name)
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isBoolean) {
        throw MetadataRefusal("backup: Refused, backup metadata could not be read")
    }
    return element.asBoolean
}

private fun JsonObject.optBoolean(name: String): Boolean? {
    val element = get(name) ?: return null
    if (element.isJsonNull) return null
    if (!element.isJsonPrimitive || !element.asJsonPrimitive.isBoolean) {
        throw MetadataRefusal("backup: Refused, backup metadata could not be read")
    }
    return element.asBoolean
}

private fun JsonObject.reqArray(name: String): List<JsonObject> {
    val element = req(name)
    if (!element.isJsonArray) {
        throw MetadataRefusal("backup: Refused, backup metadata could not be read")
    }
    return element.asJsonArray.map { it.asJsonObject }
}