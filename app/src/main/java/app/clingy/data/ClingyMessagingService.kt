package app.clingy.data

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ClingyMessagingService : FirebaseMessagingService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        serviceScope.launch {
            RemoteSyncEngine.registerFcmToken(applicationContext, token)
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] != "sync") return
        val eventId = message.data["eventId"].orEmpty()
        serviceScope.launch {
            WidgetSnapshotStore.recordPushReceived(applicationContext, System.currentTimeMillis())
            // Duplicate or out-of-order signals only trigger idempotent reconciliation per ADR 03.
            WidgetSnapshotStore.markAndCheckDuplicateEvent(applicationContext, eventId)
            RemoteSyncEngine.pullAndRefreshWidgets(applicationContext, preferServer = true)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
