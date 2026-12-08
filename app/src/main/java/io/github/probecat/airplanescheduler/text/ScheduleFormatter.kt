package io.github.probecat.airplanescheduler.text

import android.content.Context
import android.content.res.Resources
import android.text.format.DateFormat
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.core.ScheduleTime
import io.github.probecat.airplanescheduler.data.Schedule
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

// String resources, behind an interface so unit tests can read them without Android.
interface Strings {
    fun get(@StringRes id: Int, vararg args: Any): String

    fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String
}

class ResourceStrings(private val resources: Resources) : Strings {
    override fun get(id: Int, vararg args: Any): String = resources.getString(id, *args)

    override fun plural(id: Int, count: Int, vararg args: Any): String = resources.getQuantityString(id, count, *args)
}

class ScheduleFormatter(val is24Hour: Boolean, val locale: Locale, private val strings: Strings) {
    private val clock = DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm", locale)
    private val marker = DateTimeFormatter.ofPattern("a", locale)

    fun clockText(minute: Int): String = clock.format(LocalTime.of(minute / 60, minute % 60))

    fun markerText(minute: Int): String? = if (is24Hour) null else marker.format(LocalTime.of(minute / 60, minute % 60))

    fun time(minute: Int): String = markerText(minute)?.let { "${clockText(minute)}$NBSP$it" } ?: clockText(minute)

    fun time(time: LocalDateTime): String = time(ScheduleTime.minuteOf(time))

    fun title(schedule: Schedule): String = schedule.name.ifBlank { window(schedule) }

    fun window(schedule: Schedule): String = "${time(schedule.start)} – ${time(schedule.end)}"

    fun sentences(first: String, second: String?): String =
        second?.let { strings.get(R.string.sentences, first, it) } ?: first

    // Minutes are left out once it is a day or more.
    fun duration(minutes: Int): String {
        val days = minutes / ScheduleTime.DAY
        val hours = minutes % ScheduleTime.DAY / 60
        val rest = minutes % 60
        fun days() = strings.plural(R.plurals.duration_days, days, days)
        fun hours() = strings.plural(R.plurals.duration_hours, hours, hours)
        fun minutes() = strings.plural(R.plurals.duration_minutes, rest, rest)
        return when {
            days > 0 && hours == 0 -> days()
            days > 0 -> strings.get(R.string.duration_pair, days(), hours())
            hours == 0 -> minutes()
            rest == 0 -> hours()
            else -> strings.get(R.string.duration_pair, hours(), minutes())
        }
    }

    companion object {
        // Keeps "11:00 PM" on one line.
        const val NBSP = '\u00A0'
    }
}

fun scheduleFormatter(context: Context): ScheduleFormatter = ScheduleFormatter(
    DateFormat.is24HourFormat(context),
    context.resources.configuration.locales[0],
    ResourceStrings(context.resources),
)
