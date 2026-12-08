package io.github.probecat.airplanescheduler.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.util.ArrayDeque
import java.util.concurrent.Executors
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EventLogTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file: File = File(context.noBackupFilesDir, "events.log")

    @Before
    fun clear() {
        file.delete()
    }

    @Test
    fun `add updates StateFlow synchronously and persists asynchronously`() = runBlocking {
        val dispatcher = QueuedDispatcher()
        val log = EventLog(context, io = dispatcher)
        dispatcher.drain()

        log.add("first")
        log.add("second")

        assertEquals(2, log.entries.value.size)
        assertTrue(log.entries.value[0].endsWith("  first"))
        assertTrue(log.entries.value[1].endsWith("  second"))
        assertFalse(file.exists())

        dispatcher.drain()
        log.flush()

        assertTrue(file.exists())
        assertEquals(log.entries.value, EventLog(context).entries.value)
    }

    @Test
    fun `burst updates conflate and latest snapshot wins on disk`() = runBlocking {
        val dispatcher = QueuedDispatcher()
        val log = EventLog(context, io = dispatcher)
        dispatcher.drain()

        for (i in 1..10) log.add("event-$i")
        assertEquals(1, dispatcher.pendingCount)

        dispatcher.drain()
        log.flush()

        val persisted = EventLog(context).entries.value
        assertEquals(log.entries.value, persisted)
        assertEquals(10, persisted.size)
        assertTrue(persisted.first().endsWith("  event-1"))
        assertTrue(persisted.last().endsWith("  event-10"))
    }

    @Test
    fun `concurrent adds keep all entries and persist latest state`() = runBlocking {
        val log = EventLog(context)
        val pool = Executors.newFixedThreadPool(4)
        try {
            (1..50).map { i -> pool.submit { log.add("concurrent-$i") } }.forEach { it.get() }
        } finally {
            pool.shutdownNow()
        }
        log.flush()

        val expected = log.entries.value
        assertEquals(50, expected.size)
        assertEquals(expected, EventLog(context).entries.value)
    }

    @Test
    fun `log keeps only the last 200 entries in memory and on disk`() = runBlocking {
        val log = EventLog(context)
        for (i in 0 until 250) log.add("entry-$i")
        log.flush()

        val expected = log.entries.value
        assertEquals(200, expected.size)
        assertTrue(expected.first().endsWith("  entry-50"))
        assertTrue(expected.last().endsWith("  entry-249"))
        assertEquals(expected, EventLog(context).entries.value)
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        val pendingCount: Int get() = queue.size

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue.addLast(block)
        }

        fun drain() {
            while (queue.isNotEmpty()) {
                queue.removeFirst().run()
            }
        }
    }
}
