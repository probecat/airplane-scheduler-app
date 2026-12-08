package io.github.probecat.airplanescheduler.core

import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.WindowOverride
import java.time.LocalDateTime

object ScheduleEdits {
    sealed interface Result {
        data class Saved(val schedules: List<Schedule>) : Result

        data class Overlaps(val schedule: Schedule) : Result

        data object SameTimes : Result
    }

    // Only enabled schedules count. A disabled schedule can overlap any schedule, and so can a schedule that ran once
    // and is over.
    fun conflict(all: List<Schedule>, schedule: Schedule, now: LocalDateTime): Schedule? {
        if (!schedule.enabled) return null
        val others = all.filterNot { ScheduleResolver.hasEnded(it, now) }
        return ScheduleResolver.conflict(ScheduleResolver.dated(schedule, now), others)
    }

    // New times remove the delays, because the delays were for the old times.
    private fun save(all: List<Schedule>, edited: Schedule, now: LocalDateTime): Result {
        val old = all.find { it.id == edited.id }
        val retimed = old != null && (old.start != edited.start || old.end != edited.end)
        val kept = if (retimed) {
            edited.copy(overrides = edited.overrides.filterValues { it !is WindowOverride.Delayed })
        } else {
            edited
        }
        val schedule = ScheduleResolver.dated(kept, now)
        conflict(all, schedule, now)?.let { return Result.Overlaps(it) }
        return Result.Saved(if (old != null) all.map { if (it.id == schedule.id) schedule else it } else all + schedule)
    }

    fun draftChanged(initial: Schedule, draft: Schedule): Boolean = initial != normalized(draft)

    // Merge only the editable fields, since a notification can change the saved schedule while the sheet is open.
    fun validateDraft(all: List<Schedule>, draft: Schedule, now: LocalDateTime): Result {
        if (draft.start == draft.end) return Result.SameTimes
        val edited = normalized(draft)
        val schedule = all.find { it.id == edited.id }?.copy(
            name = edited.name,
            start = edited.start,
            end = edited.end,
            days = edited.days,
            disableWifi = edited.disableWifi,
            enableWifi = edited.enableWifi,
        ) ?: edited
        return save(all, schedule, now)
    }

    private fun normalized(draft: Schedule): Schedule = draft.copy(name = draft.name.trim())

    fun setEnabled(all: List<Schedule>, schedule: Schedule, enabled: Boolean, now: LocalDateTime): Result {
        val base = if (enabled) ScheduleResolver.unskip(schedule, now) else schedule
        return save(all, base.copy(enabled = enabled), now)
    }

    // Skips the next window, or ends the running window early. A schedule that runs once is switched off instead,
    // because that window is its only one. A running window with a [missed] start is skipped, because the app never
    // started it.
    fun skip(all: List<Schedule>, schedule: Schedule, now: LocalDateTime, missed: Boolean): Result {
        if (schedule.once) return setEnabled(all, schedule, false, now)
        val running = ScheduleResolver.isActive(schedule, now) && !missed
        return save(all, ScheduleResolver.skip(schedule, now, running), now)
    }

    fun postpone(all: List<Schedule>, schedule: Schedule, now: LocalDateTime, minutes: Int): Result =
        save(all, ScheduleResolver.postpone(schedule, now, minutes), now)

    fun unskip(all: List<Schedule>, schedule: Schedule, now: LocalDateTime): Result =
        save(all, ScheduleResolver.unskip(schedule, now), now)

    // After a restore, the app has started no window on this phone. A window that is under way is left out as a missed
    // start is, so it starts only once the user turns it on, and its end then has a start to undo.
    fun restored(all: List<Schedule>, now: LocalDateTime): List<Schedule> = all.map {
        when {
            !it.enabled || !ScheduleResolver.isActive(it, now) -> it
            it.once -> it.copy(enabled = false)
            else -> ScheduleResolver.skip(it, now)
        }
    }

    fun delete(all: List<Schedule>, id: Long): Result = Result.Saved(all.filterNot { it.id == id })
}
