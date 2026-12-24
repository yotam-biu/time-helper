package com.yotam.timehelper

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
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
)

/** Stable color per course name so a course looks the same everywhere. */
fun courseColor(course: String): Color =
    if (course.isBlank()) Color(0xFF7A7A7A)
    else coursePalette[Math.floorMod(course.hashCode(), coursePalette.size)]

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
    val hasExam = events.any { it.kind == EventKind.EXAM }
    val mainColor = events.firstOrNull()?.let { courseColor(it.course) }
    val bg = when {
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        hasExam -> Color(0xFFFFE1E1)
        mainColor != null -> mainColor.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    val borderColor = when {
        selected -> MaterialTheme.colorScheme.primary
        isToday -> MaterialTheme.colorScheme.outline
        else -> Color.Transparent
    }
    Column(
        modifier
            .aspectRatio(0.8f)
            .clip(shape)
            .background(bg, shape)
            .then(if (borderColor != Color.Transparent) Modifier.border(1.5.dp, borderColor, shape) else Modifier)
            .clickable(onClick = onClick)
            .padding(3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            day.toString(),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected || isToday) FontWeight.Bold else FontWeight.Normal,
        )
        events.take(2).forEach { e ->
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
        if (events.size > 2) {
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
