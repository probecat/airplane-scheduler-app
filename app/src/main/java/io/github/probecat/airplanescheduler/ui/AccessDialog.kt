package io.github.probecat.airplanescheduler.ui

import androidx.annotation.DrawableRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.data.Backend
import io.github.probecat.airplanescheduler.system.Access
import io.github.probecat.airplanescheduler.system.AccessState
import io.github.probecat.airplanescheduler.system.RootSwitcher
import io.github.probecat.airplanescheduler.system.ShizukuStatus

@Composable
fun AccessDialog(access: Access, onHelp: (() -> Unit)?, onUseRoot: () -> Unit, onDismiss: () -> Unit) {
    if (access.ready) return
    val (title, text) = accessMessage(access) ?: return
    val context = LocalContext.current
    val useRoot = access.kind == Access.Kind.SHIZUKU && remember { RootSwitcher.installed() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(text)) },
        confirmButton = {
            if (access.kind == Access.Kind.SHIZUKU) {
                val missing = access.state == AccessState.NOT_INSTALLED
                TextButton(onClick = {
                    onDismiss()
                    val intent = if (missing) {
                        ShizukuStatus.repository()
                    } else {
                        ShizukuStatus.launchIntent(context) ?: ShizukuStatus.repository()
                    }
                    context.startActivity(intent)
                }) { Text(stringResource(if (missing) R.string.shizuku_get else R.string.shizuku_open)) }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) }
            }
        },
        // Root users whose Shizuku is missing, stopped or not allowed find root here.
        dismissButton = {
            onHelp?.let { TextButton(onClick = it) { Text(stringResource(R.string.help)) } }
            if (useRoot) TextButton(onClick = onUseRoot) { Text(stringResource(R.string.shizuku_use_root)) }
        },
    )
}

@Composable
fun rememberAccessRequest(viewModel: AppViewModel, onHelp: (() -> Unit)? = null): (Access) -> Unit {
    val current by viewModel.access.collectAsStateWithLifecycle()
    var explaining by rememberSaveable { mutableStateOf(false) }
    if (explaining && current.ready) {
        SideEffect { explaining = false }
    }
    fun request(access: Access) {
        when (access.state) {
            AccessState.READY -> {}
            AccessState.PERMISSION_NEEDED -> viewModel.requestAccess { explaining = true }
            AccessState.OFFLINE, AccessState.NOT_INSTALLED -> explaining = true
        }
    }
    if (explaining && !current.ready) {
        AccessDialog(
            current,
            onHelp = onHelp?.let { help ->
                {
                    explaining = false
                    help()
                }
            },
            onUseRoot = {
                explaining = false
                viewModel.updateSettings { it.copy(backend = Backend.ROOT) }
                request(viewModel.access.value)
            },
            onDismiss = { explaining = false },
        )
    }
    return ::request
}

private fun accessMessage(access: Access): Pair<Int, Int>? = when (access.kind) {
    Access.Kind.ROOT -> R.string.root_permission_title to R.string.root_permission_text
    // Sui has no app to open, so the dialog only says where its settings are.
    Access.Kind.SUI -> R.string.sui_permission_title to R.string.sui_permission_text
    Access.Kind.SHIZUKU -> when (access.state) {
        AccessState.READY -> null
        AccessState.NOT_INSTALLED -> R.string.shizuku_missing_title to R.string.shizuku_missing_text
        AccessState.OFFLINE -> R.string.shizuku_offline_title to R.string.shizuku_offline_text
        AccessState.PERMISSION_NEEDED -> R.string.shizuku_permission_title to R.string.shizuku_permission_text
    }
}

val AccessState.icon: Int
    @DrawableRes get() = when (this) {
        AccessState.READY -> R.drawable.ic_check_circle
        AccessState.OFFLINE, AccessState.NOT_INSTALLED -> R.drawable.ic_error
        AccessState.PERMISSION_NEEDED -> R.drawable.ic_lock
    }
