package com.goldrift.librora.ui.cover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.goldrift.librora.core.design.LibroraBadgeShape
import com.goldrift.librora.core.design.LibroraIcons
import com.goldrift.librora.core.design.LibroraShapeBadge
import com.goldrift.librora.core.design.LocalEinkEnabled
import com.goldrift.librora.core.model.MediaType
import com.goldrift.librora.data.download.EmbeddedCover
import java.net.URI

sealed interface CoverPresentation {
    data class Embedded(val cover: EmbeddedCover) : CoverPresentation

    data class Remote(val url: String) : CoverPresentation

    data object Badge : CoverPresentation
}

fun coverPresentation(coverUrl: String?, embeddedCover: EmbeddedCover?): CoverPresentation {
    if (embeddedCover != null && embeddedCover.bytes.isNotEmpty()) {
        return CoverPresentation.Embedded(embeddedCover)
    }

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
    embeddedCover: EmbeddedCover?,
    mediaType: MediaType,
    einkGrayscaleCovers: Boolean,
    modifier: Modifier = Modifier,
) {
    val eink = LocalEinkEnabled.current
    val presentation = coverPresentation(coverUrl, embeddedCover)
    val model: Any? = when (presentation) {
        is CoverPresentation.Embedded -> presentation.cover.bytes
        is CoverPresentation.Remote -> presentation.url
        CoverPresentation.Badge -> null
    }
    var failed by remember(model) { mutableStateOf(false) }

    val grayscale = coverGrayscale(eink, einkGrayscaleCovers)
    val colorFilter = remember(grayscale) {
        if (grayscale) {
            ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
        } else {
            null
        }
    }

    BoxWithConstraints(modifier = modifier) {
        val isSquare = maxWidth == maxHeight
        val innerBadgeSize = minOf(maxWidth, maxHeight, 64.dp)
        val showImage = model != null && !failed
        if (isSquare && !showImage) {
            CoverBadge(mediaType = mediaType, badgeSize = maxWidth)
        } else {
            Surface(
                modifier = Modifier.fillMaxSize(),
                shape = if (eink) MaterialTheme.shapes.small else MaterialTheme.shapes.medium,
                color = if (eink) {
                    MaterialTheme.colorScheme.background
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                border = if (eink) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
            ) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CoverBadge(
                        mediaType = mediaType,
                        badgeSize = innerBadgeSize,
                    )
                    if (showImage) {
                        AsyncImage(
                            model = model,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            colorFilter = colorFilter,
                            onState = { if (it is AsyncImagePainter.State.Error) failed = true },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoverBadge(
    mediaType: MediaType,
    badgeSize: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
) {
    val isAudiobook = mediaType == MediaType.AUDIOBOOK
    val iconSize = (badgeSize.value * 0.48f).dp.coerceIn(18.dp, 30.dp)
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
        size = badgeSize,
        iconSize = iconSize,
        modifier = modifier,
    )
}
