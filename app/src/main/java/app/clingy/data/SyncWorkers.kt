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
    private const val PUSH_FLUSH_WORK = "clingy_push_flush"

    fun schedulePeriodicReconciliation(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<WidgetReconcileWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_RECONCILE_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueIncomingSync(context: Context, eventId: String) {
        val request = OneTimeWorkRequestBuilder<WidgetReconcileWorker>()
            .setInputData(androidx.work.workDataOf("eventId" to eventId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .addTag("incoming_sync")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("incoming_$eventId", ExistingWorkPolicy.KEEP, request)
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
        wm.cancelUniqueWork(PERIODIC_RECONCILE_WORK)
        wm.cancelUniqueWork(PUSH_FLUSH_WORK)
    }
}

class WidgetReconcileWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val eventId = inputData.getString("eventId")
        if (eventId != null) WidgetSnapshotStore.recordPushReceived(applicationContext, System.currentTimeMillis())
        val ok = RemoteSyncEngine.pullAndRefreshWidgets(applicationContext, preferServer = true, eventId = eventId)
        return if (ok) Result.success() else Result.retry()
    }
}

class PushNotifyWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val cleared = RemoteSyncEngine.flushPendingPushEvents(applicationContext)
        return if (cleared) Result.success() else Result.retry()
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
            SyncScheduler.schedulePeriodicReconciliation(context)
            SyncScheduler.enqueuePushFlush(context)
            val pending = goAsync()
            val appContext = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    ReminderScheduler.reconcileFromSnapshot(appContext, restoreAlarms = true)
                    WidgetUpdater.updateAll(appContext)
                } finally {
                    pending.finish()
                }
            }
        }
    }
}
