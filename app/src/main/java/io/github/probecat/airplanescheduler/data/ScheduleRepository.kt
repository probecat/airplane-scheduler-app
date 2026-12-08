package io.github.probecat.airplanescheduler.data

import android.content.Context
import androidx.core.content.edit
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.decodeFromJsonElement

// All schedules as one JSON list in SharedPreferences. The list is small, and receivers can read it synchronously.
class ScheduleRepository(context: Context) {
    private val prefs = context.getSharedPreferences(Prefs.SCHEDULES, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())

    val schedules: StateFlow<List<Schedule>> = state.asStateFlow()

    val all: List<Schedule> get() = state.value

    // A delete does not lower it, so the app does not reuse an id while it runs.
    private var highestId = all.maxOfOrNull { it.id } ?: 0

    fun nextId(): Long = highestId + 1

    fun replaceAll(schedules: List<Schedule>) {
        highestId = maxOf(highestId, schedules.maxOfOrNull { it.id } ?: 0)
        state.value = schedules
        prefs.edit { putString(KEY, encode(schedules)) }
    }

    // Keeps a copy of the text that it cannot read. The next save then does not erase that text, and a later
    // version can still recover it.
    private fun load(): List<Schedule> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        val read = read(raw)
        if (read.lost && prefs.all.none { (key, value) -> key.startsWith(UNREADABLE) && value == raw }) {
            prefs.edit { putString(UNREADABLE + System.currentTimeMillis(), raw) }
        }
        return read.schedules
    }

    // [lost] is true when a schedule, or the whole list, cannot be read.
    data class Read(val schedules: List<Schedule>, val lost: Boolean)

    companion object {
        private const val KEY = "schedules"
        private const val UNREADABLE = "unreadable_"
        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        fun encode(schedules: List<Schedule>): String = json.encodeToString(schedules.map(StoredSchedule::fromDomain))

        fun encode(schedule: Schedule): String = json.encodeToString(StoredSchedule.fromDomain(schedule))

        fun decode(value: String): Schedule = json.decodeFromString<StoredSchedule>(value).toDomain()

        // Reads each schedule separately, so one unreadable schedule does not lose the others.
        fun read(value: String): Read {
            val elements = try {
                json.parseToJsonElement(value) as? JsonArray
            } catch (_: SerializationException) {
                null
            } ?: return Read(emptyList(), lost = true)
            val schedules = elements.mapNotNull { element ->
                try {
                    json.decodeFromJsonElement<StoredSchedule>(element).toDomain()
                } catch (_: SerializationException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            return Read(schedules, lost = schedules.size < elements.size)
        }
    }
}

// Wire DTO keeping the legacy JSON schema so older and newer app versions read each other's data.
@Serializable
private data class StoredSchedule(
    val id: Long,
    val name: String = "",
    val start: Int,
    val end: Int,
    val days: Set<DayOfWeek> = Schedule.EVERY_DAY,
    @Serializable(with = DateSerializer::class)
    val date: LocalDate? = null,
    val enabled: Boolean = true,
    val disableWifi: Boolean = true,
    val enableWifi: Boolean = true,
    val skipped: Set<SerializableDate> = emptySet(),
    val endedEarly: Set<SerializableDate> = emptySet(),
    val endedAfter: Map<SerializableDate, Int> = emptyMap(),
    val delayed: Map<SerializableDate, Int> = emptyMap(),
    val paused: Set<SerializableDate> = emptySet(),
) {
    fun toDomain(): Schedule = Schedule(
        id = id,
        name = name,
        start = start,
        end = end,
        days = days,
        date = date,
        enabled = enabled,
        disableWifi = disableWifi,
        enableWifi = enableWifi,
        overrides = buildMap {
            // Legacy runtime precedence: skips override delays; orphan endedEarly/endedAfter/paused are ignored.
            for (date in skipped) {
                put(
                    date,
                    if (date in endedEarly) WindowOverride.EndedEarly(endedAfter[date]) else WindowOverride.Skipped,
                )
            }
            for ((date, minutes) in delayed) {
                if (date !in skipped) put(date, WindowOverride.Delayed(minutes, paused = date in paused))
            }
        },
    )

    companion object {
        fun fromDomain(schedule: Schedule): StoredSchedule {
            val skipped = mutableSetOf<LocalDate>()
            val endedEarly = mutableSetOf<LocalDate>()
            val endedAfter = mutableMapOf<LocalDate, Int>()
            val delayed = mutableMapOf<LocalDate, Int>()
            val paused = mutableSetOf<LocalDate>()
            for ((date, override) in schedule.overrides) {
                when (override) {
                    WindowOverride.Skipped -> skipped += date
                    is WindowOverride.EndedEarly -> {
                        skipped += date
                        endedEarly += date
                        override.afterMinutes?.let { endedAfter[date] = it }
                    }
                    is WindowOverride.Delayed -> {
                        delayed[date] = override.minutes
                        if (override.paused) paused += date
                    }
                }
            }
            return StoredSchedule(
                id = schedule.id,
                name = schedule.name,
                start = schedule.start,
                end = schedule.end,
                days = schedule.days,
                date = schedule.date,
                enabled = schedule.enabled,
                disableWifi = schedule.disableWifi,
                enableWifi = schedule.enableWifi,
                skipped = skipped,
                endedEarly = endedEarly,
                endedAfter = endedAfter,
                delayed = delayed,
                paused = paused,
            )
        }
    }
}

private typealias SerializableDate =
    @Serializable(with = DateSerializer::class)
    LocalDate

private object DateSerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("LocalDate", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): LocalDate = try {
        LocalDate.parse(decoder.decodeString())
    } catch (e: DateTimeParseException) {
        throw SerializationException(e.message)
    }
}
