package com.yotam.timehelper

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

val EventGroup.color: Color
    get() = when (this) {
        EventGroup.GROUP -> Color(0xFF2E9D5B)
        EventGroup.GROUP -> Color(0xFF8E6BBF)
        EventGroup.GROUP -> Color(0xFF2B7BD6)
        EventGroup.VACATION -> Color(0xFFE0A526)
        EventGroup.OTHER -> Color(0xFF8D8D8D)
    }

private val ExamRed = Color(0xFFD32F2F)

/** Visible timeline inside a day cell. */
private const val DAY_START_MIN = 7 * 60
private const val DAY_END_MIN = 21 * 60

/** Days with any class or exam are study days, so holiday markers are hidden there. */
fun isStudyDay(events: List<Event>) = events.any { it.kind == EventKind.CLASS || it.kind == EventKind.EXAM }

@Composable
fun GroupLegend(focus: EventGroup?, onFocus: (EventGroup?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        EventGroup.entries.forEach { g ->
            FilterChip(
                selected = focus == g,
                onClick = { onFocus(if (focus == g) null else g) },
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(g.color, CircleShape))
                        Text(" " + g.label, fontSize = 12.sp)
                    }
                },
            )
        }
    }
}

@Composable
fun MonthCalendar(
    month: YearMonth,
    selectedDay: LocalDate,
    events: Map<LocalDate, List<Event>>,
    focus: EventGroup?,
    onMonthChange: (YearMonth) -> Unit,
    onDayClick: (LocalDate) -> Unit,
) {
    val today = LocalDate.now()
    val hebrew = Locale("he", "IL")
    val monthTitle = "${month.month.getDisplayName(TextStyle.FULL, hebrew)} ${month.year}"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = { onMonthChange(month.plusMonths(1)) }) {
                Text("›", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Text(monthTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { onMonthChange(month.minusMonths(1)) }) {
                Text("‹", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
        }

        Row(Modifier.fillMaxWidth()) {
            val days = listOf(
                DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY,
            )
            days.forEach { dow ->
                Text(
                    dow.getDisplayName(TextStyle.NARROW, hebrew),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val first = month.atDay(1)
        val startOffset = first.dayOfWeek.value % 7 // Sunday = 0
        val daysInMonth = month.lengthOfMonth()
        val rows = (startOffset + daysInMonth + 6) / 7

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(rows) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(7) { col ->
                        val dayNum = row * 7 + col - startOffset + 1
                        if (dayNum in 1..daysInMonth) {
                            val date = month.atDay(dayNum)
                            DayCell(
                                day = dayNum,
                                events = events[date].orEmpty(),
                                focus = focus,
                                selected = date == selectedDay,
                                isToday = date == today,
                                onClick = { onDayClick(date) },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Box(Modifier.weight(1f).aspectRatio(0.7f))
                        }
                    }
                }
            }
        }
    }
}

private data class Slot(val event: Event, val startMin: Int, val endMin: Int, var column: Int = 0, var columns: Int = 1)

/** Assign side-by-side columns to overlapping timed events (classic calendar layout). */
private fun layoutSlots(events: List<Event>): List<Slot> {
    val slots = events.filter { it.start != null }.map { e ->
        val s = e.start!!.toSecondOfDay() / 60
        val fallback = if (e.kind == EventKind.EXAM) 180 else 60
        val end = e.end?.toSecondOfDay()?.div(60)?.takeIf { it > s } ?: (s + fallback)
        Slot(e, s, end)
    }.sortedWith(compareBy({ it.startMin }, { -it.endMin }))

    var cluster = mutableListOf<Slot>()
    var clusterEnd = -1
    val colEnds = mutableListOf<Int>()
    fun closeCluster() {
        val n = colEnds.size.coerceAtLeast(1)
        cluster.forEach { it.columns = n }
        cluster = mutableListOf()
        colEnds.clear()
    }
    for (slot in slots) {
        if (slot.startMin >= clusterEnd && cluster.isNotEmpty()) closeCluster()
        val col = colEnds.indexOfFirst { it <= slot.startMin }
        if (col >= 0) {
            slot.column = col
            colEnds[col] = slot.endMin
        } else {
            slot.column = colEnds.size
            colEnds.add(slot.endMin)
        }
        cluster.add(slot)
        clusterEnd = maxOf(clusterEnd, slot.endMin)
    }
    if (cluster.isNotEmpty()) closeCluster()
    return slots
}

@Composable
private fun DayCell(
    day: Int,
    events: List<Event>,
    focus: EventGroup?,
    selected: Boolean,
    isToday: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(8.dp)
    val studyDay = isStudyDay(events)
    val vacation = !studyDay && events.any { it.group == EventGroup.VACATION }
    val allDay = events.filter { it.start == null && it.group != EventGroup.VACATION }
    val slots = layoutSlots(events)
    val hasExam = events.any { it.kind == EventKind.EXAM }

    fun tint(g: EventGroup, strong: Float): Color {
        val dim = focus != null && focus != g
        return if (dim) Color(0xFFBDBDBD).copy(alpha = 0.18f) else g.color.copy(alpha = strong)
    }

    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        isToday -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    BoxWithConstraints(
        modifier
            .aspectRatio(0.7f)
            .clip(shape)
            .background(if (vacation) tint(EventGroup.VACATION, 0.35f) else Color.Transparent)
            .border(if (selected) 2.dp else if (isToday) 1.5.dp else 0.5.dp, borderColor, shape)
            .clickable(onClick = onClick),
    ) {
        val h = maxHeight
        val w = maxWidth
        val stripH = 4.dp
        val top = if (allDay.isNotEmpty()) stripH else 0.dp
        val timelineH = h - top
        val span = (DAY_END_MIN - DAY_START_MIN).toFloat()

        // Faint guides at noon and 17:00: morning / afternoon / evening.
        listOf(12 * 60, 17 * 60).forEach { m ->
            Box(
                Modifier
                    .offset(y = top + timelineH * ((m - DAY_START_MIN) / span))
                    .fillMaxWidth()
                    .height(0.5.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            )
        }

        // All-day items (trips, semester markers, untimed exams) as a strip across the top.
        if (allDay.isNotEmpty()) {
            val colors = allDay.map { if (it.kind == EventKind.EXAM) ExamRed else tint(it.group, 0.9f) }.distinct()
            Row(Modifier.fillMaxWidth().height(stripH)) {
                colors.forEach { c -> Box(Modifier.weight(1f).fillMaxHeight().background(c)) }
            }
        }

        slots.forEach { s ->
            val y0 = ((s.startMin - DAY_START_MIN).coerceIn(0, DAY_END_MIN - DAY_START_MIN)) / span
            val y1 = ((s.endMin - DAY_START_MIN).coerceIn(0, DAY_END_MIN - DAY_START_MIN)) / span
            if (y1 > y0) {
                val colW = w / s.columns
                // offset() mirrors in RTL, so column 0 sits on the right like the timetable.
                val x = colW * s.column
                Box(
                    Modifier
                        .offset(x = x, y = top + timelineH * y0)
                        .width(colW)
                        .height(timelineH * (y1 - y0))
                        .padding(horizontal = 0.5.dp, vertical = 0.5.dp)
                        .background(tint(s.event.group, 0.75f), RoundedCornerShape(2.dp))
                        .then(
                            if (s.event.kind == EventKind.EXAM) Modifier.border(1.5.dp, ExamRed, RoundedCornerShape(2.dp))
                            else Modifier,
                        ),
                )
            }
        }

        Text(
            day.toString(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = top + 1.dp)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
                .padding(horizontal = 3.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected || isToday) FontWeight.Bold else FontWeight.Normal,
            color = if (hasExam) ExamRed else MaterialTheme.colorScheme.onSurface,
        )
    }
}