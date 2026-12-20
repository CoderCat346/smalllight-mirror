package page.farba.smalllight.ui.about

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import page.farba.smalllight.ui.components.AppBar
import page.farba.smalllight.ui.theme.Amber
import page.farba.smalllight.ui.theme.AmberDeep
import page.farba.smalllight.ui.theme.AmberSoft
import page.farba.smalllight.ui.theme.Outline
import page.farba.smalllight.ui.theme.Paper
import page.farba.smalllight.ui.theme.PaperMuted
import page.farba.smalllight.ui.theme.Surface

private const val FARBA_URL = "https://farba.codeberg.page"

@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0.1.0"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 20.dp),
    ) {
        AppBar(title = "About", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
        ) {
            Spacer(Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .size(92.dp)
                    .drawBehind {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Amber.copy(alpha = 0.35f), Amber.copy(alpha = 0f)),
                                radius = size.minDimension / 2f,
                            ),
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(AmberSoft, AmberDeep))),
                )
            }

            Spacer(Modifier.height(14.dp))
            Text(
                text = "Small Light",
                style = MaterialTheme.typography.headlineLarge,
                color = Paper,
            )
            Text(
                text = "Version $version",
                style = MaterialTheme.typography.bodySmall,
                color = PaperMuted,
            )

            Spacer(Modifier.height(14.dp))
            Text(
                text = "A small utility that makes your photos, videos and PDFs lighter, " +
                    "so your phone has room for more of them.",
                style = MaterialTheme.typography.bodyLarge,
                color = Paper,
            )

            Spacer(Modifier.height(24.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Surface)
                    .padding(horizontal = 18.dp, vertical = 6.dp),
            ) {
                InfoRow(
                    label = "Made by",
                    value = "farba",
                    link = true,
                    onClick = {
                        runCatching { uriHandler.openUri(FARBA_URL) }
                    },
                )
                HorizontalDivider(color = Outline.copy(alpha = 0.6f))
                InfoRow(label = "Website", value = "farba.codeberg.page", link = true, onClick = {
                    runCatching { uriHandler.openUri(FARBA_URL) }
                })
                HorizontalDivider(color = Outline.copy(alpha = 0.6f))
                InfoRow(label = "Licence", value = "MIT")
            }

            Spacer(Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Surface)
                    .padding(20.dp),
            ) {
                Text(
                    text = "Your data stays here",
                    style = MaterialTheme.typography.titleMedium,
                    color = Paper,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Small Light has no internet permission. Nothing is uploaded, " +
                        "there is no account, and there are no analytics or crash reports.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = PaperMuted,
                )
            }

            Spacer(Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, Outline, RoundedCornerShape(20.dp))
                    .padding(20.dp),
            ) {
                Text(
                    text = "Built with",
                    style = MaterialTheme.typography.titleMedium,
                    color = Paper,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Kotlin, Jetpack Compose and AndroidX — Apache-2.0. " +
                        "A full licence list is generated into the release build.",
                    style = MaterialTheme.typography.bodySmall,
                    color = PaperMuted,
                )
            }
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    link: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = PaperMuted,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = if (link) Amber else Paper,
            fontWeight = if (link) FontWeight.Medium else FontWeight.Normal,
        )
    }
}
