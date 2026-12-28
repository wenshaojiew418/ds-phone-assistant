package com.deepseek.android.harness.phone

data class TapTarget(val text: String = "", val resourceId: String = "")

sealed interface Resolution {
    data class Click(val stage: ClickStage, val nodeIndex: Int, val targetIndex: Int?, val bounds: String?) : Resolution
    /** No exact match: never guess-click. */
    data object NotFound : Resolution
}

/**
 * Strict degradation order:
 * 1) exact node performAction(CLICK)
 * 2) nearest clickable ancestor performAction(CLICK)
 * 3) coordinate gesture ONLY when the exact target node's bounds are known
 * Never clicks an unrelated node when resolution fails.
 */
object NodeResolver {
    fun resolve(nodes: List<ScreenNode>, target: TapTarget): Resolution {
        if (target.text.isBlank() && target.resourceId.isBlank()) return Resolution.NotFound
        val byIndex = nodes.associateBy { it.index }
        val exact = nodes.firstOrNull { node ->
            (target.resourceId.isNotBlank() && node.resourceId == target.resourceId) ||
                (target.text.isNotBlank() && (node.text == target.text || node.contentDesc == target.text))
        } ?: return Resolution.NotFound

        if (exact.clickable) {
            return Resolution.Click(ClickStage.EXACT_NODE, exact.index, exact.index, exact.bounds)
        }

        var ancestor = exact.parentIndex?.let { byIndex[it] }
        val seen = mutableSetOf<Int>()
        while (ancestor != null && seen.add(ancestor.index)) {
            if (ancestor.clickable) {
                return Resolution.Click(ClickStage.CLICKABLE_ANCESTOR, ancestor.index, exact.index, exact.bounds)
            }
            ancestor = ancestor.parentIndex?.let { byIndex[it] }
        }

        val b = exact.bounds ?: return Resolution.NotFound
        val coords = parseBounds(b) ?: return Resolution.NotFound
        if (coords[0] >= coords[2] || coords[1] >= coords[3]) return Resolution.NotFound
        return Resolution.Click(ClickStage.COORDINATE_GESTURE, exact.index, exact.index, b)
    }

    fun parseBounds(bounds: String): IntArray? = runCatching {
        val p = bounds.split(',').map { it.trim().toInt() }
        if (p.size == 4) intArrayOf(p[0], p[1], p[2], p[3]) else null
    }.getOrNull()
}
