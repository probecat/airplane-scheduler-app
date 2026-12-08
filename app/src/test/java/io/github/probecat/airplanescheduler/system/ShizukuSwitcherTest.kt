package io.github.probecat.airplanescheduler.system

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import rikka.shizuku.Shizuku

@RunWith(RobolectricTestRunner::class)
class ShizukuSwitcherTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `connect returns immediately when binder responds`() = runBlocking {
        var added = 0
        val switcher = ShizukuSwitcher(
            context,
            binderTimeoutMs = 5_000L,
            pingBinder = { true },
            addBinderListener = { added++ },
            removeBinderListener = {},
        )
        assertTrue(switcher.connect())
        assertEquals(0, added)
    }

    @Test
    fun `connect does not wait when binder arrives between ping and registration`() = runBlocking {
        val pings = AtomicInteger(0)
        val registered = mutableListOf<Shizuku.OnBinderReceivedListener>()
        val switcher = ShizukuSwitcher(
            context,
            binderTimeoutMs = 5_000L,
            pingBinder = { pings.incrementAndGet() > 1 },
            addBinderListener = { registered += it },
            removeBinderListener = { registered -= it },
        )
        assertTrue(switcher.connect())
        assertEquals(2, pings.get())
        assertTrue(registered.isEmpty())
    }

    @Test
    fun `connect removes listener after synchronous sticky callback`() = runBlocking {
        val registered = mutableListOf<Shizuku.OnBinderReceivedListener>()
        val switcher = ShizukuSwitcher(
            context,
            binderTimeoutMs = 5_000L,
            pingBinder = { false },
            addBinderListener = { listener ->
                // Matches Shizuku.addBinderReceivedListenerSticky on the main thread:
                // invokes the callback before adding the listener to its list.
                listener.onBinderReceived()
                registered += listener
            },
            removeBinderListener = { registered -= it },
        )
        assertTrue(switcher.connect())
        assertTrue(registered.isEmpty())
    }

    @Test
    fun `connect resumes when binder arrives asynchronously and removes listener`() = runBlocking {
        val registered = mutableListOf<Shizuku.OnBinderReceivedListener>()
        val switcher = ShizukuSwitcher(
            context,
            binderTimeoutMs = 5_000L,
            pingBinder = { false },
            addBinderListener = { registered += it },
            removeBinderListener = { registered -= it },
        )
        val pending = async { switcher.connect() }
        while (registered.isEmpty()) delay(10L)
        registered.first().onBinderReceived()
        assertTrue(pending.await())
        assertTrue(registered.isEmpty())
    }

    @Test
    fun `connect guards pingBinder against RuntimeException`() = runBlocking {
        val registered = mutableListOf<Shizuku.OnBinderReceivedListener>()
        val switcher = ShizukuSwitcher(
            context,
            binderTimeoutMs = 50L,
            pingBinder = { throw IllegalStateException("binder unavailable") },
            addBinderListener = { registered += it },
            removeBinderListener = { registered -= it },
        )
        assertFalse(switcher.connect())
        assertTrue(registered.isEmpty())
    }

    @Test
    fun `connect skips waiting after a recent timeout unless tapped`() = runBlocking {
        var added = 0
        val registered = mutableListOf<Shizuku.OnBinderReceivedListener>()
        val switcher = ShizukuSwitcher(
            context,
            binderTimeoutMs = 50L,
            pingBinder = { false },
            addBinderListener = {
                added++
                registered += it
            },
            removeBinderListener = { registered -= it },
        )
        assertFalse(switcher.connect(tap = false))
        assertEquals(1, added)
        assertFalse(switcher.connect(tap = false))
        assertEquals(1, added)
        assertFalse(switcher.connect(tap = true))
        assertEquals(2, added)
        assertTrue(registered.isEmpty())
    }
}
