package io.github.probecat.airplanescheduler.data

import io.github.probecat.airplanescheduler.core.Boundary.Started
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import io.github.probecat.airplanescheduler.core.Engine
import io.github.probecat.airplanescheduler.core.Reconcile
import java.time.DayOfWeek.MONDAY
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

// What the app saved must stay readable after an update. Lost schedules, or a lost record of what a running window
// switched, are worse than any crash.
class StorageTest {
    private val window = LocalDateTime.of(2026, 10, 9, 23, 0)
    private val both = Changes(airplane = true, wifi = true)
    private val airplane = Changes(airplane = true, wifi = false)

    @Test
    fun `saved schedules load`() {
        // Written in the format that the app stores. A change to the name or format of a field breaks this test, and
        // existing users.
        val stored = """[{"id":1,"name":"Night","start":1380,"end":420,"days":["MONDAY"],"date":"2026-10-09",""" +
            """"enabled":false,"disableWifi":false,"enableWifi":false,"skipped":["2026-10-09"],""" +
            """"endedEarly":["2026-10-09"],"delayed":{"2026-10-10":30},"paused":["2026-10-10"]}]"""
        val date = LocalDate.of(2026, 10, 9)
        val schedule = Schedule(
            id = 1,
            name = "Night",
            start = 1380,
            end = 420,
            days = setOf(MONDAY),
            date = date,
            enabled = false,
            disableWifi = false,
            enableWifi = false,
            overrides = mapOf(
                date to WindowOverride.EndedEarly(),
                date.plusDays(1) to WindowOverride.Delayed(30, paused = true),
            ),
        )
        assertEquals(ScheduleRepository.Read(listOf(schedule), lost = false), ScheduleRepository.read(stored))
        assertEquals(listOf(schedule), ScheduleRepository.read(ScheduleRepository.encode(listOf(schedule))).schedules)
    }

    @Test
    fun `all override kinds round-trip with identical json`() {
        val stored = """[{"id":1,"name":"Night","start":1380,"end":420,"days":["MONDAY"],"date":null,""" +
            """"enabled":true,"disableWifi":true,"enableWifi":true,""" +
            """"skipped":["2026-10-08","2026-10-09","2026-10-10"],""" +
            """"endedEarly":["2026-10-09","2026-10-10"],"endedAfter":{"2026-10-10":45},""" +
            """"delayed":{"2026-10-11":30,"2026-10-12":20},"paused":["2026-10-12"]}]"""
        val schedule = Schedule(
            id = 1,
            name = "Night",
            start = 1380,
            end = 420,
            days = setOf(MONDAY),
            overrides = mapOf(
                LocalDate.of(2026, 10, 8) to WindowOverride.Skipped,
                LocalDate.of(2026, 10, 9) to WindowOverride.EndedEarly(),
                LocalDate.of(2026, 10, 10) to WindowOverride.EndedEarly(afterMinutes = 45),
                LocalDate.of(2026, 10, 11) to WindowOverride.Delayed(30, paused = false),
                LocalDate.of(2026, 10, 12) to WindowOverride.Delayed(20, paused = true),
            ),
        )
        assertEquals(ScheduleRepository.Read(listOf(schedule), lost = false), ScheduleRepository.read(stored))
        assertEquals(stored, ScheduleRepository.encode(listOf(schedule)))
        assertEquals(schedule, ScheduleRepository.decode(ScheduleRepository.encode(schedule)))
    }

    @Test
    fun `legacy inconsistent overrides follow runtime precedence`() {
        val stored = """[{"id":1,"start":1380,"end":420,"skipped":["2026-10-09","2026-10-10"],""" +
            """"endedEarly":["2026-10-11"],"endedAfter":{"2026-10-10":15,"2026-10-11":20},""" +
            """"delayed":{"2026-10-09":30},"paused":["2026-10-09","2026-10-12"]}]"""
        val overrides = ScheduleRepository.read(stored).schedules.single().overrides
        assertEquals(
            mapOf(
                LocalDate.of(2026, 10, 9) to WindowOverride.Skipped,
                LocalDate.of(2026, 10, 10) to WindowOverride.Skipped,
            ),
            overrides,
        )
    }

    @Test
    fun `older schedules load with defaults`() {
        assertEquals(
            ScheduleRepository.Read(listOf(Schedule(id = 3, start = 60, end = 120)), lost = false),
            ScheduleRepository.read("""[{"id":3,"start":60,"end":120,"future":1}]"""),
        )
    }

    @Test
    fun `unreadable schedule does not lose others`() {
        // The result marks the loss, so the app keeps a copy of the saved text before anything overwrites it.
        val read = ScheduleRepository.read(
            """[{"id":1,"start":60,"end":120},{"id":2,"start":60,"end":120,"days":["FUNDAY"]}]""",
        )
        assertEquals(ScheduleRepository.Read(listOf(Schedule(id = 1, start = 60, end = 120)), lost = true), read)
        assertEquals(ScheduleRepository.Read(emptyList(), lost = true), ScheduleRepository.read("not json"))
        assertEquals(ScheduleRepository.Read(emptyList(), lost = false), ScheduleRepository.read("[]"))
    }

    @Test
    fun `running window state loads`() {
        val stored = """{"started":{"window":"2026-10-09T23:00","changes":1,"wanted":3,"already":0},""" +
            """"wifiKeptUntil":"2026-10-10T07:00"}"""
        val state = Engine.State(Started(window, airplane, wanted = both), LocalDateTime.of(2026, 10, 10, 7, 0))
        assertEquals(state, EngineRepository.decode(stored))
        assertEquals(state, EngineRepository.decode(EngineRepository.encode(state)))
    }

    @Test
    fun `owed switch loads`() {
        // Shizuku often runs again only in a later process, which must still know what to catch up.
        val stored = """{"owed":{"airplaneOn":true,"wifiOn":false,"touched":2,""" +
            """"ended":{"window":"2026-10-09T23:00","changes":3,"wanted":3,"already":0},"schedule":1}}"""
        val owed = Reconcile.Owed(
            Engine.Device(airplaneOn = true, wifiOn = false),
            Changes(false, true),
            Started(window, both),
            schedule = 1,
        )
        val state = Engine.State(owed = owed)
        assertEquals(state, EngineRepository.decode(stored))
        assertEquals(state, EngineRepository.decode(EngineRepository.encode(state)))
    }

    @Test
    fun `running window state moves from legacy keys`() {
        // Before 2.0, a window kept only what it changed, so the migration treats it as if it wanted only that.
        val keys = mapOf(
            "startedWindow" to "2026-10-09T23:00",
            "startedChanges" to 1,
            "startedWanted" to 3,
            "startedAlready" to 2,
            "wifiKeptUntil" to "2026-10-10T07:00",
        )
        assertEquals(
            Engine.State(Started(window, airplane, both, Changes(false, true)), LocalDateTime.of(2026, 10, 10, 7, 0)),
            EngineRepository.legacy(keys::get),
        )
        val beforeTwo = mapOf("startedWindow" to "2026-10-09T23:00", "startedChanges" to 3)
        assertEquals(Engine.State(Started(window, both)), EngineRepository.legacy(beforeTwo::get))
    }

    @Test
    fun `unreadable window state is dropped`() {
        assertEquals(Engine.State(), EngineRepository.decode("{"))
        assertEquals(
            Engine.State(),
            EngineRepository.decode("""{"started":{"window":"soon","changes":1,"wanted":1,"already":0}}"""),
        )
    }
}
