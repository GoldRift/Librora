package com.goldrift.librora.ui.cover

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import com.goldrift.librora.core.design.LibroraBadgeShape
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraShapeBadge
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.model.MediaType
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import java.net.URI

sealed interface CoverPresentation {
    data class Stored(val uri: String) : CoverPresentation

    data class Remote(val url: String) : CoverPresentation

    data object Badge : CoverPresentation
}

fun coverPresentation(coverUrl: String?, storedUri: String?): CoverPresentation {
    val stored = storedUri?.trim()?.takeIf { it.isNotBlank() }
    if (stored != null) return CoverPresentation.Stored(stored)

    val url = coverUrl?.trim()?.takeIf { it.isNotBlank() } ?: return CoverPresentation.Badge
    val uri = try {
        URI(url)
    } catch (_: Exception) {
        return CoverPresentation.Badge
    }
    return if (uri.scheme.equals("https", ignoreCase = true) && uri.host != null) {
        CoverPresentation.Remote(url)
    } else {
        CoverPresentation.Badge
    }
}

fun coverGrayscale(einkEnabled: Boolean, einkGrayscaleCovers: Boolean): Boolean =
    einkEnabled && einkGrayscaleCovers

@Composable
fun LibroraCoverImage(
    coverUrl: String?,
    storedUri: String?,
    mediaType: MediaType,
    einkGrayscaleCovers: Boolean,
    modifier: Modifier = Modifier,
) {
    val presentation = coverPresentation(coverUrl, storedUri)
    val model = when (presentation) {
        is CoverPresentation.Stored -> presentation.uri
        is CoverPresentation.Remote -> presentation.url
        CoverPresentation.Badge -> null
    }
    if (model == null) {
        Box(modifier) { CoverBadge(mediaType, Modifier.matchParentSize()) }
        return
    }

    var failed by remember(model) { mutableStateOf(false) }
    if (failed) {
        Box(modifier) { CoverBadge(mediaType, Modifier.matchParentSize()) }
        return
    }

    val grayscale = coverGrayscale(LocalEinkEnabled.current, einkGrayscaleCovers)
    val colorFilter = remember(grayscale) {
        if (grayscale) {
            ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
        } else {
            null
        }
    }
    Box(modifier) {
        CoverBadge(mediaType, Modifier.matchParentSize())
        AsyncImage(
            model = model,
            contentDescription = null,
            modifier = Modifier.matchParentSize(),
            contentScale = ContentScale.Crop,
            colorFilter = colorFilter,
            onState = { if (it is AsyncImagePainter.State.Error) failed = true },
        )
    }
}

@Composable
private fun CoverBadge(mediaType: MediaType, modifier: Modifier = Modifier) {
    val isAudiobook = mediaType == MediaType.AUDIOBOOK
    LibroraShapeBadge(
        icon = if (isAudiobook) LibroraIcons.Headphones else LibroraIcons.AutoStories,
        badgeShape = if (isAudiobook) LibroraBadgeShape.Sunny else LibroraBadgeShape.Clover,
        containerColor = if (isAudiobook) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.primaryContainer
        },
        contentColor = if (isAudiobook) {
            MaterialTheme.colorScheme.onTertiaryContainer
        } else {
            MaterialTheme.colorScheme.onPrimaryContainer
        },
        modifier = modifier,
    )
}
