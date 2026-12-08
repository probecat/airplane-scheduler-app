package io.github.probecat.airplanescheduler.data

import android.content.Context
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Recent alarms, switches, access changes and taps for the debug info, oldest first. Each entry is a plain line, so
// any version can show the lines of another.
class EventLog(context: Context, io: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)) {
    private val file = File(context.noBackupFilesDir, "events.log")
    private val lock = Any()
    private val lines = MutableStateFlow(read())
    private val writes = Channel<Unit>(Channel.CONFLATED)
    private var pending = 0L
    private val written = MutableStateFlow(0L)
    private val scope = CoroutineScope(SupervisorJob() + io)

    val entries: StateFlow<List<String>> = lines.asStateFlow()

    init {
        scope.launch {
            while (true) {
                writes.receive()
                val (version, snapshot) = synchronized(lock) { pending to lines.value }
                if (version == written.value) continue
                write(snapshot)
                written.value = version
            }
        }
    }

    fun add(text: String) {
        val entry = "${STAMP.format(LocalDateTime.now())}  $text"
        synchronized(lock) {
            lines.value = (lines.value + entry).takeLast(MAX)
            pending++
        }
        writes.trySend(Unit)
    }

    suspend fun flush() {
        val target = synchronized(lock) { pending }
        if (written.value >= target) return
        written.first { it >= target }
    }

    private fun write(snapshot: List<String>) {
        try {
            file.writeText(snapshot.joinToString("\n"))
        } catch (_: IOException) {
        }
    }

    private fun read(): List<String> = try {
        if (file.exists()) file.readLines().filter { it.isNotBlank() }.takeLast(MAX) else emptyList()
    } catch (_: IOException) {
        emptyList()
    }

    private companion object {
        const val MAX = 200
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
    }
}
