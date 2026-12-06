package com.goldrift.librora.core.database

import androidx.room.TypeConverter
import com.goldrift.librora.core.model.AssetFormat
import com.goldrift.librora.core.model.DownloadKind
import com.goldrift.librora.core.model.DownloadState
import com.goldrift.librora.core.model.HashType
import com.goldrift.librora.core.model.LocalState
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.core.model.SourceId

class LibroraTypeConverters {
    @TypeConverter
    fun mediaTypeToString(value: MediaType): String = value.storageValue

    @TypeConverter
    fun stringToMediaType(value: String): MediaType = MediaType.fromStorageValue(value)

    @TypeConverter
    fun assetFormatToString(value: AssetFormat): String = value.storageValue

    @TypeConverter
    fun stringToAssetFormat(value: String): AssetFormat = AssetFormat.fromStorageValue(value)

    @TypeConverter
    fun hashTypeToString(value: HashType): String = value.storageValue

    @TypeConverter
    fun stringToHashType(value: String): HashType = HashType.fromStorageValue(value)

    @TypeConverter
    fun localStateToString(value: LocalState): String = value.storageValue

    @TypeConverter
    fun stringToLocalState(value: String): LocalState = LocalState.fromStorageValue(value)

    @TypeConverter
    fun sourceIdToString(value: SourceId): String = value.storageValue

    @TypeConverter
    fun stringToSourceId(value: String): SourceId = SourceId.fromStorageValue(value)

    @TypeConverter
    fun downloadKindToString(value: DownloadKind): String = value.storageValue

    @TypeConverter
    fun stringToDownloadKind(value: String): DownloadKind = DownloadKind.fromStorageValue(value)

    @TypeConverter
    fun downloadStateToString(value: DownloadState): String = value.storageValue

    @TypeConverter
    fun stringToDownloadState(value: String): DownloadState = DownloadState.fromStorageValue(value)
}
