package io.github.probecat.airplanescheduler.system

import io.github.probecat.airplanescheduler.core.ScheduleEdits
import io.github.probecat.airplanescheduler.core.ScheduleStatus.Action
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.ui.AppViewModel
import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Taps in the app, before the main thread runs the switch that they start.
@RunWith(RobolectricTestRunner::class)
class TapsTest {
    private val device = Device()
    private val viewModel = AppViewModel(device.app)

    @Test
    fun `saved schedule exists when Save returns`() {
        // The screen tells when the new schedule starts, and the next new schedule needs a new id.
        val schedule = viewModel.newSchedule()
        assertTrue(viewModel.save(schedule) is ScheduleEdits.Result.Saved)
        assertEquals(listOf(schedule.id), device.schedules.map { it.id })
        assertTrue(viewModel.newSchedule().id != schedule.id)
    }

    @Test
    fun `double Postpone tap postpones once`() {
        device.save(Schedule(id = 1, start = device.minute(30), end = device.minute(90)))
        val offered = device.app.transitions.actions(LocalDateTime.now()).status(device.schedules.single())!!
        assertNotNull(viewModel.act(1, Action.POSTPONE, offered))
        assertNull(viewModel.act(1, Action.POSTPONE, offered))
        assertEquals(listOf(30), device.schedules.single().delayed.values.toList())
    }

    @Test
    fun `a notification postpone makes the open card offer stale`() {
        device.save(Schedule(id = 1, start = device.minute(30), end = device.minute(90)))
        val offered = device.app.transitions.actions(LocalDateTime.now()).status(device.schedules.single())!!

        device.tap(device.notice(1), Notifier.POSTPONE)

        assertNull(viewModel.act(1, Action.SKIP, offered))
        assertTrue(device.schedules.single().skipped.isEmpty())
        assertEquals(listOf(30), device.schedules.single().delayed.values.toList())
    }

    @Test
    fun `queued Turn on ignores a window whose start moved`() {
        val schedule = Schedule(id = 1, start = device.minute(-30), end = device.minute(60), disableWifi = false)
        device.shizuku.works = false
        device.save(schedule)
        val offered = device.app.transitions.actions(LocalDateTime.now()).status(schedule)!!
        device.shizuku.works = true
        assertNotNull(viewModel.act(1, Action.TURN_ON, offered) {})

        device.app.schedules.replaceAll(listOf(schedule.copy(start = device.minute(-45))))
        device.idle()

        assertFalse(device.airplaneOn)
        assertTrue(device.shizuku.switched.isEmpty())
    }

    @Test
    fun `draft preview and Save use the current enabled state`() {
        val now = LocalDateTime.now()
        val once = Schedule(
            id = 1,
            start = device.minute(30),
            end = device.minute(90),
            days = emptySet(),
            date = now.plusMinutes(30).toLocalDate(),
        )
        val other = Schedule(id = 2, start = device.minute(120), end = device.minute(180))
        device.save(once, other)
        val draft = once.copy(start = other.start, end = other.end, name = " Morning ")
        val before = ScheduleEdits.validateDraft(viewModel.savedSchedules.value, draft, now)
        assertEquals(ScheduleEdits.Result.Overlaps(other), before)

        device.tap(device.notice(1), Notifier.SKIP)
        val preview = ScheduleEdits.validateDraft(viewModel.savedSchedules.value, draft, now)
        assertTrue(preview is ScheduleEdits.Result.Saved)
        assertEquals(preview, viewModel.save(draft))
        assertFalse(device.schedules.first().enabled)
        assertEquals("Morning", device.schedules.first().name)
    }

    @Test
    fun `Save rejects a draft with equal times`() {
        val draft = viewModel.newSchedule().let { it.copy(end = it.start) }
        assertEquals(ScheduleEdits.Result.SameTimes, viewModel.save(draft))
        assertTrue(device.schedules.isEmpty())
    }

    @Test
    fun `deleting during a start switch undoes the late completion`() {
        val start = CompletableDeferred<Unit>()
        device.shizuku.nextSwitch = start
        device.save(Schedule(id = 1, start = device.minute(-30), end = device.minute(60)))
        assertFalse(device.airplaneOn)

        viewModel.delete(device.schedules.single())
        assertTrue(device.schedules.isEmpty())
        device.idle()

        start.complete(Unit)
        device.idle()
        assertFalse(device.airplaneOn)
        assertEquals(listOf(true, false), device.shizuku.switched.filter { it.second.airplane }.map { it.first })
    }

    @Test
    fun `missed reports running missed schedule and clears when airplane turns on`() {
        val schedule = Schedule(id = 1, start = device.minute(-30), end = device.minute(60), disableWifi = false)
        device.shizuku.works = false
        device.save(schedule)
        val seen = mutableListOf<Long?>()
        val job = device.app.launch { viewModel.missed.collect { seen += it } }
        device.idle()
        assertEquals(1L, seen.last())

        device.airplaneOn = true
        device.idle()
        assertNull(seen.last())
        job.cancel()
    }
}
