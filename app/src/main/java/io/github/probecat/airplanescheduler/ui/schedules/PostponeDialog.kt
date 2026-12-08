package io.github.probecat.airplanescheduler.ui.schedules

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.core.ScheduleResolver
import io.github.probecat.airplanescheduler.core.ScheduleStatus
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.ui.Format
import java.time.LocalDateTime

// Asks whether to postpone or skip. It closes itself when the schedule was deleted or changed since it opened, for
// example by its notification, or when nothing is left to postpone.
@Composable
internal fun PostponeChoice(
    schedule: Schedule?,
    now: LocalDateTime,
    missed: Long?,
    minutes: Int,
    format: Format,
    onPostpone: (Long, ScheduleStatus) -> Unit,
    onSkip: (Long, ScheduleStatus) -> Unit,
    onClose: () -> Unit,
) {
    val status = schedule?.let { ScheduleStatus.of(it, now, missed = it.id == missed) }
    val offered = remember(schedule?.id) { status }
    val to = schedule?.takeIf { status == offered }?.let { status?.postponedTo(it, now, minutes) }
    if (schedule == null || offered == null || to == null) {
        SideEffect { onClose() }
        return
    }
    PostponeDialog(
        schedule = schedule,
        ending = offered is ScheduleStatus.Running,
        minutes = minutes,
        to = to,
        now = now,
        format = format,
        onPostpone = {
            onClose()
            onPostpone(schedule.id, offered)
        },
        onSkip = {
            onClose()
            onSkip(schedule.id, offered)
        },
        onDismiss = onClose,
    )
}

@Composable
private fun PostponeDialog(
    schedule: Schedule,
    ending: Boolean,
    minutes: Int,
    to: LocalDateTime,
    now: LocalDateTime,
    format: Format,
    onPostpone: () -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val next = if (schedule.once) null else ScheduleResolver.nextWindow(ScheduleResolver.skip(schedule, now), now)
    val resumes = next?.let {
        stringResource(
            if (ending) R.string.postpone_starts else R.string.postpone_skip_starts,
            format.upcomingDay(it.toLocalDate(), now.toLocalDate()),
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(format.title(schedule)) },
        text = {
            Column {
                DialogChoice(
                    icon = R.drawable.ic_snooze,
                    title = stringResource(
                        if (ending) R.string.action_pause else R.string.action_postpone,
                        format.duration(minutes),
                    ),
                    text = stringResource(
                        if (ending) R.string.postpone_resumes_at else R.string.starts_at,
                        format.time(to),
                    ),
                    onClick = onPostpone,
                )
                DialogChoice(
                    icon = R.drawable.ic_skip_next,
                    title = stringResource(if (ending) R.string.action_end else R.string.action_skip),
                    text = resumes,
                    onClick = onSkip,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun DialogChoice(icon: Int, title: String, text: String?, onClick: () -> Unit) {
    ListItem(
        supportingContent = text?.let { { Text(it) } },
        leadingContent = { Icon(painterResource(icon), contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick),
    ) {
        Text(title)
    }
}
