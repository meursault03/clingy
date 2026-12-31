package app.clingy.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.clingy.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class AppUpdate(val version: String, val code: Int, val size: Long, val sha256: String) {
    init {
        require(version.matches(Regex("""[0-9]{1,3}\.[0-9]{1,2}\.[0-9]{1,2}""")))
        val (major, minor, patch) = version.split('.').map(String::toInt)
        require(code == major * 1_000_000 + minor * 10_000 + patch * 100)
        require(size in 1..150L * 1024 * 1024 && sha256.matches(Regex("[a-f0-9]{64}")))
    }

    suspend fun copyVerified(input: InputStream, output: OutputStream) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            check(total <= size)
            digest.update(buffer, 0, count)
            output.write(buffer, 0, count)
        }
        check(total == size && digest.digest().joinToString("") { "%02x".format(it) } == sha256)
    }
}

internal object AppUpdates {
    private val base = BuildConfig.SYNC_WORKER_URL.trim().trimEnd('/')
    val configured = base.startsWith("https://") && !BuildConfig.DEBUG

    private suspend fun <T> request(context: Context, path: String, read: suspend (HttpsURLConnection) -> T): T =
        withContext(Dispatchers.IO) {
            check(configured)
            val app = checkNotNull(RemoteSyncEngine.getOrInitApp(context))
            val user = checkNotNull(FirebaseAuth.getInstance(app).currentUser)
            val token = checkNotNull(user.getIdToken(false).await().token)
            val connection = URL("$base/updates$path").openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.setRequestProperty("Authorization", "Bearer $token")
                read(connection)
            } finally {
                connection.disconnect()
            }
        }

    suspend fun checkLatest(context: Context): AppUpdate? = request(context, "") { connection ->
        if (connection.responseCode == 204) return@request null
        check(connection.responseCode == 200)
        val data = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        AppUpdate(data.getString("version"), data.getInt("code"), data.getLong("size"), data.getString("sha256"))
            .takeIf { it.code > BuildConfig.VERSION_CODE }
    }

    suspend fun download(context: Context, update: AppUpdate): File =
        request(context, "/apk?sha256=${update.sha256}") { connection ->
            check(connection.responseCode == 200 && update.code > BuildConfig.VERSION_CODE)
            val directory = File(context.cacheDir, "updates").apply { mkdirs() }
            val temp = File.createTempFile("download-", ".apk", directory)
            try {
                connection.inputStream.use { input ->
                    temp.outputStream().use { output -> update.copyVerified(input, output) }
                }
                check(matchesInstalledApp(context, temp, update.code))
                val apk = File(directory, "clingy.apk")
                check(temp.renameTo(apk))
                apk
            } finally {
                temp.delete()
            }
        }

    @Suppress("DEPRECATION")
    internal fun matchesInstalledApp(context: Context, file: File, expectedCode: Int): Boolean {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val archive = pm.getPackageArchiveInfo(file.path, flags) ?: return false
        if (archive.packageName != context.packageName) return false
        return if (Build.VERSION.SDK_INT >= 28) {
            val signers = installed.signingInfo?.apkContentsSigners?.toSet().orEmpty()
            archive.longVersionCode == expectedCode.toLong() && signers.isNotEmpty() &&
                archive.signingInfo?.apkContentsSigners?.toSet() == signers
        } else {
            val signers = installed.signatures?.toSet().orEmpty()
            archive.versionCode == expectedCode && signers.isNotEmpty() && archive.signatures?.toSet() == signers
        }
    }
}
