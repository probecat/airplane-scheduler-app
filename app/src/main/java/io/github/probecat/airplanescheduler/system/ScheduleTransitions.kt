package io.github.probecat.airplanescheduler.system

import io.github.probecat.airplanescheduler.core.Boundary
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import io.github.probecat.airplanescheduler.core.Ending
import io.github.probecat.airplanescheduler.core.Engine
import io.github.probecat.airplanescheduler.core.ScheduleActions
import io.github.probecat.airplanescheduler.core.ScheduleEdits
import io.github.probecat.airplanescheduler.core.ScheduleResolver
import io.github.probecat.airplanescheduler.data.Behavior
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.Settings
import java.time.LocalDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

// Applies schedule transitions on the main thread. A later event can run while a switch is suspended.
class ScheduleTransitions(private val app: App) {
    enum class Alarm { CHANGE, NOTICE, BOOT, RESET }

    private val inFlight = MutableStateFlow(0)
    val inFlightCount: StateFlow<Int> = inFlight.asStateFlow()
    private val switching: Boolean get() = inFlight.value > 0

    fun alarm(kind: Alarm, receivedAt: LocalDateTime): Job {
        AlarmScheduler.scheduleAll(app)
        return app.launch {
            // A new process may still be waiting for Shizuku when the alarm comes in.
            app.switcher.connect()
            app.refreshAccess()
            when (kind) {
                Alarm.CHANGE -> {
                    // A one-time schedule still needs its end even when this alarm disables it.
                    val schedules = app.schedules.all
                    expire(schedules, receivedAt)
                    dispatch(Engine.Event.Alarm(schedules, receivedAt))
                }
                Alarm.NOTICE -> {}
                Alarm.BOOT, Alarm.RESET -> {
                    dispatch(Engine.Event.Reset(app.schedules.all, receivedAt))
                    if (kind == Alarm.BOOT) expire(app.schedules.all, receivedAt)
                }
            }
            settleOwed()
            Notifier.refresh(app)
        }
    }

    // Save before returning so the next tap sees the edit. Suppress missed-start notices until the switch finishes.
    private fun edit(schedules: List<Schedule>): Job {
        val event = Engine.Event.Edit(app.schedules.all, schedules, LocalDateTime.now())
        app.schedules.replaceAll(schedules)
        AlarmScheduler.scheduleAll(app)
        inFlight.update { it + 1 }
        return app.launch {
            try {
                apply(event)
            } finally {
                inFlight.update { it - 1 }
            }
            Notifier.refresh(app)
        }
    }

    fun save(result: ScheduleEdits.Result): Job? = (result as? ScheduleEdits.Result.Saved)?.let { edit(it.schedules) }

    fun actions(now: LocalDateTime): ScheduleActions = ScheduleActions(app.schedules.all, now, missedSchedule(now)?.id)

    // Catch-up reports the airplane mode state, or null if the offer expired before switching.
    fun act(plan: ScheduleActions.Plan, afterCatchUp: (Boolean?) -> Unit = {}): Job? = when (plan) {
        is ScheduleActions.Plan.Edit -> save(plan.result)
        is ScheduleActions.Plan.CatchUp -> app.launch {
            val now = LocalDateTime.now()
            if (!actions(now).stillValid(plan)) {
                afterCatchUp(null)
                return@launch
            }
            dispatch(Engine.Event.CatchUp(app.schedules.all, now))
            Notifier.refresh(app)
            afterCatchUp(RadioState.airplaneOn(app))
        }
    }

    fun accessRefreshed(changed: Boolean) {
        if (changed) Notifier.refresh(app)
        // A new process can find access ready from its start, so this also runs when access stays the same.
        if (canSettleOwed()) app.launch { settleOwed() }
    }

    fun airplaneChanged() {
        if (owesSwitch && !switching) app.launch { dispatch(Engine.Event.Touched) }
        Notifier.refresh(app)
    }

    fun settingsChanged(before: Settings, after: Settings) {
        if (before.backend != after.backend) app.refreshAccess()
        if (before.postponeMinutes != after.postponeMinutes) Notifier.refresh(app)
        if (before.alertMinutes != after.alertMinutes) {
            AlarmScheduler.scheduleAll(app)
            Notifier.refresh(app)
        }
        if (before.behavior != after.behavior) {
            app.log.add("Behavior ${after.behavior.name}")
            if (after.behavior == Behavior.CONSERVATIVE) app.engine.state = app.engine.state.copy(owed = null)
            Notifier.refresh(app)
        }
    }

    val owesSwitch: Boolean
        get() = app.settings.current.behavior == Behavior.STRICT && app.engine.state.owed != null

    fun missedSchedule(now: LocalDateTime): Schedule? =
        Boundary.missed(app.schedules.all, now, app.engine.state.started, RadioState.airplaneOn(app), switching)

    suspend fun retryEnd(changes: Changes, report: Notifier.Report) {
        dispatch(Engine.Event.Retry(report.id, changes)) { ending ->
            Notifier.ended(app, report, ending)
        }
    }

    private suspend fun dispatch(event: Engine.Event, onRetried: (Ending) -> Unit = {}) =
        holding { apply(event, onRetried) }

    private suspend fun apply(event: Engine.Event, onRetried: (Ending) -> Unit = {}) {
        val result = Engine.on(app.engine.state, event, RadioState.device(app), app.settings.current.behavior)
        app.engine.state = result.state
        if (event is Engine.Event.Alarm && result.effects.isEmpty()) app.log.add("No switch needed")
        for (effect in result.effects) perform(effect, onRetried)
    }

    private suspend fun perform(effect: Engine.Effect, onRetried: (Ending) -> Unit = {}) {
        when (effect) {
            is Engine.Effect.Switch -> {
                val made = app.switcher.set(effect.enabled, effect.changes)
                logSwitch(Events.then(effect.then), effect.enabled, effect.changes, made)
                apply(Engine.Event.Switched(effect, made), onRetried)
            }
            is Engine.Effect.Report -> Notifier.ended(app, effect.schedule, effect.ending)
            is Engine.Effect.Retried -> onRetried(effect.ending)
            is Engine.Effect.MissedEnd -> {
                val schedule = effect.schedule?.let { "#${it.id}" } ?: "a deleted schedule"
                app.log.add("Missed END of $schedule and left switched: ${Events.changes(effect.left)}")
                Notifier.missedEnd(app, effect.schedule, effect.left)
            }
        }
    }

    private suspend fun settleOwed() {
        if (!canSettleOwed()) return
        app.log.add("Catching up owed switch")
        dispatch(Engine.Event.Ready(app.schedules.all, LocalDateTime.now()))
        Notifier.refresh(app)
    }

    private fun canSettleOwed(): Boolean = owesSwitch && !switching && app.access.value.ready

    private fun expire(schedules: List<Schedule>, now: LocalDateTime) {
        val expired = ScheduleResolver.expire(schedules, now)
        if (expired != schedules) app.schedules.replaceAll(expired)
    }

    private fun logSwitch(what: String, enabled: Boolean, wanted: Changes, made: Changes) {
        app.log.add("$what via ${app.access.value.kind.name}: ${Events.switched(enabled, wanted, made)}")
    }

    private suspend fun <T> holding(block: suspend () -> T): T {
        inFlight.update { it + 1 }
        try {
            return block()
        } finally {
            inFlight.update { it - 1 }
        }
    }
}
