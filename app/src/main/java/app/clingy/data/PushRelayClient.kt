package app.clingy.data

import app.clingy.BuildConfig
import java.io.OutputStreamWriter
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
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
    internal fun normalizeHttpsBaseUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty() || !trimmed.startsWith("https://") || trimmed.any { it.isWhitespace() }) {
            return null
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.host.isNullOrBlank()) return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        return trimmed
    }

    fun isConfigured(): Boolean = normalizeHttpsBaseUrl(BuildConfig.SYNC_WORKER_URL) != null

    suspend fun sendSyncSignal(
        idToken: String,
        event: PendingPushEvent
    ): RelayResult = withContext(Dispatchers.IO) {
        val baseUrl = normalizeHttpsBaseUrl(BuildConfig.SYNC_WORKER_URL)
            ?: return@withContext RelayResult.NOT_CONFIGURED
        if (idToken.isBlank()) return@withContext RelayResult.RETRY

        var connection: HttpsURLConnection? = null
        try {
            val url = URL("$baseUrl/notify")
            connection = (url.openConnection() as HttpsURLConnection).apply {
                requestMethod = "POST"
                instanceFollowRedirects = false
                useCaches = false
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
