package io.github.probecat.airplanescheduler.core

import io.github.probecat.airplanescheduler.core.Boundary.Started
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes

data class Ending(
    // What the end meant to undo but could not.
    val failed: Changes,
    // Airplane mode never turned on and is off, so there was nothing to undo.
    val missedStart: Boolean = false,
    // Airplane mode was on before the start, so it stays on.
    val airplaneWasOn: Boolean = false,
    val airplaneTurnedOff: Boolean = false,
    // The end did not turn airplane mode off, and it is on. For example, it was on before the start.
    val airplaneStaysOn: Boolean = false,
    // Wi-Fi was off before the start, so it stays off although the schedule turns it back on.
    val wifiWasOff: Boolean = false,
    val wifiBackOn: Boolean = false,
    // The end meant to switch something and switched nothing.
    val nothingSwitched: Boolean = false,
) {
    val clean: Boolean
        get() = failed.isEmpty && !missedStart && !airplaneTurnedOff && !airplaneStaysOn && !wifiWasOff

    companion object {
        // [before] is read just before the end. [reportAlready] is false for Strict ends, where radios do not stay as
        // they were before the start.
        fun of(
            started: Started,
            undo: Changes,
            made: Changes,
            before: Engine.Device,
            enableWifi: Boolean,
            reportAlready: Boolean = true,
        ) = Ending(
            failed = undo - made,
            missedStart = started.wanted.airplane && !started.changes.airplane && !before.airplaneOn,
            airplaneWasOn = reportAlready && started.already.airplane && before.airplaneOn,
            airplaneTurnedOff = started.changes.airplane && !before.airplaneOn,
            airplaneStaysOn = before.airplaneOn && !made.airplane,
            wifiWasOff = reportAlready && started.already.wifi && enableWifi && !before.wifiOn,
            wifiBackOn = made.wifi,
            nothingSwitched = !undo.isEmpty && made.isEmpty,
        )

        // [airplaneOn] is the state read right after the retry.
        fun retried(changes: Changes, made: Changes, airplaneOn: Boolean) = Ending(
            changes - made,
            airplaneStaysOn = airplaneOn && !made.airplane,
            wifiBackOn = made.wifi,
            nothingSwitched = !changes.isEmpty && made.isEmpty,
        )
    }
}
