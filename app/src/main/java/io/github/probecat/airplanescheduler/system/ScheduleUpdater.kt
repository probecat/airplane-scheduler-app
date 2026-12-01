package io.github.probecat.airplanescheduler.system

import io.github.probecat.airplanescheduler.core.Engine
import io.github.probecat.airplanescheduler.core.ScheduleActions
import io.github.probecat.airplanescheduler.core.ScheduleEdits
import io.github.probecat.airplanescheduler.core.ScheduleResolver
import io.github.probecat.airplanescheduler.data.Schedule
import java.time.LocalDateTime
import kotlinx.coroutines.Job

object ScheduleUpdater {
    // Saves now, so the next tap sees the new schedules. The hold ends before the refresh, so a failed start still
    // gets its notice.
    fun update(app: App, schedules: List<Schedule>): Job {
        val event = Engine.Event.Edit(app.schedules.all, schedules, LocalDateTime.now())
        app.schedules.replaceAll(schedules)
        AlarmScheduler.scheduleAll(app)
        return AirplaneController.launchHolding(app, { AirplaneController.dispatch(app, event) }) {
            Notifier.refresh(app)
        }
    }

    fun launch(app: App, result: ScheduleEdits.Result): Schedule? {
        save(app, result)
        return (result as? ScheduleEdits.Result.Overlaps)?.schedule
    }

    private fun save(app: App, result: ScheduleEdits.Result): Job? =
        (result as? ScheduleEdits.Result.Saved)?.let { update(app, it.schedules) }

    fun actions(app: App, now: LocalDateTime): ScheduleActions =
        ScheduleActions(app.schedules.all, now, AirplaneController.missedSchedule(app, now)?.id)

    // A receiver can wait for the same work that a screen starts without waiting.
    fun act(app: App, plan: ScheduleActions.Plan, done: (Boolean) -> Unit = {}): Job? = when (plan) {
        is ScheduleActions.Plan.Edit -> save(app, plan.result)
        ScheduleActions.Plan.CatchUp -> app.launch { done(catchUp(app)) }
    }

    // Starts the running window that the app missed and reports whether airplane mode came on.
    private suspend fun catchUp(app: App): Boolean {
        AirplaneController.dispatch(app, Engine.Event.CatchUp(app.schedules.all, LocalDateTime.now()))
        Notifier.refresh(app)
        return AirplaneController.airplaneOn(app)
    }

    // Call this only when nothing needs the end of a schedule that ran once, because a switched-off
    // schedule does not end.
    fun expire(app: App, now: LocalDateTime) {
        val schedules = ScheduleResolver.expire(app.schedules.all, now)
        if (schedules != app.schedules.all) app.schedules.replaceAll(schedules)
    }
}
