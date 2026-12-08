package io.github.probecat.airplanescheduler.ui.schedules

import androidx.compose.runtime.saveable.Saver
import io.github.probecat.airplanescheduler.data.Schedule
import kotlinx.serialization.json.Json

val ScheduleSaver: Saver<Schedule, String> = Saver(
    save = { Json.encodeToString(it) },
    restore = { Json.decodeFromString<Schedule>(it) },
)
