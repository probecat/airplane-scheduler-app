package io.github.probecat.airplanescheduler.ui.schedules

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.core.ScheduleActions.Plan
import io.github.probecat.airplanescheduler.core.ScheduleEdits
import io.github.probecat.airplanescheduler.core.ScheduleResolver
import io.github.probecat.airplanescheduler.core.ScheduleStatus
import io.github.probecat.airplanescheduler.core.ScheduleStatus.Action
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.data.Settings
import io.github.probecat.airplanescheduler.system.Access
import io.github.probecat.airplanescheduler.ui.AppViewModel
import io.github.probecat.airplanescheduler.ui.CompactHeight
import io.github.probecat.airplanescheduler.ui.ContentWidth
import io.github.probecat.airplanescheduler.ui.DismissibleSnackbarHost
import io.github.probecat.airplanescheduler.ui.Format
import io.github.probecat.airplanescheduler.ui.rememberAccessRequest
import io.github.probecat.airplanescheduler.ui.rememberFormat
import io.github.probecat.airplanescheduler.ui.rememberNotificationRequest
import io.github.probecat.airplanescheduler.ui.rememberTopBarScroll
import io.github.probecat.airplanescheduler.ui.theme.AddButton
import io.github.probecat.airplanescheduler.ui.theme.OnAddButton
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchedulesScreen(
    viewModel: AppViewModel,
    onSettings: () -> Unit,
    onHelp: () -> Unit,
    modifier: Modifier = Modifier,
    opening: Long? = null,
    onOpen: () -> Unit = {},
) {
    val schedules by viewModel.schedules.collectAsStateWithLifecycle()
    val access by viewModel.access.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()
    val missed by viewModel.missed.collectAsStateWithLifecycle()
    val format = rememberFormat()
    val snackbar = remember { SnackbarHostState() }
    val scrollBehavior = rememberTopBarScroll()
    var editing by rememberEditing(opening, schedules, onOpen)
    val requestAccess = rememberAccessRequest(viewModel, onHelp)
    // The schedule whose Skip or End asks whether to postpone instead.
    var choosing by rememberSaveable { mutableStateOf<Long?>(null) }
    val phone = rememberPhoneState()
    val requestNotifications = rememberNotificationAsk(viewModel)
    val actions = rememberScreenActions(viewModel, format, snackbar)

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { SchedulesTopBar(scrollBehavior, onHelp = onHelp, onSettings = onSettings) },
        floatingActionButton = { AddScheduleButton(onClick = { editing = viewModel.newSchedule() }) },
        snackbarHost = { DismissibleSnackbarHost(snackbar) },
    ) { padding ->
        SchedulesList(
            padding,
            schedules,
            now,
            missed,
            access,
            settings,
            phone,
            format,
            actions,
            onAccess = { requestAccess(access) },
            onHideReady = { viewModel.updateSettings { it.copy(hideShizukuReady = true) } },
            onEdit = { editing = it },
            onChoose = { choosing = it },
        )
    }

    editing?.let { schedule ->
        val savedSchedules by viewModel.savedSchedules.collectAsStateWithLifecycle()
        ScheduleSheet(
            initial = schedule,
            schedules = savedSchedules,
            now = now,
            onDismiss = { editing = null },
            onSave = { edited -> actions.save(edited, onAsk = requestNotifications) },
            onDelete = actions::delete,
        )
    }

    choosing?.let { id ->
        PostponeChoice(
            schedules.find { it.id == id },
            now,
            missed,
            settings.postponeMinutes,
            format,
            actions::postpone,
            actions::skip,
        ) { choosing = null }
    }
}

private val NullableScheduleSaver: Saver<Schedule?, String> = Saver(
    save = { schedule -> schedule?.let { with(ScheduleSaver) { save(it) } } },
    restore = ScheduleSaver::restore,
)

// The schedule open in the sheet. A tapped notification opens its schedule, then [onOpen] clears the request. A
// deleted schedule opens nothing.
@Composable
private fun rememberEditing(opening: Long?, schedules: List<Schedule>, onOpen: () -> Unit): MutableState<Schedule?> {
    val editing = rememberSaveable(stateSaver = NullableScheduleSaver) { mutableStateOf(null) }
    if (opening != null) {
        SideEffect {
            schedules.find { it.id == opening }?.let { editing.value = it }
            onOpen()
        }
    }
    return editing
}

@Composable
private fun rememberDeleteAsk(schedules: List<Schedule>, onDelete: (Schedule) -> Unit): MutableState<Long?> {
    val deleting = rememberSaveable { mutableStateOf<Long?>(null) }
    deleting.value?.let { id ->
        DeleteDialog(
            onClose = { deleting.value = null },
            onDelete = { schedules.find { it.id == id }?.let(onDelete) },
        )
    }
    return deleting
}

@Composable
private fun SchedulesList(
    padding: PaddingValues,
    schedules: List<Schedule>,
    now: LocalDateTime,
    missed: Long?,
    access: Access,
    settings: Settings,
    phone: PhoneState,
    format: Format,
    actions: ScreenActions,
    onAccess: () -> Unit,
    onHideReady: () -> Unit,
    onEdit: (Schedule) -> Unit,
    onChoose: (Long) -> Unit,
) {
    var deleting by rememberDeleteAsk(schedules, actions::delete)
    val strips = Strips.of(phone, access, settings, schedules)
    val direction = LocalLayoutDirection.current
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(start = padding.calculateStartPadding(direction), end = padding.calculateEndPadding(direction)),
        contentAlignment = Alignment.TopCenter,
    ) {
        val margin = (maxWidth - ContentWidth).coerceAtLeast(0.dp) / 2
        val lane = if (maxHeight < CompactHeight && margin < ADD_LANE) ADD_LANE - margin else 0.dp
        val column = Modifier.column(lane)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 16.dp,
                bottom = padding.calculateBottomPadding() + 112.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (strips.any) {
                item(key = "notices") {
                    NoticeStrips(
                        strips,
                        access,
                        onAccess = onAccess,
                        onHideReady = onHideReady,
                        lane,
                        Modifier.animateItem().animateContentSize().padding(bottom = 18.dp),
                    )
                }
            }
            if (schedules.isEmpty()) {
                item(key = "empty") { EmptyState(Modifier.fillParentMaxHeight(0.6f).then(column)) }
            }
            items(schedules, key = { it.id }) { schedule ->
                ScheduleItem(
                    schedule,
                    isMissed = schedule.id == missed,
                    now = now,
                    access = access,
                    postponeMinutes = settings.postponeMinutes,
                    format = format,
                    actions = actions,
                    onEdit = { onEdit(schedule) },
                    onChoose = { onChoose(schedule.id) },
                    onDelete = { deleting = schedule.id },
                    modifier = Modifier.animateItem().then(column),
                )
            }
        }
    }
}

// ScreenActions is a class, not a composable, so the ViewModel goes no further down the UI.
@Suppress("ViewModelForwarding")
@Composable
private fun rememberScreenActions(
    viewModel: AppViewModel,
    format: Format,
    snackbar: SnackbarHostState,
): ScreenActions {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val longPresses = rememberSaveable { mutableIntStateOf(0) }
    return remember(viewModel, resources, format, snackbar, scope) {
        ScreenActions(viewModel, resources, format, snackbar, scope, longPresses)
    }
}

// What the user does to schedules on this screen, and the messages that confirm it.
private class ScreenActions(
    private val viewModel: AppViewModel,
    private val resources: Resources,
    private val format: Format,
    private val snackbar: SnackbarHostState,
    private val scope: CoroutineScope,
    // Long-presses on any card since the app opened
    private val longPresses: MutableIntState,
) {
    private val now get() = viewModel.now.value

    private fun show(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    // Like an alarm clock, says when airplane mode comes on, or how long it stays on if it is already on.
    fun showStart(id: Long) {
        val schedule = viewModel.schedules.value.find { it.id == id }?.takeIf { it.enabled } ?: return
        val status = ScheduleStatus.of(schedule, now, missed = false)
        val message = if (status is ScheduleStatus.Running) {
            minutesUntil(now, status.end)?.let { resources.getString(R.string.schedules_on_for, format.duration(it)) }
        } else {
            minutesUntil(now) { ScheduleResolver.nextStart(schedule, it) }
                ?.let { resources.getString(R.string.schedules_set_for, format.duration(it)) }
        } ?: return
        show(message)
    }

    private fun showConflict(@StringRes message: Int = R.string.schedules_overlap) {
        show(resources.getString(message))
    }

    // Skip and End ask whether to postpone instead, when the window can be postponed.
    fun act(schedule: Schedule, status: ScheduleStatus, action: Action, postponeMinutes: Int, onChoose: () -> Unit) {
        when (action) {
            Action.SKIP ->
                if (status.postponedTo(schedule, now, postponeMinutes) != null) {
                    onChoose()
                } else {
                    skip(schedule.id, status)
                }
            Action.POSTPONE -> postpone(schedule.id, status)
            Action.UNDO -> undo(schedule.id, status)
            Action.TURN_ON -> catchUp(schedule.id, status)
        }
    }

    private fun undo(id: Long, offered: ScheduleStatus) {
        when ((viewModel.act(id, Action.UNDO, offered) as? Plan.Edit)?.result) {
            is ScheduleEdits.Result.Overlaps -> showConflict(R.string.schedules_overlaps_other)
            is ScheduleEdits.Result.Saved -> showStart(id)
            ScheduleEdits.Result.SameTimes, null -> {}
        }
    }

    fun skip(id: Long, offered: ScheduleStatus) {
        if (viewModel.act(id, Action.SKIP, offered) == null) return
        val ending = offered is ScheduleStatus.Running && !offered.missed
        show(resources.getString(if (ending) R.string.schedules_ended_early else R.string.schedules_skipped))
    }

    fun postpone(id: Long, offered: ScheduleStatus) {
        if (viewModel.act(id, Action.POSTPONE, offered) == null) return
        val pausing = offered is ScheduleStatus.Running
        show(resources.getString(if (pausing) R.string.schedules_paused else R.string.schedules_postponed))
    }

    private fun catchUp(id: Long, offered: ScheduleStatus) {
        viewModel.act(id, Action.TURN_ON, offered) { on ->
            if (on) showStart(id) else show(resources.getString(R.string.schedules_turn_on_failed))
        }
    }

    fun setEnabled(schedule: Schedule, enabled: Boolean) {
        val conflict = viewModel.setEnabled(schedule, enabled)
        if (conflict != null) showConflict() else showStart(schedule.id)
    }

    fun save(edited: Schedule, onAsk: () -> Unit): Boolean {
        val saved = viewModel.save(edited) is ScheduleEdits.Result.Saved
        if (saved) showStart(edited.id)
        if (saved && viewModel.asksNotifications()) onAsk()
        return saved
    }

    fun delete(schedule: Schedule) = viewModel.delete(schedule)

    fun longPress() {
        val count = ++longPresses.intValue
        val jokes = resources.getStringArray(R.array.schedules_long_press)
        show(
            if (count > 9) {
                resources.getString(R.string.schedules_long_press_hint)
            } else {
                jokes[minOf(count, jokes.size) - 1]
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SchedulesTopBar(scrollBehavior: TopAppBarScrollBehavior, onHelp: () -> Unit, onSettings: () -> Unit) {
    TopAppBar(
        title = { Text(stringResource(R.string.app_name)) },
        actions = {
            IconButton(onClick = onHelp) {
                Icon(painterResource(R.drawable.ic_help), contentDescription = stringResource(R.string.help))
            }
            IconButton(onClick = onSettings) {
                Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings))
            }
        },
        scrollBehavior = scrollBehavior,
    )
}

@Composable
private fun AddScheduleButton(onClick: () -> Unit) {
    FloatingActionButton(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        containerColor = AddButton,
        contentColor = OnAddButton,
        modifier = Modifier.size(80.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_add),
            contentDescription = stringResource(R.string.schedules_add),
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun ScheduleItem(
    schedule: Schedule,
    isMissed: Boolean,
    now: LocalDateTime,
    access: Access,
    postponeMinutes: Int,
    format: Format,
    actions: ScreenActions,
    onEdit: () -> Unit,
    onChoose: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = ScheduleStatus.of(schedule, now, isMissed)
    val button = cardButton(status, access.ready)
    val badge = cardBadge(status, schedule, now, access, format)
    SwipeToDelete(onDelete = onDelete, modifier = modifier) {
        ScheduleCard(
            schedule = schedule,
            badge = badge,
            button = button,
            today = now.toLocalDate(),
            format = format,
            onClick = onEdit,
            onLongClick = actions::longPress,
            onAction = { action -> status?.let { actions.act(schedule, it, action, postponeMinutes, onChoose) } },
            onToggle = { enabled -> actions.setEnabled(schedule, enabled) },
        )
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
            Icon(
                painterResource(R.drawable.ic_airplanemode_active),
                contentDescription = null,
                modifier = Modifier.padding(20.dp).size(40.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.schedules_empty), style = MaterialTheme.typography.titleLarge)
    }
}

private val LIST_PADDING = 16.dp
private val ADD_LANE = 96.dp

internal fun Modifier.column(lane: Dp) = fillMaxWidth()
    .wrapContentWidth()
    .widthIn(max = ContentWidth)
    .padding(start = LIST_PADDING, end = LIST_PADDING + lane)

private fun minutesUntil(now: LocalDateTime, next: (ZonedDateTime) -> ZonedDateTime?): Int? {
    val minute = now.truncatedTo(ChronoUnit.MINUTES).atZone(ZoneId.systemDefault())
    return next(minute)?.let { Duration.between(minute, it).toMinutes().toInt() }
}

// Asks on opening when restored schedules exist. The returned request asks after a save.
@Composable
private fun rememberNotificationAsk(viewModel: AppViewModel): () -> Unit {
    val request = rememberNotificationRequest(fallback = false) {}
    SideEffect(Unit) { if (viewModel.asksNotifications()) request() }
    return request
}
