package io.github.probecat.airplanescheduler.ui.schedules

import androidx.compose.runtime.saveable.Saver
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.ScheduleRepository

val ScheduleSaver: Saver<Schedule, String> = Saver(
    save = { ScheduleRepository.encode(it) },
    restore = ScheduleRepository::decode,
)
