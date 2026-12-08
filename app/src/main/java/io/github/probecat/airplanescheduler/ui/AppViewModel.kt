package io.github.probecat.airplanescheduler.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.probecat.airplanescheduler.core.ScheduleActions.Plan
import io.github.probecat.airplanescheduler.core.ScheduleEdits
import io.github.probecat.airplanescheduler.core.ScheduleStatus
import io.github.probecat.airplanescheduler.core.ScheduleStatus.Action
import io.github.probecat.airplanescheduler.core.ScheduleTime
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.Settings
import io.github.probecat.airplanescheduler.system.Access
import io.github.probecat.airplanescheduler.system.App
import io.github.probecat.airplanescheduler.system.Notifier
import io.github.probecat.airplanescheduler.system.notificationsAllowed
import java.time.LocalDateTime
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App

    val savedSchedules: StateFlow<List<Schedule>> = app.schedules.schedules

    val schedules: StateFlow<List<Schedule>> = savedSchedules
        .map(::sorted)
        .stateIn(viewModelScope, SharingStarted.Eagerly, sorted(app.schedules.all))

    val settings: StateFlow<Settings> = app.settings.settings

    val access: StateFlow<Access> = app.access

    // Android's minute tick follows clock and time zone changes. A delay sleeps through them.
    val now: StateFlow<LocalDateTime> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(LocalDateTime.now())
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        trySend(LocalDateTime.now())
        awaitClose { app.unregisterReceiver(receiver) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LocalDateTime.now())

    // The schedule of the running window when the app missed its start. The other flows only tell when to look again.
    val missed: StateFlow<Long?> = combine(
        app.schedules.schedules,
        now,
        app.engine.states,
        app.airplane,
        app.transitions.inFlightCount,
    ) { _, now, _, _, _ -> app.transitions.missedSchedule(now)?.id }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Notices tell whether Shizuku is ready. A new process learns this only after a short time.
    fun refresh() {
        app.refreshAccess()
        viewModelScope.launch {
            app.switcher.connect(tap = true)
            app.refreshAccess()
            Notifier.refresh(app)
        }
    }

    fun requestAccess(explain: () -> Unit) {
        viewModelScope.launch {
            if (!app.switcher.request()) explain()
            app.refreshAccess()
        }
    }

    fun newSchedule(): Schedule {
        val base = Schedule(
            id = app.schedules.nextId(),
            start = 0,
            end = 0,
            days = emptySet(),
            disableWifi = false,
            enableWifi = false,
        )
        val now = LocalDateTime.now()
        val schedules = savedSchedules.value
        val start = ScheduleTime.freeSlot(ScheduleTime.minuteOf(now), ScheduleTime.HOUR, 30) { start, end ->
            ScheduleEdits.conflict(schedules, base.copy(start = start, end = end), now) == null
        }
        return base.copy(start = start, end = (start + ScheduleTime.HOUR) % ScheduleTime.DAY)
    }

    // Returns the overlapping schedule instead of switching on.
    fun setEnabled(schedule: Schedule, enabled: Boolean): Schedule? {
        val result = ScheduleEdits.setEnabled(savedSchedules.value, schedule, enabled, LocalDateTime.now())
        app.transitions.save(result)
        if (result is ScheduleEdits.Result.Saved) {
            app.log.add("Schedule #${schedule.id} ${if (enabled) "enabled" else "disabled"}")
        }
        return (result as? ScheduleEdits.Result.Overlaps)?.schedule
    }

    fun skip(id: Long, offered: ScheduleStatus): Boolean = act(id, Action.SKIP, offered) != null

    fun postpone(id: Long, offered: ScheduleStatus): Boolean = act(id, Action.POSTPONE, offered) != null

    fun unskip(id: Long, offered: ScheduleStatus): ScheduleEdits.Result? =
        (act(id, Action.UNDO, offered) as? Plan.Edit)?.result

    fun catchUp(id: Long, offered: ScheduleStatus, done: (Boolean) -> Unit): Boolean =
        act(id, Action.TURN_ON, offered, done) != null

    private fun act(id: Long, action: Action, offered: ScheduleStatus, done: (Boolean) -> Unit = {}): Plan? {
        val actions = app.transitions.actions(LocalDateTime.now())
        val plan = actions.card(id, action, offered, settings.value.postponeMinutes) ?: return null
        app.log.add("App action $action for #$id")
        app.transitions.act(plan) { it?.let(done) }
        return plan
    }

    fun save(draft: Schedule): ScheduleEdits.Result {
        val schedules = savedSchedules.value
        val result = ScheduleEdits.validateDraft(schedules, draft, LocalDateTime.now())
        app.transitions.save(result)
        if (result is ScheduleEdits.Result.Saved) {
            val verb = if (schedules.any { it.id == draft.id }) "edited" else "added"
            app.log.add("Schedule #${draft.id} $verb")
        }
        return result
    }

    // True once, when schedules exist and notifications were not asked for yet. A restore brings back schedules
    // without that flag.
    fun asksNotifications(): Boolean {
        if (app.settings.current.askedNotifications || app.schedules.all.isEmpty()) return false
        updateSettings { it.copy(askedNotifications = true) }
        return !notificationsAllowed(app)
    }

    fun delete(schedule: Schedule) {
        app.log.add("Schedule #${schedule.id} deleted")
        app.transitions.save(ScheduleEdits.delete(app.schedules.all, schedule.id))
    }

    fun updateSettings(transform: (Settings) -> Settings) {
        val before = app.settings.current
        app.settings.update(transform)
        app.transitions.settingsChanged(before, app.settings.current)
    }

    fun resetSettings() = updateSettings { app.settings.defaults() }

    private fun sorted(schedules: List<Schedule>) = schedules.sortedWith(compareBy({ it.start }, { it.end }, { it.id }))
}
