package com.foxhole.guard.ui.cli.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.progressSemantics
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import com.foxhole.guard.ui.cli.CliType
import com.foxhole.guard.ui.cli.LocalCliColors
import kotlin.math.ceil

@Composable
internal fun CliStageProgress(
    stageLabel: String,
    completedStages: Int,
    totalStages: Int,
    running: Boolean,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
) {
    val colors = LocalCliColors.current
    val safeTotal = totalStages.coerceAtLeast(1)
    val safeCompleted = completedStages.coerceIn(0, safeTotal)
    val progressColor = if (color == Color.Unspecified) colors.accent else color
    val progressText = "$stageLabel · $safeCompleted/$safeTotal"
    if (running) {
        CliShimmerText(
            text = progressText,
            style = CliType.small,
            baseColor = progressColor,
            modifier = modifier.fillMaxWidth().testTag(CLI_STAGE_PROGRESS_TAG),
        )
    } else {
        Text(
            text = progressText,
            style = CliType.small,
            color = progressColor,
            modifier = modifier.fillMaxWidth().testTag(CLI_STAGE_PROGRESS_TAG),
        )
    }
}

@Composable
internal fun CliPixelProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    segmentCount: Int = CLI_PIXEL_PROGRESS_SEGMENTS,
) {
    val colors = LocalCliColors.current
    val safeTotal = segmentCount.coerceAtLeast(1)
    val safeFraction = fraction.coerceIn(0f, 1f)
    val completed =
        if (safeFraction <= 0f) 0 else ceil(safeFraction * safeTotal).toInt().coerceAtMost(safeTotal)
    CliPixelProgressSegments(
        completedSegments = completed,
        totalSegments = safeTotal,
        color = if (color == Color.Unspecified) colors.accent else color,
        modifier = modifier.testTag(CLI_PIXEL_PROGRESS_TAG),
    )
}

@Composable
internal fun CliPixelProgressBar(percent: Int, modifier: Modifier = Modifier) {
    val completed = percent.coerceIn(0, 100)
    CliPixelProgressSegments(
        completed,
        100,
        LocalCliColors.current.accent,
        modifier.progressSemantics(completed / 100f).testTag(CLI_PIXEL_PROGRESS_TAG)
    )
}

@Composable
private fun CliPixelProgressSegments(
    completedSegments: Int,
    totalSegments: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val fraction = completedSegments.toFloat() / totalSegments.coerceAtLeast(1)
    com.foxhole.guard.ui.motion.FoxProgressTrack(fraction, color, modifier)
}

internal const val CLI_STAGE_PROGRESS_TAG = "cli_stage_progress"
internal const val CLI_PIXEL_PROGRESS_TAG = "cli_pixel_progress"
private const val CLI_PIXEL_PROGRESS_SEGMENTS = 20
