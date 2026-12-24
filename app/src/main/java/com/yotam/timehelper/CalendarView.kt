package com.yotam.timehelper

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

private val coursePalette = listOf(
    Color(0xFF8E6BBF), // purple
    Color(0xFF2E9D5B),
    Color(0xFF2B7BD6),
    Color(0xFFD9822B),
    Color(0xFFC2416B),
    Color(0xFF178F8F),
    Color(0xFF7A8B2E),
    Color(0xFF6D4C41),
    Color(0xFF5C6BC0),
)

/** Distinct colors per course: courses get palette slots in sorted order, not by hash. */
object CourseColors {
    private var assigned: Map<String, Color> = emptyMap()

    fun update(courses: List<String>) {
        assigned = courses.sorted().mapIndexed { i, c -> c to coursePalette[i % coursePalette.size] }.toMap()
    }

    fun of(course: String): Color =
        if (course.isBlank()) Color(0xFF7A7A7A)
        else assigned[course] ?: coursePalette[Math.floorMod(course.hashCode(), coursePalette.size)]
}

fun courseColor(course: String): Color = CourseColors.of(course)

@Composable
fun MonthCalendar(
    month: YearMonth,
    selectedDay: LocalDate,
    events: Map<LocalDate, List<Event>>,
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
                                selected = date == selectedDay,
                                isToday = date == today,
                                onClick = { onDayClick(date) },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Box(Modifier.weight(1f).aspectRatio(0.8f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: Int,
    events: List<Event>,
    selected: Boolean,
    isToday: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    // One stripe per distinct course (exams red), so busy days show every course at a glance.
    val stripes = events
        .map { if (it.kind == EventKind.EXAM) Color(0xFFE53935) else courseColor(it.course) }
        .distinct()
        .take(4)
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        isToday -> MaterialTheme.colorScheme.outline
        else -> Color.Transparent
    }
    Box(
        modifier
            .aspectRatio(0.8f)
            .clip(shape)
            .then(if (borderColor != Color.Transparent) Modifier.border(if (selected) 2.dp else 1.5.dp, borderColor, shape) else Modifier)
            .clickable(onClick = onClick),
    ) {
        if (stripes.isNotEmpty()) {
            Row(Modifier.matchParentSize()) {
                stripes.forEach { c ->
                    Box(Modifier.weight(1f).fillMaxHeight().background(c.copy(alpha = if (selected) 0.32f else 0.22f)))
                }
            }
        } else if (selected) {
            Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)))
        }
        DayCellContent(day, events, selected, isToday)
    }
}

@Composable
private fun DayCellContent(day: Int, events: List<Event>, selected: Boolean, isToday: Boolean) {
    Column(
        Modifier.fillMaxSize().padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            day.toString(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected || isToday) FontWeight.Bold else FontWeight.Normal,
        )
        val labels = events.distinctBy { if (it.kind == EventKind.EXAM) "exam:" + it.id else it.course }
        labels.take(2).forEach { e ->
            Text(
                if (e.kind == EventKind.EXAM) "מבחן" else shortLabel(e),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                maxLines = 1,
                overflow = TextOverflow.Clip,
                color = if (e.kind == EventKind.EXAM) Color(0xFFB3261E) else courseColor(e.course),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (labels.size > 2) {
            Box(
                Modifier
                    .fillMaxWidth(0.5f)
                    .height(2.dp)
                    .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(1.dp)),
            )
        }
    }
}

private fun shortLabel(e: Event): String = (e.course.ifBlank { e.title }).take(6)
