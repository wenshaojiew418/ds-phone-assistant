package com.deepseek.android.harness.ui

/** Pure state snapshot for tests and state restoration. */
data class TypewriterSnapshot(
    val target: String,
    val revealed: Int,
    val sourceComplete: Boolean,
    val paused: Boolean,
)

/**
 * Deterministic frame-driven character reveal buffer.
 * - Incoming SSE bursts only append to [target]; UI reveals characters smoothly from [revealed].
 * - Punctuation and newlines add a small, explicit pause.
 * - Once source is marked complete (or [finishNow] is called), remaining characters complete immediately.
 * - Stopping/background pauses without resetting [revealed], so resuming never replays revealed text.
 */
class TypewriterEngine(
    initialTarget: String = "",
    initialRevealed: Int = 0,
    private val baseCharsPerSecond: Double = 52.0,
) {
    var target: String = initialTarget
        private set
    var revealed: Int = initialRevealed.coerceIn(0, initialTarget.length)
        private set
    var sourceComplete: Boolean = false
        private set
    var paused: Boolean = false
        private set

    private var carryMs: Double = 0.0
    private var pauseRemainingMs: Double = 0.0

    val isFullyRevealed: Boolean get() = revealed >= target.length
    val visibleText: String get() = target.take(revealed)

    fun snapshot(): TypewriterSnapshot = TypewriterSnapshot(target, revealed, sourceComplete, paused)

    fun syncTarget(fullReceivedText: String) {
        target = fullReceivedText
        revealed = revealed.coerceIn(0, target.length)
    }

    fun append(chunk: String) {
        if (chunk.isNotEmpty()) target += chunk
    }

    fun markSourceComplete() {
        sourceComplete = true
    }

    fun pause() {
        paused = true
    }

    fun resume() {
        paused = false
    }

    fun finishNow(): String {
        sourceComplete = true
        paused = false
        pauseRemainingMs = 0.0
        carryMs = 0.0
        revealed = target.length
        return target
    }

    /** Advance by [elapsedMs]; returns number of newly revealed characters in this step. */
    fun advance(elapsedMs: Long): Int {
        if (elapsedMs <= 0L || paused) return 0
        if (sourceComplete) {
            val before = revealed
            revealed = target.length
            carryMs = 0.0
            pauseRemainingMs = 0.0
            return revealed - before
        }
        var budget = elapsedMs.toDouble()
        if (pauseRemainingMs > 0.0) {
            val used = minOf(pauseRemainingMs, budget)
            pauseRemainingMs -= used
            budget -= used
            if (budget <= 0.0) return 0
        }
        carryMs += budget
        var steps = 0
        var guard = 0
        while (guard++ < 512 && revealed < target.length) {
            val backlog = target.length - revealed
            val speed = baseCharsPerSecond * when {
                backlog > 160 -> 2.2
                backlog > 80 -> 1.5
                else -> 1.0
            }
            val perCharMs = 1000.0 / speed
            if (carryMs + 1e-6 < perCharMs) break
            carryMs -= perCharMs
            val ch = target[revealed]
            revealed++
            steps++
            val pause = punctuationPauseMs(ch)
            if (pause > 0L) {
                pauseRemainingMs = pause.toDouble()
                // Consume immediately from remaining carry if available.
                val used = minOf(pauseRemainingMs, carryMs)
                pauseRemainingMs -= used
                carryMs -= used
                if (pauseRemainingMs > 0.0) break
            }
        }
        return steps
    }

    companion object {
        fun punctuationPauseMs(ch: Char): Long = when (ch) {
            '。', '！', '？', '!', '?' -> 120L
            '，', ',', '、', '；', ';', '：', ':' -> 45L
            '\n' -> 40L
            else -> 0L
        }
    }
}

/**
 * Decides initial reveal index on entering/recomposing a chat page:
 * - Completed/history messages never animate from 0.
 * - Messages already streaming when the page was entered resume from their entry-time length (no replay/flicker).
 * - Brand-new messages created after entering start at 0 so SSE bursts are revealed progressively.
 */
class StreamingSessionPolicy(private val entryLengths: Map<String, Int>) {
    fun initialRevealed(messageId: String, contentLength: Int, isStreaming: Boolean): Int {
        if (!isStreaming) return contentLength
        return if (entryLengths.containsKey(messageId)) entryLengths.getValue(messageId).coerceIn(0, contentLength) else 0
    }
}

data class MarkdownFrame(val text: String, val parseRevision: Long, val didParse: Boolean)

/**
 * Throttles Markdown source preparation by time and character delta; final/complete frame is always exact.
 * Prevents re-parsing full Markdown on every revealed character.
 */
class MarkdownParseThrottle(
    private val minIntervalMs: Long = 110L,
    private val minCharsDelta: Int = 18,
) {
    private var lastInput: String? = null
    private var lastFrame: MarkdownFrame? = null
    private var lastTimeMs: Long = Long.MIN_VALUE / 2
    private var revision: Long = 0L
    var parseCount: Int = 0
        private set

    fun submit(raw: String, isComplete: Boolean, nowMs: Long): MarkdownFrame {
        val prev = lastFrame
        if (prev != null && !isComplete && lastInput != null) {
            val last = lastInput!!
            val delta = kotlin.math.abs(raw.length - last.length)
            val newlinesAdded = raw.count { it == '\n' } - last.count { it == '\n' }
            val timeReady = nowMs - lastTimeMs >= minIntervalMs
            val charReady = delta >= minCharsDelta
            val blockBoundaryReady = newlinesAdded > 0 && nowMs - lastTimeMs >= 60L
            if (!((timeReady && charReady) || blockBoundaryReady)) {
                return prev.copy(didParse = false)
            }
        }
        parseCount++
        revision++
        val text = sanitizeMarkdownForDisplay(raw, isComplete)
        lastInput = raw
        lastTimeMs = nowMs
        return MarkdownFrame(text, revision, true).also { lastFrame = it }
    }
}

/**
 * Streaming-safe Markdown normalization:
 * - Unclosed ** / ` markers never leak raw ** or ` to screen while typing.
 * - Partial pipe rows before a table header separator render as clean text (no raw | source).
 * - Unclosed code fences are preserved so the block parser safely renders them as a code block.
 */
fun sanitizeMarkdownForDisplay(raw: String, isComplete: Boolean): String {
    if (isComplete || raw.isEmpty()) return raw
    val lines = raw.split('\n')
    val sepRe = Regex("^\\s*\\|?\\s*:?-{2,}")
    // Precompute which pipe lines belong to an already-valid table (header + separator + rows).
    val validTableLine = BooleanArray(lines.size)
    var k = 0
    while (k < lines.size) {
        if (lines[k].contains('|') && k + 1 < lines.size && sepRe.containsMatchIn(lines[k + 1])) {
            validTableLine[k] = true
            validTableLine[k + 1] = true
            k += 2
            while (k < lines.size && lines[k].isNotBlank() && lines[k].contains('|')) {
                validTableLine[k] = true
                k++
            }
        } else k++
    }
    val out = ArrayList<String>(lines.size)
    var inFence = false
    for (i in lines.indices) {
        val line = lines[i]
        if (line.trimStart().startsWith("```")) {
            inFence = !inFence
            out += line
            continue
        }
        if (inFence || validTableLine[i]) {
            out += line
            continue
        }
        val trimmed = line.trim()
        val partialTableRow = trimmed.startsWith("|") && trimmed.count { it == '|' } >= 2
        out += if (partialTableRow) cleanPipeText(line) else cleanInlineMarkers(line)
    }
    return out.joinToString("\n")
}

private fun cleanPipeText(line: String): String {
    val inner = line.trim().removePrefix("|").removeSuffix("|")
    return inner.split('|').map { cleanInlineMarkers(it.trim()) }.filter { it.isNotEmpty() }.joinToString(" · ")
}

private fun cleanInlineMarkers(line: String): String {
    var s = line
    // Remove trailing unmatched bold/italic delimiter pairs so ** never flashes raw.
    while (s.countOccurrences("**") % 2 != 0) {
        val idx = s.lastIndexOf("**")
        s = s.removeRange(idx, idx + 2)
    }
    val tickCount = s.count { it == '`' }
    if (tickCount % 2 != 0) {
        val idx = s.lastIndexOf('`')
        s = s.removeRange(idx, idx + 1)
    }
    return s
}

private fun String.countOccurrences(token: String): Int {
    if (token.isEmpty()) return 0
    var count = 0
    var idx = 0
    while (true) {
        val found = indexOf(token, idx)
        if (found < 0) break
        count++
        idx = found + token.length
    }
    return count
}
