package io.github.probecat.airplanescheduler.system

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import io.github.probecat.airplanescheduler.core.ConnectivityPlan
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import io.github.probecat.airplanescheduler.data.Prefs
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

class RootSwitcher(
    context: Context,
    private val changed: () -> Unit,
    @VisibleForTesting private val shell: List<String> = listOf("su", "-c"),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    @VisibleForTesting private val promptTimeoutSeconds: Long = PROMPT_TIMEOUT_SECONDS,
) : Switcher {
    private val prefs = Prefs.device(context, listOf(GRANTED))

    // Root managers can show a toast each time su runs, so access is not checked on its own. It is what the last
    // su call found.
    private var granted: Boolean
        get() = prefs.getBoolean(GRANTED, false)
        set(value) {
            if (value == granted) return
            prefs.edit { putBoolean(GRANTED, value) }
            changed()
        }

    override fun access() = Access(Access.Kind.ROOT, if (granted) AccessState.READY else AccessState.PERMISSION_NEEDED)

    override suspend fun request(): Boolean = su("true") != null

    override suspend fun connect(tap: Boolean) = true

    // One su call for all changes, so a switch shows at most one toast.
    override suspend fun set(enabled: Boolean, changes: Changes): Changes {
        if (changes.isEmpty) return Changes.NONE
        val script = ConnectivityPlan.order(enabled, changes).joinToString("; ") { change ->
            Commands.of(change, enabled).joinToString(" ") + " >/dev/null 2>&1; echo $change \$?"
        }
        val output = su(script) ?: return Changes.NONE
        return Changes.of(
            output.mapNotNull { REPORT.matchEntire(it)?.destructured }
                .filter { (_, code) -> code == "0" }
                .fold(0) { made, (change) -> made or change.toInt() },
        )
    }

    // Null when su is missing, denied, or the user did not answer its prompt in time.
    private suspend fun su(script: String): List<String>? {
        val output = withContext(io) { runShell(script) }
        granted = output != null
        return output
    }

    private suspend fun runShell(script: String): List<String>? {
        val process = startProcess(script) ?: return null
        return try {
            process.outputStream.close()
            readIfSucceeded(process)
        } catch (_: IOException) {
            process.destroyForcibly()
            null
        } finally {
            cleanup(process)
        }
    }

    private fun startProcess(script: String): Process? = try {
        ProcessBuilder(shell + script).redirectErrorStream(true).start()
    } catch (_: IOException) {
        null
    }

    private suspend fun readIfSucceeded(process: Process): List<String>? = coroutineScope {
        val lines = async(io) { readLines(process) }
        val succeeded = try {
            process.waitFor(promptTimeoutSeconds, TimeUnit.SECONDS) && process.exitValue() == 0
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (succeeded) {
            lines.await()
        } else {
            process.destroyForcibly()
            closeQuietly(process.inputStream)
            lines.cancel()
            null
        }
    }

    private fun readLines(process: Process): List<String>? = try {
        process.inputStream.bufferedReader().use { it.readLines() }
    } catch (_: IOException) {
        null
    }

    private fun cleanup(process: Process) {
        if (process.isAlive) process.destroyForcibly()
        closeQuietly(process.outputStream)
        closeQuietly(process.inputStream)
        closeQuietly(process.errorStream)
    }

    private fun closeQuietly(stream: Closeable) {
        try {
            stream.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val GRANTED = "rootGranted"
        private const val PROMPT_TIMEOUT_SECONDS = 20L
        private val REPORT = Regex("""(\d+) (\d+)""")

        // Looks for su without running it, so no root prompt or toast shows.
        fun installed(): Boolean = System.getenv("PATH").orEmpty().split(':').any { File(it, "su").exists() }
    }
}
