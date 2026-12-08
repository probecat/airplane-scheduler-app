package io.github.probecat.airplanescheduler.system

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import io.github.probecat.airplanescheduler.IAirplaneService
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

class ShizukuSwitcher(
    private val context: Context,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    @VisibleForTesting private val binderTimeoutMs: Long = BINDER_TIMEOUT_MS,
    @VisibleForTesting private val pingBinder: () -> Boolean = Shizuku::pingBinder,
    @VisibleForTesting private val addBinderListener: (Shizuku.OnBinderReceivedListener) -> Unit =
        Shizuku::addBinderReceivedListenerSticky,
    @VisibleForTesting private val removeBinderListener: (Shizuku.OnBinderReceivedListener) -> Unit = {
        Shizuku.removeBinderReceivedListener(it)
    },
) : Switcher {
    private var timedOutAt = Long.MIN_VALUE / 2

    override fun access() =
        Access(if (ShizukuStatus.sui) Access.Kind.SUI else Access.Kind.SHIZUKU, ShizukuStatus.current())

    override suspend fun request(): Boolean = ShizukuStatus.request()

    // A new process receives the binder asynchronously, so this waits up to 7 s. If a wait timed out recently, Shizuku
    // is not running, so the next steps of the same alarm do not wait again. A tap always waits, because Shizuku sends
    // the binder only after the app becomes active.
    override suspend fun connect(tap: Boolean): Boolean {
        val ready = ping()
        val waitedRecently = !tap && SystemClock.elapsedRealtime() - timedOutAt < WAIT_AGAIN_AFTER_MS
        if (ready || waitedRecently) return ready
        val received = waitForBinder()
        if (!received) timedOutAt = SystemClock.elapsedRealtime()
        return received
    }

    private suspend fun waitForBinder(): Boolean {
        var listener: Shizuku.OnBinderReceivedListener? = null
        return try {
            withTimeoutOrNull(binderTimeoutMs) {
                suspendCancellableCoroutine { continuation ->
                    val callback = Shizuku.OnBinderReceivedListener {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                    listener = callback
                    addBinderListener(callback)
                    if (ping() && continuation.isActive) continuation.resume(Unit)
                }
            } != null
        } finally {
            listener?.let(removeBinderListener)
        }
    }

    private fun ping(): Boolean = try {
        pingBinder()
    } catch (_: RuntimeException) {
        false
    }

    override suspend fun set(enabled: Boolean, changes: Changes): Changes {
        if (changes.isEmpty || !connect()) return Changes.NONE
        return try {
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) return Changes.NONE
            val args = Shizuku.UserServiceArgs(ComponentName(context, AirplaneService::class.java))
                .processNameSuffix("airplane")
                .daemon(false)
            val (binder, connection) = withTimeoutOrNull(BIND_TIMEOUT_MS) { bind(args) } ?: return Changes.NONE
            withContext(io) {
                try {
                    Changes.of(
                        IAirplaneService.Stub.asInterface(binder).setEnabled(enabled, changes.airplane, changes.wifi),
                    )
                } catch (_: Exception) {
                    Changes.NONE
                } finally {
                    try {
                        Shizuku.unbindUserService(args, connection, true)
                    } catch (_: RuntimeException) {
                    }
                }
            }
        } catch (_: RuntimeException) {
            Changes.NONE
        }
    }

    // Null when the service disconnects before it connects. A cancelled wait unbinds a service that never connects.
    private suspend fun bind(args: Shizuku.UserServiceArgs): Pair<IBinder, ServiceConnection>? =
        suspendCancellableCoroutine { continuation ->
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    if (continuation.isActive) continuation.resume(binder to this)
                }

                override fun onServiceDisconnected(name: ComponentName) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
            continuation.invokeOnCancellation {
                try {
                    Shizuku.unbindUserService(args, connection, true)
                } catch (_: RuntimeException) {
                }
            }
            Shizuku.bindUserService(args, connection)
        }

    private companion object {
        const val BINDER_TIMEOUT_MS = 7_000L
        const val WAIT_AGAIN_AFTER_MS = 30_000L
        const val BIND_TIMEOUT_MS = 10_000L
    }
}
