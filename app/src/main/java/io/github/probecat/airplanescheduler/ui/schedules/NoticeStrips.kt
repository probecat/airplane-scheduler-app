package io.github.probecat.airplanescheduler.ui.schedules

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.Settings
import io.github.probecat.airplanescheduler.system.Access
import io.github.probecat.airplanescheduler.system.AccessState
import io.github.probecat.airplanescheduler.system.batteryOptimizationOff
import io.github.probecat.airplanescheduler.system.exactAlarmSettings
import io.github.probecat.airplanescheduler.system.exactAlarmsAllowed
import io.github.probecat.airplanescheduler.system.stopBatteryOptimization
import io.github.probecat.airplanescheduler.ui.icon
import io.github.probecat.airplanescheduler.ui.theme.LocalSuccessColors
import io.github.probecat.airplanescheduler.ui.theme.LocalWarningColors

// What the phone allows, read again whenever the app comes back.
internal data class PhoneState(val exactAlarms: Boolean, val batteryOff: Boolean) {
    companion object {
        fun of(context: Context) = PhoneState(
            exactAlarms = exactAlarmsAllowed(context),
            batteryOff = batteryOptimizationOff(context),
        )
    }
}

@Composable
internal fun rememberPhoneState(): PhoneState {
    val context = LocalContext.current
    var phone by remember { mutableStateOf(PhoneState.of(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { phone = PhoneState.of(context) }
    return phone
}

internal class Strips(val alarms: Boolean, val battery: Boolean, val status: Boolean) {
    val any get() = alarms || battery || status

    companion object {
        fun of(phone: PhoneState, access: Access, settings: Settings, schedules: List<Schedule>): Strips {
            val anyEnabled = schedules.any { it.enabled }
            return Strips(
                alarms = !phone.exactAlarms && anyEnabled,
                battery = !phone.batteryOff && anyEnabled,
                status = !access.ready || !settings.hideShizukuReady,
            )
        }
    }
}

@Composable
internal fun NoticeStrips(
    strips: Strips,
    access: Access,
    onAccess: () -> Unit,
    onHideReady: () -> Unit,
    lane: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        if (strips.alarms) {
            Strip(
                label = stringResource(R.string.strip_alarms),
                icon = R.drawable.ic_error,
                tone = Tone.ERROR,
                lane = lane,
                onClick = { context.startActivity(exactAlarmSettings(context)) },
            )
        }
        if (strips.status && !access.ready) {
            Strip(
                label = stringResource(statusStrip(access)),
                icon = access.state.icon,
                tone = Tone.ERROR,
                lane = lane,
                onClick = onAccess,
            )
        }
        if (strips.battery) {
            Strip(
                label = stringResource(R.string.strip_battery),
                icon = R.drawable.ic_warning,
                tone = Tone.WARNING,
                lane = lane,
                onClick = { stopBatteryOptimization(context) },
            )
        }
        if (strips.status && access.ready) {
            Strip(
                label = stringResource(statusStrip(access)),
                icon = access.state.icon,
                tone = Tone.SUCCESS,
                lane = lane,
                onDismiss = onHideReady,
            )
        }
    }
}

private fun statusStrip(access: Access): Int = when (access.state) {
    AccessState.READY -> when (access.kind) {
        Access.Kind.SHIZUKU -> R.string.strip_shizuku_ready
        Access.Kind.SUI -> R.string.strip_sui_ready
        Access.Kind.ROOT -> R.string.strip_root_ready
    }
    AccessState.NOT_INSTALLED -> R.string.strip_shizuku_missing
    AccessState.OFFLINE -> R.string.strip_shizuku_offline
    AccessState.PERMISSION_NEEDED -> when (access.kind) {
        Access.Kind.SHIZUKU -> R.string.strip_shizuku_permission
        Access.Kind.SUI -> R.string.strip_sui_permission
        Access.Kind.ROOT -> R.string.strip_root_permission
    }
}

private enum class Tone { SUCCESS, WARNING, ERROR }

// A line above the schedules about what the app needs. A problem stays until it is fixed, and a tap shows how. The user
// can dismiss the rest.
@Composable
private fun Strip(
    label: String,
    icon: Int,
    tone: Tone,
    lane: Dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        Tone.ERROR -> colors.errorContainer to colors.onErrorContainer
        Tone.WARNING -> LocalWarningColors.current.let { it.container to it.onContainer }
        Tone.SUCCESS -> LocalSuccessColors.current.let { it.container to it.onContainer }
    }
    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        modifier = modifier.fillMaxWidth(),
        shape = RectangleShape,
        color = container,
        contentColor = content,
    ) {
        // The close button's touch target pads its icon by 15 dp, so both trailing icons end 16 dp in.
        val end = if (onDismiss != null) 1.dp else 16.dp
        Row(
            modifier = Modifier.column(lane).heightIn(min = 48.dp).padding(start = 16.dp, end = end),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(vertical = 12.dp),
            )
            if (onClick != null) {
                Icon(painterResource(R.drawable.ic_arrow_forward), contentDescription = null, Modifier.size(18.dp))
            }
            if (onDismiss != null) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.action_dismiss),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
