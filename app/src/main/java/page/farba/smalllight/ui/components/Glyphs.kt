package page.farba.smalllight.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * The two glyphs the shell needs, drawn here rather than pulled in with the
 * material-icons artifact. Same stroke weight so they sit together.
 */
@Composable
fun BackGlyph(
    color: Color,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .size(24.dp)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            ),
    ) {
        val stroke = 2.2.dp.toPx()
        val w = size.width
        val h = size.height
        drawLine(
            color = color,
            start = Offset(w * 0.62f, h * 0.22f),
            end = Offset(w * 0.36f, h * 0.50f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(w * 0.36f, h * 0.50f),
            end = Offset(w * 0.62f, h * 0.78f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun MoreGlyph(
    color: Color,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .size(24.dp)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            ),
    ) {
        val radius = 1.9.dp.toPx()
        val cx = size.width / 2f
        listOf(0.27f, 0.50f, 0.73f).forEach { fraction ->
            drawCircle(
                color = color,
                radius = radius,
                center = Offset(cx, size.height * fraction),
            )
        }
    }
}
