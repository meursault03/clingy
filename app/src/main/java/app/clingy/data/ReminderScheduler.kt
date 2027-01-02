package app.clingy.data

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import app.clingy.R
import app.clingy.notifications.NotificationPreferences
import app.clingy.notifications.ScheduledReminder
import app.clingy.notifications.diffScheduledKeys
import app.clingy.notifications.nextDailySummaryTrigger
import app.clingy.notifications.nextMidnightRolloverTrigger
import app.clingy.notifications.planUpcomingReminders
import app.clingy.schedule.Agenda
import java.time.Clock
import java.time.ZoneId
import java.util.UUID

object ReminderScheduler {
    const val CHANNEL_REMINDERS = "clingy_reminders"
    const val CHANNEL_SUMMARY = "clingy_summary"

    const val EXTRA_REMINDER_KEY = "reminder_key"
    const val EXTRA_REMINDER_TYPE = "reminder_type"
    const val TYPE_ACTIVITY = "activity"
    const val TYPE_SUMMARY = "summary"
    const val TYPE_MIDNIGHT_ROLLOVER = "midnight_rollover"

    private const val SUMMARY_REQUEST_CODE = 900_001
    private const val MIDNIGHT_REQUEST_CODE = 900_003

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val reminderChannel = NotificationChannel(
            CHANNEL_REMINDERS,
            context.getString(R.string.notif_channel_reminders),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notif_channel_reminders_desc)
        }
        val summaryChannel = NotificationChannel(
            CHANNEL_SUMMARY,
            context.getString(R.string.notif_channel_summary),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notif_channel_summary_desc)
        }
        nm.createNotificationChannel(reminderChannel)
        nm.createNotificationChannel(summaryChannel)
    }

    suspend fun reconcile(
        context: Context,
        agenda: Agenda,
        zoneId: ZoneId,
        prefs: NotificationPreferences,
        activityReminders: Map<UUID, Int>,
        clock: Clock = Clock.systemDefaultZone(),
        restoreAlarms: Boolean = false
    ) {
        val appContext = context.applicationContext
        ensureChannels(appContext)
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

        val snap = WidgetSnapshotStore.readReminderSnapshot(appContext)
        val now = clock.instant()
        val desired = planUpcomingReminders(
            agenda = agenda,
            zoneId = zoneId,
            prefs = prefs,
            activityReminders = activityReminders,
            now = now
        )
        val (toCancel, toSchedule) = diffScheduledKeys(snap.scheduledKeys, desired, restoreAlarms)

        for (key in toCancel) {
            alarmManager.cancel(activityPendingIntent(appContext, key))
        }

        // Uses inexact setAndAllowWhileIdle (zero SCHEDULE_EXACT_ALARM permission).
        // Under Android Doze, delivery may drift ~1-15 min.
        for (reminder in toSchedule) {
            if (reminder.key in snap.firedKeys) continue
            val pi = activityPendingIntent(appContext, reminder.key)
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                reminder.triggerAt.toEpochMilli(),
                pi
            )
        }

        val lastSummaryDate = WidgetSnapshotStore.readLastSummaryDate(appContext)
        val summaryTrigger = nextDailySummaryTrigger(prefs, zoneId, now, lastSummaryDate)
        val summaryPi = summaryPendingIntent(appContext)
        if (summaryTrigger != null) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                summaryTrigger.toEpochMilli(),
                summaryPi
            )
        } else {
            alarmManager.cancel(summaryPi)
        }

        scheduleMidnightRollover(appContext, zoneId, clock)

        val metaByKey = desired.associate { it.key to it.toMeta() }
        WidgetSnapshotStore.writeScheduledReminders(
            appContext,
            desired.map { it.key }.toSet(),
            metaByKey
        )
    }

    fun scheduleMidnightRollover(
        context: Context,
        zoneId: ZoneId,
        clock: Clock = Clock.systemDefaultZone()
    ) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val triggerAt = nextMidnightRolloverTrigger(zoneId, clock.instant())
        alarmManager.setAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            triggerAt.toEpochMilli(),
            midnightPendingIntent(appContext)
        )
    }

    suspend fun reconcileFromSnapshot(
        context: Context, clock: Clock = Clock.systemDefaultZone(),
        restoreAlarms: Boolean = false
    ) {
        val appContext = context.applicationContext
        val snap = WidgetSnapshotStore.readReminderSnapshot(appContext)
        if (!snap.authorized) {
            cancelAll(appContext)
            return
        }
        val agenda = WidgetSnapshotStore.readCachedAgenda(appContext)
        reconcile(
            context = appContext,
            agenda = agenda,
            zoneId = snap.zoneId,
            prefs = snap.prefs,
            activityReminders = snap.activityReminders,
            clock = clock,
            restoreAlarms = restoreAlarms
        )
    }

    suspend fun cancelAll(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val snap = WidgetSnapshotStore.readReminderSnapshot(appContext)
        for (key in snap.scheduledKeys) {
            alarmManager.cancel(activityPendingIntent(appContext, key))
        }
        alarmManager.cancel(summaryPendingIntent(appContext))
        alarmManager.cancel(midnightPendingIntent(appContext))
        WidgetSnapshotStore.writeScheduledReminders(appContext, emptySet(), emptyMap())
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancelAll()
    }

    private fun activityPendingIntent(context: Context, key: String): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "app.clingy.ACTION_REMINDER"
            data = Uri.fromParts("clingy", "reminder", key)
            putExtra(EXTRA_REMINDER_KEY, key)
            putExtra(EXTRA_REMINDER_TYPE, TYPE_ACTIVITY)
        }
        return PendingIntent.getBroadcast(
            context,
            key.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun midnightPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "app.clingy.ACTION_MIDNIGHT_ROLLOVER"
            putExtra(EXTRA_REMINDER_TYPE, TYPE_MIDNIGHT_ROLLOVER)
        }
        return PendingIntent.getBroadcast(
            context,
            MIDNIGHT_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun summaryPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            action = "app.clingy.ACTION_DAILY_SUMMARY"
            putExtra(EXTRA_REMINDER_TYPE, TYPE_SUMMARY)
        }
        return PendingIntent.getBroadcast(
            context,
            SUMMARY_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ScheduledReminder.toMeta(): ReminderDisplayMeta = ReminderDisplayMeta(
        entryId = entryId.toString(),
        occurrenceDate = occurrenceDate.toString(),
        title = title,
        startTime = startTime?.toString(),
        participant = participant.name
    )
}
