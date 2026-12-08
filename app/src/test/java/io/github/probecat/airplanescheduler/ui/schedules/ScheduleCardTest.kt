package io.github.probecat.airplanescheduler.ui.schedules

import androidx.compose.runtime.saveable.SaverScope
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.core.ScheduleStatus
import io.github.probecat.airplanescheduler.core.ScheduleStatus.Action
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.system.Access
import io.github.probecat.airplanescheduler.system.AccessState
import io.github.probecat.airplanescheduler.text.Strings
import io.github.probecat.airplanescheduler.ui.Format
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleCardTest {
    private val date = LocalDate.of(2026, 10, 9)
    private val night = Schedule(id = 1, start = 23 * 60, end = 7 * 60)
    private val utc = ZoneId.of("UTC")
    private val ready = Access(Access.Kind.SHIZUKU, AccessState.READY)

    private val strings = object : Strings {
        override fun get(id: Int, vararg args: Any): String = when (id) {
            R.string.card_ends_in -> "Ends in ${args[0]}"
            R.string.card_ends_in_description -> "Active now, ends in ${args[0]}"
            R.string.card_missed -> "Missed the start"
            R.string.card_missed_offline -> "Missed (Shizuku not running)"
            R.string.card_missed_missing -> "Missed (Shizuku not installed)"
            R.string.card_missed_permission -> "Missed (no Shizuku access)"
            R.string.card_missed_permission_sui -> "Missed (no Sui access)"
            R.string.card_missed_permission_root -> "Missed (no root access)"
            R.string.card_missed_description -> "Active now. ${args[0]}"
            R.string.postponed_to -> "Postponed until ${args[0]}"
            R.string.postpone_resumes_at -> "Resumes at ${args[0]}"
            R.string.skipped -> "Skipped"
            R.string.skipped_resumes -> "Skipped until ${args[0]}"
            R.string.ended_early -> "Ended early"
            R.string.ended_early_now -> "Ended early just now"
            R.string.ended_early_ago -> "Ended early ${args[0]} ago"
            R.string.day_today -> "today"
            R.string.day_tomorrow -> "tomorrow"
            R.string.duration_pair -> "${args[0]} ${args[1]}"
            else -> error("Unexpected string resource $id")
        }

        override fun plural(id: Int, count: Int, vararg args: Any): String = when (id) {
            R.plurals.duration_days -> if (count == 1) "${args[0]} day" else "${args[0]} days"
            R.plurals.duration_hours -> "${args[0]}\u00A0hr"
            R.plurals.duration_minutes -> "${args[0]}\u00A0min"
            else -> error("Unexpected plural resource $id")
        }
    }

    private val format = Format(is24Hour = true, locale = Locale.US, strings = strings)

    @Test
    fun `cardButton maps every ScheduleStatus and accessReady combination`() {
        assertNull(cardButton(null, accessReady = true))

        val far = ScheduleStatus.Upcoming(date, LocalDateTime.of(2026, 10, 9, 23, 0), postponed = false, soon = false)
        assertNull(cardButton(far, accessReady = true))

        val soon = far.copy(soon = true)
        assertEquals(CardButton(Action.SKIP, R.string.action_skip), cardButton(soon, accessReady = true))

        val postponedSoon = soon.copy(postponed = true)
        assertEquals(CardButton(Action.UNDO, R.string.action_restore), cardButton(postponedSoon, accessReady = true))

        val postponedFar = far.copy(postponed = true)
        assertEquals(CardButton(Action.UNDO, R.string.action_restore), cardButton(postponedFar, accessReady = true))

        val paused = ScheduleStatus.Paused(date, LocalDateTime.of(2026, 10, 10, 0, 10), postponed = false)
        assertEquals(CardButton(Action.UNDO, R.string.action_resume), cardButton(paused, accessReady = true))

        val running = ScheduleStatus.Running(date, LocalDateTime.of(2026, 10, 10, 7, 0), missed = false)
        assertEquals(CardButton(Action.SKIP, R.string.action_end), cardButton(running, accessReady = true))
        assertEquals(CardButton(Action.SKIP, R.string.action_end), cardButton(running, accessReady = false))

        val missed = running.copy(missed = true)
        assertEquals(CardButton(Action.TURN_ON, R.string.action_turn_on), cardButton(missed, accessReady = true))
        assertEquals(CardButton(Action.SKIP, R.string.action_skip), cardButton(missed, accessReady = false))

        val skipped = ScheduleStatus.Skipped(
            date,
            LocalDateTime.of(2026, 10, 10, 7, 0),
            endedEarly = false,
            underway = false,
        )
        assertEquals(CardButton(Action.UNDO, R.string.action_unskip), cardButton(skipped, accessReady = true))
        assertEquals(
            CardButton(Action.UNDO, R.string.action_turn_on),
            cardButton(skipped.copy(underway = true), accessReady = true),
        )
        assertEquals(
            CardButton(Action.UNDO, R.string.action_resume),
            cardButton(skipped.copy(endedEarly = true, underway = true), accessReady = true),
        )
    }

    @Test
    fun `cardBadge formats running endsIn from status end and missed error badges`() {
        val now = LocalDateTime.of(2026, 10, 9, 23, 30, 45)
        val end = LocalDateTime.of(2026, 10, 10, 7, 0)
        val running = ScheduleStatus.Running(date, end, missed = false)

        val badge = cardBadge(running, night, now, ready, format, utc)
        assertEquals(
            CardBadge(
                text = "Ends in 7\u00A0hr 30\u00A0min",
                icon = R.drawable.ic_airplanemode_active,
                description = "Active now, ends in 7\u00A0hr 30\u00A0min",
                error = false,
            ),
            badge,
        )

        val missedReady = cardBadge(running.copy(missed = true), night, now, ready, format, utc)
        assertEquals(
            CardBadge(
                text = "Missed the start",
                icon = R.drawable.ic_error,
                description = "Active now. Missed the start",
                error = true,
            ),
            missedReady,
        )

        val missedOffline = cardBadge(
            running.copy(missed = true),
            night,
            now,
            Access(Access.Kind.SHIZUKU, AccessState.OFFLINE),
            format,
            utc,
        )
        assertEquals("Missed (Shizuku not running)", missedOffline?.text)
        assertEquals(R.drawable.ic_error, missedOffline?.icon)
        assertTrue(missedOffline!!.error)

        val missedRootPerm = cardBadge(
            running.copy(missed = true),
            night,
            now,
            Access(Access.Kind.ROOT, AccessState.PERMISSION_NEEDED),
            format,
            utc,
        )
        assertEquals("Missed (no root access)", missedRootPerm?.text)
        assertEquals(R.drawable.ic_lock, missedRootPerm?.icon)
        assertTrue(missedRootPerm!!.error)
    }

    @Test
    fun `cardBadge formats paused, postponed upcoming, and skipped statuses`() {
        val now = LocalDateTime.of(2026, 10, 9, 22, 30)
        val soon = ScheduleStatus.Upcoming(date, LocalDateTime.of(2026, 10, 9, 23, 0), postponed = false, soon = true)
        assertNull(cardBadge(null, night, now, ready, format, utc))
        assertNull(cardBadge(soon, night, now, ready, format, utc))

        val postponed = soon.copy(start = LocalDateTime.of(2026, 10, 9, 23, 30), postponed = true)
        assertEquals(
            CardBadge("Postponed until 23:30", R.drawable.ic_snooze),
            cardBadge(postponed, night, now, ready, format, utc),
        )

        val paused = ScheduleStatus.Paused(date, LocalDateTime.of(2026, 10, 10, 0, 10), postponed = false)
        assertEquals(
            CardBadge("Resumes at 00:10", R.drawable.ic_snooze),
            cardBadge(paused, night, now, ready, format, utc),
        )

        val skippedSchedule = night.copy(skipped = setOf(date))
        val skipped = ScheduleStatus.Skipped(
            date,
            LocalDateTime.of(2026, 10, 10, 7, 0),
            endedEarly = false,
            underway = false,
        )
        val skippedBadge = cardBadge(skipped, skippedSchedule, now, ready, format, utc)
        assertNotNull(skippedBadge)
        assertEquals("Skipped until tomorrow", skippedBadge?.text)
        assertEquals(R.drawable.ic_skip_next, skippedBadge?.icon)
        assertFalse(skippedBadge!!.error)
    }

    @Test
    fun `ScheduleSaver round-trips a non-null Schedule`() {
        val scope = SaverScope { true }
        val schedule = night.copy(name = "Sleep", skipped = setOf(date), delayed = mapOf(date to 30))
        val saved = with(ScheduleSaver) { scope.save(schedule) }
        assertNotNull(saved)
        assertEquals(schedule, ScheduleSaver.restore(saved!!))
    }
}
