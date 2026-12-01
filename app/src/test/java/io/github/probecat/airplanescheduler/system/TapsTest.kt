package io.github.probecat.airplanescheduler.system

import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.ui.AppViewModel
import java.time.LocalDateTime
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertNull(viewModel.save(schedule))
        assertEquals(listOf(schedule.id), device.schedules.map { it.id })
        assertTrue(viewModel.newSchedule().id != schedule.id)
    }

    @Test
    fun `double Postpone tap postpones once`() {
        device.save(Schedule(id = 1, start = device.minute(30), end = device.minute(90)))
        val offered = device.app.transitions.actions(LocalDateTime.now()).status(device.schedules.single())!!
        assertTrue(viewModel.postpone(1, offered))
        assertFalse(viewModel.postpone(1, offered))
        assertEquals(listOf(30), device.schedules.single().delayed.values.toList())
    }

    @Test
    fun `a notification postpone makes the open card offer stale`() {
        device.save(Schedule(id = 1, start = device.minute(30), end = device.minute(90)))
        val offered = device.app.transitions.actions(LocalDateTime.now()).status(device.schedules.single())!!

        device.tap(device.notice(1), Notifier.POSTPONE)

        assertFalse(viewModel.skip(1, offered))
        assertTrue(device.schedules.single().skipped.isEmpty())
        assertEquals(listOf(30), device.schedules.single().delayed.values.toList())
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
}
