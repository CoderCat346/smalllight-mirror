package page.farba.smalllight.ui.how

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import page.farba.smalllight.ui.components.AppBar
import page.farba.smalllight.ui.theme.Amber
import page.farba.smalllight.ui.theme.Ink
import page.farba.smalllight.ui.theme.Paper
import page.farba.smalllight.ui.theme.PaperMuted
import page.farba.smalllight.ui.theme.Surface

@Composable
fun HowItWorksScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars)
            .padding(horizontal = 20.dp),
    ) {
        AppBar(title = "How it works", onBack = onBack)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 32.dp),
        ) {
            Text(
                text = "Your files get smaller.\nThey stay yours.",
                style = MaterialTheme.typography.headlineLarge,
                color = Paper,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "No account, no upload, nothing sent anywhere. Small Light does " +
                    "its work on the phone, while the phone sits idle.",
                style = MaterialTheme.typography.bodyMedium,
                color = PaperMuted,
            )

            Spacer(Modifier.height(28.dp))

            Step(
                number = "1",
                title = "We look, we don't touch",
                body = "Small Light scans your library and works out how much space each " +
                    "photo, video and PDF could give back. Nothing is changed yet.",
            )
            Step(
                number = "2",
                title = "We make a smaller copy",
                body = "Photos are re-saved in a newer, tighter format. Videos are " +
                    "re-encoded with the phone's hardware encoder, capped in size and bitrate; " +
                    "audio is copied when the MP4 container can carry it and re-encoded to AAC " +
                    "only when it cannot. A video in another container (like .mov) is saved as " +
                    ".mp4, which the confirm dialog shows before the run. In PDFs, only the " +
                    "pictures inside are made smaller — the text and pages stay as they are.",
            )
            Step(
                number = "3",
                title = "We check it, then swap it in",
                body = "Every new copy is opened and checked before it replaces anything. " +
                    "If it is damaged, or barely smaller, the copy is thrown away and your " +
                    "original stays exactly where it was.",
            )

            Spacer(Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Surface)
                    .padding(20.dp),
            ) {
                Text(
                    text = "What we never touch",
                    style = MaterialTheme.typography.titleMedium,
                    color = Paper,
                )
                Spacer(Modifier.height(10.dp))
                listOf(
                    "Signed or locked PDFs, and PDF text or links (only their pictures shrink)",
                    "Videos in containers or codecs this phone cannot decode or encode, left untouched",
                    "Files that would shrink by less than a tenth",
                    "Anything already compressed by us",
                    "Android's own app data folders",
                    "Tiny files where there is nothing to gain",
                ).forEach { line ->
                    Row(Modifier.padding(vertical = 3.dp)) {
                        Text("—", color = Amber, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = line,
                            style = MaterialTheme.typography.bodyMedium,
                            color = PaperMuted,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(Amber.copy(alpha = 0.08f))
                    .border(1.dp, Amber.copy(alpha = 0.22f), RoundedCornerShape(20.dp))
                    .padding(20.dp),
            ) {
                Text(
                    text = "The honest part",
                    style = MaterialTheme.typography.titleMedium,
                    color = Amber,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Space saver aims for output you cannot tell apart from the " +
                        "original at normal viewing. Super space saver compresses harder: " +
                        "photos may look softer and video may look blurry on a large screen. " +
                        "We warn you before switching to it. Big Light is the opposite: it " +
                        "enhances copies of photos you pick and never changes the original.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Paper,
                )
            }

            Spacer(Modifier.height(20.dp))
            Text(
                text = "There is no undo for the bytes, so nothing is replaced until the " +
                    "new copy has been checked. Every run ends with a report of what " +
                    "changed and how much space came back.",
                style = MaterialTheme.typography.bodySmall,
                color = PaperMuted,
            )
        }
    }
}

@Composable
private fun Step(number: String, title: String, body: String) {
    Row(modifier = Modifier.padding(bottom = 22.dp)) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(Amber),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                color = Ink,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = Paper,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = PaperMuted,
            )
        }
    }
}
