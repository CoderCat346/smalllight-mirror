package page.farba.smalllight.ui.home

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import page.farba.smalllight.R
import page.farba.smalllight.core.CompressionMode
import page.farba.smalllight.core.Decision
import page.farba.smalllight.core.MediaKind
import page.farba.smalllight.core.Plan
import page.farba.smalllight.core.RunGuards
import page.farba.smalllight.core.SizeFormat
import page.farba.smalllight.core.VideoTargets
import page.farba.smalllight.data.StorageAccess
import page.farba.smalllight.service.RunProgress
import page.farba.smalllight.service.RunState
import java.io.File
import page.farba.smalllight.ui.Screen
import page.farba.smalllight.ui.components.AppBar
import page.farba.smalllight.ui.components.ModeSelector
import page.farba.smalllight.ui.components.MoreGlyph
import page.farba.smalllight.ui.components.labelRes
import page.farba.smalllight.ui.theme.Amber
import page.farba.smalllight.ui.theme.AmberDeep
import page.farba.smalllight.ui.theme.AmberSoft
import page.farba.smalllight.ui.theme.Danger
import page.farba.smalllight.ui.theme.Ink
import page.farba.smalllight.ui.theme.Paper
import page.farba.smalllight.ui.theme.PaperMuted
import page.farba.smalllight.ui.theme.Surface
import page.farba.smalllight.ui.theme.SurfaceRaised

private data class PendingStart(
    val mode: CompressionMode,
    val removeDuplicates: Boolean,
    val writeDuplicateMap: Boolean,
)

@Composable
fun HomeScreen(
    onOpen: (Screen) -> Unit,
    viewModel: HomeViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val mode by viewModel.mode.collectAsStateWithLifecycle()
    val runState by viewModel.runState.collectAsStateWithLifecycle()
    val duplicateState by viewModel.duplicateState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val runBusy = runState is RunState.Starting || runState is RunState.Running

    var menuOpen by remember { mutableStateOf(false) }
    var pendingSuper by remember { mutableStateOf(false) }
    var showPermissionExplainer by remember { mutableStateOf(false) }
    var showPlanPreview by remember { mutableStateOf(false) }
    var pendingStart by remember { mutableStateOf<PendingStart?>(null) }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { viewModel.onResume() }

    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.onResume() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        val pending = pendingStart
        pendingStart = null
        if (pending != null) {
            viewModel.startCompression(
                pending.mode,
                pending.removeDuplicates,
                pending.writeDuplicateMap,
            )
        }
    }

    val startConfirmed: (CompressionMode, Boolean, Boolean) -> Unit = { selected, removeDuplicates, writeDuplicateMap ->
        showPlanPreview = false
        val needsNotificationPermission =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
        if (needsNotificationPermission) {
            pendingStart = PendingStart(selected, removeDuplicates, writeDuplicateMap)
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startCompression(selected, removeDuplicates, writeDuplicateMap)
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onResume()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 20.dp),
    ) {
        AppBar(
            title = stringResource(R.string.app_name),
            actions = {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        MoreGlyph(
                            color = PaperMuted,
                            contentDescription = stringResource(R.string.more),
                        )
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        containerColor = SurfaceRaised,
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_advanced)) },
                            onClick = {
                                menuOpen = false
                                onOpen(Screen.Advanced)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_how)) },
                            onClick = {
                                menuOpen = false
                                onOpen(Screen.HowItWorks)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_about)) },
                            onClick = {
                                menuOpen = false
                                onOpen(Screen.About)
                            },
                        )
                    }
                }
            },
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            BigCta(
                labelRes = if (uiState is HomeUiState.NeedsPermission) {
                    R.string.cta_allow
                } else {
                    R.string.cta_free_up
                },
                enabled = !runBusy && uiState !is HomeUiState.Scanning,
                onClick = {
                    when (uiState) {
                        is HomeUiState.Ready -> showPlanPreview = true
                        is HomeUiState.NeedsPermission -> showPermissionExplainer = true
                        is HomeUiState.Failed -> viewModel.refresh()
                        is HomeUiState.Scanning -> Unit
                    }
                },
            )

            Spacer(Modifier.height(30.dp))

            ModeSelector(
                mode = mode,
                enabled = !runBusy,
                onModeChange = { selected ->
                    if (runBusy) return@ModeSelector
                    if (selected == CompressionMode.SuperSaver && mode != CompressionMode.SuperSaver) {
                        pendingSuper = true
                    } else {
                        viewModel.setMode(selected)
                    }
                },
            )

            Spacer(Modifier.height(14.dp))

            Text(
                text = stringResource(R.string.cta_hint),
                style = MaterialTheme.typography.bodySmall,
                color = PaperMuted,
                textAlign = TextAlign.Center,
            )
        }

        StateCard(
            uiState = uiState,
            runState = runState,
            mode = mode,
            onRescan = { viewModel.refresh() },
            onPause = viewModel::pauseRun,
            onResume = viewModel::resumeRun,
            onCancel = viewModel::cancelRun,
        )
        Spacer(Modifier.height(12.dp))
        TypeChips()
        Spacer(Modifier.height(20.dp))
    }

    if (pendingSuper) {
        SuperWarningDialog(
            onConfirm = {
                pendingSuper = false
                viewModel.setMode(CompressionMode.SuperSaver)
            },
            onDismiss = { pendingSuper = false },
        )
    }

    if (showPermissionExplainer) {
        val access = StorageAccess.state(context)
        val allFiles = access != StorageAccess.State.NeedsLegacyPermissions
        AlertDialog(
            onDismissRequest = { showPermissionExplainer = false },
            containerColor = SurfaceRaised,
            title = { Text(stringResource(R.string.perm_dialog_title)) },
            text = {
                Text(
                    text = stringResource(
                        if (allFiles) R.string.state_perm_body else R.string.state_perm_legacy,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Paper,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showPermissionExplainer = false
                        if (allFiles) {
                            try {
                                settingsLauncher.launch(
                                    StorageAccess.allFilesSettingsIntent(context),
                                )
                            } catch (_: Exception) {
                                // Some OEMs restrict the per-app screen; the
                                // user can still reach it from system settings.
                            }
                        } else {
                            legacyPermissionLauncher.launch(StorageAccess.legacyPermissions)
                        }
                    },
                ) {
                    Text(
                        text = stringResource(
                            if (allFiles) R.string.perm_dialog_open_settings else R.string.perm_dialog_allow,
                        ),
                        color = Amber,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermissionExplainer = false }) {
                    Text(stringResource(R.string.perm_dialog_dismiss), color = PaperMuted)
                }
            },
        )
    }

    val ready = uiState
    if (showPlanPreview && ready is HomeUiState.Ready && !runBusy) {
        PlanPreviewDialog(
            plan = ready.plan,
            mode = mode,
            duplicateState = duplicateState,
            onDuplicateToggle = viewModel::setDuplicateCheckEnabled,
            onDismiss = {
                showPlanPreview = false
                viewModel.clearDuplicateScan()
            },
            onConfirm = startConfirmed,
        )
    }

    val finished = runState
    if (finished is RunState.Finished) {
        RunSummaryDialog(
            state = finished,
            onDismiss = viewModel::dismissSummary,
        )
    }
}

@Composable
private fun BigCta(
    labelRes: Int,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val transition = rememberInfiniteTransition(label = "glow")
    val glow by transition.animateFloat(
        initialValue = 0.30f,
        targetValue = 0.62f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glowAlpha",
    )

    Box(
        modifier = Modifier.size(300.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Amber.copy(alpha = glow), Color.Transparent),
                            radius = size.minDimension / 2f,
                        ),
                    )
                },
        )
        Box(
            modifier = Modifier
                .size(208.dp)
                .shadow(
                    elevation = 26.dp,
                    shape = CircleShape,
                    ambientColor = Amber.copy(alpha = 0.45f),
                    spotColor = Amber.copy(alpha = 0.55f),
                )
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            if (enabled) AmberSoft else AmberSoft.copy(alpha = 0.55f),
                            if (enabled) AmberDeep else AmberDeep.copy(alpha = 0.55f),
                        ),
                    ),
                )
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(labelRes),
                color = Ink,
                fontSize = 27.sp,
                lineHeight = 31.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun StateCard(
    uiState: HomeUiState,
    runState: RunState,
    mode: CompressionMode,
    onRescan: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Surface)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        when (runState) {
            is RunState.Starting -> StartingContent(onCancel = onCancel)
            is RunState.Running -> RunProgressContent(
                progress = runState.progress,
                onPause = onPause,
                onResume = onResume,
                onCancel = onCancel,
            )

            else -> when (uiState) {
                is HomeUiState.NeedsPermission -> StateText(
                    title = stringResource(R.string.state_perm_title),
                    body = stringResource(
                        if (StorageAccess.state(androidx.compose.ui.platform.LocalContext.current) ==
                            StorageAccess.State.NeedsLegacyPermissions
                        ) {
                            R.string.state_perm_legacy
                        } else {
                            R.string.state_perm_body
                        },
                    ),
                    caption = stringResource(R.string.state_perm_caption),
                )

                is HomeUiState.Scanning -> {
                    Text(
                        text = stringResource(R.string.state_scanning_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = Paper,
                    )
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp)),
                        color = Amber,
                        trackColor = SurfaceRaised,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.state_scanning_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = PaperMuted,
                    )
                }

                is HomeUiState.Failed -> StateText(
                    title = stringResource(R.string.state_failed_title),
                    body = uiState.message,
                    caption = stringResource(R.string.state_failed_caption),
                )

                is HomeUiState.Ready -> ReadySummary(
                    plan = uiState.plan,
                    mode = mode,
                    onRescan = onRescan,
                )
            }
        }
    }
}

@Composable
private fun StartingContent(onCancel: () -> Unit) {
    Text(
        text = stringResource(R.string.state_starting_title),
        style = MaterialTheme.typography.titleMedium,
        color = Paper,
    )
    Spacer(Modifier.height(12.dp))
    LinearProgressIndicator(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp)),
        color = Amber,
        trackColor = SurfaceRaised,
    )
    Spacer(Modifier.height(12.dp))
    Text(
        text = stringResource(R.string.state_starting_body),
        style = MaterialTheme.typography.bodySmall,
        color = PaperMuted,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onCancel) {
            Text(stringResource(R.string.action_cancel), color = Danger)
        }
    }
}

@Composable
private fun RunProgressContent(
    progress: RunProgress,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
) {
    val paused = progress.paused
    val title = when (paused) {
        RunGuards.PauseReason.Thermal -> stringResource(R.string.state_running_paused_thermal)
        RunGuards.PauseReason.LowBattery -> stringResource(R.string.state_running_paused_battery)
        RunGuards.PauseReason.User -> stringResource(R.string.state_running_paused_user)
        null -> stringResource(R.string.state_running_title)
    }
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = Paper,
    )
    Spacer(Modifier.height(12.dp))
    if (progress.total > 0) {
        val fraction = (progress.processed.toFloat() / progress.total.toFloat()).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp)),
            color = Amber,
            trackColor = SurfaceRaised,
        )
    } else {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp)),
            color = Amber,
            trackColor = SurfaceRaised,
        )
    }
    Spacer(Modifier.height(12.dp))
    val statusLine = when (paused) {
        RunGuards.PauseReason.Thermal -> stringResource(R.string.state_running_paused_thermal_body)
        RunGuards.PauseReason.LowBattery -> stringResource(R.string.state_running_paused_battery_body)
        else -> stringResource(
            R.string.state_running_progress,
            progress.processed,
            progress.total,
            SizeFormat.format(progress.bytesSaved),
        )
    }
    Text(
        text = statusLine,
        style = MaterialTheme.typography.bodySmall,
        color = PaperMuted,
    )
    val current = progress.currentName
    if (current != null && paused == null) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = current,
            style = MaterialTheme.typography.bodySmall,
            color = Paper,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (progress.processed > 0) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(
                R.string.state_running_counts,
                progress.compressed,
                progress.skipped,
                progress.failed,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = PaperMuted,
        )
    }
    if (progress.duplicatesRemoved > 0) {
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(
                R.string.state_running_duplicates,
                progress.duplicatesRemoved,
                SizeFormat.format(progress.duplicateBytesFreed),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = PaperMuted,
        )
    }
    Spacer(Modifier.height(8.dp))
    Text(
        text = stringResource(R.string.state_running_note),
        style = MaterialTheme.typography.bodySmall,
        color = PaperMuted,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        when (paused) {
            null -> TextButton(onClick = onPause) {
                Text(stringResource(R.string.action_pause), color = Amber)
            }

            RunGuards.PauseReason.User -> TextButton(onClick = onResume) {
                Text(stringResource(R.string.action_resume), color = Amber)
            }

            else -> Unit
        }
        TextButton(onClick = onCancel) {
            Text(stringResource(R.string.action_cancel), color = Danger)
        }
    }
}

@Composable
private fun StateText(title: String, body: String, caption: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = Paper,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = body,
        style = MaterialTheme.typography.bodySmall,
        color = PaperMuted,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = caption,
        style = MaterialTheme.typography.bodySmall,
        color = PaperMuted,
    )
}

@Composable
private fun ReadySummary(
    plan: Plan,
    mode: CompressionMode,
    onRescan: () -> Unit,
) {
    val photos = plan.eligibleCountOf(MediaKind.Image)
    val pdfs = plan.eligibleCountOf(MediaKind.Pdf)
    val videos = plan.eligibleCountOf(MediaKind.Video)
    val modeName = stringResource(mode.labelRes())

    val title = if (plan.eligible.isNotEmpty()) {
        stringResource(
            R.string.state_ready_title,
            SizeFormat.format(plan.estimatedSavingsBytes),
        )
    } else {
        stringResource(R.string.state_ready_empty_title)
    }

    val photoText = pluralStringResource(R.plurals.photos_count, photos, photos)
    val pdfText = pluralStringResource(R.plurals.pdfs_count, pdfs, pdfs)
    val videoText = pluralStringResource(R.plurals.videos_count, videos, videos)
    val shrinkable = listOfNotNull(
        photoText.takeIf { photos > 0 },
        pdfText.takeIf { pdfs > 0 },
        videoText.takeIf { videos > 0 },
    ).joinToString(" and ")

    val shrinkLine = if (shrinkable.isNotEmpty()) {
        stringResource(R.string.state_ready_body_shrink, shrinkable)
    } else {
        stringResource(R.string.state_ready_body_none, modeName)
    }
    val skippedLine = if (plan.skipped.isNotEmpty()) {
        stringResource(R.string.state_ready_body_skipped, plan.skipped.size)
    } else {
        ""
    }
    val body = listOf(shrinkLine, skippedLine)
        .filter { it.isNotEmpty() }
        .joinToString(" ")

    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        color = Paper,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = body,
        style = MaterialTheme.typography.bodySmall,
        color = PaperMuted,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = stringResource(R.string.state_ready_caption),
        style = MaterialTheme.typography.bodySmall,
        color = PaperMuted,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onRescan) {
            Text(stringResource(R.string.scan_again), color = Amber)
        }
    }
}

@Composable
private fun TypeChips() {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Photos", "Videos", "PDFs").forEach { label ->
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Surface)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Amber),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = PaperMuted,
                )
            }
        }
    }
}

@Composable
private fun SuperWarningDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var understood by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceRaised,
        title = { Text(stringResource(R.string.super_title)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.super_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Paper,
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { understood = !understood }
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = understood, onCheckedChange = { understood = it })
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.super_checkbox),
                        style = MaterialTheme.typography.bodySmall,
                        color = PaperMuted,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = understood) {
                Text(
                    text = stringResource(R.string.super_confirm),
                    color = if (understood) Danger else PaperMuted,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel), color = PaperMuted)
            }
        },
    )
}

@Composable
private fun PlanPreviewDialog(
    plan: Plan,
    mode: CompressionMode,
    duplicateState: DuplicateUiState,
    onDuplicateToggle: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (CompressionMode, Boolean, Boolean) -> Unit,
) {
    var removeDuplicates by remember { mutableStateOf(false) }
    var writeMap by remember { mutableStateOf(false) }
    val toggleDuplicates: (Boolean) -> Unit = { enabled ->
        removeDuplicates = enabled
        if (!enabled) writeMap = false
        onDuplicateToggle(enabled)
    }

    val top = plan.topSavings(6)
    val photos = plan.eligibleCountOf(MediaKind.Image)
    val pdfs = plan.eligibleCountOf(MediaKind.Pdf)
    val videos = plan.eligibleCountOf(MediaKind.Video)
    val workCount = photos + pdfs + videos
    val renamedVideos = plan.eligible
        .map { it.candidate }
        .filter { it.kind == MediaKind.Video && VideoTargets.changesContainer(it.path) }
    val modeName = stringResource(mode.labelRes())
    val duplicateScan = (duplicateState as? DuplicateUiState.Ready)?.scan
    val duplicateCopies = duplicateScan?.copies ?: 0
    val duplicateReady = !removeDuplicates || duplicateState is DuplicateUiState.Ready
    val scanFailed = removeDuplicates && duplicateState is DuplicateUiState.Failed
    val actionable = workCount > 0 || (removeDuplicates && duplicateCopies > 0)
    val confirmEnabled = actionable && duplicateReady

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceRaised,
        title = { Text(stringResource(R.string.plan_dialog_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (plan.eligible.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.plan_dialog_summary,
                            SizeFormat.format(plan.estimatedSavingsBytes),
                            modeName,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Paper,
                    )
                    Spacer(Modifier.height(12.dp))
                    top.forEach { item ->
                        val after = (item.decision as Decision.Compress).estimatedBytesAfter
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = item.candidate.displayName,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = Paper,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "${SizeFormat.format(item.candidate.sizeBytes)} → ${
                                    SizeFormat.format(after)
                                }",
                                style = MaterialTheme.typography.bodySmall,
                                color = Amber,
                            )
                        }
                    }
                    if (plan.eligible.size > top.size) {
                        Text(
                            text = stringResource(
                                R.string.plan_dialog_more,
                                plan.eligible.size - top.size,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = PaperMuted,
                        )
                    }
                    if (renamedVideos.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.plan_dialog_video_rename_heading),
                            style = MaterialTheme.typography.labelLarge,
                            color = Paper,
                        )
                        Spacer(Modifier.height(4.dp))
                        renamedVideos.take(6).forEach { candidate ->
                            Text(
                                text = stringResource(
                                    R.string.plan_dialog_video_rename_row,
                                    candidate.displayName,
                                    VideoTargets.previewTargetName(candidate.path) {
                                        File(it).exists()
                                    },
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = Amber,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (renamedVideos.size > 6) {
                            Text(
                                text = stringResource(
                                    R.string.plan_dialog_video_rename_more,
                                    renamedVideos.size - 6,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = PaperMuted,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                } else {
                    Text(
                        text = stringResource(R.string.plan_dialog_empty, modeName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Paper,
                    )
                    Spacer(Modifier.height(12.dp))
                }

                Text(
                    text = stringResource(R.string.plan_dialog_duplicates_heading),
                    style = MaterialTheme.typography.labelLarge,
                    color = Paper,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { toggleDuplicates(!removeDuplicates) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Checkbox(
                        checked = removeDuplicates,
                        onCheckedChange = { toggleDuplicates(it) },
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.plan_dialog_duplicates_remove),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Paper,
                        )
                        Text(
                            text = stringResource(R.string.plan_dialog_duplicates_remove_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = PaperMuted,
                        )
                    }
                }
                if (removeDuplicates) {
                    Spacer(Modifier.height(4.dp))
                    when (duplicateState) {
                        DuplicateUiState.Idle, is DuplicateUiState.Scanning -> {
                            val scanning = duplicateState as? DuplicateUiState.Scanning
                            if (scanning != null && scanning.total > 0) {
                                LinearProgressIndicator(
                                    progress = {
                                        (scanning.checked.toFloat() / scanning.total.toFloat())
                                            .coerceIn(0f, 1f)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp)),
                                    color = Amber,
                                    trackColor = SurfaceRaised,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(
                                        R.string.plan_dialog_duplicates_scanning_progress,
                                        scanning.checked,
                                        scanning.total,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PaperMuted,
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp)),
                                    color = Amber,
                                    trackColor = SurfaceRaised,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(R.string.plan_dialog_duplicates_scanning),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PaperMuted,
                                )
                            }
                        }

                        is DuplicateUiState.Failed -> {
                            Text(
                                text = stringResource(
                                    R.string.plan_dialog_duplicates_failed,
                                    duplicateState.message,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = Danger,
                            )
                        }

                        is DuplicateUiState.Ready -> {
                            val scan = duplicateState.scan
                            if (scan.groups.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.plan_dialog_duplicates_none),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PaperMuted,
                                )
                            } else {
                                Text(
                                    text = stringResource(
                                        R.string.plan_dialog_duplicates_found,
                                        scan.copies,
                                        SizeFormat.format(scan.bytes),
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Amber,
                                )
                                Spacer(Modifier.height(4.dp))
                                scan.groups.take(4).forEach { group ->
                                    Text(
                                        text = stringResource(
                                            R.string.plan_dialog_duplicates_keep,
                                            group.kept.path,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PaperMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (scan.groups.size > 4) {
                                    Text(
                                        text = stringResource(
                                            R.string.plan_dialog_duplicates_more,
                                            scan.groups.size - 4,
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = PaperMuted,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = removeDuplicates) {
                            if (removeDuplicates) writeMap = !writeMap
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Checkbox(
                        checked = removeDuplicates && writeMap,
                        onCheckedChange = { if (removeDuplicates) writeMap = it },
                        enabled = removeDuplicates,
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.plan_dialog_map),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (removeDuplicates) Paper else PaperMuted,
                        )
                        Text(
                            text = stringResource(R.string.plan_dialog_map_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = PaperMuted,
                        )
                    }
                }

                if (removeDuplicates && duplicateCopies > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.plan_dialog_duplicates_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = Danger,
                    )
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.plan_dialog_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = PaperMuted,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.plan_dialog_idle_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = PaperMuted,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.plan_dialog_replace_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = Danger,
                )
            }
        },
        confirmButton = {
            if (actionable) {
                val label = when {
                    workCount > 0 && removeDuplicates && duplicateCopies > 0 -> {
                        stringResource(
                            R.string.plan_dialog_confirm_mixed,
                            workCount,
                            duplicateCopies,
                        )
                    }

                    workCount == 1 && !removeDuplicates -> {
                        stringResource(R.string.plan_dialog_confirm_one)
                    }

                    workCount > 0 -> {
                        stringResource(R.string.plan_dialog_confirm_files, workCount)
                    }

                    else -> {
                        stringResource(R.string.plan_dialog_confirm_duplicates, duplicateCopies)
                    }
                }
                TextButton(
                    onClick = {
                        onConfirm(mode, removeDuplicates, removeDuplicates && writeMap)
                    },
                    enabled = confirmEnabled,
                ) {
                    Text(
                        text = label,
                        color = if (confirmEnabled) Amber else PaperMuted,
                    )
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close), color = Amber)
                }
            }
        },
        dismissButton = {
            if (actionable) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.cancel), color = PaperMuted)
                }
            }
        },
    )
}

@Composable
private fun RunSummaryDialog(
    state: RunState.Finished,
    onDismiss: () -> Unit,
) {
    val title = when {
        state.errorMessage != null -> stringResource(R.string.summary_stopped_title)
        state.cancelled -> stringResource(R.string.summary_cancelled_title)
        else -> stringResource(R.string.summary_done_title)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceRaised,
        title = { Text(title) },
        text = {
            Column {
                val error = state.errorMessage
                if (error != null) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Paper,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (state.compressed > 0) {
                    val amount = SizeFormat.format(state.bytesSaved)
                    Text(
                        text = if (state.compressed == 1) {
                            stringResource(R.string.summary_saved_one, amount)
                        } else {
                            stringResource(R.string.summary_saved, amount, state.compressed)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Paper,
                    )
                } else if (error == null) {
                    Text(
                        text = stringResource(R.string.summary_saved_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Paper,
                    )
                }
                if (state.duplicatesRemoved > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            R.string.summary_duplicates,
                            state.duplicatesRemoved,
                            SizeFormat.format(state.duplicateBytesFreed),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Paper,
                    )
                }
                val mapPath = state.duplicateMapPath
                if (mapPath != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.summary_duplicate_map, mapPath),
                        style = MaterialTheme.typography.bodySmall,
                        color = PaperMuted,
                    )
                }
                if (state.skipped > 0 || state.failed > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            R.string.summary_skipped_failed,
                            state.skipped,
                            state.failed,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = PaperMuted,
                    )
                }
                if (state.warnings > 0 && state.lastWarning != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            R.string.summary_warning,
                            state.warnings,
                            state.lastWarning,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = PaperMuted,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close), color = Amber)
            }
        },
    )
}
