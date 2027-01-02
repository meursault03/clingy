package app.clingy.data

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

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
        if (!eventId.startsWith("gesture:") && eventId.isNotBlank()) {
            // Persist before returning so the eventId survives process freeze/kill after FCM callback ends.
            runBlocking(Dispatchers.IO) {
                WidgetSnapshotStore.enqueueIncomingEventId(applicationContext, eventId)
            }
        }
        SyncScheduler.enqueueIncomingSync(applicationContext, eventId)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
