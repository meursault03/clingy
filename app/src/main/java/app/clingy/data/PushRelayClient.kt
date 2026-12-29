package app.clingy.data

import app.clingy.BuildConfig
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class RelayResult {
    SENT,
    NOT_CONFIGURED,
    DROP,
    RETRY
}

object PushRelayClient {
    fun isConfigured(): Boolean = BuildConfig.SYNC_WORKER_URL.isNotBlank()

    suspend fun sendSyncSignal(
        idToken: String,
        event: PendingPushEvent
    ): RelayResult = withContext(Dispatchers.IO) {
        val baseUrl = BuildConfig.SYNC_WORKER_URL.trim().trimEnd('/')
        if (baseUrl.isEmpty()) return@withContext RelayResult.NOT_CONFIGURED
        if (idToken.isBlank()) return@withContext RelayResult.RETRY

        var connection: HttpURLConnection? = null
        try {
            val url = URL("$baseUrl/notify")
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer $idToken")
            }
            val payload = JSONObject()
                .put("eventId", event.eventId)
                .put("kind", event.kind)
                .toString()
            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload)
            }
            val code = connection.responseCode
            when {
                code in 200..299 -> RelayResult.SENT
                code == 429 || code >= 500 -> RelayResult.RETRY
                else -> RelayResult.DROP
            }
        } catch (_: Exception) {
            RelayResult.RETRY
        } finally {
            connection?.disconnect()
        }
    }
}
