package com.deepseek.android.harness.ui

import com.deepseek.android.harness.data.SessionSummary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class SessionGroup(val title: String, val sessions: List<SessionSummary>)

/** Group history rows into 今天 / 昨天 / 7天内 / 更早 using local calendar days. */
fun groupSessionsByDay(
    sessions: List<SessionSummary>,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): List<SessionGroup> {
    val todayStart = LocalDate.ofInstant(Instant.ofEpochMilli(now), zone).atStartOfDay(zone).toInstant().toEpochMilli()
    val dayMs = 24L * 60 * 60 * 1000
    val today = mutableListOf<SessionSummary>()
    val yesterday = mutableListOf<SessionSummary>()
    val week = mutableListOf<SessionSummary>()
    val earlier = mutableListOf<SessionSummary>()
    sessions.sortedByDescending { it.updatedAt }.forEach { s ->
        when {
            s.updatedAt >= todayStart -> today += s
            s.updatedAt >= todayStart - dayMs -> yesterday += s
            s.updatedAt >= todayStart - 6 * dayMs -> week += s
            else -> earlier += s
        }
    }
    return listOf(
        "今天" to today,
        "昨天" to yesterday,
        "7天内" to week,
        "更早" to earlier,
    ).filter { it.second.isNotEmpty() }.map { SessionGroup(it.first, it.second) }
}
