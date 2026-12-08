package io.github.probecat.airplanescheduler.ui.schedules

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.core.ScheduleStatus
import io.github.probecat.airplanescheduler.core.ScheduleStatus.Action
import io.github.probecat.airplanescheduler.core.ScheduleTime
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.system.Access
import io.github.probecat.airplanescheduler.system.AccessState
import io.github.probecat.airplanescheduler.ui.Format
import io.github.probecat.airplanescheduler.ui.icon
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

data class CardButton(val action: Action, @param:StringRes val label: Int)

data class CardBadge(
    val text: String,
    @param:DrawableRes val icon: Int,
    val description: String = text,
    val error: Boolean = false,
)

// The app never ran a missed start, so it skips the window and does not end it. An undo of a skip while the window is
// under way turns airplane mode on now.
internal fun cardButton(status: ScheduleStatus?, accessReady: Boolean): CardButton? {
    if (status == null) return null
    val actions = status.actions
    return when {
        Action.TURN_ON in actions && accessReady -> CardButton(Action.TURN_ON, R.string.action_turn_on)
        Action.UNDO in actions -> CardButton(Action.UNDO, undoLabel(status))
        Action.SKIP in actions -> CardButton(Action.SKIP, skipLabel(status))
        else -> null
    }
}

@StringRes
private fun undoLabel(status: ScheduleStatus): Int = when (status) {
    is ScheduleStatus.Paused -> R.string.action_resume
    is ScheduleStatus.Upcoming -> R.string.action_restore
    is ScheduleStatus.Skipped -> when {
        status.endedEarly -> R.string.action_resume
        status.underway -> R.string.action_turn_on
        else -> R.string.action_unskip
    }
    is ScheduleStatus.Running -> R.string.action_unskip
}

@StringRes
private fun skipLabel(status: ScheduleStatus): Int =
    if (status is ScheduleStatus.Running && !status.missed) R.string.action_end else R.string.action_skip

internal fun cardBadge(
    status: ScheduleStatus?,
    schedule: Schedule,
    now: LocalDateTime,
    access: Access,
    format: Format,
    zone: ZoneId = ZoneId.systemDefault(),
): CardBadge? = when (status) {
    null -> null
    is ScheduleStatus.Running -> if (status.missed) {
        missedBadge(access, format)
    } else {
        minutesUntil(now, status.end, zone)?.let { minutes ->
            val duration = format.duration(minutes)
            CardBadge(
                text = format.string(R.string.card_ends_in, duration),
                icon = R.drawable.ic_airplanemode_active,
                description = format.string(R.string.card_ends_in_description, duration),
            )
        }
    }
    is ScheduleStatus.Paused -> CardBadge(format.resumes(status.until), R.drawable.ic_snooze)
    is ScheduleStatus.Upcoming -> if (status.postponed) {
        CardBadge(format.delayed(status.start), R.drawable.ic_snooze)
    } else {
        null
    }
    is ScheduleStatus.Skipped -> CardBadge(format.skipped(schedule, status.date, now), R.drawable.ic_skip_next)
}

private fun missedBadge(access: Access, format: Format): CardBadge {
    val label = format.string(missedLabel(access))
    val icon = if (access.ready) R.drawable.ic_error else access.state.icon
    return CardBadge(
        text = label,
        icon = icon,
        description = format.string(R.string.card_missed_description, label),
        error = true,
    )
}

@StringRes
private fun missedLabel(access: Access): Int = when (access.state) {
    AccessState.READY -> R.string.card_missed
    AccessState.NOT_INSTALLED -> R.string.card_missed_missing
    AccessState.OFFLINE -> R.string.card_missed_offline
    AccessState.PERMISSION_NEEDED -> when (access.kind) {
        Access.Kind.SHIZUKU -> R.string.card_missed_permission
        Access.Kind.SUI -> R.string.card_missed_permission_sui
        Access.Kind.ROOT -> R.string.card_missed_permission_root
    }
}

// Whole minutes from the start of the current minute, so a window that starts or ends on the minute shows
// its full length.
internal fun minutesUntil(now: LocalDateTime, target: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Int? {
    val minute = now.truncatedTo(ChronoUnit.MINUTES).atZone(zone)
    val at = ScheduleTime.at(target, zone).takeIf { it.isAfter(minute) } ?: return null
    return Duration.between(minute, at).toMinutes().toInt()
}

@Composable
internal fun ScheduleCard(
    schedule: Schedule,
    badge: CardBadge?,
    button: CardButton?,
    today: LocalDate,
    format: Format,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAction: (Action) -> Unit,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val on = schedule.enabled
    val container by animateColorAsState(if (on) colors.primaryContainer else colors.surfaceContainer)
    val content by animateColorAsState(if (on) colors.onPrimaryContainer else colors.onSurfaceVariant)
    val time by animateColorAsState(if (on) colors.onPrimaryContainer else colors.onSurface)
    val shape = RoundedCornerShape(CARD_CORNER)
    // Long enough that a long-press is deliberate, since it only shows a joke.
    val config = LocalViewConfiguration.current
    val slow = remember(config) {
        object : ViewConfiguration by config {
            override val longPressTimeoutMillis = 1500L
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides slow) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .clip(shape)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
            shape = shape,
            colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.heightIn(min = 48.dp)) {
                    Column(
                        Modifier.weight(1f).then(
                            if (button != null) {
                                Modifier.alignByBaseline()
                            } else {
                                Modifier.align(Alignment.CenterVertically)
                            },
                        ),
                    ) {
                        DaysAndName(format.repeats(schedule, today), schedule.name)
                        badge?.let { Badge(it) }
                    }
                    if (button != null) {
                        Spacer(Modifier.width(8.dp))
                        ActionButton(
                            stringResource(button.label),
                            { onAction(button.action) },
                            Modifier.alignByBaseline(),
                        )
                    }
                }
                Row(Modifier.heightIn(min = 59.dp), verticalAlignment = Alignment.CenterVertically) {
                    Window(schedule, format, time, on, Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = schedule.enabled,
                        onCheckedChange = onToggle,
                        modifier = Modifier.semantics {
                            contentDescription = "${format.window(schedule)}, ${format.repeats(schedule, today)}"
                        },
                    )
                }
            }
        }
    }
}

// Shrinks to fit one line. When the start and the end do not fit on one line even at the smallest
// size, they go on two lines that share one size.
@Composable
private fun Window(schedule: Schedule, format: Format, color: Color, on: Boolean, modifier: Modifier = Modifier) {
    // The marker keeps its weight, so only the digits look lighter while off.
    val weight = FontWeight(ON_WEIGHT)
    val style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight(if (on) ON_WEIGHT else 200))
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val line = format.window(schedule, Format.MARKER, weight)
        val oneLine = remember(line, style, constraints.maxWidth) {
            val smallest = measurer.measure(line, style.copy(fontSize = MIN_TIME_SIZE), maxLines = 1, softWrap = false)
            smallest.size.width <= constraints.maxWidth
        }
        val lines = buildAnnotatedString {
            append(format.time(schedule.start, Format.MARKER, weight))
            append("\n")
            append(format.time(schedule.end, Format.MARKER, weight))
        }
        Text(
            if (oneLine) line else lines,
            // The theme sets the line height in sp, which leaves gaps between the lines once the size steps down.
            style = if (oneLine) style else style.copy(lineHeight = 1.15.em),
            color = color,
            maxLines = if (oneLine) 1 else 2,
            autoSize = TextAutoSize.StepBased(
                minFontSize = if (oneLine) MIN_TIME_SIZE else 12.sp,
                maxFontSize = TIME_SIZE,
            ),
        )
    }
}

// A name that does not fit beside the days moves to a line of its own.
@Composable
private fun DaysAndName(days: String, name: String) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
        Text(days, style = MaterialTheme.typography.bodyLarge)
        if (name.isNotBlank()) {
            Text(
                name,
                style = MaterialTheme.typography.bodyLarge,
                color = LocalContentColor.current.copy(alpha = NAME_ALPHA),
            )
        }
    }
}

@Composable
private fun Badge(badge: CardBadge) {
    val color = if (badge.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = badge.description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(badge.icon),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(badge.text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

// Shifted by its padding so the label lines up with the switch.
@Composable
private fun ActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick,
        modifier.offset(x = 12.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

internal val CARD_CORNER = 24.dp

private val TIME_SIZE = 46.sp
private val MIN_TIME_SIZE = 20.sp
private const val NAME_ALPHA = 0.84f
private const val ON_WEIGHT = 500
