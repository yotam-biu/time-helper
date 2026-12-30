package com.yotam.timehelper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

enum class EventKind(val label: String) {
    CLASS("שיעור"),
    EXAM("מבחן"),
    TASK("משימה"),
    OTHER("אחר"),
}

/** A calendar category. Names and colors live only on the device and in Drive. */
data class Category(
    val id: String,
    val label: String,
    val color: Long,
    val vacation: Boolean = false,
)

data class RunningTask(val title: String, val startedAt: Long)

data class Event(
    val id: String,
    val date: LocalDate,
    val title: String,
    val course: String = "",
    val kind: EventKind = EventKind.CLASS,
    val group: String = "other",
    val group2: String = "",
    val start: LocalTime? = null,
    val end: LocalTime? = null,
    val note: String = "",
    val done: Boolean = false,
)

/**
 * All schedule data lives only on the device and in the user's private Drive folder.
 * Nothing personal is bundled into the (public) repo or APK.
 */
class ScheduleStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(): List<Event> {
        val arr = JSONArray(prefs.getString(KEY_EVENTS, "[]") ?: "[]")
        return buildList {
            for (i in 0 until arr.length()) {
                eventFromJson(arr.getJSONObject(i))?.let(::add)
            }
        }.sortedWith(compareBy<Event>({ it.date }, { it.start ?: LocalTime.MIN }, { it.title }))
    }

    fun forDay(day: LocalDate): List<Event> = all().filter { it.date == day }

    fun forRange(start: LocalDate, end: LocalDate): Map<LocalDate, List<Event>> =
        all().filter { it.date in start..end }.groupBy { it.date }

    fun forMonth(month: YearMonth): Map<LocalDate, List<Event>> {
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        return all().filter { it.date in start..end }.groupBy { it.date }
    }

    fun upcoming(from: LocalDate = LocalDate.now(), limit: Int = 30): List<Event> =
        all().filter { it.kind != EventKind.TASK && !it.date.isBefore(from) }.take(limit)

    fun taskHistory(limit: Int = Int.MAX_VALUE): List<Event> =
        all().filter { it.kind == EventKind.TASK }
            .sortedWith(compareByDescending<Event> { it.date }.thenByDescending { it.end ?: it.start ?: LocalTime.MIN })
            .take(limit)

    fun runningTask(): RunningTask? {
        val title = prefs.getString(KEY_TIMER_TITLE, null) ?: return null
        val started = prefs.getLong(KEY_TIMER_STARTED, 0L)
        if (started <= 0L) return null
        return RunningTask(title, started)
    }

    fun startTask(title: String) {
        prefs.edit()
            .putString(KEY_TIMER_TITLE, title)
            .putLong(KEY_TIMER_STARTED, System.currentTimeMillis())
            .apply()
    }

    fun setRunningStart(startedAt: Long) {
        if (runningTask() == null) return
        prefs.edit().putLong(KEY_TIMER_STARTED, startedAt).apply()
    }

    fun clearRunningTask() {
        prefs.edit().remove(KEY_TIMER_TITLE).remove(KEY_TIMER_STARTED).apply()
    }

    fun courses(): List<String> = all().map { it.course }.filter { it.isNotBlank() }.distinct().sorted()

    fun upsert(event: Event) {
        save(all().filterNot { it.id == event.id } + event)
    }

    fun delete(id: String) {
        save(all().filterNot { it.id == id })
    }

    fun deleteCourse(course: String) {
        save(all().filterNot { it.course == course })
    }

    fun newId(): String = UUID.randomUUID().toString()

    /** Merge events from an imported file; events with the same id are replaced. Returns count imported. */
    fun importEvents(json: JSONObject): Int {
        val arr = json.optJSONArray("events") ?: return 0
        val incoming = buildList {
            for (i in 0 until arr.length()) {
                eventFromJson(arr.getJSONObject(i))?.let(::add)
            }
        }
        val ids = incoming.map { it.id }.toSet()
        save(all().filterNot { it.id in ids } + incoming)
        return incoming.size
    }

    fun categories(): List<Category> {
        val arr = JSONArray(prefs.getString(KEY_CATEGORIES, "[]") ?: "[]")
        return buildList {
            for (i in 0 until arr.length()) {
                categoryFromJson(arr.getJSONObject(i))?.let(::add)
            }
        }
    }

    fun saveCategories(items: List<Category>) {
        val arr = JSONArray()
        items.forEach { arr.put(categoryToJson(it)) }
        prefs.edit()
            .putString(KEY_CATEGORIES, arr.toString())
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    fun category(id: String): Category? = categories().find { it.id == id }

    fun localUpdatedAt(): Long = prefs.getLong(KEY_UPDATED_AT, 0L)

    fun toSnapshotJson(): JSONObject {
        val arr = JSONArray()
        all().forEach { arr.put(eventToJson(it)) }
        val cats = JSONArray()
        categories().forEach { cats.put(categoryToJson(it)) }
        return JSONObject()
            .put("updatedAt", localUpdatedAt().takeIf { it > 0 } ?: System.currentTimeMillis())
            .put("categories", cats)
            .put("events", arr)
    }

    /** Replace local data with the Drive copy when it is newer. */
    fun importSnapshot(json: JSONObject): Boolean {
        val remoteUpdated = json.optLong("updatedAt", 0L)
        val localUpdated = localUpdatedAt()
        if (remoteUpdated > 0 && localUpdated > 0 && remoteUpdated <= localUpdated && all().isNotEmpty()) {
            return false
        }
        val arr = json.optJSONArray("events") ?: JSONArray()
        val edit = prefs.edit()
            .putString(KEY_EVENTS, arr.toString())
            .putLong(KEY_UPDATED_AT, remoteUpdated.takeIf { it > 0 } ?: System.currentTimeMillis())
        json.optJSONArray("categories")?.let { edit.putString(KEY_CATEGORIES, it.toString()) }
        edit.apply()
        return true
    }

    /** iCalendar export so the schedule can also be opened in Google Calendar if wanted. */
    fun toIcs(): String {
        val zone = ZoneId.of("Asia/Jerusalem")
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
            .format(ZonedDateTime.now(ZoneId.of("UTC")))
        val dateFmt = DateTimeFormatter.ofPattern("yyyyMMdd")
        val dateTimeFmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
        fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace("\n", "\\n")
        val sb = StringBuilder()
        sb.append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//yotam//time-helper//HE\r\nCALSCALE:GREGORIAN\r\n")
        all().forEach { e ->
            sb.append("BEGIN:VEVENT\r\n")
            sb.append("UID:").append(e.id).append("@time-helper\r\n")
            sb.append("DTSTAMP:").append(stamp).append("\r\n")
            if (e.start != null) {
                val end = e.end ?: e.start.plusHours(1)
                sb.append("DTSTART;TZID=${zone.id}:").append(e.date.atTime(e.start).format(dateTimeFmt)).append("\r\n")
                sb.append("DTEND;TZID=${zone.id}:").append(e.date.atTime(end).format(dateTimeFmt)).append("\r\n")
            } else {
                sb.append("DTSTART;VALUE=DATE:").append(e.date.format(dateFmt)).append("\r\n")
                sb.append("DTEND;VALUE=DATE:").append(e.date.plusDays(1).format(dateFmt)).append("\r\n")
            }
            val summary = if (e.course.isNotBlank() && !e.title.contains(e.course)) "${e.course} — ${e.title}" else e.title
            sb.append("SUMMARY:").append(esc(summary)).append("\r\n")
            if (e.note.isNotBlank()) sb.append("DESCRIPTION:").append(esc(e.note)).append("\r\n")
            sb.append("END:VEVENT\r\n")
        }
        sb.append("END:VCALENDAR\r\n")
        return sb.toString()
    }

    private fun save(items: List<Event>) {
        val arr = JSONArray()
        items.forEach { arr.put(eventToJson(it)) }
        prefs.edit()
            .putString(KEY_EVENTS, arr.toString())
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    private fun eventFromJson(o: JSONObject): Event? = try {
        Event(
            id = o.optString("id").ifBlank { newId() },
            date = LocalDate.parse(o.getString("date")),
            title = o.optString("title", ""),
            course = o.optString("course", ""),
            kind = runCatching { EventKind.valueOf(o.optString("kind", "CLASS").uppercase()) }
                .getOrDefault(EventKind.OTHER),
            group = o.optString("group", "other").ifBlank { "other" },
            group2 = o.optString("group2", ""),
            start = o.optString("start").takeIf { it.isNotBlank() }?.let(LocalTime::parse),
            end = o.optString("end").takeIf { it.isNotBlank() }?.let(LocalTime::parse),
            note = o.optString("note", ""),
            done = o.optBoolean("done", false),
        )
    } catch (_: Exception) {
        null
    }

    private fun eventToJson(e: Event): JSONObject {
        val o = JSONObject()
            .put("id", e.id)
            .put("date", e.date.toString())
            .put("title", e.title)
            .put("course", e.course)
            .put("kind", e.kind.name)
            .put("group", e.group)
            .put("group2", e.group2)
            .put("note", e.note)
        e.start?.let { o.put("start", it.toString()) }
        e.end?.let { o.put("end", it.toString()) }
        if (e.done) o.put("done", true)
        return o
    }


    private fun categoryFromJson(o: JSONObject): Category? = try {
        val id = o.optString("id").ifBlank { return null }
        Category(
            id = id,
            label = o.optString("label", id),
            color = o.optLong("color", 0xFF8D8D8D),
            vacation = o.optBoolean("vacation", false),
        )
    } catch (_: Exception) {
        null
    }

    private fun categoryToJson(c: Category): JSONObject =
        JSONObject()
            .put("id", c.id)
            .put("label", c.label)
            .put("color", c.color)
            .put("vacation", c.vacation)

    companion object {
        private const val PREFS = "schedule"
        private const val KEY_EVENTS = "events"
        private const val KEY_UPDATED_AT = "updated_at"
        private const val KEY_CATEGORIES = "categories"
        private const val KEY_TIMER_TITLE = "timer_title"
        private const val KEY_TIMER_STARTED = "timer_started"
    }
}
