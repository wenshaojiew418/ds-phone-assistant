package com.deepseek.android.harness.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Minimal M3 Markdown renderer: bold, italic, inline code, headings, lists, tables, code fences, quotes. */
@Composable
fun MarkdownContent(
    text: String,
    modifier: Modifier = Modifier,
    highlight: String? = null,
    frontierCount: Int = 0,
) {
    // Only re-parse blocks when sanitized/throttled text changes, never on every character frame.
    val blocks = remember(text) { parseBlocks(text) }
    val hlStyle = SpanStyle(
        background = MaterialTheme.colorScheme.primaryContainer,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
    val frontierBg = MaterialTheme.extraColors.frontierHighlight
    Column(modifier) {
        blocks.forEachIndexed { index, block ->
            if (index > 0) Spacer(Modifier.height(6.dp))
            val isLast = index == blocks.lastIndex
            MarkdownBlock(block, highlight, hlStyle, if (isLast) frontierCount else 0, frontierBg)
        }
    }
}

/**
 * Typewriter Markdown renderer: uses [MarkdownParseThrottle] so parseBlocks runs at block/110ms cadence
 * rather than per character; incomplete bold/backticks/tables degrade safely and final frame is exact.
 */
@Composable
fun StreamingMarkdownContent(
    visibleText: String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
    highlight: String? = null,
) {
    val throttle = remember { MarkdownParseThrottle() }
    val frame = remember(visibleText, isStreaming) {
        throttle.submit(visibleText, isComplete = !isStreaming, nowMs = System.currentTimeMillis())
    }
    Column(modifier) {
        if (frame.text.isNotBlank()) {
            MarkdownContent(
                text = frame.text,
                highlight = highlight,
                frontierCount = if (isStreaming) 10 else 0,
            )
        }
        if (isStreaming && !LocalReduceMotion.current) {
            val caret = MaterialTheme.extraColors.caret
            Box(
                Modifier
                    .padding(top = 5.dp)
                    .size(width = 2.dp, height = 15.dp)
                    .background(caret, RoundedCornerShape(1.dp)),
            )
        }
    }
}

private sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class ListBlock(val items: List<String>, val ordered: Boolean) : MdBlock
    data class Code(val lang: String, val code: String) : MdBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock
    data class Quote(val text: String) : MdBlock
    data object Divider : MdBlock
}

@Composable
private fun MarkdownBlock(block: MdBlock, highlight: String?, hlStyle: SpanStyle, frontierCount: Int = 0, frontierBg: Color? = null) {
    when (block) {
        is MdBlock.Heading -> Text(
            inline(block.text, highlight, hlStyle, frontierCount, frontierBg),
            style = when (block.level) {
                1 -> MaterialTheme.typography.titleLarge
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            },
        )
        is MdBlock.Paragraph -> Text(inline(block.text, highlight, hlStyle, frontierCount, frontierBg), style = MaterialTheme.typography.bodyMedium)
        is MdBlock.ListBlock -> Column {
            block.items.forEachIndexed { i, item ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        if (block.ordered) "${i + 1}. " else "• ",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(inline(item, highlight, hlStyle, if (i == block.items.lastIndex) frontierCount else 0, frontierBg), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                }
            }
        }
        is MdBlock.Code -> Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(10.dp)) {
                if (block.lang.isNotBlank()) {
                    Text(block.lang, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    block.code,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
            }
        }
        is MdBlock.Table -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            val cols = maxOf(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0)
            Row {
                repeat(cols) { c ->
                    Text(
                        inline(block.headers.getOrNull(c).orEmpty(), highlight, hlStyle),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.widthIn(min = 88.dp).padding(6.dp),
                    )
                }
            }
            HorizontalDivider()
            block.rows.forEach { row ->
                Row {
                    repeat(cols) { c ->
                        Text(
                            inline(row.getOrNull(c).orEmpty(), highlight, hlStyle),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.widthIn(min = 88.dp).padding(6.dp),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
        }
        is MdBlock.Quote -> Surface(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(inline(block.text, highlight, hlStyle), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(10.dp))
        }
        MdBlock.Divider -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
    }
}

private fun inline(raw: String, highlight: String? = null, hlStyle: SpanStyle? = null, frontierCount: Int = 0, frontierBg: Color? = null): AnnotatedString = buildAnnotatedString {
    var i = 0
    var plainStart = 0
    fun appendPlain(segment: String) {
        if (highlight.isNullOrEmpty() || hlStyle == null) {
            append(segment)
            return
        }
        var from = 0
        while (from < segment.length) {
            val idx = segment.indexOf(highlight, from)
            if (idx < 0) {
                append(segment.substring(from))
                break
            }
            if (idx > from) append(segment.substring(from, idx))
            withStyle(hlStyle) { append(segment.substring(idx, idx + highlight.length)) }
            from = idx + highlight.length
        }
    }
    fun flushPlain(end: Int) {
        if (end > plainStart) appendPlain(raw.substring(plainStart, end))
    }
    while (i < raw.length) {
        when {
            raw.startsWith("**", i) -> {
                val end = raw.indexOf("**", i + 2)
                if (end > i + 2) {
                    flushPlain(i)
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendPlain(raw.substring(i + 2, end)) }
                    i = end + 2
                    plainStart = i
                } else i++
            }
            raw[i] == '`' -> {
                val end = raw.indexOf('`', i + 1)
                if (end > i + 1) {
                    flushPlain(i)
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { appendPlain(raw.substring(i + 1, end)) }
                    i = end + 1
                    plainStart = i
                } else i++
            }
            raw[i] == '*' && i + 1 < raw.length && raw[i + 1] != '*' -> {
                val end = raw.indexOf('*', i + 1)
                if (end > i + 1) {
                    flushPlain(i)
                    withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) {
                        appendPlain(raw.substring(i + 1, end))
                    }
                    i = end + 1
                    plainStart = i
                } else i++
            }
            else -> i++
        }
    }
    flushPlain(raw.length)
    if (frontierCount > 0 && frontierBg != null && length > 0) {
        addStyle(SpanStyle(background = frontierBg), maxOf(0, length - frontierCount), length)
    }
}

private val headingRe = Regex("^\\s*(#{1,6})\\s+(.*)$")
private val bulletRe = Regex("^\\s*[-*+]\\s+(.*)$")
private val orderedRe = Regex("^\\s*\\d+[.)]\\s+(.*)$")
private val quoteRe = Regex("^\\s*>\\s?(.*)$")
private val dividerRe = Regex("^\\s*([-*_])\\s*\\1\\s*\\1[\\s\\-*_]*$")
private val tableSepRe = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

private fun parseBlocks(text: String): List<MdBlock> {
    val lines = text.replace("\r\n", "\n").split("\n")
    val out = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        if (line.isBlank()) { i++; continue }
        when {
            line.trim().startsWith("```") -> {
                val lang = line.trim().removePrefix("```").trim()
                i++
                val code = mutableListOf<String>()
                while (i < lines.size && !lines[i].trim().startsWith("```")) { code += lines[i]; i++ }
                if (i < lines.size) i++
                out += MdBlock.Code(lang, code.joinToString("\n"))
            }
            dividerRe.matches(line) -> { out += MdBlock.Divider; i++ }
            headingRe.matchEntire(line) != null -> {
                val m = headingRe.matchEntire(line)!!
                out += MdBlock.Heading(m.groupValues[1].length, m.groupValues[2])
                i++
            }
            i + 1 < lines.size && line.contains('|') && tableSepRe.matches(lines[i + 1]) -> {
                val headers = splitRow(line)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && lines[i].contains('|') && lines[i].isNotBlank()) {
                    rows += splitRow(lines[i]); i++
                }
                out += MdBlock.Table(headers, rows)
            }
            bulletRe.matchEntire(line) != null -> {
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val m = bulletRe.matchEntire(lines[i]) ?: break
                    items += m.groupValues[1]; i++
                }
                out += MdBlock.ListBlock(items, false)
            }
            orderedRe.matchEntire(line) != null -> {
                val items = mutableListOf<String>()
                while (i < lines.size) {
                    val m = orderedRe.matchEntire(lines[i]) ?: break
                    items += m.groupValues[1]; i++
                }
                out += MdBlock.ListBlock(items, true)
            }
            quoteRe.matchEntire(line) != null -> {
                val parts = mutableListOf<String>()
                while (i < lines.size) {
                    val m = quoteRe.matchEntire(lines[i]) ?: break
                    parts += m.groupValues[1]; i++
                }
                out += MdBlock.Quote(parts.joinToString(" "))
            }
            else -> {
                val parts = mutableListOf<String>()
                while (i < lines.size && lines[i].isNotBlank() &&
                    headingRe.matchEntire(lines[i]) == null &&
                    bulletRe.matchEntire(lines[i]) == null &&
                    orderedRe.matchEntire(lines[i]) == null &&
                    quoteRe.matchEntire(lines[i]) == null &&
                    dividerRe.matches(lines[i]) == false &&
                    !lines[i].trim().startsWith("```")
                ) {
                    parts += lines[i].trim(); i++
                }
                out += MdBlock.Paragraph(parts.joinToString(" "))
            }
        }
    }
    return out
}

private fun splitRow(line: String): List<String> = line.trim()
    .removePrefix("|").removeSuffix("|")
    .split('|')
    .map { it.trim() }
