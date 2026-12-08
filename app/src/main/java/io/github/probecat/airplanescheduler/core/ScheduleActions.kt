package io.github.probecat.airplanescheduler.core

import io.github.probecat.airplanescheduler.core.ScheduleStatus.Action
import io.github.probecat.airplanescheduler.data.Schedule
import java.time.LocalDate
import java.time.LocalDateTime

class ScheduleActions(
    private val schedules: List<Schedule>,
    private val now: LocalDateTime,
    private val missedId: Long?,
) {
    sealed interface Plan {
        data class Edit(val result: ScheduleEdits.Result) : Plan

        data class CatchUp(val id: Long, val offered: ScheduleStatus, val start: LocalDateTime) : Plan
    }

    fun status(schedule: Schedule): ScheduleStatus? = ScheduleStatus.of(schedule, now, schedule.id == missedId)

    fun card(id: Long, action: Action, offered: ScheduleStatus, minutes: Int = 0): Plan? =
        plan(id, action, minutes) { it == offered }

    fun notice(id: Long, action: Action, date: LocalDate, phase: Notice.Phase?, minutes: Int = 0): Plan? =
        plan(id, action, minutes) { it.date == date && (phase == null || phase == Notice.Phase.of(it)) }

    // True while the schedule still offers the same catch-up for the same window start.
    fun stillValid(plan: Plan.CatchUp): Boolean {
        val schedule = schedules.find { it.id == plan.id } ?: return false
        val current = status(schedule) ?: return false
        return current == plan.offered &&
            Action.TURN_ON in current.actions &&
            ScheduleResolver.startOf(schedule, current.date) == plan.start
    }

    private fun plan(id: Long, action: Action, minutes: Int, matches: (ScheduleStatus) -> Boolean): Plan? {
        val schedule = schedules.find { it.id == id } ?: return null
        val status = status(schedule)?.takeIf(matches) ?: return null
        if (action !in status.actions) return null
        if (action == Action.POSTPONE && status.postponedTo(schedule, now, minutes) == null) return null

        return when (action) {
            Action.SKIP -> {
                val missed = (status as? ScheduleStatus.Running)?.missed == true
                Plan.Edit(ScheduleEdits.skip(schedules, schedule, now, missed))
            }
            Action.POSTPONE -> Plan.Edit(ScheduleEdits.postpone(schedules, schedule, now, minutes))
            Action.UNDO -> Plan.Edit(ScheduleEdits.unskip(schedules, schedule, now))
            Action.TURN_ON -> Plan.CatchUp(id, status, ScheduleResolver.startOf(schedule, status.date))
        }
    }
}
