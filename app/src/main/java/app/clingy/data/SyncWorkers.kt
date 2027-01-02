package app.clingy.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.clingy.widget.WidgetUpdater
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object SyncScheduler {
    private const val PERIODIC_RECONCILE_WORK = "clingy_widget_reconcile"
    private const val AGENDA_SYNC_WORK = "incoming_agenda_sync"
    private const val PUSH_FLUSH_WORK = "clingy_push_flush"

    fun schedulePeriodicReconciliation(context: Context) {
        val intervalMinutes = if (PushRelayClient.isConfigured()) 60L else 30L
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<WidgetReconcileWorker>(
            intervalMinutes,
            TimeUnit.MINUTES,
            15L,
            TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_RECONCILE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun enqueueIncomingSync(context: Context, eventId: String) {
        val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        if (eventId.startsWith("gesture:")) {
            val request = OneTimeWorkRequestBuilder<WidgetReconcileWorker>()
                .setInputData(androidx.work.workDataOf("eventId" to eventId))
                .setConstraints(constraints)
                .addTag("incoming_sync")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("incoming_$eventId", ExistingWorkPolicy.KEEP, request)
        } else {
            val request = OneTimeWorkRequestBuilder<WidgetReconcileWorker>()
                .setInputData(androidx.work.workDataOf("coalesced" to true))
                .setConstraints(constraints)
                .addTag("incoming_sync")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(AGENDA_SYNC_WORK, ExistingWorkPolicy.KEEP, request)
        }
    }

    fun enqueuePushFlush(context: Context) {
        if (!PushRelayClient.isConfigured()) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<PushNotifyWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            PUSH_FLUSH_WORK,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelAll(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.cancelAllWorkByTag("incoming_sync")
        wm.cancelUniqueWork(AGENDA_SYNC_WORK)
        wm.cancelUniqueWork(PERIODIC_RECONCILE_WORK)
        wm.cancelUniqueWork(PUSH_FLUSH_WORK)
    }
}

class WidgetReconcileWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val coalesced = inputData.getBoolean("coalesced", false)
        val eventId = inputData.getString("eventId")
        if (eventId != null || coalesced) {
            WidgetSnapshotStore.recordPushReceived(applicationContext, System.currentTimeMillis())
        }
        val passes = if (coalesced) 3 else 1
        var outcome = SyncOutcome.SUCCESS
        for (pass in 0 until passes) {
            outcome = RemoteSyncEngine.pullAndRefreshWidgetsOutcome(
                context = applicationContext,
                preferServer = true,
                eventId = if (coalesced) null else eventId
            )
            if (outcome != SyncOutcome.SUCCESS) break
            if (!coalesced || WidgetSnapshotStore.peekIncomingEventIds(applicationContext).isEmpty()) break
        }
        return when (outcome) {
            SyncOutcome.SUCCESS -> Result.success()
            SyncOutcome.TERMINAL_UNAUTHORIZED -> {
                SyncScheduler.cancelAll(applicationContext)
                Result.success()
            }
            SyncOutcome.RETRYABLE_FAILURE -> if (runAttemptCount < 4) Result.retry() else Result.failure()
        }
    }
}

class PushNotifyWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (WidgetSnapshotStore.readPendingPushes(applicationContext).isEmpty()) return Result.success()
        val cleared = RemoteSyncEngine.flushPendingPushEvents(applicationContext)
        return if (cleared) Result.success() else if (runAttemptCount < 5) Result.retry() else Result.failure()
    }
}

class SyncBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (
            action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
        ) {
            val pending = goAsync()
            val appContext = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val snapshot = WidgetSnapshotStore.readSnapshot(appContext)
                    if (!snapshot.authorized) {
                        SyncScheduler.cancelAll(appContext)
                        ReminderScheduler.cancelAll(appContext)
                        WidgetUpdater.updateAll(appContext, force = true)
                        return@launch
                    }
                    SyncScheduler.schedulePeriodicReconciliation(appContext)
                    if (WidgetSnapshotStore.readPendingPushes(appContext).isNotEmpty()) {
                        SyncScheduler.enqueuePushFlush(appContext)
                    }
                    ReminderScheduler.reconcileFromSnapshot(appContext, restoreAlarms = true)
                    WidgetUpdater.updateAll(appContext, force = true)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
