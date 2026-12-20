package page.farba.smalllight.ui.home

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import page.farba.smalllight.R
import page.farba.smalllight.ui.Screen
import page.farba.smalllight.ui.components.AppBar
import page.farba.smalllight.ui.components.CompressionMode
import page.farba.smalllight.ui.components.ModeSelector
import page.farba.smalllight.ui.components.MoreGlyph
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
    mode: CompressionMode,
    onModeChange: (CompressionMode) -> Unit,
    onOpen: (Screen) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var pendingSuper by remember { mutableStateOf(false) }
    var showComingSoon by remember { mutableStateOf(false) }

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
            BigCta(onClick = { showComingSoon = true })

            Spacer(Modifier.height(30.dp))

            ModeSelector(
                mode = mode,
                onModeChange = { selected ->
                    if (selected == CompressionMode.SuperSaver && mode != CompressionMode.SuperSaver) {
                        pendingSuper = true
                    } else {
                        onModeChange(selected)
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

        StatusCard()
        Spacer(Modifier.height(12.dp))
        TypeChips()
        Spacer(Modifier.height(20.dp))
    }

    if (pendingSuper) {
        SuperWarningDialog(
            onConfirm = {
                pendingSuper = false
                onModeChange(CompressionMode.SuperSaver)
            },
            onDismiss = { pendingSuper = false },
        )
    }

    if (showComingSoon) {
        AlertDialog(
            onDismissRequest = { showComingSoon = false },
            containerColor = SurfaceRaised,
            title = { Text(stringResource(R.string.coming_soon_title)) },
            text = { Text(stringResource(R.string.coming_soon_body)) },
            confirmButton = {
                TextButton(onClick = { showComingSoon = false }) {
                    Text(stringResource(R.string.ok), color = Amber)
                }
            },
        )
    }
}

@Composable
private fun BigCta(onClick: () -> Unit) {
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
                .background(Brush.verticalGradient(listOf(AmberSoft, AmberDeep)))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.cta_free_up),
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
private fun StatusCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Surface)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Text(
            text = stringResource(R.string.status_idle),
            style = MaterialTheme.typography.titleMedium,
            color = Paper,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.status_shell_note),
            style = MaterialTheme.typography.bodySmall,
            color = PaperMuted,
        )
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
