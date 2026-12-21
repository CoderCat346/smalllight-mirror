package page.farba.smalllight.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import page.farba.smalllight.R
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.ui.theme.Ink
import page.farba.smalllight.ui.theme.PaperMuted

@StringRes
fun CompressionMode.labelRes(): Int = when (this) {
    CompressionMode.SpaceSaver -> R.string.mode_space_saver
    CompressionMode.SuperSaver -> R.string.mode_super_saver
}

/**
 * Two modes, one control. Super saver is deliberately not a silent toggle:
 * the caller is expected to confirm before switching to it.
 */
@Composable
fun ModeSelector(
    mode: CompressionMode,
    onModeChange: (CompressionMode) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(30.dp))
            .background(MaterialTheme.colorScheme.surface)
            .padding(4.dp),
    ) {
        CompressionMode.entries.forEach { candidate ->
            val selected = candidate == mode
            val background by animateColorAsState(
                targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                label = "modeBackground",
            )
            val content by animateColorAsState(
                targetValue = if (selected) Ink else PaperMuted,
                label = "modeContent",
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(26.dp))
                    .background(background)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onModeChange(candidate) }
                    .padding(vertical = 12.dp, horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(candidate.labelRes()),
                    style = MaterialTheme.typography.labelLarge,
                    color = content,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
