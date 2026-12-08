package io.github.probecat.airplanescheduler.core

import io.github.probecat.airplanescheduler.data.Schedule
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

// Works in wall-clock time. A window starts on one of its days, or on its date when it runs once,
// and ends the next day when its end is before its start.
object ScheduleResolver {
    private const val WEEK = 7 * ScheduleTime.DAY
    private const val SKIP_KEPT_DAYS = 10L

    // Windows repeat weekly. A search also covers the day before, because an overnight window started then.
    private const val WEEK_DAYS = 7L

    // How many minutes before a start the user can skip or postpone it in the app. A warning that the app could
    // miss the start also shows this early, whatever the user set for upcoming notices.
    const val AHEAD_MINUTES = 60L

    // Windows that touch act as one chain. [start] is where the chain began, [end] is when the active window ends,
    // [schedule] is the active schedule, [inFirst] says whether [now] is still in its first window, and [disableWifi]
    // is that first window's option.
    data class Window(
        val start: LocalDateTime,
        val end: LocalDateTime,
        val schedule: Schedule,
        val inFirst: Boolean,
        val disableWifi: Boolean,
    )

    // The chain that ended most recently: where it began, and its last window's schedule.
    data class Ended(val window: LocalDateTime, val schedule: Schedule)

    // A postponed window that has not started yet. [due] is true when its planned start passed, as after a pause.
    data class Delay(val date: LocalDate, val start: LocalDateTime, val due: Boolean)

    fun isValid(schedule: Schedule): Boolean =
        schedule.start != schedule.end && (!schedule.once || schedule.date != null)

    // A schedule that runs once keeps its date until that window ends. Otherwise it takes the first
    // window that has not ended, which can already be running.
    fun dated(schedule: Schedule, now: LocalDateTime): Schedule {
        if (!schedule.once) return schedule.copy(date = null)
        if (schedule.date != null && windowEnd(schedule, schedule.date).isAfter(now)) return schedule
        val date = (-1L..1L).map { now.toLocalDate().plusDays(it) }.first { windowEnd(schedule, it).isAfter(now) }
        return schedule.copy(date = date)
    }

    fun hasEnded(schedule: Schedule, now: LocalDateTime): Boolean =
        schedule.once && schedule.date != null && !windowEnd(schedule, schedule.date).isAfter(now)

    // The start date of the window that is running, or else of the next one.
    fun nextDate(schedule: Schedule, now: LocalDateTime): LocalDate? {
        if (!isValid(schedule)) return null
        return runningDate(schedule, now) ?: (-1L..WEEK_DAYS).map { now.toLocalDate().plusDays(it) }
            .firstOrNull { startsOn(schedule, it) && startOf(schedule, it).isAfter(now) }
    }

    fun nextWindow(schedule: Schedule, now: LocalDateTime): LocalDateTime? =
        nextDate(schedule, now)?.let { startOf(schedule, it) }

    fun plannedStart(schedule: Schedule, date: LocalDate): LocalDateTime = ScheduleTime.on(date, schedule.start)

    fun startOf(schedule: Schedule, date: LocalDate): LocalDateTime =
        plannedStart(schedule, date).plusMinutes(schedule.delayed[date]?.toLong() ?: 0)

    private fun minutesAfterStart(schedule: Schedule, date: LocalDate, now: LocalDateTime): Int =
        Duration.between(plannedStart(schedule, date), now).toMinutes().toInt()

    // When the window that started on [date] was ended early, if known.
    fun endedAt(schedule: Schedule, date: LocalDate): LocalDateTime? =
        schedule.endedAfter[date]?.let { plannedStart(schedule, date).plusMinutes(it.toLong()) }

    fun windowEnd(schedule: Schedule, date: LocalDate): LocalDateTime =
        plannedStart(schedule, date).plusMinutes(ScheduleTime.duration(schedule.start, schedule.end).toLong())

    fun pendingSkips(schedule: Schedule, now: LocalDateTime): Set<LocalDate> =
        schedule.skipped.filterTo(mutableSetOf()) { windowEnd(schedule, it).isAfter(now) }

    fun delay(schedule: Schedule, now: LocalDateTime): Delay? {
        val date = nextDate(schedule, now)?.takeIf { it in schedule.delayed } ?: return null
        val start = startOf(schedule, date).takeIf { it.isAfter(now) } ?: return null
        return Delay(date, start, due = !plannedStart(schedule, date).isAfter(now))
    }

    // Leaves out the window that is running, or else the next one. [running] is true when the app
    // started it, so it ends early. Skips stay while [lastEnd] can still look back at their windows.
    fun skip(schedule: Schedule, now: LocalDateTime, running: Boolean = false): Schedule {
        val date = nextDate(schedule, now) ?: return schedule
        return schedule.copy(
            skipped = recent(schedule.skipped, now) + date,
            delayed = recent(schedule.delayed, now) - date,
            paused = recent(schedule.paused, now) - date,
            endedEarly = recent(schedule.endedEarly, now) + setOfNotNull(date.takeIf { running }),
            endedAfter = recent(schedule.endedAfter, now) +
                listOfNotNull(date.takeIf { running }?.let { it to minutesAfterStart(schedule, it, now) }),
        )
    }

    // Moves the start of the next window [minutes] later, or pauses the running one until then. If no part
    // of the window is left, this skips it instead.
    fun postpone(schedule: Schedule, now: LocalDateTime, minutes: Int): Schedule {
        val date = nextDate(schedule, now) ?: return schedule
        val start = postponedStart(schedule, date, now, minutes)
        val running = isActive(schedule, now)
        if (!start.isBefore(windowEnd(schedule, date))) return skip(schedule, now, running)
        val delay = Duration.between(plannedStart(schedule, date), start).toMinutes().toInt()
        val paused = recent(schedule.paused, now) - date
        return schedule.copy(
            delayed = recent(schedule.delayed, now) + (date to delay),
            paused = if (running) paused + date else paused,
        )
    }

    // Null if a postpone skips the window, or if [minutes] turns postponing off.
    fun postponedTo(schedule: Schedule, now: LocalDateTime, minutes: Int): LocalDateTime? {
        if (minutes <= 0) return null
        val date = nextDate(schedule, now) ?: return null
        return postponedStart(schedule, date, now, minutes).takeIf { it.isBefore(windowEnd(schedule, date)) }
    }

    // Undoes [skip] and [postpone] for windows that have not ended.
    fun unskip(schedule: Schedule, now: LocalDateTime): Schedule = schedule.copy(
        skipped = schedule.skipped - pendingSkips(schedule, now),
        endedEarly = schedule.endedEarly - pendingSkips(schedule, now),
        endedAfter = schedule.endedAfter - pendingSkips(schedule, now),
        delayed = schedule.delayed.filterKeys { !windowEnd(schedule, it).isAfter(now) },
        paused = schedule.paused.filterTo(mutableSetOf()) { !windowEnd(schedule, it).isAfter(now) },
    )

    fun expire(schedules: List<Schedule>, now: LocalDateTime): List<Schedule> =
        schedules.map { if (it.enabled && hasEnded(it, now)) it.copy(enabled = false) else it }

    fun isActive(schedule: Schedule, now: LocalDateTime): Boolean = runningDate(schedule, now) != null

    // Overlaps are refused, so at most one schedule matches.
    fun activeSchedule(schedules: List<Schedule>, now: LocalDateTime): Schedule? =
        live(schedules).firstOrNull { isActive(it, now) }

    fun window(schedules: List<Schedule>, now: LocalDateTime): Window? {
        val live = live(schedules)
        val (active, date) = live.firstNotNullOfOrNull { schedule ->
            runningDate(schedule, now)?.let { schedule to it }
        } ?: return null
        val (first, start) = firstOfChain(active, startOf(active, date), live)
        return Window(
            start = start,
            end = windowEnd(active, date),
            schedule = active,
            inFirst = first.id == active.id,
            disableWifi = first.disableWifi,
        )
    }

    // Callers ask outside a window, so the most recent end closes a chain.
    fun lastEnded(schedules: List<Schedule>, now: LocalDateTime): Ended? {
        val live = live(schedules)
        val (last, end) = lastEnd(live, now) ?: return null
        val chain = window(live, end.minusMinutes(1)) ?: return null
        return Ended(chain.start, last)
    }

    fun conflict(candidate: Schedule, schedules: List<Schedule>): Schedule? {
        if (!isValid(candidate)) return null
        return live(schedules).firstOrNull { it.id != candidate.id && overlaps(candidate, it) }
    }

    fun overlaps(a: Schedule, b: Schedule): Boolean {
        val aLength = ScheduleTime.duration(a.start, a.end)
        val bLength = ScheduleTime.duration(b.start, b.end)
        if (a.once && b.once) {
            val aStart = checkNotNull(a.date).toEpochDay() * ScheduleTime.DAY + a.start
            val bStart = checkNotNull(b.date).toEpochDay() * ScheduleTime.DAY + b.start
            return bStart - aStart in 0L until aLength || aStart - bStart in 0L until bLength
        }
        // A schedule that runs once is checked as if it ran every week on its weekday.
        return weekdays(a).any { aDay ->
            val aStart = aDay.ordinal * ScheduleTime.DAY + a.start
            weekdays(b).any { bDay ->
                val bStart = bDay.ordinal * ScheduleTime.DAY + b.start
                // Half-open windows on a circular week, so touching ends do not overlap.
                Math.floorMod(bStart - aStart, WEEK) < aLength || Math.floorMod(aStart - bStart, WEEK) < bLength
            }
        }
    }

    fun nextStart(schedule: Schedule, now: ZonedDateTime): ZonedDateTime? = nextAt(schedule, now, ::startOf)

    fun nextEnd(schedule: Schedule, now: ZonedDateTime): ZonedDateTime? = nextAt(schedule, now, ::windowEnd)

    fun nextStart(schedules: List<Schedule>, now: ZonedDateTime): ZonedDateTime? =
        live(schedules).mapNotNull { nextStart(it, now) }.minOrNull()

    fun nextChange(schedules: List<Schedule>, now: ZonedDateTime): ZonedDateTime? =
        live(schedules).flatMap { listOfNotNull(nextStart(it, now), nextEnd(it, now)) }.minOrNull()

    // The next time a notice can show: [alertMinutes] before a start, or [AHEAD_MINUTES] before for a warning.
    fun nextNotice(schedules: List<Schedule>, now: ZonedDateTime, alertMinutes: Long): ZonedDateTime? =
        setOf(AHEAD_MINUTES, alertMinutes).filter { it > 0 }
            .mapNotNull { minutes -> nextStart(schedules, now.plusMinutes(minutes))?.minusMinutes(minutes) }
            .minOrNull()

    private fun nextAt(
        schedule: Schedule,
        now: ZonedDateTime,
        at: (Schedule, LocalDate) -> LocalDateTime,
    ): ZonedDateTime? {
        if (!isValid(schedule)) return null
        return (-1L..WEEK_DAYS).firstNotNullOfOrNull { offset ->
            val date = now.toLocalDate().plusDays(offset)
            ScheduleTime.at(at(schedule, date), now.zone).takeIf { it.isAfter(now) && startsOn(schedule, date) }
        }
    }

    private fun live(schedules: List<Schedule>) = schedules.filter { it.enabled && isValid(it) }

    private fun startsOn(schedule: Schedule, date: LocalDate): Boolean =
        date !in schedule.skipped && if (schedule.once) date == schedule.date else date.dayOfWeek in schedule.days

    private fun weekdays(schedule: Schedule): Set<DayOfWeek> =
        if (schedule.once) setOf(checkNotNull(schedule.date).dayOfWeek) else schedule.days

    private fun startDate(schedule: Schedule, endDate: LocalDate): LocalDate =
        if (schedule.start < schedule.end) endDate else endDate.minusDays(1)

    // A window is shorter than a day, so the one covering [now] started today or yesterday.
    private fun runningDate(schedule: Schedule, now: LocalDateTime): LocalDate? {
        if (!isValid(schedule)) return null
        return listOf(now.toLocalDate(), now.toLocalDate().minusDays(1)).firstOrNull {
            startsOn(schedule, it) && !startOf(schedule, it).isAfter(now) && windowEnd(schedule, it).isAfter(now)
        }
    }

    // Pausing counts from now, and postponing again from the postponed start.
    private fun postponedStart(schedule: Schedule, date: LocalDate, now: LocalDateTime, minutes: Int) =
        maxOf(startOf(schedule, date), now.truncatedTo(ChronoUnit.MINUTES)).plusMinutes(minutes.toLong())

    private fun recent(dates: Set<LocalDate>, now: LocalDateTime): Set<LocalDate> =
        dates.filterTo(mutableSetOf()) { it.isAfter(now.toLocalDate().minusDays(SKIP_KEPT_DAYS)) }

    private fun <T> recent(delays: Map<LocalDate, T>, now: LocalDateTime): Map<LocalDate, T> =
        delays.filterKeys { it.isAfter(now.toLocalDate().minusDays(SKIP_KEPT_DAYS)) }

    private fun firstOfChain(
        active: Schedule,
        activeStart: LocalDateTime,
        live: List<Schedule>,
    ): Pair<Schedule, LocalDateTime> {
        var current = active
        var start = activeStart
        val seen = mutableSetOf(active.id)
        while (true) {
            val boundary = start
            val previous = live.firstOrNull {
                it.id !in seen && it.end == ScheduleTime.minuteOf(boundary) &&
                    startsOn(it, startDate(it, boundary.toLocalDate()))
            } ?: return current to start
            seen += previous.id
            current = previous
            start = startOf(previous, startDate(previous, boundary.toLocalDate()))
        }
    }

    private fun lastEnd(live: List<Schedule>, now: LocalDateTime): Pair<Schedule, LocalDateTime>? =
        live.mapNotNull { schedule ->
            (0L..WEEK_DAYS + 1).firstNotNullOfOrNull { offset ->
                val endDate = now.toLocalDate().minusDays(offset)
                val end = ScheduleTime.on(endDate, schedule.end)
                end.takeIf { !it.isAfter(now) && startsOn(schedule, startDate(schedule, endDate)) }
            }?.let { schedule to it }
        }.maxByOrNull { it.second }
}
