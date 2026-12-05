package com.goldrift.librora.ui.eink

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.goldrift.librora.R
import com.goldrift.librora.core.design.LocalEinkEnabled

enum class ProgressPresentation {
    ExpressiveIndicator,
    EinkText,
}

fun progressPresentation(eink: Boolean): ProgressPresentation =
    if (eink) ProgressPresentation.EinkText else ProgressPresentation.ExpressiveIndicator

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraProgress(progress: Float, modifier: Modifier = Modifier) {
    val clamped = progress.coerceIn(0f, 1f)
    when (progressPresentation(LocalEinkEnabled.current)) {
        ProgressPresentation.EinkText -> Text(
            text = stringResource(R.string.progress_percent, einkProgressPercent(clamped)),
            modifier = modifier,
            style = MaterialTheme.typography.bodyLarge,
        )

        ProgressPresentation.ExpressiveIndicator -> LinearWavyProgressIndicator(
            progress = { clamped },
            modifier = modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun LibroraLoadingIndicator(modifier: Modifier = Modifier) {
    when (progressPresentation(LocalEinkEnabled.current)) {
        ProgressPresentation.EinkText -> Text(
            text = stringResource(R.string.loading_label),
            modifier = modifier,
            style = MaterialTheme.typography.bodyLarge,
        )

        ProgressPresentation.ExpressiveIndicator -> ContainedLoadingIndicator(modifier = modifier)
    }
}
