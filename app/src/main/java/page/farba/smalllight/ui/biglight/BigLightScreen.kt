package page.farba.smalllight.ui.biglight

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import page.farba.smalllight.R
import page.farba.smalllight.core.SizeFormat
import page.farba.smalllight.data.StorageAccess
import page.farba.smalllight.service.EnhanceState
import page.farba.smalllight.core.RunGuards
import page.farba.smalllight.ui.components.AppBar
import page.farba.smalllight.ui.theme.Amber
import page.farba.smalllight.ui.theme.Danger
import page.farba.smalllight.ui.theme.Ink
import page.farba.smalllight.ui.theme.Outline
import page.farba.smalllight.ui.theme.Paper
import page.farba.smalllight.ui.theme.PaperMuted
import page.farba.smalllight.ui.theme.SurfaceRaised
import androidx.compose.ui.res.stringResource

/**
 * Big Light (ADR 0013): the user picks degraded photos, an on-device model
 * enhances copies, and the originals are never touched. Only picked files are
 * ever processed.
 */
@Composable
fun BigLightScreen(onBack: () -> Unit) {
    val vm: BigLightViewModel = viewModel()
    val picked by vm.picked.collectAsState()
    val runState by vm.runState.collectAsState()
    val context = LocalContext.current
    val hasStorage = remember { StorageAccess.isGranted(context) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        vm.addPicked(uris)
    }

    val running = runState as? EnhanceState.Running
    val finished = runState as? EnhanceState.Finished

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 20.dp),
    ) {
        AppBar(title = stringResource(R.string.biglight_title), onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            IntroCard()
            if (!hasStorage) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.biglight_perm_needed),
                    style = MaterialTheme.typography.bodySmall,
                    color = Danger,
                )
            }

            when {
                running != null -> RunningCard(
                    progress = running.progress,
                    onCancel = vm::cancel,
                )

                finished != null -> FinishedCard(
                    state = finished,
                    onDismiss = vm::dismissFinished,
                )

                else -> PickerSection(
                    picked = picked,
                    onChoose = { picker.launch(arrayOf("image/*")) },
                    onRemove = vm::remove,
                    onClear = vm::clear,
                    onStart = vm::start,
                )
            }

            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.biglight_honesty_note),
                style = MaterialTheme.typography.bodySmall,
                color = PaperMuted,
            )
        }
    }
}

@Composable
private fun IntroCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Amber.copy(alpha = 0.10f))
            .border(1.dp, Amber.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) {
        Text(
            text = stringResource(R.string.biglight_intro_title),
            style = MaterialTheme.typography.titleMedium,
            color = Paper,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.biglight_intro_body),
            style = MaterialTheme.typography.bodySmall,
            color = PaperMuted,
        )
    }
}

@Composable
private fun PickerSection(
    picked: List<PickedPhoto>,
    onChoose: () -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onStart: () -> Unit,
) {
    Spacer(Modifier.height(20.dp))
    Button(
        onClick = onChoose,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = Amber,
            contentColor = Ink,
        ),
        shape = RoundedCornerShape(14.dp),
    ) {
        Text(
            text = stringResource(R.string.biglight_choose),
            style = MaterialTheme.typography.titleSmall,
        )
    }

    if (picked.isEmpty()) {
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.biglight_empty_note),
            style = MaterialTheme.typography.bodySmall,
            color = PaperMuted,
        )
        return
    }

    Spacer(Modifier.height(18.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.biglight_picked_title, picked.size),
            style = MaterialTheme.typography.labelLarge,
            color = PaperMuted,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onClear) {
            Text(stringResource(R.string.biglight_clear), color = PaperMuted)
        }
    }

    picked.forEach { photo ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onRemove(photo.uri) }
                .padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = photo.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Paper,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (photo.sizeBytes > 0L) {
                    Text(
                        text = SizeFormat.format(photo.sizeBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = PaperMuted,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "✕",
                style = MaterialTheme.typography.bodyMedium,
                color = PaperMuted,
            )
        }
    }

    Spacer(Modifier.height(14.dp))
    Button(
        onClick = onStart,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = Amber,
            contentColor = Ink,
        ),
        shape = RoundedCornerShape(14.dp),
    ) {
        Text(
            text = if (picked.size == 1) {
                stringResource(R.string.biglight_start_one)
            } else {
                stringResource(R.string.biglight_start_many, picked.size)
            },
            style = MaterialTheme.typography.titleSmall,
        )
    }
}

@Composable
private fun RunningCard(
    progress: page.farba.smalllight.service.EnhanceProgress,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .padding(top = 20.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceRaised)
            .padding(16.dp),
    ) {
        val title = when (progress.paused) {
            RunGuards.PauseReason.Thermal -> stringResource(R.string.biglight_running_paused_thermal)
            RunGuards.PauseReason.LowBattery -> stringResource(R.string.biglight_running_paused_battery)
            else -> stringResource(R.string.biglight_running_title)
        }
        Text(title, style = MaterialTheme.typography.titleMedium, color = Paper)
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(
                R.string.biglight_running_progress,
                progress.processed,
                progress.total,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = Amber,
        )
        progress.currentName?.let { name ->
            Spacer(Modifier.height(4.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.bodySmall,
                color = PaperMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(12.dp))
        if (progress.total > 0) {
            LinearProgressIndicator(
                progress = { progress.processed.toFloat() / progress.total.toFloat() },
                modifier = Modifier.fillMaxWidth(),
                color = Amber,
                trackColor = Outline,
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = Amber,
                trackColor = Outline,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.biglight_running_note),
            style = MaterialTheme.typography.bodySmall,
            color = PaperMuted,
        )
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
        ) {
            Text(stringResource(R.string.action_cancel), color = Danger)
        }
    }
}

@Composable
private fun FinishedCard(
    state: EnhanceState.Finished,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .padding(top = 20.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceRaised)
            .padding(16.dp),
    ) {
        Text(
            text = stringResource(R.string.biglight_done_title),
            style = MaterialTheme.typography.titleMedium,
            color = Paper,
        )
        Spacer(Modifier.height(8.dp))
        state.errorMessage?.let { message ->
            Text(message, style = MaterialTheme.typography.bodyMedium, color = Danger)
            Spacer(Modifier.height(8.dp))
        }
        val summary = when {
            state.enhanced > 0 && state.enhanced == 1 ->
                stringResource(R.string.biglight_done_one, state.enhanced, state.failed)
            state.enhanced > 0 ->
                stringResource(R.string.biglight_done_some, state.enhanced, state.failed)
            state.cancelled -> stringResource(R.string.biglight_done_cancelled)
            else -> stringResource(R.string.biglight_done_none)
        }
        Text(summary, style = MaterialTheme.typography.bodyMedium, color = Paper)

        if (state.outputs.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            state.outputs.forEach { output ->
                Column(Modifier.padding(vertical = 6.dp)) {
                    Text(
                        text = stringResource(
                            R.string.biglight_output_row,
                            output.sourceName,
                            output.outputPath.substringAfterLast('/'),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = Paper,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${SizeFormat.format(output.sourceBytes)} → ${
                            SizeFormat.format(output.outputBytes)
                        }",
                        style = MaterialTheme.typography.bodySmall,
                        color = Amber,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.biglight_output_location),
            style = MaterialTheme.typography.bodySmall,
            color = PaperMuted,
        )
        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.biglight_close), color = Amber)
            }
        }
    }
}
