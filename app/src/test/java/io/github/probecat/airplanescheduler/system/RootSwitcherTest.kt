package io.github.probecat.airplanescheduler.system

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RootSwitcherTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val airplane = Changes(airplane = true, wifi = false)

    @Test
    fun `large output exceeding pipe buffer does not deadlock`() = runBlocking {
        // 128 KB exceeds Linux's 64 KB pipe buffer. Reading concurrently with waitFor avoids deadlock.
        val script = "dd if=/dev/zero bs=1024 count=128 2>/dev/null | tr '\\0' 'a'; echo ''; echo 1 0"
        val root = RootSwitcher(
            context,
            {},
            shell = listOf("sh", "-c", script),
            promptTimeoutSeconds = 5L,
        )
        assertEquals(airplane, root.set(true, airplane))
        assertEquals(AccessState.READY, root.access().state)
    }

    @Test
    fun `timed out su process is destroyed and returns none`() = runBlocking {
        val root = RootSwitcher(
            context,
            {},
            shell = listOf("sh", "-c", "sleep 30"),
            promptTimeoutSeconds = 1L,
        )
        assertEquals(Changes.NONE, root.set(true, airplane))
        assertEquals(AccessState.PERMISSION_NEEDED, root.access().state)
    }

    @Test
    fun `missing shell binary fails cleanly`() = runBlocking {
        val root = RootSwitcher(
            context,
            {},
            shell = listOf("/nonexistent/su-binary", "-c"),
            promptTimeoutSeconds = 2L,
        )
        assertFalse(root.request())
        assertEquals(AccessState.PERMISSION_NEEDED, root.access().state)
    }

    @Test
    fun `interrupted wait restores interrupt flag and fails cleanly`() = runBlocking {
        val started = CountDownLatch(1)
        val workerFinished = CountDownLatch(1)
        val worker = AtomicReference<Thread>()
        val interruptedAfter = AtomicBoolean(false)
        val executor = Executors.newFixedThreadPool(2)
        val dispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                executor.execute {
                    val isFirst = worker.compareAndSet(null, Thread.currentThread())
                    if (isFirst) started.countDown()
                    try {
                        block.run()
                    } finally {
                        if (isFirst) {
                            interruptedAfter.set(Thread.currentThread().isInterrupted)
                            workerFinished.countDown()
                        }
                    }
                }
            }
        }
        try {
            val root = RootSwitcher(
                context,
                {},
                shell = listOf("sh", "-c", "sleep 30"),
                io = dispatcher,
                promptTimeoutSeconds = 10L,
            )
            val result = async(start = CoroutineStart.UNDISPATCHED) { root.set(true, airplane) }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            delay(200L)
            worker.get().interrupt()
            assertEquals(Changes.NONE, result.await())
            assertTrue(workerFinished.await(5, TimeUnit.SECONDS))
            assertTrue(interruptedAfter.get())
        } finally {
            executor.shutdownNow()
        }
    }
}
