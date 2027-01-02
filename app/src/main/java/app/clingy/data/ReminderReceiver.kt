package app.clingy.data

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.clingy.MainActivity
import app.clingy.R
import app.clingy.agendaChangePushCopy
import app.clingy.companions.GestureActor
import app.clingy.companions.GestureKind
import app.clingy.companions.InteractionDestination
import app.clingy.gestureInteractionCopy
import app.clingy.notifications.AgendaNotice
import app.clingy.widget.EXTRA_OPEN_TAB
import app.clingy.widget.TAB_TODAY
import app.clingy.widget.TAB_US
import app.clingy.widget.WidgetUpdater
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val type = intent.getStringExtra(ReminderScheduler.EXTRA_REMINDER_TYPE)
        val key = intent.getStringExtra(ReminderScheduler.EXTRA_REMINDER_KEY).orEmpty()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (type == ReminderScheduler.TYPE_MIDNIGHT_ROLLOVER) {
                    val widgetSnap = WidgetSnapshotStore.readSnapshot(appContext)
                    if (widgetSnap.authorized) {
                        WidgetUpdater.updateIfChanged(appContext, snapshotOverride = widgetSnap)
                        ReminderScheduler.scheduleMidnightRollover(appContext, widgetSnap.zoneId)
                    }
                    return@launch
                }
                if (!hasNotificationPermission(appContext)) return@launch
                ReminderScheduler.ensureChannels(appContext)
                val snap = WidgetSnapshotStore.readReminderSnapshot(appContext)
                if (!snap.authorized) return@launch

                when (type) {
                    ReminderScheduler.TYPE_ACTIVITY -> {
                        if (!snap.prefs.remindersEnabled || key.isBlank()) return@launch
                        val alreadyFired = WidgetSnapshotStore.markAndCheckFiredReminder(appContext, key)
                        if (alreadyFired) return@launch
                        val meta = snap.metadataByKey[key] ?: return@launch
                        postActivityReminder(appContext, key, meta, snap.prefs.hideLockScreenDetails)
                    }
                    ReminderScheduler.TYPE_SUMMARY -> {
                        if (!snap.prefs.dailySummaryEnabled) return@launch
                        val widgetSnap = WidgetSnapshotStore.readSnapshot(appContext)
                        val today = Instant.now().atZone(snap.zoneId).toLocalDate()
                        if (WidgetSnapshotStore.markAndCheckDailySummaryFired(appContext, today)) return@launch
                        val openCount = widgetSnap.itemsOn(today).count { !it.completed }
                        postDailySummary(appContext, openCount, snap.prefs.hideLockScreenDetails)
                        // Schedule the next day's summary alarm.
                        ReminderScheduler.reconcileFromSnapshot(appContext)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun openTabPendingIntent(context: Context, tab: String, requestCode: Int): PendingIntent {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = "app.clingy.action.NOTIF_$tab"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_TAB, tab)
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openTodayPendingIntent(context: Context, requestCode: Int): PendingIntent =
        openTabPendingIntent(context, TAB_TODAY, requestCode)

    internal fun postAffection(
        context: Context,
        kind: GestureKind,
        eventId: String,
        hidden: Boolean,
        partnerName: String? = null,
        taskTitle: String? = null
    ) {
        ReminderScheduler.ensureChannels(context)
        val copy = gestureInteractionCopy(
            context = context,
            kind = kind,
            from = GestureActor.PARTNER,
            partnerName = partnerName,
            taskTitle = taskTitle,
            seed = eventId
        )
        val targetTab = when (copy.destination) {
            InteractionDestination.TODAY -> TAB_TODAY
            InteractionDestination.US -> TAB_US
        }
        val publicVersion = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.notif_private_body))
            .build()
        val title = if (hidden) context.getString(R.string.app_name) else "${copy.symbol} ${copy.message}"
        val body = context.getString(if (hidden) R.string.notif_private_body else R.string.notif_open_clingy_body)
        val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setVisibility(if (hidden) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setPublicVersion(publicVersion)
            .setContentIntent(openTabPendingIntent(context, targetTab, eventId.hashCode()))
            .setAutoCancel(true)
            .build()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            try {
                NotificationManagerCompat.from(context).notify(eventId.hashCode(), notification)
            } catch (_: SecurityException) {
                // Permission revoked mid-dispatch.
            }
        }
    }

    internal fun postChange(
        context: Context,
        notice: AgendaNotice,
        eventId: String,
        hidden: Boolean,
        partnerName: String? = null,
        taskTitle: String? = null
    ) {
        ReminderScheduler.ensureChannels(context)
        val pushCopy = agendaChangePushCopy(
            context = context,
            notice = notice,
            partnerName = partnerName,
            taskTitle = taskTitle,
            hidden = hidden
        )
        val publicVersion = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.notif_private_body))
            .build()
        val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(pushCopy.title)
            .setContentText(pushCopy.body)
            .setVisibility(if (hidden) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setPublicVersion(publicVersion)
            .setContentIntent(openTodayPendingIntent(context, eventId.hashCode()))
            .setAutoCancel(true)
            .build()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            try {
                NotificationManagerCompat.from(context).notify(eventId.hashCode(), notification)
            } catch (_: SecurityException) {
                // Permission revoked mid-dispatch.
            }
        }
    }

    internal fun postActivityReminder(
        context: Context,
        key: String,
        meta: ReminderDisplayMeta,
        hideOnLockScreen: Boolean
    ) {
        val genericTitle = context.getString(R.string.notif_private_title)
        val genericBody = context.getString(R.string.notif_private_body)
        val contentTitle = if (hideOnLockScreen) genericTitle else meta.title
        val contentText = if (hideOnLockScreen) {
            genericBody
        } else {
            meta.startTime?.let { context.getString(R.string.notif_starts_at, it) }
                ?: context.getString(R.string.today)
        }

        val publicVersion = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(genericTitle)
            .setContentText(genericBody)
            .build()

        val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_REMINDERS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(if (hideOnLockScreen) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setContentIntent(openTodayPendingIntent(context, key.hashCode()))
            .build()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            try {
                NotificationManagerCompat.from(context).notify(key.hashCode(), notification)
            } catch (_: SecurityException) {
                // Permission revoked mid-dispatch.
            }
        }
    }

    private fun postDailySummary(context: Context, openCount: Int, hideOnLockScreen: Boolean) {
        val title = context.getString(R.string.notif_summary_title)
        val text = if (openCount == 0) {
            context.getString(R.string.empty)
        } else {
            context.resources.getQuantityString(R.plurals.notif_summary_count, openCount, openCount)
        }
        val publicVersion = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_SUMMARY)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notif_private_body))
            .build()

        val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_SUMMARY)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(if (hideOnLockScreen) context.getString(R.string.notif_private_body) else text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(if (hideOnLockScreen) NotificationCompat.VISIBILITY_PRIVATE else NotificationCompat.VISIBILITY_PUBLIC)
            .setPublicVersion(publicVersion)
            .setAutoCancel(true)
            .setContentIntent(openTodayPendingIntent(context, 900_002))
            .build()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            try {
                NotificationManagerCompat.from(context).notify(900_002, notification)
            } catch (_: SecurityException) {
                // Permission revoked mid-dispatch.
            }
        }
    }
}
