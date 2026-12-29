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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private val FallbackGray = Color(0xFF8D8D8D)

/** Category look, filled from the private Drive snapshot. Empty until the first sync. */
object CategoryStyle {
    var all: List<Category> = emptyList()
        private set
    private var byId: Map<String, Category> = emptyMap()

    fun update(items: List<Category>) {
        all = items
        byId = items.associateBy { it.id }
    }

    fun color(id: String): Color = byId[id]?.let { Color(it.color) } ?: FallbackGray
    fun isVacation(id: String): Boolean = byId[id]?.vacation == true
}

private val ExamRed = Color(0xFFD32F2F)

/** Visible timeline inside a day cell. */
private const val DAY_START_MIN = 7 * 60
private const val DAY_END_MIN = 21 * 60

/** Days with any class or exam are study days, so holiday markers are hidden there. */
fun isStudyDay(events: List<Event>) = events.any { it.kind == EventKind.CLASS || it.kind == EventKind.EXAM }

@Composable
fun GroupLegend(focus: String?, onFocus: (String?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CategoryStyle.all.forEach { g ->
            FilterChip(
                selected = focus == g.id,
                onClick = { onFocus(if (focus == g.id) null else g.id) },
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(CategoryStyle.color(g.id), CircleShape))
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
    focus: String?,
    onMonthChange: (YearMonth) -> Unit,
    onDayClick: (LocalDate) -> Unit,
) {
    val today = LocalDate.now()
    val nowMs = rememberNowMs(events)
    val hebrew = Locale("he", "IL")
    val monthTitle = "${month.month.getDisplayName(TextStyle.FULL, hebrew)} ${month.year}"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NavHeader(
            monthTitle,
            onBack = { onMonthChange(month.minusMonths(1)) },
            onForward = { onMonthChange(month.plusMonths(1)) },
        )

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
                                date = date,
                                events = events[date].orEmpty(),
                                focus = focus,
                                selected = date == selectedDay,
                                isToday = date == today,
                                nowMs = nowMs,
                                onClick = { onDayClick(date) },
                                modifier = Modifier.weight(1f).aspectRatio(0.7f),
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
private fun layoutSlots(events: List<Event>, day: LocalDate): List<Slot> {
    val slots = events.filter { it.start != null }.map { e ->
        val s = e.start!!.toSecondOfDay() / 60
        val fallback = if (e.kind == EventKind.EXAM) 180 else 60
        val rawEnd = e.end?.toSecondOfDay()?.div(60)
        val end = when {
            e.kind == EventKind.TASK && e.end == null -> ongoingEnd(day, s)
            rawEnd == null -> s + fallback
            rawEnd > s -> rawEnd
            rawEnd == s -> s + 1 // a one-minute task still gets a mark
            else -> DAY_END_MIN // crossed midnight: draw until the end of the visible day
        }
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

private fun ongoingEnd(day: LocalDate, startMin: Int): Int {
    val today = LocalDate.now()
    val nowMin = LocalTime.now().toSecondOfDay() / 60
    return when {
        day.isBefore(today) -> DAY_END_MIN
        day.isAfter(today) -> (startMin + 30).coerceAtMost(DAY_END_MIN)
        else -> nowMin.coerceAtLeast(startMin + 1)
    }
}

@Composable
private fun DayCell(
    date: LocalDate,
    events: List<Event>,
    focus: String?,
    selected: Boolean,
    isToday: Boolean,
    nowMs: Long,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showTitles: Boolean = false,
) {
    val shape = RoundedCornerShape(8.dp)
    val studyDay = isStudyDay(events)
    val vacationId = events.firstOrNull { CategoryStyle.isVacation(it.group) }?.group
    val vacation = !studyDay && vacationId != null
    val allDay = events.filter { it.start == null && !CategoryStyle.isVacation(it.group) }
    val slots = layoutSlots(events, date)
    val hasExam = events.any { it.kind == EventKind.EXAM }

    fun tint(g: String, strong: Float): Color {
        val dim = focus != null && focus != g
        return if (dim) Color(0xFFBDBDBD).copy(alpha = 0.18f) else CategoryStyle.color(g).copy(alpha = strong)
    }

    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        isToday -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    BoxWithConstraints(
        modifier
            .clip(shape)
            .background(if (vacation) tint(vacationId ?: "", 0.35f) else Color.Transparent)
            .border(if (selected) 2.dp else if (isToday) 1.5.dp else 0.5.dp, borderColor, shape)
            .clickable(onClick = onClick),
    ) {
        val h = maxHeight
        val w = maxWidth
        val stripH = if (showTitles) WEEK_STRIP else 4.dp
        val top = if (allDay.isNotEmpty() || showTitles) stripH else 0.dp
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
            val items = allDay.distinctBy { if (showTitles) it.id else "${it.group}${it.kind}" }
            Row(Modifier.fillMaxWidth().height(stripH)) {
                items.forEach { e ->
                    val c = if (e.kind == EventKind.EXAM) ExamRed else tint(e.group, 0.9f)
                    Box(Modifier.weight(1f).fillMaxHeight().background(c), contentAlignment = Alignment.Center) {
                        if (showTitles) {
                            Text(e.title, fontSize = 8.sp, lineHeight = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
                        }
                    }
                }
            }
        }

        slots.forEach { s ->
            val y0 = ((s.startMin - DAY_START_MIN).coerceIn(0, DAY_END_MIN - DAY_START_MIN)) / span
            val y1 = ((s.endMin - DAY_START_MIN).coerceIn(0, DAY_END_MIN - DAY_START_MIN)) / span
            if (y1 > y0) {
                val colW = w / s.columns
                // offset() mirrors in RTL, so column 0 sits on the right like the timetable.
                val x = colW * s.column
                val rawH = timelineH * (y1 - y0)
                val drawH = if (rawH < 2.dp) 2.dp else rawH
                val groups = listOf(s.event.group, s.event.group2).filter { it.isNotBlank() }.distinct()
                Box(
                    Modifier
                        .offset(x = x, y = top + timelineH * y0)
                        .width(colW)
                        .height(drawH)
                        .padding(horizontal = 0.5.dp)
                        .then(
                            if (s.event.kind == EventKind.EXAM) Modifier.border(1.5.dp, ExamRed, RoundedCornerShape(2.dp))
                            else Modifier,
                        ),
                ) {
                    Row(Modifier.fillMaxWidth().height(drawH)) {
                        groups.ifEmpty { listOf(s.event.group) }.forEach { g ->
                            Box(Modifier.weight(1f).height(drawH).background(tint(g, 0.75f)))
                        }
                    }
                    if (showTitles && drawH >= 12.dp) {
                        Text(
                            s.event.title,
                            modifier = Modifier.padding(1.dp),
                            fontSize = 8.sp,
                            lineHeight = 9.sp,
                            overflow = TextOverflow.Ellipsis,
                            color = Color.White,
                        )
                    }
                }
            }
        }

        if (!showTitles) {
            val hoursLabel = formatHalfHours(dayWorkMinutes(events, nowMs))
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = top + 1.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    date.dayOfMonth.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected || isToday) FontWeight.Bold else FontWeight.Normal,
                    color = if (hasExam) ExamRed else MaterialTheme.colorScheme.onSurface,
                )
                if (hoursLabel != null) {
                    Text(
                        hoursLabel,
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
@Composable
private fun NavHeader(title: String, onBack: () -> Unit, onForward: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // RTL: back sits on the right, forward on the left; ‹ › are bidi-mirrored glyphs.
        IconButton(onClick = onBack) { Text("‹", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        IconButton(onClick = onForward) { Text("›", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
    }
}

fun weekStart(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value % 7).toLong())

private val WEEK_CELL_HEIGHT = 440.dp
private val WEEK_STRIP = 14.dp
private val HOUR_COL = 18.dp

@Composable
fun WeekCalendar(
    selectedDay: LocalDate,
    events: Map<LocalDate, List<Event>>,
    focus: String?,
    onWeekChange: (LocalDate) -> Unit,
    onDayClick: (LocalDate) -> Unit,
) {
    val today = LocalDate.now()
    val nowMs = rememberNowMs(events)
    val hebrew = Locale("he", "IL")
    val start = weekStart(selectedDay)
    val end = start.plusDays(6)
    fun monthName(d: LocalDate) = d.month.getDisplayName(TextStyle.FULL, hebrew)
    val title = if (start.month == end.month) {
        "${start.dayOfMonth}–${end.dayOfMonth} ב${monthName(end)} ${end.year}"
    } else {
        "${start.dayOfMonth} ב${monthName(start)} – ${end.dayOfMonth} ב${monthName(end)} ${end.year}"
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        NavHeader(
            title,
            onBack = { onWeekChange(selectedDay.minusWeeks(1)) },
            onForward = { onWeekChange(selectedDay.plusWeeks(1)) },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.width(HOUR_COL))
            (0..6).forEach { i ->
                val d = start.plusDays(i.toLong())
                val dayEvents = events[d].orEmpty()
                val hasExam = dayEvents.any { it.kind == EventKind.EXAM }
                val hoursLabel = formatHalfHours(dayWorkMinutes(dayEvents, nowMs))
                Column(
                    Modifier.weight(1f).clickable { onDayClick(d) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        d.dayOfWeek.getDisplayName(TextStyle.NARROW, hebrew),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            d.dayOfMonth.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (d == selectedDay || d == today) FontWeight.Bold else FontWeight.Normal,
                            color = when {
                                hasExam -> ExamRed
                                d == today -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                        )
                        if (hoursLabel != null) {
                            Text(
                                hoursLabel,
                                fontSize = 9.sp,
                                lineHeight = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            HourLabels(Modifier.width(HOUR_COL).height(WEEK_CELL_HEIGHT))
            (0..6).forEach { i ->
                val d = start.plusDays(i.toLong())
                DayCell(
                    date = d,
                    events = events[d].orEmpty(),
                    focus = focus,
                    selected = d == selectedDay,
                    isToday = d == today,
                    nowMs = nowMs,
                    onClick = { onDayClick(d) },
                    modifier = Modifier.weight(1f).height(WEEK_CELL_HEIGHT),
                    showTitles = true,
                )
            }
        }
    }
}

@Composable
private fun rememberNowMs(events: Map<LocalDate, List<Event>>): Long {
    val ongoing = events.values.any { day ->
        day.any { it.kind == EventKind.TASK && it.end == null && it.start != null }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ongoing) {
        now = System.currentTimeMillis()
        while (ongoing) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/** Task minutes on that day, same counting as the day summary. */
fun dayWorkMinutes(events: List<Event>, nowMs: Long): Long =
    events.filter { it.kind == EventKind.TASK }.sumOf { e ->
        val start = e.start ?: return@sumOf 0L
        val end = e.end
        if (end != null) {
            var minutes = java.time.Duration.between(start, end).toMinutes()
            if (minutes <= 0) minutes += 24 * 60
            minutes
        } else {
            val started = e.date.atTime(start).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            ((nowMs - started).coerceAtLeast(0) / 60000)
        }
    }

/** Nearest hour or half hour, e.g. 4 or 4.5. Null when it rounds to zero. */
fun formatHalfHours(minutes: Long): String? {
    val halves = Math.round(minutes / 30.0).toInt()
    if (halves <= 0) return null
    return if (halves % 2 == 0) "${halves / 2}" else "${halves / 2}.5"
}

@Composable
private fun HourLabels(modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val timelineH = maxHeight - WEEK_STRIP
        val span = (DAY_END_MIN - DAY_START_MIN).toFloat()
        for (h in 8..20 step 2) {
            Text(
                h.toString(),
                modifier = Modifier.offset(y = WEEK_STRIP + timelineH * ((h * 60 - DAY_START_MIN) / span) - 6.dp),
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
