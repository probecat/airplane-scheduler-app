package io.github.probecat.airplanescheduler.system

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import org.robolectric.Shadows.shadowOf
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

    @Test
    fun `missing Shizuku app reports NOT_INSTALLED and installed stopped app reports OFFLINE`() {
        val switcher = ShizukuSwitcher(context)
        assertEquals(Access(Access.Kind.SHIZUKU, AccessState.NOT_INSTALLED), switcher.access())

        val launcher = ComponentName(ShizukuStatus.SHIZUKU_PACKAGE, "moe.shizuku.manager.MainActivity")
        val pm = shadowOf(context.packageManager)
        pm.addActivityIfNotPresent(launcher)
        pm.addIntentFilterForActivity(
            launcher,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
        )
        assertEquals(Access(Access.Kind.SHIZUKU, AccessState.OFFLINE), switcher.access())
    }

    @Test
    fun `Sui without Shizuku app reports OFFLINE instead of NOT_INSTALLED`() {
        assertEquals(Access(Access.Kind.SUI, AccessState.OFFLINE), ShizukuStatus.access(context, sui = true))
    }
}
