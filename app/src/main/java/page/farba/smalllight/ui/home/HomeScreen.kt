package page.farba.smalllight.ui.home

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
import page.farba.smalllight.core.SizeFormat
import page.farba.smalllight.data.StorageAccess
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

@Composable
fun HomeScreen(
    onOpen: (Screen) -> Unit,
    viewModel: HomeViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val mode by viewModel.mode.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var menuOpen by remember { mutableStateOf(false) }
    var pendingSuper by remember { mutableStateOf(false) }
    var showPermissionExplainer by remember { mutableStateOf(false) }
    var showPlanPreview by remember { mutableStateOf(false) }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { viewModel.onResume() }

    val legacyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.onResume() }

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
                enabled = uiState !is HomeUiState.Scanning,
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
                onModeChange = { selected ->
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
            mode = mode,
            onRescan = { viewModel.refresh() },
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
    if (showPlanPreview && ready is HomeUiState.Ready) {
        PlanPreviewDialog(
            plan = ready.plan,
            mode = mode,
            onDismiss = { showPlanPreview = false },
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
    mode: CompressionMode,
    onRescan: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Surface)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        when (uiState) {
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
    val videos = plan.eligibleCountOf(MediaKind.Video)
    val pendingPdfs = plan.pendingCountOf(MediaKind.Pdf)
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
    val videoText = pluralStringResource(R.plurals.videos_count, videos, videos)
    val shrinkable = listOfNotNull(
        photoText.takeIf { photos > 0 },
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
    val pdfLine = if (pendingPdfs > 0) {
        pluralStringResource(R.plurals.pdfs_pending, pendingPdfs, pendingPdfs)
    } else {
        ""
    }
    val body = listOf(shrinkLine, skippedLine, pdfLine)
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
    onDismiss: () -> Unit,
) {
    val top = plan.topSavings(6)
    val pendingPdfs = plan.pendingCountOf(MediaKind.Pdf)
    val modeName = stringResource(mode.labelRes())

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceRaised,
        title = { Text(stringResource(R.string.plan_dialog_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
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
                    Spacer(Modifier.height(12.dp))
                } else {
                    Text(
                        text = stringResource(R.string.plan_dialog_empty, modeName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Paper,
                    )
                    Spacer(Modifier.height(12.dp))
                }

                if (pendingPdfs > 0) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.pdfs_pending,
                            pendingPdfs,
                            pendingPdfs,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = PaperMuted,
                    )
                    Spacer(Modifier.height(8.dp))
                }

                Text(
                    text = stringResource(R.string.plan_dialog_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = PaperMuted,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close), color = Amber)
            }
        },
    )
}
