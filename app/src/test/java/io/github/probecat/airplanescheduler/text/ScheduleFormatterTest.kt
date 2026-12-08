package io.github.probecat.airplanescheduler.text

import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.ui.Format
import java.time.LocalDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduleFormatterTest {
    private val strings = object : Strings {
        override fun get(id: Int, vararg args: Any): String = when (id) {
            R.string.sentences -> "${args[0]} ${args[1]}"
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

    @Test
    fun `formats 24-hour and 12-hour times identically to Format`() {
        val f24 = ScheduleFormatter(is24Hour = true, locale = Locale.US, strings = strings)
        val ui24 = Format(is24Hour = true, locale = Locale.US, strings = strings)
        assertEquals("07:05", f24.time(7 * 60 + 5))
        assertEquals("23:00", f24.time(LocalDateTime.of(2026, 10, 9, 23, 0)))
        assertEquals(ui24.time(23 * 60), f24.time(23 * 60))

        val f12 = ScheduleFormatter(is24Hour = false, locale = Locale.US, strings = strings)
        val ui12 = Format(is24Hour = false, locale = Locale.US, strings = strings)
        assertEquals("11:00\u00A0PM", f12.time(23 * 60))
        assertEquals(ui12.time(23 * 60), f12.time(23 * 60))
    }

    @Test
    fun `formats title, window, sentences, and duration`() {
        val formatter = ScheduleFormatter(is24Hour = true, locale = Locale.US, strings = strings)
        val named = Schedule(id = 1, name = "Sleep", start = 23 * 60, end = 7 * 60)
        val unnamed = named.copy(name = "  ")

        assertEquals("Sleep", formatter.title(named))
        assertEquals("23:00 – 07:00", formatter.title(unnamed))
        assertEquals("23:00 – 07:00", formatter.window(named))
        assertEquals("First.", formatter.sentences("First.", null))
        assertEquals("First. Second.", formatter.sentences("First.", "Second."))
        assertEquals("30\u00A0min", formatter.duration(30))
        assertEquals("2\u00A0hr", formatter.duration(120))
        assertEquals("1\u00A0hr 30\u00A0min", formatter.duration(90))
        assertEquals("1 day", formatter.duration(24 * 60))
        assertEquals("2 days 3\u00A0hr", formatter.duration(2 * 24 * 60 + 3 * 60 + 15))
    }
}
