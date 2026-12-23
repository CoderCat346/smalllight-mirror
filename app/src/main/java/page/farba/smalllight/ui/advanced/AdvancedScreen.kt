package page.farba.smalllight.ui.advanced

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import page.farba.smalllight.R
import page.farba.smalllight.core.VideoCodec
import page.farba.smalllight.data.CompressionSettings
import page.farba.smalllight.data.DeveloperSettings
import page.farba.smalllight.data.DiagnosticsReporter
import page.farba.smalllight.ui.components.AppBar
import page.farba.smalllight.ui.theme.Amber
import page.farba.smalllight.ui.theme.Danger
import page.farba.smalllight.ui.theme.Ink
import page.farba.smalllight.ui.theme.Outline
import page.farba.smalllight.ui.theme.Paper
import page.farba.smalllight.ui.theme.PaperMuted
import page.farba.smalllight.ui.theme.SurfaceRaised

private val VideoCodec.label: String
    get() = when (this) {
        VideoCodec.H264 -> "H.264"
        VideoCodec.HEVC -> "HEVC"
    }

/**
 * Advanced settings. Big Light, the video codec choice and the developer
 * tools work today; the remaining controls are still interface previews and
 * the banner says so rather than pretending.
 */
@Composable
fun AdvancedScreen(
    onBack: () -> Unit,
    onOpenBigLight: () -> Unit = {},
) {
    var imageQuality by rememberSaveable { mutableStateOf(80) }
    var maxDimension by rememberSaveable { mutableStateOf(2048) }
    var shareIntake by rememberSaveable { mutableStateOf(true) }
    var onlyCharging by rememberSaveable { mutableStateOf(false) }
    var keepScreenOn by rememberSaveable { mutableStateOf(false) }
    var comingSoon by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var codec by remember { mutableStateOf(CompressionSettings.videoCodec(context)) }
    var developerMode by remember {
        mutableStateOf(DeveloperSettings.isDeveloperMode(context))
    }
    var autoSaveReports by remember {
        mutableStateOf(DeveloperSettings.isAutoSaveReports(context))
    }
    var developerBusy by remember { mutableStateOf(false) }
    var resultTitle by remember { mutableStateOf<String?>(null) }
    var resultBody by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 20.dp),
    ) {
        AppBar(title = "Advanced", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp),
        ) {
            PreviewBanner()

            SectionHeader("Quality")
            NavSetting(
                title = "Big Light",
                subtitle = "Restore detail in photos that were compressed too hard",
                onClick = onOpenBigLight,
            )

            SectionHeader("Compression")
            SliderSetting(
                title = "Image quality",
                valueText = "$imageQuality %",
                value = imageQuality.toFloat(),
                range = 60f..95f,
                steps = 6,
                onValueChange = { imageQuality = it.toInt() },
            )
            SliderSetting(
                title = "Longest image side",
                valueText = "$maxDimension px",
                value = maxDimension.toFloat(),
                range = 1024f..4096f,
                steps = 5,
                onValueChange = { maxDimension = it.toInt() },
            )
            CodecSetting(
                selected = codec,
                onSelect = {
                    codec = it
                    CompressionSettings.setVideoCodec(context, it)
                },
            )

            SectionHeader("Scope")
            NavSetting(
                title = "Exceptions",
                subtitle = "Folders and files that are never touched",
                onClick = { comingSoon = "Exceptions" },
            )
            NavSetting(
                title = "Only these folders",
                subtitle = "Run a pass over one folder instead of everything",
                onClick = { comingSoon = "Only these folders" },
            )
            NavSetting(
                title = "Compress a single file",
                subtitle = "Pick one photo, video or PDF",
                onClick = { comingSoon = "Single file compression" },
            )
            SwitchSetting(
                title = "Share to compress",
                subtitle = "Accept files from Android's share sheet",
                checked = shareIntake,
                onCheckedChange = { shareIntake = it },
            )

            SectionHeader("When to run")
            SwitchSetting(
                title = "Only while charging",
                subtitle = "Best for a full library on a hot afternoon",
                checked = onlyCharging,
                onCheckedChange = { onlyCharging = it },
            )
            SwitchSetting(
                title = "Keep the screen on",
                subtitle = "Useful while watching the first run",
                checked = keepScreenOn,
                onCheckedChange = { keepScreenOn = it },
            )

            SectionHeader(stringResource(R.string.advanced_developer_section))
            SwitchSetting(
                title = stringResource(R.string.advanced_developer_mode),
                subtitle = stringResource(R.string.advanced_developer_mode_body),
                checked = developerMode,
                onCheckedChange = {
                    developerMode = it
                    DeveloperSettings.setDeveloperMode(context, it)
                },
            )
            if (developerMode) {
                SwitchSetting(
                    title = stringResource(R.string.advanced_auto_save),
                    subtitle = stringResource(R.string.advanced_auto_save_body),
                    checked = autoSaveReports,
                    onCheckedChange = {
                        autoSaveReports = it
                        DeveloperSettings.setAutoSaveReports(context, it)
                    },
                )
                NavSetting(
                    title = stringResource(R.string.advanced_generate_report),
                    subtitle = stringResource(R.string.advanced_generate_report_body),
                    onClick = {
                        if (developerBusy) return@NavSetting
                        developerBusy = true
                        val reportTitle = context.getString(R.string.advanced_report_title)
                        scope.launch {
                            val result = DiagnosticsReporter(context.applicationContext).generate()
                            developerBusy = false
                            resultTitle = reportTitle
                            resultBody = when (result) {
                                is DiagnosticsReporter.GenerateResult.Success -> {
                                    context.getString(
                                        R.string.advanced_report_saved,
                                        result.markdownPath,
                                        result.jsonPath,
                                    )
                                }

                                is DiagnosticsReporter.GenerateResult.Failure -> {
                                    context.getString(
                                        R.string.advanced_report_failed,
                                        result.message,
                                    )
                                }
                            }
                        }
                    },
                )
                NavSetting(
                    title = stringResource(R.string.advanced_run_self_checks),
                    subtitle = stringResource(R.string.advanced_run_self_checks_body),
                    onClick = {
                        if (developerBusy) return@NavSetting
                        developerBusy = true
                        val checksTitle = context.getString(R.string.advanced_self_checks_title)
                        scope.launch {
                            val checks = DiagnosticsReporter(context.applicationContext).runSelfChecks()
                            developerBusy = false
                            resultTitle = checksTitle
                            resultBody = checks.joinToString("\n\n") { check ->
                                "${if (check.passed) "PASS" else "FAIL"} ${check.name}\n${check.detail}"
                            }
                        }
                    },
                )
                if (developerBusy) {
                    Text(
                        text = stringResource(R.string.advanced_working),
                        style = MaterialTheme.typography.bodySmall,
                        color = Amber,
                        modifier = Modifier.padding(vertical = 10.dp),
                    )
                }
            }

            Spacer(Modifier.height(28.dp))
            TextButton(
                onClick = { confirmReset = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "Reset to defaults",
                    color = Danger,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }

    comingSoon?.let { feature ->
        AlertDialog(
            onDismissRequest = { comingSoon = null },
            containerColor = SurfaceRaised,
            title = { Text("Not in this build") },
            text = {
                Text(
                    text = "“$feature” is planned for a later milestone. " +
                        "Photos, videos and PDFs are already compressed from the Home screen; " +
                        "this control is not wired up yet.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = { comingSoon = null }) {
                    Text("OK", color = Amber)
                }
            },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            containerColor = SurfaceRaised,
            title = { Text("Reset to defaults?") },
            text = {
                Text(
                    text = "Image quality, size limits, codec and behaviour switches " +
                        "go back to their starting values.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        imageQuality = 80
                        maxDimension = 2048
                        codec = VideoCodec.H264
                        CompressionSettings.setVideoCodec(context, VideoCodec.H264)
                        shareIntake = true
                        onlyCharging = false
                        keepScreenOn = false
                        developerMode = false
                        autoSaveReports = false
                        DeveloperSettings.setDeveloperMode(context, false)
                        DeveloperSettings.setAutoSaveReports(context, false)
                        confirmReset = false
                    },
                ) {
                    Text("Reset", color = Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmReset = false }) {
                    Text("Cancel", color = PaperMuted)
                }
            },
        )
    }

    val title = resultTitle
    if (title != null) {
        AlertDialog(
            onDismissRequest = { resultTitle = null },
            containerColor = SurfaceRaised,
            title = { Text(title) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = resultBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = Paper,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { resultTitle = null }) {
                    Text("Close", color = Amber)
                }
            },
        )
    }
}

@Composable
private fun PreviewBanner() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Amber.copy(alpha = 0.10f))
            .border(1.dp, Amber.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Preview settings — Big Light, the video codec and developer tools work " +
                "today; the sliders and other switches below are not applied yet.",
            style = MaterialTheme.typography.bodySmall,
            color = Amber,
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = PaperMuted,
        letterSpacing = 1.2.sp,
        modifier = Modifier.padding(top = 26.dp, bottom = 4.dp),
    )
}

@Composable
private fun SliderSetting(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Paper)
            Text(valueText, style = MaterialTheme.typography.bodyMedium, color = Amber)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
private fun CodecSetting(selected: VideoCodec, onSelect: (VideoCodec) -> Unit) {
    Column(Modifier.padding(vertical = 12.dp)) {
        Text("Video codec", style = MaterialTheme.typography.bodyLarge, color = Paper)
        Spacer(Modifier.height(2.dp))
        Text(
            text = "H.264 plays everywhere. HEVC is roughly 25–35 % smaller at the same " +
                "quality but needs a phone with an HEVC encoder; HEVC outputs are always " +
                "deep-verified after encoding.",
            style = MaterialTheme.typography.bodySmall,
            color = PaperMuted,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VideoCodec.entries.forEach { candidate ->
                val isSelected = candidate == selected
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isSelected) Amber else SurfaceRaised)
                        .clickable { onSelect(candidate) }
                        .padding(horizontal = 18.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = candidate.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (isSelected) Ink else PaperMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun NavSetting(title: String, subtitle: String, onClick: () -> Unit) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = Paper)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = PaperMuted)
            }
            Text("›", fontSize = 24.sp, color = PaperMuted)
        }
        HorizontalDivider(color = Outline.copy(alpha = 0.6f))
    }
}

@Composable
private fun SwitchSetting(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Paper)
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = PaperMuted,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
    HorizontalDivider(color = Outline.copy(alpha = 0.6f))
}
