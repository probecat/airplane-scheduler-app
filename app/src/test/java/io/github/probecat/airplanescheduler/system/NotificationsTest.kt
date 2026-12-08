package io.github.probecat.airplanescheduler.system

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.core.Boundary.Started
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import io.github.probecat.airplanescheduler.core.Engine
import io.github.probecat.airplanescheduler.core.Notice.Phase
import io.github.probecat.airplanescheduler.data.Behavior
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.WindowOverride
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// What the posted notifications offer, and what their buttons do when the app receives them.
@RunWith(RobolectricTestRunner::class)
class NotificationsTest {
    private val device = Device()
    private val soon = Schedule(id = 1, start = device.minute(30), end = device.minute(90))

    @Test
    fun `notice Skip skips and removes notice`() {
        device.save(soon)
        val notice = device.notice(1)
        assertEquals(listOf(Notifier.POSTPONE, Notifier.SKIP), device.buttons(notice))
        device.tap(notice, Notifier.SKIP)
        assertEquals(listOf(WindowOverride.Skipped), device.schedules.single().overrides.values.toList())
        assertNull(device.notice(1))
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun `a dismissal saved by the previous release still holds`() {
        val now = LocalDateTime.of(2026, 10, 9, 22, 30)
        val schedule = Schedule(
            id = 1,
            name = "Evening",
            start = 23 * 60,
            end = 7 * 60,
            days = emptySet(),
            date = now.toLocalDate(),
        )
        Settings.System.putString(device.app.contentResolver, Settings.System.TIME_12_24, "24")
        device.app.settings.update { it.copy(postponeMinutes = 30, alertMinutes = 60) }
        device.app.schedules.replaceAll(listOf(schedule))
        // Captured from the v4.1 Notifier at e471f8a with these inputs.
        val v41Key = "Content(kind=NOTICE, channel=schedules_v2, subject=Evening, text=Starts at 23:00, " +
            "date=2026-10-09, actions=[Action(action=io.github.probecat.airplanescheduler.POSTPONE, " +
            "label=Postpone 30\u00A0min), Action(action=io.github.probecat.airplanescheduler.SKIP, label=Skip)], " +
            "until=null, minutes=30, changes=Changes(airplane=false, wifi=false), plain=null)"
        device.app.getSharedPreferences("notifications", Context.MODE_PRIVATE).edit().putString("1", v41Key).apply()

        Notifier.refresh(device.app, now)
        assertNull(device.notice(1))

        device.app.schedules.replaceAll(listOf(schedule.copy(name = "Late evening")))
        Notifier.refresh(device.app, now)
        assertNotNull(device.notice(1))
    }

    @Test
    fun `stale Postpone does nothing`() {
        device.save(soon)
        val notice = device.notice(1)
        device.tap(notice, Notifier.POSTPONE)
        device.tap(notice, Notifier.POSTPONE)
        assertEquals(listOf(WindowOverride.Delayed(30)), device.schedules.single().overrides.values.toList())
        assertNull(device.notice(1))
    }

    @Test
    fun `stale Skip from a missed start does not end a caught up window`() {
        device.shizuku.works = false
        device.save(Schedule(id = 1, start = device.minute(-30), end = device.minute(60)))
        val missed = device.notice(1)
        assertTrue(Notifier.SKIP in device.buttons(missed))

        device.shizuku.works = true
        Notifier.refresh(device.app)
        device.tap(device.notice(1), Notifier.TURN_ON)
        assertTrue(device.airplaneOn)
        assertTrue(Notifier.END in device.buttons(device.notice(1)))

        device.tap(missed, Notifier.SKIP)
        assertTrue(device.airplaneOn)
        assertTrue(device.schedules.single().overrides.isEmpty())
    }

    @Test
    fun `two queued Turn on taps start one switch`() {
        device.shizuku.works = false
        device.save(Schedule(id = 1, start = device.minute(-30), end = device.minute(60), disableWifi = false))
        device.shizuku.works = true
        Notifier.refresh(device.app)
        val turnOn = device.buttonIntent(device.notice(1), Notifier.TURN_ON)

        val switching = CompletableDeferred<Unit>()
        device.shizuku.nextSwitch = switching
        turnOn.send()
        turnOn.send()
        device.idle()

        assertFalse(device.airplaneOn)
        switching.complete(Unit)
        device.idle()
        assertTrue(device.airplaneOn)
        assertEquals(listOf(true to Changes(airplane = true, wifi = false)), device.shizuku.switched)
    }

    @Test
    fun `warning comes hour before with alerts off`() {
        device.app.settings.update { it.copy(alertMinutes = 0) }
        device.shizuku.works = false
        device.save(soon)
        assertNotNull(device.notice(1))
        device.shizuku.works = true
        Notifier.refresh(device.app)
        assertNull(device.notice(1))
    }

    @Test
    fun `failed end posts problem and Retry turns airplane off`() {
        val running = Schedule(id = 1, start = device.minute(-30), end = device.minute(30), disableWifi = false)
        device.save(running)
        assertTrue(device.airplaneOn)
        device.shizuku.works = false
        device.save(running.copy(end = device.minute(0)))
        assertTrue(device.airplaneOn)
        assertEquals(listOf(Notifier.RETRY), device.buttons(device.problem(1)))

        device.shizuku.works = true
        device.tap(device.problem(1), Notifier.RETRY)
        assertFalse(device.airplaneOn)
        assertNull(device.problem(1))
    }

    @Test
    fun `end while phone off is reported but not undone`() {
        // The user may have wanted airplane mode since, so only a tap on the problem turns it off.
        val running = Schedule(id = 1, start = device.minute(-30), end = device.minute(30), disableWifi = false)
        device.save(running)
        // As if the phone was off since this window's start yesterday.
        val state = device.app.engine.state
        device.app.engine.state = state.copy(started = state.started!!.let { it.copy(window = it.window.minusDays(1)) })
        device.alarm(Intent.ACTION_BOOT_COMPLETED)
        assertTrue(device.airplaneOn)
        assertNotNull(device.problem(1))
        assertNull(device.app.engine.state.started)
    }

    // As if the phone was off since the start of a window that the app started, and Shizuku did not run at boot.
    private fun endMissedWithStrictBehavior() {
        device.app.settings.update { it.copy(behavior = Behavior.STRICT) }
        device.save(Schedule(id = 1, start = device.minute(-90), end = device.minute(-30), disableWifi = false))
        val start = LocalDateTime.now().minusMinutes(90).truncatedTo(ChronoUnit.MINUTES)
        device.airplaneOn = true
        device.app.engine.state = Engine.State(Started(start, Changes(airplane = true, wifi = false)))
        device.shizuku.works = false
        device.alarm(Intent.ACTION_BOOT_COMPLETED)
    }

    @Test
    fun `end while phone off catches up with Strict behavior`() {
        endMissedWithStrictBehavior()
        assertTrue(device.airplaneOn)
        assertNotNull(device.problem(1))

        device.shizuku.works = true
        device.app.refreshAccess()
        device.idle()
        assertFalse(device.airplaneOn)
        assertNull(device.problem(1))
    }

    @Test
    fun `problem stops promising catch-up when switching to Conservative`() {
        endMissedWithStrictBehavior()
        val catchesUp = device.app.getString(R.string.notification_catches_up)
        assertTrue(text(device.problem(1)).contains(catchesUp))

        val before = device.app.settings.current
        device.app.settings.update { it.copy(behavior = Behavior.CONSERVATIVE) }
        device.app.transitions.settingsChanged(before, device.app.settings.current)
        assertFalse(text(device.problem(1)).contains(catchesUp))
        assertEquals(listOf(Notifier.RETRY), device.buttons(device.problem(1)))
    }

    @Test
    fun `Retry settles owed end and refreshes access`() {
        endMissedWithStrictBehavior()
        assertNotNull(device.app.engine.state.owed)
        assertEquals(AccessState.PERMISSION_NEEDED, device.app.access.value.state)

        device.shizuku.works = true
        device.tap(device.problem(1), Notifier.RETRY)
        assertFalse(device.airplaneOn)
        assertNull(device.problem(1))
        assertNull(device.app.engine.state.owed)
        assertEquals(AccessState.READY, device.app.access.value.state)

        // A later access refresh must not re-settle an end that Retry already succeeded on.
        val switches = device.shizuku.switched.size
        device.airplaneOn = true
        device.app.refreshAccess()
        device.idle()
        assertTrue(device.airplaneOn)
        assertEquals(switches, device.shizuku.switched.size)
    }

    @Test
    fun `notification intent with bad date or unknown phase is ignored`() {
        device.save(soon)
        val badDate = Intent(device.app, NotificationReceiver::class.java)
            .setAction(Notifier.SKIP)
            .putExtra(Notifier.ID, 1L)
            .putExtra(Notifier.DATE, "not-a-date")
        device.app.sendBroadcast(badDate)
        device.idle()
        assertTrue(device.schedules.single().overrides.isEmpty())

        val badPhase = Intent(device.app, NotificationReceiver::class.java)
            .setAction(Notifier.SKIP)
            .putExtra(Notifier.ID, 1L)
            .putExtra(Notifier.DATE, LocalDate.now().toString())
            .putExtra(Notifier.PHASE, "FUTURE_PHASE")
        device.app.sendBroadcast(badPhase)
        device.idle()
        assertTrue(device.schedules.single().overrides.isEmpty())
    }

    @Test
    fun `missed end is skipped when problems channel is blocked`() {
        val manager = device.app.getSystemService(NotificationManager::class.java)
        manager.getNotificationChannel("problems").importance = NotificationManager.IMPORTANCE_NONE

        Notifier.missedEnd(device.app, soon, Changes(airplane = true, wifi = false))

        assertNull(device.problem(1))
    }

    @Test
    fun `settling airplane mode cancels a problem posted moments ago before active list updates`() {
        endMissedWithStrictBehavior()
        assertNotNull(device.problem(1))

        // Simulate Android's activeNotifications lagging behind Notifier's <5s post cache.
        device.app.getSystemService(NotificationManager::class.java).cancel("problem", 1)
        device.airplaneOn = false
        val before = device.app.settings.current
        device.app.settings.update { it.copy(behavior = Behavior.CONSERVATIVE) }
        device.app.transitions.settingsChanged(before, device.app.settings.current)

        assertNull(device.problem(1))
    }

    @Test
    fun `missing Shizuku app uses missing reason and offline uses offline reason`() {
        val missing = device.app.getString(R.string.reason_shizuku_missing)
        val offline = device.app.getString(R.string.reason_shizuku_offline)

        device.shizuku.state = AccessState.NOT_INSTALLED
        device.save(soon)
        assertTrue(text(device.notice(1)).contains(missing))

        device.save()
        device.shizuku.works = true
        val running = Schedule(id = 2, start = device.minute(-30), end = device.minute(30), disableWifi = false)
        device.save(running)
        assertTrue(device.airplaneOn)

        device.shizuku.state = AccessState.NOT_INSTALLED
        device.save(running.copy(end = device.minute(0)))
        assertTrue(text(device.problem(2)).contains(missing))

        device.shizuku.state = AccessState.OFFLINE
        device.tap(device.problem(2), Notifier.RETRY)
        assertTrue(text(device.problem(2)).contains(offline))
    }

    @Test
    fun `notice dismissal keys match the frozen v4_1 format`() {
        val date = LocalDate.of(2026, 10, 9)
        val cases = listOf(
            Notifier.NotificationSpec.Notice(
                "schedules_v2",
                "Evening",
                "Starts at 23:00",
                date,
                listOf(
                    Notifier.Action(Notifier.POSTPONE, "Postpone 30\u00A0min"),
                    Notifier.Action(Notifier.SKIP, "Skip"),
                ),
                Phase.UPCOMING,
                minutes = 30,
            ) to "Content(kind=NOTICE, channel=schedules_v2, subject=Evening, text=Starts at 23:00, " +
                "date=2026-10-09, actions=[Action(action=io.github.probecat.airplanescheduler.POSTPONE, " +
                "label=Postpone 30\u00A0min), Action(action=io.github.probecat.airplanescheduler.SKIP, label=Skip)], " +
                "until=null, minutes=30, changes=Changes(airplane=false, wifi=false), plain=null)",
            Notifier.NotificationSpec.Notice(
                "problems",
                "Night",
                "Schedule missed the start because Shizuku access isn't allowed.",
                date,
                listOf(Notifier.Action(Notifier.SKIP, "Skip")),
                Phase.MISSED,
            ) to "Content(kind=NOTICE, channel=problems, subject=Night, " +
                "text=Schedule missed the start because Shizuku access isn't allowed., date=2026-10-09, " +
                "actions=[Action(action=io.github.probecat.airplanescheduler.SKIP, label=Skip)], " +
                "until=null, minutes=0, changes=Changes(airplane=false, wifi=false), plain=null)",
            Notifier.NotificationSpec.Notice(
                "schedules_v2",
                "Nap",
                "Resumes at 22:45",
                date,
                listOf(Notifier.Action(Notifier.UNDO, "Resume now"), Notifier.Action(Notifier.END, "End")),
                Phase.PAUSED,
            ) to "Content(kind=NOTICE, channel=schedules_v2, subject=Nap, text=Resumes at 22:45, date=2026-10-09, " +
                "actions=[Action(action=io.github.probecat.airplanescheduler.UNDO, label=Resume now), " +
                "Action(action=io.github.probecat.airplanescheduler.END, label=End)], " +
                "until=null, minutes=0, changes=Changes(airplane=false, wifi=false), plain=null)",
            Notifier.NotificationSpec.Notice(
                "schedules_v2",
                "Sleep",
                "Ends at 06:00",
                date,
                listOf(
                    Notifier.Action(Notifier.POSTPONE, "Pause for 30\u00A0min"),
                    Notifier.Action(Notifier.END, "End"),
                ),
                Phase.ACTIVE,
                minutes = 30,
            ) to "Content(kind=NOTICE, channel=schedules_v2, subject=Sleep, text=Ends at 06:00, date=2026-10-09, " +
                "actions=[Action(action=io.github.probecat.airplanescheduler.POSTPONE, label=Pause for 30\u00A0min), " +
                "Action(action=io.github.probecat.airplanescheduler.END, label=End)], " +
                "until=null, minutes=30, changes=Changes(airplane=false, wifi=false), plain=null)",
        )
        for ((spec, expected) in cases) {
            assertEquals(expected, spec.dismissalKey())
        }
    }

    private fun text(notification: Notification?) =
        notification?.extras?.getCharSequence(Notification.EXTRA_TEXT).toString()
}
