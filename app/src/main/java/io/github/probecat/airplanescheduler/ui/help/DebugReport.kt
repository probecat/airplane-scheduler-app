package io.github.probecat.airplanescheduler.ui.help

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import io.github.probecat.airplanescheduler.BuildConfig
import io.github.probecat.airplanescheduler.core.Engine
import io.github.probecat.airplanescheduler.core.ScheduleResolver
import io.github.probecat.airplanescheduler.core.ScheduleTime
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.Settings
import io.github.probecat.airplanescheduler.data.WindowOverride
import io.github.probecat.airplanescheduler.system.Access
import io.github.probecat.airplanescheduler.system.AccessState
import io.github.probecat.airplanescheduler.system.Events
import io.github.probecat.airplanescheduler.system.RadioState
import io.github.probecat.airplanescheduler.system.exactAlarmsAllowed
import io.github.probecat.airplanescheduler.system.exactAlarmsDeniable
import io.github.probecat.airplanescheduler.system.notificationsAllowed
import io.github.probecat.airplanescheduler.ui.theme.hasDynamicColor
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

internal object DebugReport {
    class Section(
        val title: String,
        val rows: List<Pair<String, String>> = emptyList(),
        val lines: List<String> = emptyList(),
    )

    class Runtime(val access: Access, val engine: Engine.State, val airplane: Boolean, val switching: Boolean)

    private val moment = Events.MOMENT

    fun sections(
        context: Context,
        schedules: List<Schedule>,
        settings: Settings,
        runtime: Runtime,
        events: List<String>,
        now: LocalDateTime = LocalDateTime.now(),
        zoned: ZonedDateTime = ZonedDateTime.now().truncatedTo(ChronoUnit.SECONDS),
    ): List<Section> = listOf(
        appSection(context, zoned),
        accessSection(context, settings, runtime),
        alarmsSection(context, schedules, settings, zoned),
        windowSection(runtime.engine, schedules, now),
        settingsSection(settings),
    ) + schedules.map { scheduleSection(it, zoned) } +
        Section("Recent events", lines = events.reversed().ifEmpty { listOf("none") })

    fun text(sections: List<Section>): String = sections.joinToString("\n\n") { section ->
        (listOf("## ${section.title}") + section.rows.map { (label, value) -> "$label: $value" } + section.lines)
            .joinToString("\n")
    }

    private fun appSection(context: Context, zoned: ZonedDateTime) = Section(
        "App and phone",
        listOf(
            "Version" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "Package" to context.packageName,
            "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "Phone" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Time" to DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(zoned),
            "Time zone" to zoned.zone.id,
        ),
    )

    private fun accessSection(context: Context, settings: Settings, runtime: Runtime) = Section(
        "Access",
        listOfNotNull(
            "Method" to settings.backend.name,
            "Access" to Events.access(runtime.access),
            ("Shizuku app" to if (runtime.access.state == AccessState.NOT_INSTALLED) "NOT_INSTALLED" else "INSTALLED")
                .takeIf { runtime.access.kind == Access.Kind.SHIZUKU },
            "Switching" to Events.yesNo(runtime.switching),
            "Airplane mode" to Events.onOff(runtime.airplane),
            "Wi-Fi" to Events.onOff(RadioState.wifiOn(context)),
        ),
    )

    private fun alarmsSection(
        context: Context,
        schedules: List<Schedule>,
        settings: Settings,
        zoned: ZonedDateTime,
    ): Section {
        val change = ScheduleResolver.nextChange(schedules, zoned)
        val notice = ScheduleResolver.nextNotice(schedules, zoned, settings.alertMinutes.toLong())
        val blocked = NotificationManagerCompat.from(context).notificationChannelsCompat
            .filter { it.importance == NotificationManagerCompat.IMPORTANCE_NONE }
            .joinToString(" | ") { it.name.toString() }
        val ignoresBattery = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName)
        fun allowed(yes: Boolean) = if (yes) "ALLOWED" else "DENIED"
        return Section(
            "Alarms and notifications",
            listOfNotNull(
                "Next alarm" to (change?.let(moment::format) ?: "none"),
                "Next notice" to (notice?.let(moment::format) ?: "none"),
                ("Exact alarms" to allowed(exactAlarmsAllowed(context))).takeIf { exactAlarmsDeniable },
                "Battery optimization" to Events.onOff(!ignoresBattery),
                "Notifications" to allowed(notificationsAllowed(context)),
                "Blocked channels" to blocked.ifEmpty { "none" },
            ),
        )
    }

    private fun windowSection(engine: Engine.State, schedules: List<Schedule>, now: LocalDateTime): Section {
        val active = ScheduleResolver.activeSchedule(schedules, now)
        val started = engine.started
        return Section(
            "Window",
            listOfNotNull(
                "Active schedule" to (active?.let { "#${it.id}" } ?: "none"),
                "Started window" to (started?.let { moment.format(it.window) } ?: "none"),
                started?.let { "Changed" to Events.changes(it.changes) },
                started?.let { "Meant to change" to Events.changes(it.wanted) },
                started?.let { "Already set" to Events.changes(it.already) },
                engine.wifiKeptUntil?.let { "Wi-Fi kept on until" to moment.format(it) },
                engine.owed?.let { owed ->
                    val airplane = Events.onOff(owed.seen.airplaneOn)
                    val wifi = Events.onOff(owed.seen.wifiOn)
                    "Owed" to (owed.ended?.let { "END of ${moment.format(it.window)}" } ?: "START") +
                        ", seen airplane $airplane | Wi-Fi $wifi, touched ${Events.changes(owed.touched)}"
                },
            ),
        )
    }

    private fun settingsSection(settings: Settings) = Section(
        "Settings",
        listOf(
            "Theme" to settings.theme.name,
            "Dynamic color" to if (hasDynamicColor) Events.onOff(settings.dynamicColor) else "UNSUPPORTED",
            "Postpone" to minutes(settings.postponeMinutes),
            "Upcoming notices" to minutes(settings.alertMinutes),
            "Behavior" to settings.behavior.name,
        ),
    )

    private fun overrideRows(overrides: Map<LocalDate, WindowOverride>): List<Pair<String, String>> = buildList {
        val delayed = sortedMapOf<LocalDate, WindowOverride.Delayed>()
        val skipped = sortedSetOf<LocalDate>()
        val endedEarly = sortedSetOf<LocalDate>()
        for ((date, override) in overrides) {
            when (override) {
                WindowOverride.Skipped -> skipped += date
                is WindowOverride.EndedEarly -> endedEarly += date
                is WindowOverride.Delayed -> delayed[date] = override
            }
        }
        if (delayed.isNotEmpty()) {
            add(
                "Delayed" to delayed.entries.joinToString(" ") { (date, delay) ->
                    "$date+${delay.minutes}min" + if (delay.paused) " paused" else ""
                },
            )
        }
        if (skipped.isNotEmpty()) add("Skipped" to skipped.joinToString(" "))
        if (endedEarly.isNotEmpty()) add("Ended early" to endedEarly.joinToString(" "))
    }

    private fun minutes(minutes: Int) = minutes.takeIf { it > 0 }?.let { "$it min" } ?: "OFF"

    private fun scheduleSection(schedule: Schedule, zoned: ZonedDateTime): Section {
        val name = if (schedule.name.isBlank()) "" else " “${schedule.name}”"
        return Section("Schedule #${schedule.id}$name", scheduleRows(schedule, zoned))
    }

    private fun scheduleRows(schedule: Schedule, now: ZonedDateTime): List<Pair<String, String>> = buildList {
        add("Enabled" to Events.yesNo(schedule.enabled))
        add("Window" to "${ScheduleTime.format(schedule.start)}–${ScheduleTime.format(schedule.end)}")
        add(
            "Days" to when {
                schedule.once -> "ONCE ${schedule.date ?: "no date"}"
                else -> schedule.days.sorted().joinToString(" ") { it.name.take(3) }
            },
        )
        add("Wi-Fi at start" to if (schedule.disableWifi) "OFF" else "UNCHANGED")
        add("Wi-Fi at end" to if (schedule.disableWifi && schedule.enableWifi) "ON" else "UNCHANGED")
        if (!schedule.enabled) return@buildList
        addAll(overrideRows(schedule.overrides))
        add("Next start" to (ScheduleResolver.nextStart(schedule, now)?.let(moment::format) ?: "none"))
        add("Next end" to (ScheduleResolver.nextEnd(schedule, now)?.let(moment::format) ?: "none"))
    }
}
