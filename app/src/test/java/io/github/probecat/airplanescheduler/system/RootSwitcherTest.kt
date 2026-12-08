package io.github.probecat.airplanescheduler.system

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
        )
        assertEquals(airplane, root.set(true, airplane))
        assertEquals(AccessState.READY, root.access().state)
    }
}
