package io.github.probecat.airplanescheduler.ui

import android.content.Context
import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.core.ScheduleResolver
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.WindowOverride
import io.github.probecat.airplanescheduler.text.ResourceStrings
import io.github.probecat.airplanescheduler.text.ScheduleFormatter
import io.github.probecat.airplanescheduler.text.Strings
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale

class Format(val is24Hour: Boolean, val locale: Locale, private val strings: Strings) {
    private val plain = ScheduleFormatter(is24Hour, locale, strings)

    val week: List<DayOfWeek> = WeekFields.of(locale).firstDayOfWeek.let { first ->
        List(7) { first.plus(it.toLong()) }
    }

    fun string(@StringRes id: Int, vararg args: Any): String = strings.get(id, *args)

    fun time(minute: Int): String = plain.time(minute)

    fun time(time: LocalDateTime): String = plain.time(time)

    fun time(minute: Int, markerSize: TextUnit, markerWeight: FontWeight? = null): AnnotatedString =
        buildAnnotatedString {
            append(plain.clockText(minute))
            plain.markerText(minute)?.let { marker ->
                // A narrow space keeps the marker close to the digits when it is smaller than them.
                val space = if (markerSize.isSpecified) NARROW_NBSP else ScheduleFormatter.NBSP
                withStyle(SpanStyle(fontSize = markerSize, fontWeight = markerWeight)) {
                    append("$space$marker")
                }
            }
        }

    fun title(schedule: Schedule): String = plain.title(schedule)

    fun window(schedule: Schedule): String = plain.window(schedule)

    fun window(schedule: Schedule, markerSize: TextUnit, markerWeight: FontWeight? = null): AnnotatedString =
        buildAnnotatedString {
            append(time(schedule.start, markerSize, markerWeight))
            append("   ")
            append(time(schedule.end, markerSize, markerWeight))
        }

    // A single run of three or more days as a range, otherwise each day.
    fun days(days: Set<DayOfWeek>): String {
        if (days == Schedule.EVERY_DAY) return strings.get(R.string.days_every_day)
        val ordered = week.filter { it in days }
        if (ordered.isEmpty()) return strings.get(R.string.days_once)
        val run = ordered.size >= 3 && week.indexOf(ordered.last()) - week.indexOf(ordered.first()) == ordered.size - 1
        if (run) return "${short(ordered.first())}-${short(ordered.last())}"
        return ordered.joinToString(" ", transform = ::short)
    }

    fun repeats(schedule: Schedule, today: LocalDate): String =
        if (schedule.once) onceDate(schedule, today).replaceFirstChar { it.titlecase(locale) } else days(schedule.days)

    // Nothing is scheduled while it is off, because switching on picks a new date.
    private fun onceDate(schedule: Schedule, today: LocalDate): String {
        val start = schedule.date?.takeIf { schedule.enabled } ?: return strings.get(R.string.once_not_scheduled)
        return when (start) {
            today -> strings.get(R.string.day_today)
            today.plusDays(1) -> strings.get(R.string.day_tomorrow)
            today.minusDays(1) -> strings.get(R.string.day_yesterday)
            else -> start.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        }
    }

    // Names the weekday only for the next six days, because a date one week ahead has the weekday of today.
    fun upcomingDay(date: LocalDate, today: LocalDate): String = when {
        date == today -> strings.get(R.string.day_today)
        date == today.plusDays(1) -> strings.get(R.string.day_tomorrow)
        date.isBefore(today.plusDays(7)) -> dayName(date.dayOfWeek)
        else -> date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    }

    // "Skipped until tomorrow" for the window that started on [date]. A window later today gives its time instead.
    // A window ended early gives how long ago instead of the next start.
    fun skipped(schedule: Schedule, date: LocalDate, now: LocalDateTime): String {
        if (schedule.overrides[date] is WindowOverride.EndedEarly) return endedEarly(schedule, date, now)
        val next = ScheduleResolver.nextWindow(schedule, now) ?: return strings.get(R.string.skipped)
        return skippedUntil(next, now)
    }

    fun skippedUntil(next: LocalDateTime, now: LocalDateTime): String {
        val day = if (next.toLocalDate() == now.toLocalDate()) {
            time(next)
        } else {
            upcomingDay(next.toLocalDate(), now.toLocalDate())
        }
        return strings.get(R.string.skipped_resumes, day)
    }

    private fun endedEarly(schedule: Schedule, date: LocalDate, now: LocalDateTime): String {
        val at = ScheduleResolver.endedAt(schedule, date) ?: return strings.get(R.string.ended_early)
        val ago = Duration.between(at.truncatedTo(ChronoUnit.MINUTES), now.truncatedTo(ChronoUnit.MINUTES)).toMinutes()
        return when {
            ago < 0 -> strings.get(R.string.ended_early)
            ago == 0L -> strings.get(R.string.ended_early_now)
            else -> strings.get(R.string.ended_early_ago, duration(ago.toInt()))
        }
    }

    fun delayed(start: LocalDateTime): String = strings.get(R.string.postponed_to, time(start))

    // A delayed window whose planned start has passed, as when paused.
    fun resumes(start: LocalDateTime): String = strings.get(R.string.postpone_resumes_at, time(start))

    fun sentences(first: String, second: String?): String = plain.sentences(first, second)

    private fun short(day: DayOfWeek): String = day.getDisplayName(TextStyle.SHORT, locale)

    fun dayName(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, locale)

    fun dayLetter(day: DayOfWeek): String = day.getDisplayName(TextStyle.NARROW, locale)

    fun label(schedule: Schedule, today: LocalDate): String {
        if (schedule.name.isNotBlank()) return strings.get(R.string.schedule_label_named, schedule.name)
        val days = when {
            schedule.once -> onceDate(schedule, today)
            schedule.days == Schedule.EVERY_DAY -> strings.get(R.string.schedule_label_every_day)
            else -> days(schedule.days)
        }
        return strings.get(R.string.schedule_label_unnamed, window(schedule), days)
    }

    // Minutes are left out once it is a day or more.
    fun duration(minutes: Int): String = plain.duration(minutes)

    companion object {
        val MARKER = 0.35.em

        private const val NARROW_NBSP = '\u202F'
    }
}

fun format(context: Context): Format = Format(
    DateFormat.is24HourFormat(context),
    context.resources.configuration.locales[0],
    ResourceStrings(context.resources),
)

@Composable
fun rememberFormat(): Format {
    // Reading the configuration recomposes when the locale changes.
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val resources = LocalResources.current
    return remember(is24Hour, locale, resources) { Format(is24Hour, locale, ResourceStrings(resources)) }
}
