package io.github.probecat.airplanescheduler.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.probecat.airplanescheduler.system.ScheduleTransitions.Alarm
import java.time.LocalDateTime
import java.time.ZoneId

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        // Read the time before the Shizuku wait. Otherwise an end that arrives during the wait counts as missed.
        val now = LocalDateTime.now()
        val app =
            appOrRetry(context, intent, again = action == AlarmScheduler.CHANGE || action == AlarmScheduler.NOTICE)
                ?: return
        val zone = if (action == Intent.ACTION_TIMEZONE_CHANGED) " (${ZoneId.systemDefault()})" else ""
        app.log.add(Events.received(action) + zone)
        val alarm = when (action) {
            AlarmScheduler.CHANGE -> Alarm.CHANGE
            AlarmScheduler.NOTICE -> Alarm.NOTICE
            Intent.ACTION_BOOT_COMPLETED -> Alarm.BOOT
            else -> Alarm.RESET
        }
        val finished = app.transitions.alarm(alarm, now)
        app.finishAfter(this) { finished.join() }
    }
}
