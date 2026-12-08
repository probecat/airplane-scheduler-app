package io.github.probecat.airplanescheduler.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import io.github.probecat.airplanescheduler.core.Notice
import io.github.probecat.airplanescheduler.core.ScheduleStatus.Action
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

// Each action acts only on the window and state that its notification was about. A tap on an old notification only
// updates the notification.
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = appOrRetry(context, intent) ?: return
        val id = intent.getLongExtra(Notifier.ID, 0)
        if (intent.action == Notifier.DISMISSED) {
            intent.getStringExtra(Notifier.KEY)?.let { Notifier.dismissed(app, id, it) }
            return
        }
        app.finishAfter(this) {
            app.switcher.connect(tap = true)
            if (intent.action == Notifier.RETRY) {
                app.log.add("Notification action RETRY for #$id")
                val report = Notifier.Report(id, intent.getStringExtra(Notifier.TITLE).orEmpty())
                app.transitions.retryEnd(Changes.of(intent.getIntExtra(Notifier.CHANGES, 0)), report)
                app.refreshAccess()
            } else {
                app.refreshAccess()
                val acted = act(app, id, intent)
                val note = if (acted) "" else " ignored (no longer offered)"
                app.log.add("Notification action ${Events.name(intent.action)} for #$id$note")
            }
            Notifier.refresh(app)
        }
    }

    // False when the tap is no longer offered and did nothing.
    private suspend fun act(app: App, id: Long, intent: Intent): Boolean {
        val action = when (intent.action) {
            Notifier.SKIP, Notifier.END -> Action.SKIP
            Notifier.POSTPONE -> Action.POSTPONE
            Notifier.UNDO -> Action.UNDO
            Notifier.TURN_ON -> Action.TURN_ON
            else -> return false
        }
        val date = parseDate(intent.getStringExtra(Notifier.DATE)) ?: return false
        // Notifications from older versions only carry the date.
        val rawPhase = intent.getStringExtra(Notifier.PHASE)
        val phase = if (rawPhase == null) null else parsePhase(rawPhase) ?: return false
        val minutes = intent.getIntExtra(Notifier.MINUTES, 0)
        val plan = app.transitions.actions(LocalDateTime.now()).notice(id, action, date, phase, minutes)
            ?: return false
        var offered = true
        app.transitions.act(plan) { offered = it != null }?.join()
        return offered
    }

    private fun parseDate(raw: String?): LocalDate? = raw?.let {
        try {
            LocalDate.parse(it)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private fun parsePhase(raw: String): Notice.Phase? = Notice.Phase.entries.find { it.name == raw }
}
