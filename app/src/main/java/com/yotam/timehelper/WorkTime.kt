package com.yotam.timehelper

import java.time.ZoneId

/** A counted stretch of work on one day, in minutes from midnight. */
private data class WorkSpan(val start: Int, val end: Int, val group: String, val task: Boolean)

private fun Event.workSpan(nowMs: Long): WorkSpan? {
    val startTime = start ?: return null
    val startMin = startTime.toSecondOfDay() / 60
    val endMin = when {
        kind == EventKind.TASK && end == null -> {
            val started = date.atTime(startTime).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            startMin + ((nowMs - started).coerceAtLeast(0) / 60000).toInt()
        }
        end != null -> {
            var minutes = java.time.Duration.between(startTime, end).toMinutes().toInt()
            if (minutes <= 0) minutes += 24 * 60
            startMin + minutes
        }
        else -> return null
    }
    if (endMin <= startMin) return null
    return WorkSpan(startMin, endMin, group, kind == EventKind.TASK)
}

private fun countedSpans(events: List<Event>, nowMs: Long): List<WorkSpan> =
    events.mapNotNull { e ->
        when {
            e.kind == EventKind.TASK -> e.workSpan(nowMs)
            e.kind == EventKind.CLASS && e.done -> e.workSpan(nowMs)
            else -> null
        }
    }

/** Union of tasks and confirmed classes. Overlapping minutes count once; a task keeps the minute. */
fun dayWorkMinutes(events: List<Event>, nowMs: Long): Long {
    val spans = countedSpans(events, nowMs)
    if (spans.isEmpty()) return 0
    val from = spans.minOf { it.start }
    val to = spans.maxOf { it.end }
    var total = 0
    for (m in from until to) {
        if (spans.any { m >= it.start && m < it.end }) total++
    }
    return total.toLong()
}

fun dayWorkByCategory(events: List<Event>, nowMs: Long): Map<String, Long> {
    val spans = countedSpans(events, nowMs)
    if (spans.isEmpty()) return emptyMap()
    val from = spans.minOf { it.start }
    val to = spans.maxOf { it.end }
    val counts = linkedMapOf<String, Long>()
    for (m in from until to) {
        val owner = spans.filter { m >= it.start && m < it.end }
            .minWithOrNull(compareBy<WorkSpan> { !it.task }.thenBy { it.start })
            ?: continue
        counts[owner.group] = (counts[owner.group] ?: 0) + 1
    }
    return counts
}

fun classCanBeDone(e: Event): Boolean =
    e.kind == EventKind.CLASS && e.start != null && e.end != null

fun taskOverlapsClass(task: Event, lesson: Event, nowMs: Long): Boolean {
    if (task.date != lesson.date || lesson.start == null || lesson.end == null) return false
    val a = task.workSpan(nowMs) ?: return false
    val b = lesson.workSpan(nowMs) ?: return false
    return a.start < b.end && b.start < a.end
}
