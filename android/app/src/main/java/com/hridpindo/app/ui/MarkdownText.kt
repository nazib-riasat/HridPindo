package com.hridpindo.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.hridpindo.app.data.cr.MdBlock
import com.hridpindo.app.data.cr.MdSpan
import com.hridpindo.app.data.cr.SimpleMarkdown

/**
 * Renders the education modules' Markdown.
 *
 * Before this, the module body went into a single `Text`, so patients read
 * `## Call 999 immediately` and `**Ask for an ambulance.**` with the syntax
 * showing. Emphasis in those modules is not decoration — it marks the lines
 * that must be acted on — so losing it changed what the page communicates.
 *
 * Parsing lives in `:shared` (`SimpleMarkdown`) so the same rules can serve iOS
 * and so it can be unit-tested without a device; this file only maps blocks to
 * Compose.
 */
@Composable
fun MarkdownText(
    source: String,
    modifier: Modifier = Modifier,
    bodyColor: Color = MaterialTheme.colorScheme.onSurface,
    headingColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val blocks = remember(source) { SimpleMarkdown.parse(source) }
    Column(modifier) {
        blocks.forEachIndexed { i, b ->
            when (b) {
                is MdBlock.Heading -> {
                    if (i != 0) Spacer(Modifier.height(16.dp))
                    Text(
                        b.spans.annotated(),
                        color = headingColor,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                is MdBlock.Paragraph -> {
                    Text(
                        b.spans.annotated(),
                        color = bodyColor,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                is MdBlock.Bullet -> {
                    Row {
                        Text("•", color = bodyColor, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            b.spans.annotated(),
                            color = bodyColor,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

private fun List<MdSpan>.annotated(): AnnotatedString = buildAnnotatedString {
    this@annotated.forEach { s ->
        withStyle(
            SpanStyle(
                fontWeight = if (s.bold) FontWeight.Bold else null,
                fontStyle = if (s.italic) FontStyle.Italic else null,
            ),
        ) { append(s.text) }
    }
}
