package io.github.probecat.airplanescheduler.system

import io.github.probecat.airplanescheduler.core.Boundary.Started
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import io.github.probecat.airplanescheduler.core.Engine
import io.github.probecat.airplanescheduler.core.ScheduleTime
import io.github.probecat.airplanescheduler.data.Schedule
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

// Which alarms the app sets, and what it does when they come.
@RunWith(RobolectricTestRunner::class)
class AlarmsTest {
    private val device = Device()

    @Test
    fun `start alarm switches what schedule asks`() {
        device.save(Schedule(id = 1, start = device.minute(1), end = device.minute(60)))
        device.startsNow(1)
        device.alarm(AlarmScheduler.CHANGE)
        assertTrue(device.airplaneOn)
        assertFalse(device.wifiOn)
        assertTrue(device.app.engine.state.started != null)
    }

    @Test
    fun `start Shizuku failed shows missed`() {
        // Without Shizuku, the notice offers Skip only. Turn on would fail too.
        device.shizuku.works = false
        device.save(Schedule(id = 1, start = device.minute(1), end = device.minute(60)))
        device.startsNow(1)
        device.alarm(AlarmScheduler.CHANGE)
        assertFalse(device.airplaneOn)
        assertEquals(listOf(Notifier.SKIP), device.buttons(device.notice(1)))
    }

    @Test
    fun `a delayed connection uses the alarm receipt time to end a once schedule`() {
        val received = LocalDateTime.now().minusMinutes(10).truncatedTo(ChronoUnit.MINUTES)
        val start = received.minusMinutes(40)
        val once = Schedule(
            id = 1,
            start = ScheduleTime.minuteOf(start),
            end = ScheduleTime.minuteOf(received),
            days = emptySet(),
            date = start.toLocalDate(),
        )
        val laterStart = received.plusMinutes(2)
        val later = once.copy(
            id = 2,
            start = ScheduleTime.minuteOf(laterStart),
            end = ScheduleTime.minuteOf(received.plusMinutes(5)),
            date = laterStart.toLocalDate(),
        )
        device.app.schedules.replaceAll(listOf(once, later))
        device.airplaneOn = true
        device.app.engine.state = Engine.State(Started(start, Changes(airplane = true, wifi = false)))

        val connection = CompletableDeferred<Unit>()
        device.shizuku.connectWait = connection
        val alarm = device.app.transitions.alarm(ScheduleTransitions.Alarm.CHANGE, received)
        device.idle()
        assertFalse(alarm.isCompleted)
        assertTrue(device.airplaneOn)

        connection.complete(Unit)
        device.idle()
        assertTrue(alarm.isCompleted)
        assertFalse(device.airplaneOn)
        assertEquals(listOf(false, true), device.schedules.map { it.enabled })
    }

    @Test
    fun `save sets start and notice alarms and delete clears`() {
        val schedule = Schedule(id = 1, start = device.minute(90), end = device.minute(120))
        device.save(schedule)
        val start = startMillis(schedule)
        assertEquals(mapOf(AlarmScheduler.CHANGE to start, AlarmScheduler.NOTICE to start - 3_600_000), alarms())
        device.save()
        assertEquals(emptyMap<String, Long>(), alarms())
    }

    @Test
    @Config(sdk = [31])
    fun `Android 12 without exact alarms still sets start`() {
        // A late start is better than none.
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val schedule = Schedule(id = 1, start = device.minute(90), end = device.minute(120))
        device.save(schedule)
        assertEquals(startMillis(schedule), alarms()[AlarmScheduler.CHANGE])
    }

    @Suppress("DEPRECATION") // ScheduledAlarm has no getter for the intent.
    private fun alarms(): Map<String?, Long> =
        device.alarms().associate { shadowOf(it.operation).savedIntent.action to it.triggerAtMs }

    private fun startMillis(schedule: Schedule): Long {
        val today = LocalDate.now().atTime(schedule.start / 60, schedule.start % 60)
        val start = if (today.isAfter(LocalDateTime.now())) today else today.plusDays(1)
        return start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }
}
