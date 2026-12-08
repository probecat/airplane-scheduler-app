package io.github.probecat.airplanescheduler.data

import java.time.DayOfWeek
import java.time.LocalDate

// Per-date override for a schedule window, keyed by its planned start date.
sealed interface WindowOverride {
    val skips: Boolean
        get() = when (this) {
            Skipped, is EndedEarly -> true
            is Delayed -> false
        }

    // Window left out without running (skipped ahead of time or after a missed start).
    data object Skipped : WindowOverride

    // Running window ended early. [afterMinutes] is minutes after the planned start when ended, or null if unknown.
    data class EndedEarly(val afterMinutes: Int? = null) : WindowOverride

    // Window start moved later by [minutes]; its end stays. [paused] is true when paused while running.
    data class Delayed(val minutes: Int, val paused: Boolean = false) : WindowOverride
}

data class Schedule(
    val id: Long,
    val name: String = "",
    // Minutes since midnight. An end before the start is on the next day. An end equal to the start is invalid.
    val start: Int,
    val end: Int,
    // Days the window starts on. None means it runs once, starting on [date].
    val days: Set<DayOfWeek> = EVERY_DAY,
    val date: LocalDate? = null,
    val enabled: Boolean = true,
    val disableWifi: Boolean = true,
    val enableWifi: Boolean = true,
    val overrides: Map<LocalDate, WindowOverride> = emptyMap(),
) {
    val once: Boolean get() = days.isEmpty()

    companion object {
        val EVERY_DAY: Set<DayOfWeek> = DayOfWeek.entries.toSet()
    }
}
