package io.github.probecat.airplanescheduler.system

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.core.ConnectivityPlan.Changes
import io.github.probecat.airplanescheduler.core.Ending
import io.github.probecat.airplanescheduler.core.Notice
import io.github.probecat.airplanescheduler.core.Notice.Phase
import io.github.probecat.airplanescheduler.core.ScheduleResolver
import io.github.probecat.airplanescheduler.core.ScheduleStatus
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.text.scheduleFormatter
import io.github.probecat.airplanescheduler.ui.MainActivity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

// One notification per schedule, replaced as its window comes up, runs and ends. Notices before and during a window
// follow the schedules, and every change computes them again. A report of how a window ended is posted once. It
// stays until the user dismisses it, or until the next notice of the schedule. A report of what an end left switched
// has its own notification, which goes away when nothing is left switched.
object Notifier {
    const val SKIP = "io.github.probecat.airplanescheduler.SKIP"
    const val END = "io.github.probecat.airplanescheduler.END"
    const val POSTPONE = "io.github.probecat.airplanescheduler.POSTPONE"
    const val UNDO = "io.github.probecat.airplanescheduler.UNDO"
    const val TURN_ON = "io.github.probecat.airplanescheduler.TURN_ON"
    const val RETRY = "io.github.probecat.airplanescheduler.RETRY"
    const val DISMISSED = "io.github.probecat.airplanescheduler.DISMISSED"

    const val ID = "id"
    const val DATE = "date"
    const val PHASE = "phase"
    const val MINUTES = "minutes"
    const val CHANGES = "changes"
    const val TITLE = "title"
    const val KEY = "key"
    private const val PLAIN = "plain"

    private const val SCHEDULES = "schedules_v2"
    private const val PROBLEMS = "problems"
    private const val TAG = "schedule"
    private const val PROBLEM_TAG = "problem"
    private const val KIND = "kind"
    private const val CHANNEL = "channel"
    private const val CLEAN_END_SHOWS_MINUTES = 60L
    private const val LATEST_MILLIS = 5_000L

    private enum class Kind { NOTICE, REPORT, PROBLEM }

    private data class PostKey(val tag: String, val id: Long)

    private data class PostedMeta(
        val key: String? = null,
        val phase: Phase? = null,
        val kind: Kind? = null,
        val channel: String? = null,
        val changes: Changes = Changes.NONE,
        val title: String = "",
        val plain: String? = null,
    ) {
        fun toBundle(): Bundle = Bundle().apply {
            putString(KEY, key)
            putString(PHASE, phase?.name)
            putString(KIND, kind?.name)
            putString(CHANNEL, channel)
            putInt(CHANGES, changes.bits)
            putString(TITLE, title)
            plain?.let { putString(PLAIN, it) }
        }

        companion object {
            fun of(spec: NotificationSpec): PostedMeta = when (spec) {
                is NotificationSpec.Notice -> PostedMeta(
                    key = spec.dismissalKey(),
                    phase = spec.phase,
                    kind = Kind.NOTICE,
                    channel = spec.channel,
                    title = spec.subject,
                )
                is NotificationSpec.Report -> PostedMeta(
                    kind = Kind.REPORT,
                    channel = spec.channel,
                    title = spec.subject,
                )
                is NotificationSpec.Problem -> PostedMeta(
                    kind = Kind.PROBLEM,
                    channel = spec.channel,
                    changes = spec.changes,
                    title = spec.subject,
                    plain = spec.plain,
                )
            }

            fun fromBundle(extras: Bundle): PostedMeta = PostedMeta(
                key = extras.getString(KEY),
                phase = extras.getString(PHASE)?.let { name -> Phase.entries.find { it.name == name } },
                kind = extras.getString(KIND)?.let { name -> Kind.entries.find { it.name == name } },
                channel = extras.getString(CHANNEL),
                changes = Changes.of(extras.getInt(CHANGES)),
                title = extras.getString(TITLE).orEmpty(),
                plain = extras.getString(PLAIN),
            )
        }
    }

    // Android applies posts and cancels a moment later, so its list can still show a notice that a report
    // just replaced. For a few seconds, what this process last did with a notification wins over the list.
    // A cancel leaves a null meta.
    private class Latest(val meta: PostedMeta?, val at: Long = SystemClock.elapsedRealtime())

    private val latest = ConcurrentHashMap<PostKey, Latest>()

    @VisibleForTesting
    internal fun forgetPosts() {
        latest.clear()
    }

    // Who a report is about. The schedule can be deleted before the user taps Retry.
    data class Report(val id: Long, val title: String)

    @VisibleForTesting
    internal data class Action(val action: String, val label: String)

    @VisibleForTesting
    internal sealed interface NotificationSpec {
        val channel: String
        val subject: String
        val text: String

        fun title(context: Context): String

        data class Notice(
            override val channel: String,
            override val subject: String,
            override val text: String,
            val date: LocalDate,
            val actions: List<Action>,
            val phase: Phase,
            val minutes: Int = 0,
        ) : NotificationSpec {
            override fun title(context: Context): String = subject

            // Format is frozen for compatibility with v4.1/v4.2 dismissals and delete intents.
            fun dismissalKey(): String {
                val formattedActions = actions.joinToString(prefix = "[", postfix = "]") {
                    "Action(action=${it.action}, label=${it.label})"
                }
                return "Content(kind=NOTICE, channel=$channel, subject=$subject, text=$text, " +
                    "date=$date, actions=$formattedActions, until=null, minutes=$minutes, " +
                    "changes=Changes(airplane=false, wifi=false), plain=null)"
            }
        }

        data class Report(override val subject: String, override val text: String, val until: LocalDateTime? = null) :
            NotificationSpec {
            override val channel: String get() = SCHEDULES

            override fun title(context: Context): String = context.getString(R.string.notification_ended, subject)
        }

        data class Problem(
            override val subject: String,
            override val text: String,
            val retryLabel: String,
            val changes: Changes,
            // The text without the catch-up promise, which the app drops once it owes nothing.
            val plain: String? = null,
        ) : NotificationSpec {
            override val channel: String get() = PROBLEMS

            override fun title(context: Context): String = context.getString(R.string.notification_ended, subject)
        }
    }

    fun createChannels(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        manager.deleteNotificationChannel("shizuku_reminder")
        val blocked = manager.getNotificationChannelCompat("schedules")?.importance ==
            NotificationManagerCompat.IMPORTANCE_NONE
        manager.deleteNotificationChannel("schedules")
        manager.createNotificationChannelsCompat(
            listOf(
                NotificationChannelCompat.Builder(
                    SCHEDULES,
                    if (blocked) {
                        NotificationManagerCompat.IMPORTANCE_NONE
                    } else {
                        NotificationManagerCompat.IMPORTANCE_DEFAULT
                    },
                )
                    .setName(context.getString(R.string.channel_schedules))
                    .setSound(null, null)
                    .setVibrationEnabled(false)
                    .build(),
                NotificationChannelCompat.Builder(PROBLEMS, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(context.getString(R.string.channel_problems))
                    .build(),
            ),
        )
    }

    fun refresh(context: Context, now: LocalDateTime = LocalDateTime.now()) {
        val app = App.from(context)
        if (!canPost(app)) return
        val manager = NotificationManagerCompat.from(app)
        val wanted = wanted(app, now)
        val active = manager.activeNotifications
        val posted = posted(active, TAG)
        val dismissed = keepDismissed(app, wanted)
        for ((id, notice) in wanted) {
            val key = notice.dismissalKey()
            val previous = posted[id]
            val wasDismissed = dismissed.getString(id.toString(), null) == key
            val alreadyPosted = previous?.key == key && previous.phase == notice.phase
            if (wasDismissed || alreadyPosted) continue
            // A notice that turns into a problem alerts the user. Other updates are silent.
            val alert = notice.channel == PROBLEMS && previous?.channel != PROBLEMS
            post(app, id, notice, now, alert)
        }
        for ((id, meta) in posted) {
            if (id !in wanted && meta.kind == Kind.NOTICE) cancel(app, TAG, id)
        }
        cancelSettled(app, active)
        dropCatchUp(app, active, now)
    }

    private fun posted(active: List<StatusBarNotification>, tag: String): Map<Long, PostedMeta> {
        val now = SystemClock.elapsedRealtime()
        val result = active
            .filter { it.tag == tag }
            .associate { it.id.toLong() to PostedMeta.fromBundle(it.notification.extras) }
            .toMutableMap()
        for ((key, entry) in latest) {
            if (key.tag != tag || now - entry.at >= LATEST_MILLIS) continue
            val meta = entry.meta
            if (meta == null) result.remove(key.id) else result[key.id] = meta
        }
        return result
    }

    // A problem stops promising a catch-up once the app owes nothing, for example after switching to Conservative or a
    // new window replaced what the app owed.
    private fun dropCatchUp(app: App, active: List<StatusBarNotification>, now: LocalDateTime) {
        if (app.transitions.owesSwitch) return
        for ((id, meta) in posted(active, PROBLEM_TAG)) {
            val plain = meta.plain ?: continue
            post(app, id, problem(app, meta.title, plain, meta.changes), now)
        }
    }

    // A dismissal holds only while the notice it took down is still what the schedule would show.
    private fun keepDismissed(app: App, wanted: Map<Long, NotificationSpec.Notice>): SharedPreferences {
        val dismissed = dismissed(app)
        dismissed.edit {
            for (id in dismissed.all.keys) {
                if (dismissed.getString(id, null) != wanted[id.toLong()]?.dismissalKey()) remove(id)
            }
        }
        return dismissed
    }

    // Takes down a report of what an end left switched once the user switched it back.
    private fun cancelSettled(app: App, active: List<StatusBarNotification>) {
        val airplane = RadioState.airplaneOn(app)
        val wifi = RadioState.wifiOn(app)
        for ((id, meta) in posted(active, PROBLEM_TAG)) {
            val left = meta.changes
            val airplaneSettled = !left.airplane || !airplane
            val wifiSettled = !left.wifi || wifi
            if (airplaneSettled && wifiSettled) cancel(app, PROBLEM_TAG, id)
        }
    }

    private fun wanted(app: App, now: LocalDateTime): Map<Long, NotificationSpec.Notice> {
        val schedules = app.schedules.all
        val actions = app.transitions.actions(now)
        val notices = Notices(app, now)
        val shown = listOf(SCHEDULES, PROBLEMS).filter { shows(app, it) }
        return schedules.mapNotNull { schedule ->
            val status = actions.status(schedule) ?: return@mapNotNull null
            val phase = Phase.of(status) ?: return@mapNotNull null
            Notice.of(status, now, notices.lead)
                ?.let { notices.spec(schedule, it, phase, status) }
                ?.takeIf { it.channel in shown }
                ?.let { schedule.id to it }
        }.toMap()
    }

    fun dismissed(context: Context, id: Long, key: String) {
        dismissed(context).edit { putString(id.toString(), key) }
    }

    fun report(context: Context, schedule: Schedule) = Report(schedule.id, scheduleFormatter(context).title(schedule))

    fun ended(context: Context, schedule: Schedule, ending: Ending) = ended(context, report(context, schedule), ending)

    fun ended(context: Context, report: Report, ending: Ending) {
        val app = App.from(context)
        if (!canPost(app)) return
        val spec = if (ending.failed.isEmpty) endReport(app, report, ending) else endProblem(app, report, ending)
        if (spec !is NotificationSpec.Problem) cancel(app, PROBLEM_TAG, report.id)
        if (shows(app, spec.channel)) post(app, report.id, spec, LocalDateTime.now())
    }

    private fun endProblem(app: App, report: Report, ending: Ending): NotificationSpec.Problem {
        val failed = ending.failed
        val text = accessProblem(app)?.takeIf { ending.nothingSwitched }
            ?.let { app.getString(R.string.notification_no_action_because, it) }
            ?: app.getString(
                when {
                    failed.airplane && failed.wifi -> R.string.notification_failed_both
                    failed.airplane -> R.string.notification_failed_airplane
                    else -> R.string.notification_failed_wifi
                },
            )
        return problem(app, report.title, text, failed)
    }

    private fun problem(app: App, subject: String, text: String, failed: Changes): NotificationSpec.Problem {
        val shown = catchesUp(app, text)
        return NotificationSpec.Problem(
            subject = subject,
            text = shown,
            retryLabel = app.getString(R.string.notification_retry),
            changes = failed,
            plain = text.takeIf { shown != text },
        )
    }

    private fun endReport(app: App, report: Report, ending: Ending): NotificationSpec.Report {
        val airplane = airplaneAtEnd(ending)
        val wifi = wifiAtEnd(ending)
        val text = if (airplane == R.string.notification_airplane_was_on &&
            wifi == R.string.notification_wifi_was_off
        ) {
            app.getString(R.string.notification_both_were_set)
        } else {
            scheduleFormatter(app).sentences(app.getString(airplane), wifi?.let(app::getString))
        }
        val until = if (ending.clean) LocalDateTime.now().plusMinutes(CLEAN_END_SHOWS_MINUTES) else null
        return NotificationSpec.Report(report.title, text, until)
    }

    @StringRes
    private fun airplaneAtEnd(ending: Ending): Int = when {
        ending.missedStart -> R.string.notification_missed_start
        ending.airplaneWasOn -> R.string.notification_airplane_was_on
        ending.airplaneTurnedOff -> R.string.notification_airplane_turned_off
        ending.airplaneStaysOn -> R.string.notification_airplane_stays_on
        else -> R.string.notification_airplane_off
    }

    @StringRes
    private fun wifiAtEnd(ending: Ending): Int? = when {
        ending.wifiWasOff -> R.string.notification_wifi_was_off
        ending.wifiBackOn -> R.string.notification_wifi_back_on
        else -> null
    }

    // The app was not running when a window ended, so what it switched stays switched.
    fun missedEnd(context: Context, schedule: Schedule?, left: Changes) {
        val app = App.from(context)
        if (!canPost(app) || !shows(app, PROBLEMS)) return
        val retry = if (left.airplane) R.string.notification_turn_off else R.string.notification_turn_on_wifi
        val subject = schedule?.let { scheduleFormatter(app).title(it) }
            ?: app.getString(R.string.notification_unknown_schedule)
        val spec = NotificationSpec.Problem(
            subject = subject,
            text = app.getString(R.string.notification_missed_end),
            retryLabel = app.getString(retry),
            changes = left,
        )
        post(app, schedule?.id ?: 0, spec, LocalDateTime.now())
    }

    // What schedules' notices show at [now]. [problem] says why the app cannot switch, if it cannot.
    private class Notices(private val app: App, private val now: LocalDateTime) {
        private val format = scheduleFormatter(app)
        private val problem = accessProblem(app)
        private val minutes = app.settings.current.postponeMinutes

        // A warning comes early enough to fix the problem.
        val lead = if (problem != null) ScheduleResolver.AHEAD_MINUTES else app.settings.current.alertMinutes.toLong()

        fun spec(schedule: Schedule, notice: Notice, phase: Phase, status: ScheduleStatus): NotificationSpec.Notice {
            val title = format.title(schedule)
            val postpone = status.postponedTo(schedule, now, minutes) != null
            return when (notice) {
                is Notice.Upcoming -> upcoming(title, notice, phase, postpone)
                is Notice.Paused -> NotificationSpec.Notice(
                    SCHEDULES,
                    title,
                    app.getString(R.string.notification_resumes_at, format.time(notice.until)),
                    notice.date,
                    listOf(
                        Action(UNDO, app.getString(R.string.action_resume_now)),
                        Action(END, app.getString(R.string.action_end)),
                    ),
                    phase,
                )
                is Notice.Active ->
                    if (notice.missed) missed(title, notice, phase) else active(title, notice, phase, postpone)
            }
        }

        private fun upcoming(
            title: String,
            notice: Notice.Upcoming,
            phase: Phase,
            postponable: Boolean,
        ): NotificationSpec.Notice {
            val time = format.time(notice.start)
            val text = problem?.let { app.getString(R.string.notification_could_miss, time, it) }
                ?: app.getString(R.string.notification_starts_at, time)
            return NotificationSpec.Notice(
                if (problem != null) PROBLEMS else SCHEDULES,
                title,
                text,
                notice.date,
                listOfNotNull(
                    Action(POSTPONE, app.getString(R.string.action_postpone, format.duration(minutes)))
                        .takeIf { postponable },
                    Action(SKIP, app.getString(R.string.action_skip)),
                ),
                phase,
                minutes = minutes,
            )
        }

        private fun missed(title: String, notice: Notice.Active, phase: Phase) = NotificationSpec.Notice(
            PROBLEMS,
            title,
            problem?.let { catchesUp(app, app.getString(R.string.notification_missed_start_because, it)) }
                ?: app.getString(R.string.notification_missed_start_no_action),
            notice.date,
            listOfNotNull(
                Action(TURN_ON, app.getString(R.string.action_turn_on)).takeIf { problem == null },
                Action(SKIP, app.getString(R.string.action_skip)),
            ),
            phase,
        )

        private fun active(title: String, notice: Notice.Active, phase: Phase, postpone: Boolean) =
            NotificationSpec.Notice(
                SCHEDULES,
                title,
                app.getString(R.string.notification_ends_at, format.time(notice.end)),
                notice.date,
                listOfNotNull(
                    Action(POSTPONE, app.getString(R.string.action_pause, format.duration(minutes)))
                        .takeIf { postpone },
                    Action(END, app.getString(R.string.action_end)),
                ),
                phase,
                minutes = minutes,
            )
    }

    // With Strict behavior, the app switches what it owes once it can.
    private fun catchesUp(app: App, text: String): String = scheduleFormatter(app).sentences(
        text,
        app.getString(R.string.notification_catches_up).takeIf { app.transitions.owesSwitch },
    )

    // Android drops posts to a blocked channel. The notice that a post replaces then stays up.
    private fun shows(context: Context, channel: String): Boolean =
        NotificationManagerCompat.from(context).getNotificationChannelCompat(channel)?.importance !=
            NotificationManagerCompat.IMPORTANCE_NONE

    private fun accessProblem(app: App): String? {
        val access = app.switcher.access()
        return when (access.state) {
            AccessState.READY -> null
            AccessState.NOT_INSTALLED -> app.getString(R.string.reason_shizuku_missing)
            AccessState.OFFLINE -> app.getString(R.string.reason_shizuku_offline)
            AccessState.PERMISSION_NEEDED -> app.getString(
                when (access.kind) {
                    Access.Kind.SHIZUKU -> R.string.reason_shizuku_permission
                    Access.Kind.SUI -> R.string.reason_sui_permission
                    Access.Kind.ROOT -> R.string.reason_root_permission
                },
            )
        }
    }

    private fun canPost(context: Context) =
        notificationsAllowed(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()

    @SuppressLint("MissingPermission") // Callers check canPost.
    private fun post(
        app: App,
        id: Long,
        spec: NotificationSpec,
        now: LocalDateTime,
        alert: Boolean = false,
    ) {
        val tag = if (spec is NotificationSpec.Problem) PROBLEM_TAG else TAG
        val meta = PostedMeta.of(spec)
        // Clears Settings or Help above the schedules list, so the schedule's sheet opens there.
        val open = Intent(app, MainActivity::class.java)
            .setData("$tag:$id".toUri())
            .putExtra(MainActivity.SCHEDULE, id)
            .setFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        val builder = NotificationCompat.Builder(app, spec.channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(spec.title(app))
            .setContentText(spec.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(spec.text))
            .setContentIntent(
                PendingIntent.getActivity(
                    app,
                    0,
                    open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setOnlyAlertOnce(!alert)
            .setShowWhen(false)
            .setCategory(
                if (spec.channel == PROBLEMS) {
                    NotificationCompat.CATEGORY_ERROR
                } else {
                    NotificationCompat.CATEGORY_STATUS
                },
            )
            .addExtras(meta.toBundle())
        attach(builder, app, id, spec, now)
        NotificationManagerCompat.from(app).notify(tag, id.toInt(), builder.build())
        latest[PostKey(tag, id)] = Latest(meta)
    }

    private fun attach(
        builder: NotificationCompat.Builder,
        app: App,
        id: Long,
        spec: NotificationSpec,
        now: LocalDateTime,
    ) {
        when (spec) {
            is NotificationSpec.Notice -> {
                builder.setDeleteIntent(
                    broadcast(app, DISMISSED, "$TAG:$id") {
                        putExtra(ID, id)
                        putExtra(KEY, spec.dismissalKey())
                    },
                )
                for (action in spec.actions) {
                    // Updating a notice must not turn an old button into one for a different window or phase.
                    val data = "$TAG:$id/${spec.date}/${spec.phase}/${spec.minutes}"
                    builder.addAction(
                        0,
                        action.label,
                        broadcast(app, action.action, data) {
                            putExtra(ID, id)
                            putExtra(DATE, spec.date.toString())
                            putExtra(PHASE, spec.phase.name)
                            putExtra(MINUTES, spec.minutes)
                        },
                    )
                }
            }
            is NotificationSpec.Report -> {
                spec.until?.let { builder.setTimeoutAfter(maxOf(millis(it) - millis(now), 1)) }
            }
            is NotificationSpec.Problem -> {
                builder.addAction(
                    0,
                    spec.retryLabel,
                    broadcast(app, RETRY, "$PROBLEM_TAG:$id") {
                        putExtra(ID, id)
                        putExtra(CHANGES, spec.changes.bits)
                        putExtra(TITLE, spec.subject)
                    },
                )
            }
        }
    }

    private fun cancel(app: App, tag: String, id: Long) {
        NotificationManagerCompat.from(app).cancel(tag, id.toInt())
        latest[PostKey(tag, id)] = Latest(null)
    }

    private fun broadcast(app: App, action: String, data: String, extras: Intent.() -> Unit): PendingIntent =
        PendingIntent.getBroadcast(
            app,
            0,
            Intent(app, NotificationReceiver::class.java)
                .setAction(action)
                .setData(data.toUri())
                .apply(extras),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun millis(time: LocalDateTime): Long = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun dismissed(context: Context) = context.getSharedPreferences("notifications", Context.MODE_PRIVATE)
}
